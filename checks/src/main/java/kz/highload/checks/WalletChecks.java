package kz.highload.checks;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

public class WalletChecks {
    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "scenarios" : args[0];
        switch (command) {
            case "migrate" -> LegacyImport.run();
            case "consistency" -> {
                Consistency.races();
                Reconciliation.verify();
            }
            case "audit" -> Reconciliation.verify();
            case "scenarios" -> Scenarios.run();
            case "load" -> Load.run(args.length > 1 ? Integer.parseInt(args[1]) : 500,
                                    args.length > 2 ? Integer.parseInt(args[2]) : 24);
            default -> throw new IllegalArgumentException("Expected migrate, consistency, audit, scenarios or load [count] [concurrency]");
        }
        Database.verifyLedger();
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static <T> List<T> parallel(int count, int threads, Task<T> task) throws Exception {
        var pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<T>> calls = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                calls.add(() -> task.run(index));
            }
            var results = new ArrayList<T>();
            for (var future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    static <T> T await(Callable<T> read, Predicate<T> ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        do {
            T result = read.call();
            if (ready.test(result)) {
                return result;
            }
            Thread.sleep(200);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Timed out waiting for the expected result");
    }

    interface Task<T> {
        T run(int index) throws Exception;
    }
}
