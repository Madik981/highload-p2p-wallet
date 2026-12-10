CREATE ROLE wallet LOGIN PASSWORD 'wallet_demo';
CREATE ROLE standby WITH LOGIN REPLICATION PASSWORD 'standby_demo';

CREATE TABLE accounts (
    id bigint PRIMARY KEY,
    opening_minor bigint NOT NULL CHECK (opening_minor >= 0),
    balance_minor bigint NOT NULL CHECK (balance_minor >= 0)
);
INSERT INTO accounts SELECT id, 10000000, 10000000 FROM generate_series(1, 64) AS id;

CREATE TABLE transfers (
    id uuid PRIMARY KEY,
    sender_id bigint NOT NULL REFERENCES accounts,
    recipient_id bigint NOT NULL REFERENCES accounts,
    amount_minor bigint NOT NULL CHECK (amount_minor > 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK (sender_id <> recipient_id)
);
CREATE TABLE ledger_entries (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id uuid NOT NULL REFERENCES transfers,
    account_id bigint NOT NULL REFERENCES accounts,
    delta_minor bigint NOT NULL CHECK (delta_minor <> 0),
    UNIQUE (transfer_id, account_id)
);
CREATE INDEX ledger_account_history ON ledger_entries (account_id, id DESC);

CREATE TABLE outbox (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id uuid NOT NULL UNIQUE REFERENCES transfers,
    sender_id bigint NOT NULL,
    payload bytea NOT NULL,
    published_at timestamptz
);
CREATE INDEX outbox_pending ON outbox (id) WHERE published_at IS NULL;

CREATE TABLE notifications (
    transfer_id uuid PRIMARY KEY REFERENCES transfers,
    recipient_id bigint NOT NULL REFERENCES accounts,
    amount_minor bigint NOT NULL,
    needs_review boolean NOT NULL,
    partition_id integer NOT NULL,
    kafka_offset bigint NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

GRANT SELECT ON ALL TABLES IN SCHEMA public TO wallet;
GRANT UPDATE (balance_minor) ON accounts TO wallet;
GRANT INSERT ON transfers, ledger_entries, outbox, notifications TO wallet;
GRANT UPDATE (published_at) ON outbox TO wallet;
