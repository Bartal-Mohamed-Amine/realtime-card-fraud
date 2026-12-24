package io.github.bartal.cards.tools;

import io.github.bartal.cards.net.IsoClient;
import io.github.bartal.cards.net.IsoMessage;
import io.github.bartal.cards.world.CardNumbers;
import io.github.bartal.cards.world.Terminal;
import io.github.bartal.cards.world.World;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * Sends payments at a fixed pace and measures how long each answer takes, network included.
 * The clock starts when the payment should have left, not when it left: otherwise a system that freezes would look fast.
 *
 * Load host port per-second seconds connections
 */
public final class Load {
    public static void main(String[] args) throws Exception {
        String host = args[0];
        int port = Integer.parseInt(args[1]), rate = Integer.parseInt(args[2]), seconds = Integer.parseInt(args[3]), lines = Integer.parseInt(args[4]);
        World world = new World(20_000, 11, .00045, new CardNumbers("only-used-for-simulation"));
        Terminal terminal = new Terminal();
        List<IsoMessage> messages = new ArrayList<>();
        long today = System.currentTimeMillis() / 86_400_000L * 86_400_000L;
        int warm = rate * 10, total = warm + rate * seconds;
        for (int day = -20; messages.size() < total; day++) for (World.Event event : world.day(today + day * 86_400_000L)) messages.add(terminal.write(event));

        IsoClient[] clients = new IsoClient[lines];
        for (int i = 0; i < lines; i++) clients[i] = new IsoClient(host, port);
        AtomicLongArray micros = new AtomicLongArray(total);
        Map<String, LongAdder> answers = new ConcurrentHashMap<>();
        CountDownLatch waiting = new CountDownLatch(total);
        long start = System.nanoTime();
        for (int i = 0; i < total; i++) {
            long due = start + i * 1_000_000_000L / rate;
            while (true) {
                long left = due - System.nanoTime();
                if (left <= 0) break;
                if (left > 200_000) TimeUnit.NANOSECONDS.sleep(left - 100_000);
                else Thread.onSpinWait();
            }
            int n = i;
            clients[i % lines].send(messages.get(i)).whenComplete((answer, problem) -> {
                micros.set(n, (System.nanoTime() - due) / 1000);
                if (n >= warm) answers.computeIfAbsent(problem == null ? answer.get(IsoMessage.ANSWER) : "lost", key -> new LongAdder()).increment();
                waiting.countDown();
            });
        }
        boolean all = waiting.await(20, TimeUnit.SECONDS);
        double sent = rate * (double) seconds;
        long[] sorted = new long[total - warm];
        for (int i = 0; i < sorted.length; i++) sorted[i] = micros.get(warm + i);
        Arrays.sort(sorted);
        System.out.printf("{\"per_second\":%d,\"payments\":%.0f,\"all_answered\":%b,\"half_under_ms\":%.2f,\"p95_ms\":%.2f,\"p99_ms\":%.2f,\"p999_ms\":%.2f,\"slowest_ms\":%.1f,\"answers\":\"%s\"}%n",
                rate, sent, all, at(sorted, .5), at(sorted, .95), at(sorted, .99), at(sorted, .999), at(sorted, 1), new TreeMap<>(answers));
        for (IsoClient client : clients) client.close();
        System.exit(all ? 0 : 1);
    }

    private static double at(long[] sorted, double share) {
        return sorted[(int) (share * (sorted.length - 1))] / 1000.0;
    }
}
