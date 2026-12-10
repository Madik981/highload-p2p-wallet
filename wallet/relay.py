import os
import time

import psycopg
from confluent_kafka import Producer


def publish_batch(db, producer):
    with db.transaction():
        # One ordered publisher even if a second relay is started.
        if not db.execute("SELECT pg_try_advisory_xact_lock(41001)").fetchone()[0]:
            return 0
        rows = db.execute("""SELECT id, sender_id, payload FROM outbox
                             WHERE published_at IS NULL ORDER BY id LIMIT 100""").fetchall()
        if not rows:
            return 0
        failures = []

        def delivered(error, message):
            if error:
                failures.append(str(error))

        for _, sender, payload in rows:
            producer.produce("transfers.v1", key=str(sender), value=payload, on_delivery=delivered)
        pending = producer.flush(12)
        if pending or failures:
            raise RuntimeError(f"Batch unconfirmed: {pending} pending, {failures[:1]}")
        db.execute("UPDATE outbox SET published_at = now() WHERE id = ANY(%s)",
                   ([row[0] for row in rows],))
        return len(rows)


def main():
    producer = Producer({"bootstrap.servers": os.environ["BROKERS"], "enable.idempotence": True,
                         "acks": "all", "delivery.timeout.ms": 10000})
    with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as db:
        while True:
            try:
                if not publish_batch(db, producer):
                    time.sleep(0.1)
            except RuntimeError as error:
                print(error, flush=True)
                time.sleep(1)


if __name__ == "__main__":
    main()
