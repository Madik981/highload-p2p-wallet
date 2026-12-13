CREATE DATABASE wallet;
USE wallet;
CREATE TABLE accounts (
    id BIGINT PRIMARY KEY,
    opening_minor BIGINT NOT NULL CHECK (opening_minor >= 0),
    balance_minor BIGINT NOT NULL CHECK (balance_minor >= 0),
    last_entry BIGINT NOT NULL DEFAULT 0
);
INSERT INTO accounts (id, opening_minor, balance_minor)
SELECT seq, 10000000, 10000000 FROM seq_1_to_64;

CREATE TABLE transfers (
    id CHAR(36) PRIMARY KEY,
    sender_id BIGINT NOT NULL REFERENCES accounts(id),
    recipient_id BIGINT NOT NULL REFERENCES accounts(id),
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CHECK (sender_id <> recipient_id)
);
CREATE TABLE ledger_entries (
    account_id BIGINT NOT NULL REFERENCES accounts(id),
    id BIGINT NOT NULL,
    transfer_id CHAR(36) NOT NULL REFERENCES transfers(id),
    delta_minor BIGINT NOT NULL CHECK (delta_minor <> 0),
    PRIMARY KEY (account_id, id),
    UNIQUE (transfer_id, account_id)
);
CREATE TABLE outbox (
    transfer_id CHAR(36) PRIMARY KEY REFERENCES transfers(id),
    sender_id BIGINT NOT NULL,
    id BIGINT NOT NULL,
    payload BLOB NOT NULL,
    dispatched_at DATETIME(6),
    INDEX pending (dispatched_at, id, sender_id)
);
CREATE USER 'wallet'@'%' IDENTIFIED BY 'wallet_demo';
GRANT SELECT ON wallet.* TO 'wallet'@'%';
GRANT UPDATE (balance_minor, last_entry) ON wallet.accounts TO 'wallet'@'%';
GRANT INSERT ON wallet.transfers TO 'wallet'@'%';
GRANT INSERT ON wallet.ledger_entries TO 'wallet'@'%';
GRANT INSERT, UPDATE (dispatched_at) ON wallet.outbox TO 'wallet'@'%';
CREATE USER 'replicator'@'%' IDENTIFIED BY 'replica_demo';
GRANT REPLICATION SLAVE ON *.* TO 'replicator'@'%';
GRANT SELECT ON wallet.* TO 'replicator'@'%';
