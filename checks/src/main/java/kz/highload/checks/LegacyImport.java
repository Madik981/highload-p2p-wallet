package kz.highload.checks;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

import static kz.highload.checks.WalletChecks.check;

/** Offline import of the original PostgreSQL wallet. The old volumes remain read-only to this job. */
class LegacyImport {
    static void run() throws Exception {
        try (var source = DriverManager.getConnection("jdbc:postgresql://primary/wallet", "wallet", "wallet_demo");
             var wallet = DriverManager.getConnection("jdbc:mariadb://leader1/wallet", "root", "galera_demo");
             var relay = DriverManager.getConnection("jdbc:postgresql://relay-db/relay", "relay", "relay_demo");
             var worker = Database.worker()) {
            source.setReadOnly(true);
            source.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            source.setAutoCommit(false);
            wallet.setAutoCommit(false);
            relay.setAutoCommit(false);
            worker.setAutoCommit(false);
            try (var statement = wallet.createStatement();
                 var rows = statement.executeQuery("SELECT count(*) FROM transfers")) {
                rows.next();
                check(rows.getLong(1) == 0, "Import requires an unused wallet. Existing transfers found.");
            }
            copy(source, wallet, """
                    SELECT opening_minor,balance_minor,coalesce(max(l.id),0),a.id
                    FROM accounts a LEFT JOIN ledger_entries l ON l.account_id=a.id GROUP BY a.id
                    """, "UPDATE accounts SET opening_minor=?,balance_minor=?,last_entry=? WHERE id=?", true);
            copy(source, wallet, "SELECT id,sender_id,recipient_id,amount_minor,created_at FROM transfers",
                    "INSERT INTO transfers (id,sender_id,recipient_id,amount_minor,created_at) VALUES (?,?,?,?,?)", true);
            copy(source, wallet, "SELECT account_id,id,transfer_id,delta_minor FROM ledger_entries",
                    "INSERT INTO ledger_entries (account_id,id,transfer_id,delta_minor) VALUES (?,?,?,?)", true);
            copy(source, wallet, """
                    SELECT o.transfer_id,o.sender_id,l.id,o.payload,o.published_at
                    FROM outbox o JOIN ledger_entries l ON o.transfer_id=l.transfer_id AND o.sender_id=l.account_id
                    """, "INSERT INTO outbox (transfer_id,sender_id,id,payload,dispatched_at) VALUES (?,?,?,?,?)", true);
            copy(source, relay, """
                    SELECT transfer_id,sender_id,payload,published_at FROM outbox WHERE published_at IS NOT NULL ORDER BY id
                    """, """
                    INSERT INTO deliveries (transfer_id,sender_id,payload,published_at) VALUES (?,?,?,?)
                    ON CONFLICT DO NOTHING
                    """, false);
            copy(source, worker, "SELECT * FROM notifications",
                    "INSERT INTO notifications VALUES (?,?,?,?,?,?,?) ON CONFLICT DO NOTHING", false);
            // Both destination queues deduplicate by transfer_id if the wallet commit needs a retry.
            relay.commit();
            worker.commit();
            wallet.commit();
        }
    }

    private static void copy(Connection source, Connection target, String query, String insert,
                             boolean maria) throws Exception {
        try (var read = source.createStatement(); var write = target.prepareStatement(insert)) {
            read.setFetchSize(500);
            try (var rows = read.executeQuery(query)) {
                int count = 0;
                int columns = rows.getMetaData().getColumnCount();
                while (rows.next()) {
                    for (int i = 1; i <= columns; i++) {
                        Object value = rows.getObject(i);
                        if (maria && value instanceof UUID id) {
                            value = id.toString();
                        }
                        write.setObject(i, value);
                    }
                    write.addBatch();
                    if (++count % 500 == 0) {
                        write.executeBatch();
                    }
                }
                write.executeBatch();
                System.out.println(count + " rows: " + insert.split("\\(")[0]);
            }
        }
    }
}
