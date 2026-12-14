package kz.highload.checks;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Objects;
import java.util.zip.CRC32;
import kz.highload.contracts.TransferPosted;

import static kz.highload.checks.WalletChecks.await;
import static kz.highload.checks.WalletChecks.check;

/** Read-only comparison after writes stop. Independent stores have no shared snapshot. */
class Reconciliation {
    private record Delivery(long sender, byte[] payload) {}
    private record Notice(long recipient, long amount, boolean review, String reason,
                          long sender, long occurredMs, int partition, long offset) {}

    static void verify() throws Exception {
        try (var wallet = Database.leader(1); var relay = Database.relay(); var worker = Database.worker()) {
            long count = scalar(wallet, "SELECT count(*) FROM transfers");
            await(() -> scalar(wallet, "SELECT count(*) FROM outbox WHERE dispatched_at IS NULL"), n -> n == 0);
            await(() -> scalar(relay, "SELECT count(*) FROM deliveries WHERE published_at IS NOT NULL"), n -> n == count);
            await(() -> scalar(worker, "SELECT count(*) FROM notifications"), n -> n == count);
            await(() -> scalar(worker, "SELECT count(*) FROM notifications WHERE reviewed_at IS NULL"), n -> n == 0);
            compareEvents(wallet, relay, worker, count);
            String cluster = clusterId(wallet);
            for (int node = 1; node <= 3; node++) {
                try (var leader = Database.leader(node); var follower = Database.follower(node)) {
                    check(scalar(follower, "SELECT @@read_only") == 1, "Writable follower" + node);
                    await(() -> scalar(follower, "SELECT count(*) FROM outbox WHERE dispatched_at IS NOT NULL"),
                            n -> n == count);
                    check(cluster.equals(clusterId(leader)), "Different Galera cluster at leader" + node);
                    if (node != 1) {
                        compareTables(wallet, leader, "leader" + node);
                    }
                    compareTables(wallet, follower, "follower" + node);
                }
            }
            check(scalar(wallet, "SELECT count(*) FROM transfers") == count, "Pause writes during audit");
            System.out.println("PASS three synced leaders in Primary component " + cluster);
        }
    }

    private static String clusterId(Connection db) throws Exception {
        var status = new HashMap<String, String>();
        try (var query = db.createStatement(); var rows = query.executeQuery("""
                SHOW GLOBAL STATUS WHERE Variable_name IN ('wsrep_cluster_state_uuid', 'wsrep_cluster_size',
                    'wsrep_cluster_status', 'wsrep_ready', 'wsrep_local_state_comment')
                """)) {
            while (rows.next()) {
                status.put(rows.getString(1), rows.getString(2));
            }
        }
        check("3".equals(status.get("wsrep_cluster_size")) && "Primary".equals(status.get("wsrep_cluster_status"))
                && "ON".equals(status.get("wsrep_ready")) && "Synced".equals(status.get("wsrep_local_state_comment"))
                && status.containsKey("wsrep_cluster_state_uuid"), "Galera unhealthy: " + status);
        return status.get("wsrep_cluster_state_uuid");
    }

