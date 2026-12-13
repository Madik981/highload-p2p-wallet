package kz.highload.checks;

import java.util.UUID;
import java.util.stream.Stream;

import static kz.highload.checks.WalletChecks.check;
import static kz.highload.checks.WalletChecks.parallel;
import static kz.highload.checks.WalletClient.get;
import static kz.highload.checks.WalletClient.transfer;

class Consistency {
    static void races() throws Exception {
        var key = UUID.randomUUID();
        var replies = parallel(12, 12, i -> transfer(45, 46, 1 + i % 2, key, 1 + i % 3));
        var created = replies.stream().filter(r -> r.status() == 201).toList();
        check(created.size() == 1, replies.toString());
        var receipt = created.get(0).body();
        check(receipt.get("id").asText().equals(key.toString()), "Unexpected UUID");
        long amount = receipt.get("amount_minor").asLong();
        for (int i = 0; i < replies.size(); i++) {
            var reply = replies.get(i);
            if (1 + i % 2 != amount) {
                reply.expect(409);
            } else {
                check(receipt.equals(reply.body()), "Receipt changed");
                check(reply.status() == 200 || reply.status() == 201, reply.toString());
            }
        }
        transfer(46, 45, amount).expect(201);
        System.out.println("PASS one UUID, two payloads on three leaders: 1 created, 5 replays, 6 conflicts");

        long start = balance(1);
        check(start > 0, "Demo account 47 needs funds");
        long debit = start / 2 + 1;
        var keys = Stream.generate(UUID::randomUUID).limit(9).toList();
        var attempts = parallel(9, 9, i -> transfer(47, 48 + i, debit, keys.get(i), 1 + i % 3));
        check(attempts.stream().filter(r -> r.status() == 201).count() == 1, attempts.toString());
        int winner = 0;
        for (int i = 0; i < keys.size(); i++) {
            var reply = attempts.get(i);
            if (reply.status() == 201) {
                winner = 48 + i;
                check(reply.body().get("id").asText().equals(keys.get(i).toString()), "Wrong receipt");
            } else {
                check(reply.expect(409).path("detail").asText().equals("Insufficient funds"), reply.toString());
                get("/transfers/" + keys.get(i) + "/notification", 1 + i % 3).expect(404);
            }
        }
        for (int node = 1; node <= 3; node++) {
            check(balance(node) == start - debit, "Unexpected debit on leader" + node);
        }
        transfer(winner, 47, debit).expect(201);
        for (int node = 1; node <= 3; node++) {
            check(balance(node) == start, "Unexpected refund on leader" + node);
        }
        System.out.println("PASS 9 competing debits: 1 committed, 8 rolled back, refund visible on all leaders");

        for (long value : new long[]{999_999, 1_000_000}) {
            transfer(45, 46, value).expect(201);
            transfer(46, 45, value).expect(201);
        }
    }

    private static long balance(int node) throws Exception {
        return get("/accounts/47", node).expect(200).get("balance_minor").asLong();
    }
}
