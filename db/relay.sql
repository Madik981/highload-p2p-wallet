CREATE TABLE deliveries (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id uuid NOT NULL UNIQUE,
    sender_id bigint NOT NULL,
    payload bytea NOT NULL,
    published_at timestamptz
);
CREATE INDEX pending ON deliveries (id) WHERE published_at IS NULL;
CREATE ROLE relay LOGIN PASSWORD 'relay_demo';
GRANT SELECT, INSERT, UPDATE (published_at) ON deliveries TO relay;
