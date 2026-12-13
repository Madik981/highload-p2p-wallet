-- Idempotent upgrade on one Galera node for fresh and existing demo volumes.
USE wallet;
CREATE TABLE IF NOT EXISTS wallet_users (
    account_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    login VARCHAR(32) NOT NULL UNIQUE,
    password_hash CHAR(60) NOT NULL
) ENGINE=InnoDB AUTO_INCREMENT=1001;

-- Only the original load-test fixtures share a public demo password.
INSERT INTO wallet_users (account_id,login,password_hash)
SELECT id, CONCAT('demo',id), '$2b$10$wg/GAUgSGGHnzz3z0ZHrJ.rX8946bY76BTJrvh4LqB7Hc0HhOXn2O'
FROM accounts WHERE id BETWEEN 1 AND 64
AND NOT EXISTS (SELECT 1 FROM wallet_users WHERE account_id = accounts.id);

-- No login for the simulated funding source. Never refill it on restart.
INSERT INTO accounts (id,opening_minor,balance_minor)
SELECT 65,100000000000,100000000000 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM accounts WHERE id=65);
-- Followers replicate only wallet. The application login exists on Galera only.
USE mysql;
GRANT INSERT ON wallet.wallet_users TO 'wallet'@'%';
GRANT INSERT ON wallet.accounts TO 'wallet'@'%';
