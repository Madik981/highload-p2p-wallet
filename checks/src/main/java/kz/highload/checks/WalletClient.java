package kz.highload.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

class WalletClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String BASE = System.getenv().getOrDefault("API_URL", "http://api:8080");

    private static final Map<Long, String> sessions = new ConcurrentHashMap<>();

    static String login(long account) {
        return sessions.computeIfAbsent(account, id -> {
            var request = HttpRequest.newBuilder(URI.create(BASE + "/auth/login"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"login":"demo%d","password":"WalletDemo2026"}
                            """.formatted(id))).timeout(Duration.ofSeconds(20)).build();
            try {
                var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
                WalletChecks.check(response.statusCode() == 200, "Login failed for demo" + id);
                return response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    record Reply(int status, JsonNode body) {
        JsonNode expect(int expected) {
            WalletChecks.check(status == expected, "Expected " + expected + ", got " + this);
            return body;
        }
    }

    static Reply get(String path) throws Exception {
        return get(path, 0);
    }

    static Reply get(String path, int leader) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(BASE + path)).GET();
        if (path.startsWith("/accounts/")) {
            request.header("Cookie", login(Long.parseLong(path.split("/")[2])));
        } else if (path.startsWith("/transfers/")) {
            var id = UUID.fromString(path.split("/")[2]);
            request.header("Cookie", login(senders.getOrDefault(id, 1L)));
        }
        if (leader > 0) request.header("X-Wallet-Leader", Integer.toString(leader));
        return send(request);
    }

    private static final Map<UUID, Long> senders = new ConcurrentHashMap<>();

    static Reply notice(UUID key, long owner) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(BASE + "/transfers/" + key + "/notification"))
                .header("Cookie", login(owner)).GET());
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
        long sender = JSON.readTree(body).get("sender_id").asLong();
        if (id != null) senders.putIfAbsent(id, sender);
        var request = HttpRequest.newBuilder(URI.create(BASE + "/transfers"))
                .header("Cookie", login(sender))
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
        return send(HTTP, request);
    }

    static Reply send(HttpClient client, HttpRequest.Builder request) throws Exception {
        var response = client.send(request.timeout(Duration.ofSeconds(15)).build(),
                HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), JSON.readTree(response.body()));
    }
}
