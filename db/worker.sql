-- Also safe to run once against an existing worker volume.
BEGIN;
CREATE TABLE IF NOT EXISTS notifications (
    transfer_id uuid PRIMARY KEY,
    recipient_id bigint NOT NULL,
    amount_minor bigint NOT NULL,
    needs_review boolean NOT NULL,
    partition_id integer NOT NULL,
    kafka_offset bigint NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS sender_id bigint,
    ADD COLUMN IF NOT EXISTS occurred_at_ms bigint,
    ADD COLUMN IF NOT EXISTS review_reason text,
    ADD COLUMN IF NOT EXISTS reviewed_at timestamptz;

-- Recheck former amount flags. Legacy events without timestamps cannot establish frequency.
UPDATE notifications SET needs_review = false, reviewed_at = NULL, review_reason = NULL
WHERE needs_review AND review_reason IS DISTINCT FROM 'HIGH_FREQUENCY';

CREATE INDEX IF NOT EXISTS pending_reviews ON notifications (received_at, transfer_id)
    WHERE reviewed_at IS NULL;
CREATE INDEX IF NOT EXISTS sender_activity ON notifications (sender_id, partition_id, occurred_at_ms DESC, kafka_offset DESC)
    WHERE occurred_at_ms IS NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'worker') THEN
        CREATE ROLE worker LOGIN PASSWORD 'worker_demo';
    END IF;
END $$;
GRANT SELECT, INSERT ON notifications TO worker;
GRANT UPDATE (needs_review, review_reason, reviewed_at) ON notifications TO worker;
COMMIT;
