package io.github.bartal.cards.risk;

import static org.junit.jupiter.api.Assertions.*;

import io.github.bartal.cards.risk.Payment.Entry;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CardHistoryTest {
    static final long NOON = 1_780_000_000_000L, MINUTE = 60_000;

    static Payment payment(long time, double dirhams, int country, Entry entry) {
        return new Payment(time, "card", Math.round(dirhams * 100), "shop", Categories.GROCERY, country, entry);
    }

    static double value(String feature, Payment p, CardHistory history) {
        return Features.of(p, history, ShopActivity.NONE)[Features.NAMES.indexOf(feature)];
    }

    @Test
    void survivesTheTripToRedis() {
        Random random = new Random(1);
        CardHistory history = CardHistory.EMPTY;
        for (int i = 0; i < 60; i++) {
            Payment next = payment(NOON + i * MINUTE, 10 + random.nextInt(500), i % 9 == 0 ? 250 + i : 504, Entry.values()[random.nextInt(4)]);
            CardHistory copy = CardHistory.fromBytes(history.toBytes());
            assertArrayEquals(Features.of(next, history, ShopActivity.NONE), Features.of(next, copy, ShopActivity.NONE));
            history = history.after(next);
            assertTrue(history.toBytes().length < 400);
        }
    }

    @Test
    void countsOnlyWhatIsRecent() {
        CardHistory history = CardHistory.EMPTY;
        for (int minutesAgo : List.of(2000, 1000, 50, 30, 9, 1)) history = history.after(payment(NOON - minutesAgo * MINUTE, 100, 504, Entry.CHIP));
        Payment now = payment(NOON, 100, 504, Entry.CHIP);
        assertEquals(2, value("count_10min", now, history));
        assertEquals(4, value("count_1h", now, history));
        assertEquals(5, value("count_24h", now, history));
        assertEquals(500, value("spent_24h", now, history));
        assertEquals(1, value("minutes_since_last", now, history));
    }

    @Test
    void noticesACardInTwoCountries() {
        CardHistory history = CardHistory.EMPTY.after(payment(NOON - 30 * MINUTE, 100, 504, Entry.CHIP));
        assertEquals(30, value("minutes_since_other_country", payment(NOON, 100, 724, Entry.SWIPE), history));
        assertEquals(Features.NEVER, value("minutes_since_other_country", payment(NOON, 100, 724, Entry.ONLINE), history), "buying online abroad is not travelling");
        assertEquals(1, value("new_country", payment(NOON, 100, 724, Entry.ONLINE), history));
    }

    @Test
    void knowsWhatIsUsualForEachCard() {
        CardHistory small = CardHistory.EMPTY, large = CardHistory.EMPTY;
        for (int i = 0; i < 40; i++) {
            small = small.after(payment(NOON + i, 20 + i % 5, 504, Entry.CHIP));
            large = large.after(payment(NOON + i, 2000 + 100 * (i % 5), 504, Entry.CHIP));
        }
        Payment fridge = payment(NOON + 100, 3000, 504, Entry.CHIP);
        assertTrue(value("amount_vs_usual", fridge, small) > 5);
        assertTrue(value("amount_vs_usual", fridge, large) < 2);
    }

    @Test
    void paymentsOfOneCardAtTheSameTimeAreAllRemembered() throws InterruptedException {
        LocalMemory memory = new LocalMemory(true);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            String id = "message" + i;
            threads.add(Thread.startVirtualThread(() -> memory.decide(id, payment(NOON, 50, 504, Entry.CHIP), before -> Decision.of(Decision.Answer.APPROVED))));
        }
        for (Thread thread : threads) thread.join();
        memory.decide("last", payment(NOON, 50, 504, Entry.CHIP), before -> {
            assertEquals(200, before.card().payments);
            assertEquals(200, before.shop().payments());
            return Decision.of(Decision.Answer.APPROVED);
        });
    }
}
