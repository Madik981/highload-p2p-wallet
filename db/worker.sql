CREATE TABLE notifications (
    transfer_id uuid PRIMARY KEY,
    recipient_id bigint NOT NULL,
    amount_minor bigint NOT NULL,
    needs_review boolean NOT NULL,
    partition_id integer NOT NULL,
    kafka_offset bigint NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE ROLE worker LOGIN PASSWORD 'worker_demo';
GRANT SELECT, INSERT ON notifications TO worker;
