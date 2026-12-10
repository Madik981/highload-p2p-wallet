import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from uuid import uuid4

import psycopg
from confluent_kafka import Producer

from .client import request, transfer, until


def notification(key):
    _, row = until(lambda: request(f"/transfers/{key}/notification"), lambda r: r[0] == 200)
    return row


def run():
    key = uuid4()
    with ThreadPoolExecutor(max_workers=12) as executor:
        results = list(executor.map(lambda _: transfer(1, 2, 7, key), range(12)))
        assert sorted(r[0] for r in results) == [200] * 11 + [201], results
        assert all(r[1] == results[0][1] for r in results)
        assert transfer(1, 2, 8, key)[0] == 409
        assert transfer(1, 1, 1)[0] == 422
        assert transfer(1, 2, 0)[0] == 422
        assert transfer(1, 2, 1.5)[0] == 422
        assert transfer(1, 999, 1)[0] == 404
        print("Concurrent retries: one creation, eleven equivalent receipts; invalid requests rejected.")

        # Account 63 cannot pay both competing recipients. Refund the winner for later runs.
        available = request("/accounts/63")[1]["balance_minor"]
        amount = available // 2 + 1
        contenders = list(executor.map(lambda r: transfer(63, r, amount), [61, 62]))
        assert sorted(r[0] for r in contenders) == [201, 409], contenders
        winner = next(r[1] for r in contenders if r[0] == 201)
        assert transfer(winner["recipient_id"], 63, amount)[0] == 201
        assert notification(winner["id"])["needs_review"] == (amount >= 1_000_000)
        print("Concurrent overspend: exactly one debit committed; review flag checked.")

        opposite = list(executor.map(lambda i: transfer(4, 3, 1) if i % 2 else transfer(3, 4, 1),
                                     range(40)))
        assert all(r[0] == 201 for r in opposite), opposite

    original = notification(key)
    assert original["recipient_id"] == 2 and original["amount_minor"] == 7
    assert not original["needs_review"]
    with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as db:
        payload, = db.execute("SELECT payload FROM outbox WHERE transfer_id = %s", (key,)).fetchone()
        # Replay the exact wire message, then wait for a later offset on the same partition.
        producer = Producer({"bootstrap.servers": os.environ["BROKERS"], "acks": "all"})
        deliveries = []
        producer.produce("transfers.v1", key="1", value=payload,
                         on_delivery=lambda err, msg: deliveries.append((err, msg.offset())))
        assert producer.flush(15) == 0 and deliveries and deliveries[0][0] is None
        status, marker = transfer(1, 2, 1)
        assert status == 201, marker
        after = notification(marker["id"])
        assert after["partition_id"] == original["partition_id"]
        assert original["kafka_offset"] < deliveries[0][1] < after["kafka_offset"]
        assert notification(key) == original
        invariants = db.execute(Path("checks/invariants.sql").read_text()).fetchall()
        assert all(ok for _, ok in invariants), invariants
        assert not db.execute("""SELECT has_table_privilege(current_user, 'ledger_entries', 'UPDATE')
                                     OR has_table_privilege(current_user, 'ledger_entries', 'DELETE')
                                     OR has_table_privilege(current_user, 'ledger_entries', 'TRUNCATE')""").fetchone()[0]
        print("Kafka redelivery: duplicate consumed, original notification preserved.", invariants)

    with psycopg.connect(os.environ["REPLICA_URL"]) as standby:
        assert standby.execute("SELECT pg_is_in_recovery()").fetchone()[0]
    _, page = until(lambda: request("/accounts/1/history?limit=1"),
                    lambda r: r[0] == 200 and r[1] and r[1][0]["transfer_id"] == marker["id"])
    status, older = request(f"/accounts/1/history?limit=1&before={page[0]['id']}")
    assert status == 200 and older[0]["transfer_id"] == str(key) and older[0]["delta_minor"] == -7
    print("Standby confirmed; both transfers visible on separate history pages.")


if __name__ == "__main__":
    run()
