-- The data and log coordinates belong to the same InnoDB snapshot.
START TRANSACTION WITH CONSISTENT SNAPSHOT;
SELECT VARIABLE_VALUE FROM information_schema.SESSION_STATUS WHERE VARIABLE_NAME='BINLOG_SNAPSHOT_FILE';
SELECT VARIABLE_VALUE FROM information_schema.SESSION_STATUS WHERE VARIABLE_NAME='BINLOG_SNAPSHOT_POSITION';
SELECT CONCAT('INSERT INTO accounts VALUES (',id,',',opening_minor,',',balance_minor,',',last_entry,');') FROM accounts;
SELECT CONCAT('INSERT INTO wallet_users VALUES (',user_id,',',QUOTE(login),',',QUOTE(password_hash),');') FROM wallet_users;
SELECT CONCAT('INSERT INTO user_accounts VALUES (',account_id,',',user_id,',UNHEX(',QUOTE(HEX(name)),'),',QUOTE(creation_key),');') FROM user_accounts;
SELECT CONCAT('INSERT INTO transfers VALUES (',QUOTE(id),',',sender_id,',',recipient_id,',',amount_minor,',',QUOTE(created_at),');') FROM transfers;
SELECT CONCAT('INSERT INTO transfer_reversals VALUES (',QUOTE(original_id),',',QUOTE(reversal_id),');') FROM transfer_reversals;
SELECT CONCAT('INSERT INTO ledger_entries VALUES (',account_id,',',id,',',QUOTE(transfer_id),',',delta_minor,');') FROM ledger_entries;
SELECT CONCAT('INSERT INTO outbox VALUES (',QUOTE(transfer_id),',',sender_id,',',id,',UNHEX(',QUOTE(HEX(payload)),'),',QUOTE(dispatched_at),');') FROM outbox;
COMMIT;
