package kz.highload.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.UUID;

import static kz.highload.checks.WalletChecks.check;

class AuthChecks {
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager())
            .version(HttpClient.Version.HTTP_1_1).build();
    private final ObjectMapper json = new ObjectMapper();

    static void run() throws Exception {
        new AuthChecks().verify();
    }

    private JsonNode request(String path, int status, Object body, UUID key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(WalletClient.BASE + path));
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        }
        if (key != null) request.header("Idempotency-Key", key.toString());
        return WalletClient.send(client, request).expect(status);
    }

    private void verify() throws Exception {
        String login = "test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        var credentials = Map.of("login", login, "password", UUID.randomUUID().toString());
        request("/accounts/1", 401, null, null);
        long id = request("/auth/register", 201, credentials, null).required("accountId").asLong();
        String account = "/accounts/" + id;
        check(id > 65 && request(account, 200, null, null).required("balance_minor").asLong() == 0,
                "Invalid opening balance");
        request("/accounts/1", 403, null, null);
        request("/accounts/1/history", 403, null, null);
        UUID key = UUID.randomUUID();
        request("/accounts/1/top-ups", 403, Map.of("amount_minor", 100), key);
        request("/transfers", 403, Map.of("sender_id", 1, "recipient_id", id, "amount_minor", 100), key);

        String path = account + "/top-ups";
        request(path, 422, Map.of("amount_minor", 0), key);
        request(path, 422, Map.of("amount_minor", 10_000_001), key);
        var credit = Map.of("amount_minor", 12_525);
        var receipt = request(path, 201, credit, key);
        var replay = request(path, 200, credit, key);
        check(key.toString().equals(receipt.path("id").asText()) && receipt.equals(replay), "Receipt mismatch");
        request(path, 409, Map.of("amount_minor", 12_526), key);
        request("/auth/logout", 204, Map.of(), null);
        request(account, 401, null, null);
        request("/auth/register", 409, credentials, null);
        request("/auth/login", 401, Map.of("login", login, "password", "wrong-password"), null);
        request("/auth/login", 200, credentials, null);
        check(request(account, 200, null, null).required("balance_minor").asLong() == 12_525, "Credit mismatch");
        request("/auth/logout", 204, Map.of(), null);
        System.out.println("PASS registration, ownership, top-up limits, replay, logout and login");
    }
}
