-- Idempotent upgrade on one Galera node for fresh and existing demo volumes.
USE wallet;
CREATE TABLE IF NOT EXISTS wallet_users (
    user_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    login VARCHAR(32) NOT NULL UNIQUE,
    password_hash CHAR(60) NOT NULL
) ENGINE=InnoDB AUTO_INCREMENT=1001;

ALTER TABLE wallet_users CHANGE COLUMN IF EXISTS account_id user_id BIGINT NOT NULL AUTO_INCREMENT;

-- Only the original load-test fixtures share a public demo password.
INSERT INTO wallet_users (user_id,login,password_hash)
SELECT id, CONCAT('demo',id), '$2b$10$wg/GAUgSGGHnzz3z0ZHrJ.rX8946bY76BTJrvh4LqB7Hc0HhOXn2O'
FROM accounts WHERE id BETWEEN 1 AND 64
AND NOT EXISTS (SELECT 1 FROM wallet_users WHERE user_id = accounts.id);

-- Allocate account numbers independently of user IDs. Existing numbers stay in place.
CREATE TABLE IF NOT EXISTS user_accounts (
    account_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL REFERENCES wallet_users(user_id),
    name VARCHAR(60) NOT NULL,
    creation_key CHAR(36),
    UNIQUE (user_id, creation_key)
) ENGINE=InnoDB AUTO_INCREMENT=1001 DEFAULT CHARSET=utf8mb4;

INSERT INTO user_accounts (account_id,user_id,name)
SELECT u.user_id,u.user_id,'Основной' FROM wallet_users u
WHERE NOT EXISTS (SELECT 1 FROM user_accounts a WHERE a.user_id=u.user_id);

-- No login for the simulated funding source. Never refill it on restart.
INSERT INTO accounts (id,opening_minor,balance_minor)
SELECT 65,100000000000,100000000000 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM accounts WHERE id=65);

CREATE TABLE IF NOT EXISTS transfer_reversals (
    original_id CHAR(36) PRIMARY KEY REFERENCES transfers(id),
    reversal_id CHAR(36) NOT NULL UNIQUE REFERENCES transfers(id),
    CHECK (original_id <> reversal_id)
) ENGINE=InnoDB;

-- Followers replicate only wallet. The application login exists on Galera only.
USE mysql;
GRANT INSERT ON wallet.wallet_users TO 'wallet'@'%';
GRANT INSERT ON wallet.accounts TO 'wallet'@'%';
GRANT INSERT ON wallet.user_accounts TO 'wallet'@'%';
GRANT INSERT ON wallet.transfer_reversals TO 'wallet'@'%';
