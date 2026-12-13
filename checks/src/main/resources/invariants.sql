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
    WHERE l.id IS NULL OR l.delta_minor >= 0);
