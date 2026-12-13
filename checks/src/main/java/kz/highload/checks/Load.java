package kz.highload.checks;

import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

import static kz.highload.checks.WalletChecks.check;

class Load {
    private record Sample(WalletClient.Reply reply, double millis) {}

    static void run(int count, int concurrency) throws Exception {
        check(count > 0 && concurrency > 0, "Count and concurrency must be positive");
        // Exclude authentication from transfer latency.
        WalletChecks.parallel(64, 4, i -> WalletClient.login(i + 1));
        long start = System.nanoTime();
        var samples = WalletChecks.parallel(count, concurrency, i -> {
            long left = 2L * (i % 32) + 1;
            boolean forward = (i / 32) % 2 == 0;
            long sent = System.nanoTime();
            var result = forward ? WalletClient.transfer(left, left + 1, 1)
                                 : WalletClient.transfer(left + 1, left, 1);
            return new Sample(result, (System.nanoTime() - sent) / 1e6);
        });
        double duration = (System.nanoTime() - start) / 1e9;
        var statuses = samples.stream().collect(Collectors.groupingBy(s -> s.reply().status(), Collectors.counting()));
        System.out.printf("%d requests, concurrency=%d, HTTP=%s, %.1f requests/s%n",
                count, concurrency, statuses, count / duration);
        double[] times = samples.stream().mapToDouble(Sample::millis).toArray();
        Arrays.sort(times);
        for (int p : new int[]{50, 95, 99}) {
            int position = (int) Math.ceil(times.length * (p / 100.0)) - 1;
            System.out.printf("p%d=%.1f ms%n", p, times[position]);
        }
        var ids = samples.stream().map(s -> UUID.fromString(s.reply().expect(201).get("id").asText())).toList();
        Database.awaitNotifications(ids);
        System.out.printf("%d notifications visible after %.2f s total%n", count, (System.nanoTime() - start) / 1e9);
    }
}
