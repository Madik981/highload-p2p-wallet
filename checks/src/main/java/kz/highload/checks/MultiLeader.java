package kz.highload.checks;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static kz.highload.checks.WalletChecks.await;
import static kz.highload.checks.WalletChecks.check;
import static kz.highload.checks.WalletChecks.parallel;
import static kz.highload.checks.WalletClient.get;
import static kz.highload.checks.WalletClient.transfer;

class MultiLeader {
    static void verify() throws Exception {
        long before = conflicts();
        long balance = get("/accounts/51").expect(200).get("balance_minor").asLong();
        var ids = new ArrayList<UUID>();
        for (int leader = 1; leader <= 3; leader++) {
            var id = UUID.randomUUID();
            transfer(51, 52, 1, id, leader).expect(201);
            transfer(51, 52, 1, id, leader % 3 + 1).expect(200);
            ids.add(id);
        }
        for (int node = 1; node <= 3; node++) {
            check(get("/accounts/51", node).expect(200).get("balance_minor").asLong() == balance - 3,
                    "Inconsistent balance at leader " + node);
            verifyFollower(node, ids);
        }

        // All three writers contend on the same pair. Each UUID must commit once.
        var replies = parallel(30, 9, i -> transfer(52, 51, 1, UUID.randomUUID(), 1 + i % 3));
        replies.forEach(reply -> reply.expect(201));
        transfer(51, 52, 27).expect(201);
        long aborted = conflicts() - before;
        System.out.println("Galera certification failures + BF aborts during contention: " + aborted);
        for (int node = 1; node <= 3; node++) {
            check(get("/accounts/51", node).expect(200).get("balance_minor").asLong() == balance,
                    "Lost or double debit at leader " + node);
        }
        System.out.println("PASS same accounts writable on all three leaders, balances converged");
    }

    private static long conflicts() throws Exception {
        long result = 0;
        for (int i = 1; i <= 3; i++) {
            try (var db = Database.leader(i); var query = db.createStatement();
                 var rows = query.executeQuery("""
                         SHOW GLOBAL STATUS WHERE Variable_name IN
                         ('wsrep_local_cert_failures','wsrep_local_bf_aborts','wsrep_cluster_size','wsrep_local_state_comment')
                         """)) {
                while (rows.next()) {
                    switch (rows.getString(1)) {
                        case "wsrep_cluster_size" -> check(rows.getInt(2) == 3, "Galera requires all three nodes for demo");
                        case "wsrep_local_state_comment" -> check("Synced".equals(rows.getString(2)), "Leader not synced");
                        default -> result += rows.getLong(2);
                    }
                }
            }
        }
        return result;
    }

    private static void verifyFollower(int node, List<UUID> ids) throws Exception {
        var host = System.getenv("HISTORY_NODES").split(",")[node - 1];
        try (var db = DriverManager.getConnection("jdbc:mariadb://" + host + "/wallet",
                "history", System.getenv("HISTORY_PASSWORD")); var query = db.createStatement()) {
            try (var status = query.executeQuery("SELECT @@read_only, @@server_id")) {
                check(status.next() && status.getBoolean(1) && status.getInt(2) == 100 + node,
                        "Expected a dedicated read-only follower");
            }
            try (var statement = db.prepareStatement("SELECT count(*) FROM transfers WHERE id IN (?,?,?)")) {
                for (int i = 0; i < ids.size(); i++) {
                    statement.setString(i + 1, ids.get(i).toString());
                }
                await(() -> {
                    try (var rows = statement.executeQuery()) {
                        rows.next();
                        return rows.getInt(1);
                    }
                }, count -> count == 3);
            }
        }
        var page = get("/accounts/51/history?limit=3", node).expect(200);
        for (int i = 0; i < 3; i++) {
            check(page.get(i).get("transfer_id").asText().equals(ids.get(2 - i).toString()),
                    "Follower history order mismatch");
        }
        System.out.println("PASS follower" + node + " saw all three leaders' writes");
    }
}
