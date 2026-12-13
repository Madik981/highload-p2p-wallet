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
        verifyMultipleAccounts(id);
        request("/auth/logout", 204, Map.of(), null);
        System.out.println("PASS registration, ownership, top-up limits, replay, logout and login");
    }

    private void verifyMultipleAccounts(long main) throws Exception {
        var initial = request("/accounts", 200, null, null);
        check(initial.size() == 1 && initial.get(0).required("id").asLong() == main, "Missing main account");
        var key = UUID.randomUUID();
        var name = Map.of("name", "Жинақ");
        request("/accounts", 422, Map.of("name", " "), key);
        var extra = request("/accounts", 201, name, key);
        check(extra.equals(request("/accounts", 200, name, key)), "Account creation replay");
        request("/accounts", 409, Map.of("name", "Other"), key);
        long savings = extra.required("id").asLong();
        check(savings != main && balance(savings) == 0 && request("/accounts", 200, null, null).size() == 2,
                "Unexpected additional account");
        UUID internal = UUID.randomUUID();
        var move = Map.of("sender_id", main, "recipient_id", savings, "amount_minor", 2500);
        request("/transfers", 201, move, internal);
        request("/transfers", 200, move, internal);
        request("/accounts/" + savings + "/top-ups", 201, Map.of("amount_minor", 100), UUID.randomUUID());

        var other = new AuthChecks();
        other.request("/auth/login", 200, Map.of("login", "demo1", "password", "WalletDemo2026"), null);
        long destination = other.request("/accounts", 201, name, UUID.randomUUID()).required("id").asLong();
        other.request("/accounts/" + savings + "/history", 403, null, null);
        other.request("/accounts/" + savings + "/top-ups", 403, Map.of("amount_minor", 10), UUID.randomUUID());
        other.request("/transfers/" + internal + "/notification", 404, null, null);
        var send = Map.of("sender_id", savings, "recipient_id", destination, "amount_minor", 500);
        other.request("/transfers", 403, send, UUID.randomUUID());
        request("/transfers", 201, send, UUID.randomUUID());
        check(balance(main) == 10025 && balance(savings) == 2100 && other.balance(destination) == 500,
                "Internal transfer, top-up or external transfer posted to the wrong account");
    }

    private long balance(long id) throws Exception {
        return request("/accounts/" + id, 200, null, null).required("balance_minor").asLong();
    }
}
