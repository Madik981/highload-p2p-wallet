package kz.highload.checks;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;

import static kz.highload.checks.WalletChecks.await;
import static kz.highload.checks.WalletChecks.check;
import static kz.highload.checks.WalletChecks.parallel;
import static kz.highload.checks.WalletClient.get;
import static kz.highload.checks.WalletClient.post;
import static kz.highload.checks.WalletClient.transfer;

class Scenarios {
    static void run() throws Exception {
        var schema = get("/openapi.json").expect(200).at("/components/schemas/TransferRequest/properties");
        check(schema.has("sender_id") && schema.has("recipient_id") && schema.has("amount_minor"),
                "OpenAPI differs from transfer JSON");
        UUID id = UUID.randomUUID();
        var responses = parallel(12, 12, i -> transfer(1, 2, 7, id));
        var receipt = responses.get(0).body();
        check(responses.stream().filter(r -> r.status() == 201).count() == 1, responses.toString());
        check(responses.stream().filter(r -> r.status() == 200).count() == 11, responses.toString());
        check(responses.stream().allMatch(r -> receipt.equals(r.body())), "Different receipts");
        check(receipt.get("id").asText().equals(id.toString()), "Receipt ID mismatch");
        transfer(1, 2, 8, id).expect(409);
        transfer(1, 1, 1).expect(422);
        transfer(1, 2, 0).expect(422);
        transfer(1, 999, 1).expect(404);
        get("/accounts/1/history?limit=101").expect(422);
        get("/accounts/1/history?before=0").expect(422);
        get("/transfers/" + UUID.randomUUID() + "/notification").expect(404);
        String template = """
                {"sender_id":1,"recipient_id":2,"amount_minor":%s}
                """;
        for (String invalid : new String[]{"1.5", "\"7\"", "true", "null", "1,\"extra\":2"}) {
            post(template.formatted(invalid), UUID.randomUUID()).expect(422);
        }
        post(template.formatted("7"), null).expect(422);
        System.out.println("PASS concurrent retries, conflict and validation");

        verifyConcurrentSpending();
        var opposite = parallel(40, 12, i -> i % 2 == 0 ? transfer(3, 4, 1) : transfer(4, 3, 1));
        opposite.forEach(r -> r.expect(201));
        System.out.println("PASS 40 opposite transfers");
        String marker = verifyRedelivery(id);
        verifyReplica(id, marker);
    }

    private static void verifyConcurrentSpending() throws Exception {
        long available = get("/accounts/63").expect(200).get("balance_minor").asLong();
        long amount = available / 2 + 1;
        var results = parallel(2, 2, i -> transfer(63, 61 + i, amount));
        check(results.stream().filter(r -> r.status() == 409).count() == 1, results.toString());
        var winner = results.stream().filter(r -> r.status() == 201).findFirst().orElseThrow().body();
        transfer(winner.get("recipient_id").asLong(), 63, amount).expect(201);
        var notice = notification(winner.get("id").asText());
        check(notice.get("needs_review").asBoolean() == (amount >= 1_000_000), "Incorrect review flag");
        check(get("/accounts/63").expect(200).get("balance_minor").asLong() == available, "Refund mismatch");
        System.out.println("PASS competing debits, refund and review threshold");
    }

    private static JsonNode notification(String id) throws Exception {
        return await(() -> get("/transfers/" + id + "/notification"), r -> r.status() == 200).body();
    }

    private static String verifyRedelivery(UUID id) throws Exception {
        var original = notification(id.toString());
        check(original.get("recipient_id").asLong() == 2 && original.get("amount_minor").asLong() == 7
                && !original.get("needs_review").asBoolean(), "Incorrect notification");
        int partition = original.get("partition_id").asInt();
        long duplicateOffset;
        Map<String, Object> settings = Map.of("bootstrap.servers", System.getenv("KAFKA_BOOTSTRAP_SERVERS"),
                "acks", "all", "max.block.ms", 10000);
        try (var producer = new KafkaProducer<>(settings, new StringSerializer(), new ByteArraySerializer())) {
            var duplicate = new ProducerRecord<>("transfers.v1", partition, "1", Database.event(id));
            duplicateOffset = producer.send(duplicate).get(15, TimeUnit.SECONDS).offset();
        }
        String marker = transfer(1, 2, 1).expect(201).get("id").asText();
        var next = notification(marker);
        check(next.get("partition_id").asInt() == partition
                && original.get("kafka_offset").asLong() < duplicateOffset
                && duplicateOffset < next.get("kafka_offset").asLong(), "Unexpected Kafka delivery order");
        check(notification(id.toString()).equals(original), "Repeated delivery changed the notification");
        System.out.println("PASS Kafka redelivery and sender order");
        return marker;
    }

    private static void verifyReplica(UUID id, String marker) throws Exception {
        try (var db = Database.open("REPLICA_URL");
             var query = db.createStatement();
             var result = query.executeQuery("SELECT pg_is_in_recovery()")) {
            check(result.next() && result.getBoolean(1), "Expected a standby");
        }
        String path = "/accounts/1/history?limit=1";
        var page = await(() -> get(path), r -> r.status() == 200
                && marker.equals(r.body().path(0).path("transfer_id").asText())).body();
        var older = get(path + "&before=" + page.get(0).get("id")).expect(200).get(0);
        check(older.get("transfer_id").asText().equals(id.toString())
                && older.get("delta_minor").asLong() == -7, "Incorrect history cursor");
        System.out.println("PASS replica and history pagination");
    }
}
