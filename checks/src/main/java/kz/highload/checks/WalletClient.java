package kz.highload.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

class WalletClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = System.getenv().getOrDefault("API_URL", "http://api:8080");

    record Reply(int status, JsonNode body) {
        JsonNode expect(int expected) {
            WalletChecks.check(status == expected, "Expected " + expected + ", got " + this);
            return body;
        }
    }

    static Reply get(String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + path)).GET());
    }

    static Reply get(String path, int leader) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + path))
                .header("X-Wallet-Leader", Integer.toString(leader)).GET());
    }

    static Reply transfer(long sender, long recipient, long amount) throws Exception {
        return transfer(sender, recipient, amount, UUID.randomUUID());
    }

    static Reply transfer(long sender, long recipient, long amount, UUID id) throws Exception {
        return transfer(sender, recipient, amount, id, 0);
    }

    static Reply transfer(long sender, long recipient, long amount, UUID id, int leader) throws Exception {
        String body = """
                {"sender_id":%d,"recipient_id":%d,"amount_minor":%d}
                """.formatted(sender, recipient, amount);
        return post(body, id, leader);
    }

    static Reply post(String body, UUID id) throws Exception {
        return post(body, id, 0);
    }

    private static Reply post(String body, UUID id, int leader) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(BASE + "/transfers"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (leader > 0) {
            request.header("X-Wallet-Leader", Integer.toString(leader));
        }
        if (id != null) {
            request.header("Idempotency-Key", id.toString());
        }
        return send(request);
    }

    private static Reply send(HttpRequest.Builder request) throws Exception {
        var response = HTTP.send(request.timeout(Duration.ofSeconds(15)).build(),
                HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), JSON.readTree(response.body()));
    }
}
