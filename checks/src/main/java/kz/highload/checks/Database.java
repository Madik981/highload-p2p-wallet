package kz.highload.checks;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;

import static kz.highload.checks.WalletChecks.check;

class Database {
    static Connection open(String variable) throws Exception {
        return DriverManager.getConnection(System.getenv(variable),
                System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"));
    }

    static byte[] event(UUID id) throws Exception {
        try (var db = open("DATABASE_URL");
             var query = db.prepareStatement("SELECT payload FROM outbox WHERE transfer_id = ?")) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                check(rows.next(), "Missing outbox event " + id);
                return rows.getBytes(1);
            }
        }
    }

    static void awaitNotifications(List<UUID> ids) throws Exception {
        try (var db = open("DATABASE_URL");
             var query = db.prepareStatement("SELECT count(*) FROM notifications WHERE transfer_id = ANY (?)")) {
            query.setArray(1, db.createArrayOf("uuid", ids.toArray()));
            WalletChecks.await(() -> {
                try (var rows = query.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }, count -> count == ids.size());
        }
    }

    static void verifyLedger() throws Exception {
        try (var db = open("DATABASE_URL");
             var statement = db.createStatement();
             var resource = Database.class.getResourceAsStream("/invariants.sql")) {
            String sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            try (var rows = statement.executeQuery(sql)) {
                while (rows.next()) {
                    check(rows.getBoolean("ok"), rows.getString("invariant"));
                    System.out.println("PASS " + rows.getString("invariant"));
                }
            }
            try (var rows = statement.executeQuery("""
                    SELECT has_table_privilege(current_user, 'ledger_entries', 'UPDATE,DELETE,TRUNCATE')
                    """)) {
                check(rows.next() && !rows.getBoolean(1), "Application can modify existing ledger entries");
            }
        }
    }
}