    private static long scalar(Connection db, String sql) throws Exception {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static void compareTables(Connection wallet, Connection node, String name) throws Exception {
        for (String table : new String[]{
                "accounts ORDER BY id", "wallet_users ORDER BY user_id", "user_accounts ORDER BY account_id",
                "transfers ORDER BY id", "transfer_reversals ORDER BY original_id",
                "ledger_entries ORDER BY account_id,id", "outbox ORDER BY transfer_id"}) {
            String sql = "SELECT * FROM " + table;
            try (var left = wallet.createStatement(); var right = node.createStatement()) {
                left.setFetchSize(500);
                right.setFetchSize(500);
                try (var expected = left.executeQuery(sql); var actual = right.executeQuery(sql)) {
                    int columns = expected.getMetaData().getColumnCount();
                    while (expected.next()) {
                        check(actual.next(), name + " missing rows in " + table);
                        for (int column = 1; column <= columns; column++) {
                            if (!Objects.deepEquals(expected.getObject(column), actual.getObject(column))) {
                                throw new AssertionError(name + " differs in " + table + " key="
                                        + expected.getString(1) + " column=" + column);
                            }
                        }
                    }
                    check(!actual.next(), name + " extra rows in " + table);
                }
            }
        }
        System.out.println("PASS " + name + " matches leader1 across all seven tables");
    }

    private static void compareEvents(Connection wallet, Connection relay, Connection worker, long count) throws Exception {
        var deliveries = new HashMap<String, Delivery>();
        try (var query = relay.createStatement(); var rows = query.executeQuery("SELECT * FROM deliveries")) {
            while (rows.next()) {
                check(rows.getObject("published_at") != null, "Unpublished delivery");
                deliveries.put(rows.getString("transfer_id"), new Delivery(rows.getLong("sender_id"), rows.getBytes("payload")));
            }
        }
        var notices = new HashMap<String, Notice>();
        try (var query = worker.createStatement(); var rows = query.executeQuery("SELECT * FROM notifications")) {
            while (rows.next()) {
                notices.put(rows.getString("transfer_id"), new Notice(rows.getLong("recipient_id"),
                        rows.getLong("amount_minor"), rows.getBoolean("needs_review"), rows.getString("review_reason"),
                        rows.getLong("sender_id"), rows.getLong("occurred_at_ms"),
                        rows.getInt("partition_id"), rows.getLong("kafka_offset")));
            }
        }

        var lastOffset = new HashMap<Long, Long>();
        var recent = new ArrayDeque<Long>();
        long previousSender = -1;
        try (var query = wallet.createStatement(); var rows = query.executeQuery("""
                SELECT t.id, t.sender_id, t.recipient_id, t.amount_minor, o.payload
                FROM transfers t JOIN outbox o ON o.transfer_id = t.id ORDER BY t.sender_id, o.id
                """)) {
            while (rows.next()) {
                String id = rows.getString(1);
                long sender = rows.getLong(2), recipient = rows.getLong(3), amount = rows.getLong(4);
                byte[] payload = rows.getBytes(5);
                var event = TransferPosted.parseFrom(payload);
                check(event.getTransferId().equals(id) && event.getSenderId() == sender
                        && event.getRecipientId() == recipient && event.getAmountMinor() == amount, "Protobuf " + id);
                var delivery = deliveries.remove(id);
                check(delivery != null && delivery.sender == sender && Arrays.equals(delivery.payload, payload), "Relay " + id);
                var notice = notices.remove(id);
                if (sender != previousSender) {
                    recent.clear();
                    previousSender = sender;
                }
                long time = event.getOccurredAtMs();
                boolean frequent = false;
                if (time > 0 && sender != 65) {
                    while (!recent.isEmpty() && recent.peekFirst() <= time - 60_000) recent.removeFirst();
                    frequent = recent.stream().filter(t -> t <= time).limit(4).count() == 4;
                    recent.addLast(time);
                }
                String reason = frequent ? "HIGH_FREQUENCY" : null;
                check(notice != null && notice.recipient == recipient && notice.amount == amount
                        && notice.occurredMs == time && (time == 0 || notice.sender == sender)
                        && notice.review == (reason != null) && Objects.equals(notice.reason, reason), "Notification " + id);
                var hash = new CRC32();
                hash.update(Long.toString(sender).getBytes(StandardCharsets.UTF_8));
                check(notice.partition == hash.getValue() % 6, "Partition " + id);
                check(notice.offset > lastOffset.getOrDefault(sender, -1L), "Offset order for sender " + sender + " at " + id);
                lastOffset.put(sender, notice.offset);
            }
        }
        check(deliveries.isEmpty() && notices.isEmpty(), "Unmatched deliveries or notifications");
        System.out.println("PASS " + count + " transfers: Protobuf, relay, notifications, review, partitions and sender order");
    }
}
