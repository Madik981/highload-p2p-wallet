package kz.highload.checks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.UUID;

import static kz.highload.checks.WalletChecks.await;
import static kz.highload.checks.WalletChecks.check;
import static kz.highload.checks.WalletChecks.parallel;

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
        verifyReviews();
        request("/auth/logout", 204, Map.of(), null);
        System.out.println("PASS registration, ownership, top-up limits, replay, logout and login");
    }

    private void verifyReviews() throws Exception {
        long from = request("/accounts", 201, Map.of("name", "Review"), UUID.randomUUID()).required("id").asLong();
        var path = "/accounts/" + from + "/top-ups";
        var large = request(path, 201, Map.of("amount_minor", 2_000_000), UUID.randomUUID());
        var ids = new UUID[5];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = UUID.randomUUID();
            var body = Map.of("sender_id", from, "recipient_id", 5, "amount_minor", i == 0 ? 1_500_000 : 1);
            request("/transfers", 201, body, ids[i]);
            if (i == 0) request("/transfers", 200, body, ids[i]);
        }
        expectReview(UUID.fromString(large.required("id").asText()), null);
        for (int i = 0; i < ids.length; i++) {
            expectReview(ids[i], i == 4 ? "HIGH_FREQUENCY" : null);
        }
        check(balance(from) == 499_996, "Review or retry changed the balance");
        System.out.println("PASS large transfer accepted, fifth transfer flagged, retry ignored and balance correct");
    }

    private void expectReview(UUID id, String reason) throws Exception {
        var query = HttpRequest.newBuilder(URI.create(WalletClient.BASE + "/transfers/" + id + "/notification"));
        var result = await(45, () -> WalletClient.send(client, query),
                r -> r.status() == 200 && r.body().hasNonNull("reviewed_at")).body();
        check(result.required("review_status").asText().equals(reason == null ? "PASSED" : "SUSPICIOUS")
                && result.required("needs_review").asBoolean() == (reason != null)
                && java.util.Objects.equals(reason, result.path("review_reason").asText(null)), "Review " + result);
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
        UUID topUp = UUID.randomUUID();
        request("/accounts/" + savings + "/top-ups", 201, Map.of("amount_minor", 100), topUp);
        reverse(topUp, 1).expect(422);

        var other = new AuthChecks();
        other.request("/auth/login", 200, Map.of("login", "demo1", "password", "WalletDemo2026"), null);
        long destination = other.request("/accounts", 201, name, UUID.randomUUID()).required("id").asLong();
        other.request("/accounts/" + savings + "/history", 403, null, null);
        other.request("/accounts/" + savings + "/top-ups", 403, Map.of("amount_minor", 10), UUID.randomUUID());
        other.request("/transfers/" + internal + "/notification", 404, null, null);
        var send = Map.of("sender_id", savings, "recipient_id", destination, "amount_minor", 500);
        other.request("/transfers", 403, send, UUID.randomUUID());
        UUID external = UUID.randomUUID();
        request("/transfers", 201, send, external);
        check(balance(main) == 10025 && balance(savings) == 2100 && other.balance(destination) == 500,
                "Internal transfer, top-up or external transfer posted to the wrong account");
        verifyReversals(main, savings, internal, other, destination, external);
    }

    private void verifyReversals(long main, long savings, UUID internal, AuthChecks other,
                                 long destination, UUID external) throws Exception {
        new AuthChecks().reverse(external, 1).expect(401);
        for (int leader = 1; leader <= 3; leader++) {
            reverse(external, leader).expect(404);
        }
        check(balance(savings) == 2100 && other.balance(destination) == 500, "Sender reversed an outgoing transfer");
        other.reverse(UUID.randomUUID(), 1).expect(404);

        other.request("/transfers", 201, Map.of("sender_id", destination, "recipient_id", savings,
                "amount_minor", 400), UUID.randomUUID());
        other.reverse(external, 2).expect(409);
        check(other.balance(destination) == 100 && balance(savings) == 2500, "Rejected reversal changed balances");
        request("/transfers", 201, Map.of("sender_id", savings, "recipient_id", destination,
                "amount_minor", 400), UUID.randomUUID());

        var attempts = parallel(9, 9, i -> other.reverse(external, i % 3 + 1));
        check(attempts.stream().filter(reply -> reply.status() == 201).count() == 1, "Expected one reversal");
        var reversal = attempts.stream().filter(reply -> reply.status() == 201).findFirst().orElseThrow().body();
        for (var reply : attempts) {
            check((reply.status() == 201 || reply.status() == 200) && reversal.equals(reply.body()),
                    "Concurrent reversal returned a different receipt: " + reply);
        }
        check(reversal.required("sender_id").asLong() == destination
                && reversal.required("recipient_id").asLong() == savings
                && reversal.required("amount_minor").asLong() == 500, "Incorrect reversal receipt");
        UUID reversalId = UUID.fromString(reversal.required("id").asText());
        reverse(external, 1).expect(404);
        reverse(reversalId, 1).expect(422);
        check(other.reverse(external, 3).expect(200).equals(reversal), "Replay after refund depleted the account");

        verifyHistory(savings, external, reversalId, 500);
        other.verifyHistory(destination, external, reversalId, -500);
        var own = reverse(internal, 1).expect(201);
        check(own.equals(reverse(internal, 2).expect(200))
                && balance(main) == 12525 && balance(savings) == 100 && other.balance(destination) == 0,
                "An account was debited or credited incorrectly");
        System.out.println("PASS own and external reversals, authorization, balance check, replay and linked history");
    }

    private WalletClient.Reply reverse(UUID id, int leader) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(WalletClient.BASE + "/transfers/" + id + "/reverse"))
                .header("X-Wallet-Leader", Integer.toString(leader)).POST(HttpRequest.BodyPublishers.noBody());
        return WalletClient.send(client, request);
    }

    private void verifyHistory(long account, UUID original, UUID reversal, long delta) throws Exception {
        await(15, () -> request("/accounts/" + account + "/history", 200, null, null), rows -> {
            boolean originalLinked = false;
            boolean reversalLinked = false;
            for (var row : rows) {
                String id = row.path("transfer_id").asText();
                originalLinked |= id.equals(original.toString())
                        && row.path("reversal_transfer_id").asText().equals(reversal.toString());
                reversalLinked |= id.equals(reversal.toString()) && row.path("delta_minor").asLong() == delta
                        && row.path("original_transfer_id").asText().equals(original.toString());
            }
            return originalLinked && reversalLinked;
        });
    }

    private long balance(long id) throws Exception {
        return request("/accounts/" + id, 200, null, null).required("balance_minor").asLong();
    }
}
