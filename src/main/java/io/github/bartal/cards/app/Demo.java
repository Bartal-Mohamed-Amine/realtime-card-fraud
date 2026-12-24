package io.github.bartal.cards.app;

import io.github.bartal.cards.net.IsoClient;
import io.github.bartal.cards.net.IsoMessage;
import io.github.bartal.cards.net.IsoServer;
import io.github.bartal.cards.world.CardNumbers;
import io.github.bartal.cards.world.Terminal;
import io.github.bartal.cards.world.World;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Plays simulated shops, through the same socket as real ones. Only here do we know the truth, so only here can we keep the score. */
@Component
class Demo {
    record Score(boolean on, boolean warm, long frauds, long caught, double stolenDirhams, double savedDirhams, long honest, long honestRefused) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(Demo.class);
    private static final long DAY = 86_400_000L;
    private static final int HABITS = 40, LONGEST = 100; // days
    private final App.Settings settings;
    private final CardNumbers numbers;
    private final IsoServer server;
    private Score score;

    Demo(App.Settings settings, CardNumbers numbers, IsoServer server) {
        this.settings = settings;
        this.numbers = numbers;
        this.server = server;
        score = new Score(settings.demo(), false, 0, 0, 0, 0, 0, 0);
    }

    synchronized Score score() {
        return score;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (settings.demo()) Thread.ofVirtual().name("demo").start(this::play);
    }

    private void play() {
        World world = new World(1500, System.nanoTime(), .008, numbers);
        Terminal terminal = new Terminal();
        long today = System.currentTimeMillis() / DAY * DAY;
        try (IsoClient client = new IsoClient("localhost", server.port())) {
            for (int day = -HABITS; day < 0; day++) { // people have habits before the show starts
                List<CompletableFuture<IsoMessage>> answers = new ArrayList<>();
                for (World.Event event : world.day(today + day * DAY)) {
                    answers.add(client.send(terminal.write(event)));
                    if (answers.size() == 32) wait(answers); // quickly, but without flooding Redis
                }
                wait(answers);
            }
            synchronized (this) {
                score = new Score(true, true, 0, 0, 0, 0, 0, 0);
            }
            LOG.info("The simulated shops are open");
            long next = System.nanoTime();
            for (int day = 0; day < LONGEST; day++) {
                for (World.Event event : world.day(today + day * DAY)) {
                    next += 1_000_000_000L / settings.demoPerSecond();
                    TimeUnit.NANOSECONDS.sleep(next - System.nanoTime());
                    client.send(terminal.write(event)).thenAccept(answer -> count(event, !answer.get(IsoMessage.ANSWER).equals("00")));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | ExecutionException | TimeoutException e) {
            LOG.warn("The simulated shops stopped: {}", e.toString());
        }
    }

    private static void wait(List<CompletableFuture<IsoMessage>> answers) throws InterruptedException, ExecutionException, TimeoutException {
        for (CompletableFuture<IsoMessage> answer : answers) answer.get(30, TimeUnit.SECONDS);
        answers.clear();
    }

    private synchronized void count(World.Event event, boolean refused) {
        double amount = event.payment().dirhams();
        Score s = score;
        score = event.truth() == World.Truth.HONEST
                ? new Score(true, true, s.frauds, s.caught, s.stolenDirhams, s.savedDirhams, s.honest + 1, s.honestRefused + (refused ? 1 : 0))
                : new Score(true, true, s.frauds + 1, s.caught + (refused ? 1 : 0), s.stolenDirhams + amount, s.savedDirhams + (refused ? amount : 0), s.honest, s.honestRefused);
    }
}
