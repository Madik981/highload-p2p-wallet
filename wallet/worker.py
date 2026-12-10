import os

import psycopg
from confluent_kafka import Consumer, KafkaException

from .transfer_pb2 import TransferPosted


def main():
    consumer = Consumer({"bootstrap.servers": os.environ["BROKERS"],
                         "group.id": "wallet-notifications-v1", "auto.offset.reset": "earliest",
                         "enable.auto.commit": False})
    consumer.subscribe(["transfers.v1"])
    try:
        with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as db:
            while True:
                msg = consumer.poll(1)
                if msg is None:
                    continue
                if msg.error():
                    raise KafkaException(msg.error())
                event = TransferPosted.FromString(msg.value())
                # The unique transfer ID absorbs delivery after a lost offset commit.
                db.execute("""INSERT INTO notifications
                              (transfer_id, recipient_id, amount_minor, needs_review,
                               partition_id, kafka_offset)
                              VALUES (%s, %s, %s, %s, %s, %s) ON CONFLICT (transfer_id) DO NOTHING""",
                           (event.transfer_id, event.recipient_id, event.amount_minor,
                            event.amount_minor >= 1_000_000, msg.partition(), msg.offset()))
                consumer.commit(message=msg, asynchronous=False)
    finally:
        consumer.close()


if __name__ == "__main__":
    main()
