-- Each row verifies one invariant within the same InnoDB snapshot.
SELECT 'money conserved' AS invariant, sum(balance_minor) = sum(opening_minor) AS ok FROM accounts
UNION ALL
SELECT 'balances match ledger', NOT EXISTS (
    SELECT a.id FROM accounts a LEFT JOIN ledger_entries l ON l.account_id = a.id
    GROUP BY a.id,a.balance_minor,a.opening_minor HAVING a.balance_minor <> a.opening_minor + coalesce(sum(l.delta_minor), 0))
UNION ALL
SELECT 'matching debit and credit per transfer', NOT EXISTS (
    SELECT t.id FROM transfers t LEFT JOIN ledger_entries l ON l.transfer_id = t.id
    GROUP BY t.id HAVING count(l.id) <> 2
       OR sum(l.account_id = t.sender_id AND l.delta_minor = -t.amount_minor) <> 1
       OR sum(l.account_id = t.recipient_id AND l.delta_minor = t.amount_minor) <> 1)
UNION ALL
SELECT 'outbox per transfer', NOT EXISTS (
    SELECT 1 FROM transfers t LEFT JOIN outbox o ON o.transfer_id = t.id WHERE o.id IS NULL)
UNION ALL
SELECT 'account cursors match ledger', NOT EXISTS (
    SELECT a.id FROM accounts a LEFT JOIN ledger_entries l ON l.account_id = a.id
    GROUP BY a.id, a.last_entry HAVING a.last_entry <> coalesce(max(l.id), 0))
UNION ALL
SELECT 'outbox sequence matches debit', NOT EXISTS (
    SELECT 1 FROM outbox o LEFT JOIN ledger_entries l
    ON l.account_id = o.sender_id AND l.id = o.id AND l.transfer_id = o.transfer_id
    WHERE l.id IS NULL OR l.delta_minor >= 0)
UNION ALL
SELECT 'every personal account has exactly one owner', NOT EXISTS (
    SELECT 1 FROM accounts a LEFT JOIN user_accounts u ON u.account_id = a.id
    WHERE (a.id <> 65 AND u.account_id IS NULL) OR (a.id = 65 AND u.account_id IS NOT NULL))
    AND NOT EXISTS (
    SELECT 1 FROM user_accounts u LEFT JOIN accounts a ON a.id = u.account_id WHERE a.id IS NULL)
UNION ALL
SELECT 'one main account per user', NOT EXISTS (
    SELECT u.user_id FROM wallet_users u LEFT JOIN user_accounts a ON a.user_id = u.user_id AND a.creation_key IS NULL
    GROUP BY u.user_id HAVING count(a.account_id) <> 1)
UNION ALL
SELECT 'reversals match original participants and amount', NOT EXISTS (
    SELECT 1 FROM transfer_reversals link
    JOIN transfers original ON original.id = link.original_id
    JOIN transfers reversal ON reversal.id = link.reversal_id
    WHERE original.sender_id = 65 OR reversal.sender_id <> original.recipient_id
       OR reversal.recipient_id <> original.sender_id OR reversal.amount_minor <> original.amount_minor
       OR EXISTS (SELECT 1 FROM transfer_reversals earlier WHERE earlier.reversal_id = original.id));
