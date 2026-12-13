package kz.highload.checks;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;

import static kz.highload.checks.WalletChecks.check;

class Database {
    static Connection relay() throws Exception {
        return DriverManager.getConnection(System.getenv("RELAY_DB"), "relay", System.getenv("RELAY_PASSWORD"));
    }

    static Connection follower(int number) throws Exception {
        String host = System.getenv("HISTORY_NODES").split(",")[number - 1];
        return DriverManager.getConnection("jdbc:mariadb://" + host + "/wallet", "history", System.getenv("HISTORY_PASSWORD"));
    }

    static Connection worker() throws Exception {
        return DriverManager.getConnection(System.getenv("WORKER_DB"), "worker", System.getenv("WORKER_PASSWORD"));
    }

    static Connection leader(int number) throws Exception {
        String host = System.getenv("WALLET_NODES").split(",")[number - 1];
        return DriverManager.getConnection("jdbc:mariadb://" + host + "/wallet",
                System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"));
    }

    static byte[] event(UUID id) throws Exception {
        try (var db = leader(1);
             var query = db.prepareStatement("SELECT payload FROM outbox WHERE transfer_id = ?")) {
            query.setString(1, id.toString());
            try (var rows = query.executeQuery()) {
                check(rows.next(), "Missing outbox event " + id);
                return rows.getBytes(1);
            }
        }
    }

    static void awaitNotifications(List<UUID> ids) throws Exception {
        try (var db = worker();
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
        for (int node = 1; node <= 3; node++) {
            verifyLedger(node);
        }
    }

    private static void verifyLedger(int node) throws Exception {
        try (var db = leader(node);
             var statement = db.createStatement();
             var resource = Database.class.getResourceAsStream("/invariants.sql")) {
            String sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            try (var rows = statement.executeQuery(sql)) {
                while (rows.next()) {
                    check(rows.getBoolean("ok"), rows.getString("invariant"));
                    System.out.println("PASS leader" + node + " " + rows.getString("invariant"));
                }
            }
            try (var rows = statement.executeQuery("""
                    SELECT count(*) FROM information_schema.TABLE_PRIVILEGES
                    WHERE TABLE_SCHEMA='wallet' AND TABLE_NAME='ledger_entries'
                    AND PRIVILEGE_TYPE IN ('UPDATE','DELETE','DROP')
                    """)) {
                check(rows.next() && rows.getInt(1) == 0, "Application can modify existing ledger entries");
            }
        }
    }
}
