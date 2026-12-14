package kz.highload.checks;

import java.util.UUID;

import static kz.highload.checks.WalletChecks.await;
import static kz.highload.checks.WalletChecks.check;
import static kz.highload.checks.WalletClient.*;

class DemoChecks {
    static void defense(UUID key) throws Exception {
        System.out.println("Idempotency-Key = " + key);
        var first = transfer(1, 5, 12525, key, 1);
        var retry = transfer(1, 5, 12525, key, 2);
        var conflict = transfer(1, 5, 12526, key, 3);
        System.out.println("leader1  POST 12525 -> " + first);
        System.out.println("leader2  POST 12525 -> " + retry);
        System.out.println("leader3  POST 12526 -> " + conflict);
        check(first.expect(201).equals(retry.expect(200)) && key.toString().equals(first.body().path("id").asText()),
                "Receipt mismatch");
        conflict.expect(409);
        var result = await(45, () -> notice(key, 1), r -> r.status() == 200 && r.body().hasNonNull("reviewed_at")).body();
        check(key.toString().equals(result.required("transfer_id").asText())
                && result.required("amount_minor").asLong() == 12525
                && result.required("recipient_id").asLong() == 5,
                "Wrong notification");
        System.out.println("Review: " + result.required("review_status").asText() + " " + result.path("review_reason").asText(""));
        System.out.println("PASS receipt and notification for " + key);
    }

    private static String latest() throws Exception {
        return get("/accounts/53/history?limit=1", 2).expect(200).path(0).path("transfer_id").asText();
    }

    static void lag(UUID key) throws Exception {
        long before = get("/accounts/53", 2).expect(200).required("balance_minor").asLong();
        var receipt = transfer(53, 54, 1, key, 1).expect(201);
        long after = get("/accounts/53", 2).expect(200).required("balance_minor").asLong();
        check(key.toString().equals(receipt.path("id").asText()) && after == before - 1
                && !key.toString().equals(latest()), "Expected committed debit and stale history");
        System.out.println("Debit " + key + " visible on leader2 while follower2 has the previous history");
    }

    static void caughtUp(UUID key) throws Exception {
        await(30, DemoChecks::latest, key.toString()::equals);
        System.out.println("PASS follower2 caught up with the write from leader1 via leader2");
    }

    static void pending(UUID key) throws Exception {
        check(key.toString().equals(transfer(5, 6, 11, key).expect(201).path("id").asText()), "Unexpected receipt");
        check("pending".equals(notice(key, 5).expect(202).path("status").asText()), "Expected pending notification");
        try (var db = Database.relay();
             var query = db.prepareStatement("SELECT 1 FROM deliveries WHERE transfer_id = ? AND published_at IS NULL")) {
            query.setObject(1, key);
            await(25, () -> {
                try (var rows = query.executeQuery()) {
                    return rows.next();
                }
            }, found -> found);
        }
        System.out.println("Kafka quorum unavailable. Transfer " + key + " committed, delivery pending.");
    }

    static void delivered(UUID key) throws Exception {
        var result = await(() -> notice(key, 5), r -> r.status() == 200).body();
        check(key.toString().equals(result.required("transfer_id").asText()), "Unexpected notification");
        System.out.printf("PASS delivered after recovery on partition %d, offset %d%n",
                result.required("partition_id").asInt(), result.required("kafka_offset").asLong());
    }
}
