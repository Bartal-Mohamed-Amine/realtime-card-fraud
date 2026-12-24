package io.github.bartal.cards.world;

import static io.github.bartal.cards.risk.Categories.*;

import io.github.bartal.cards.risk.Payment;
import io.github.bartal.cards.risk.Payment.Entry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * An invented country of card holders, shops and thieves. No real person, card or shop.
 * Honest people also do strange things here (trips, shopping days, big purchases), and some thieves are careful,
 * because a world where fraud is obvious would make any detector look good.
 */
public final class World {
    static final long MINUTE = 60_000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
    private static final int[] ABROAD = {250, 724, 840, 826, 276, 380, 792, 784, 156, 566};

    /** What really happened. The payment system never sees it. */
    public enum Truth {HONEST, STOLEN_CARD, STOLEN_NUMBER, CARD_TEST, CLONED_CARD}

    public record Event(Payment payment, String number, String terminal, Truth truth) {
    }

    private record Kind(int category, double weight, double typical, double variety) {
    }

    private static final Kind[] STREET = {new Kind(GROCERY, 30, 160, .8), new Kind(CAFE, 18, 28, .5), new Kind(RESTAURANT, 13, 140, .6), new Kind(FUEL, 10, 280, .4),
            new Kind(PHARMACY, 7, 110, .7), new Kind(CLOTHES, 6, 380, .7), new Kind(CASH, 9, 600, .6), new Kind(ELECTRONICS, 1.6, 1500, .9),
            new Kind(JEWELLERY, .4, 2600, .9), new Kind(BILLS, 3, 350, .6), new Kind(HOTEL, .6, 900, .6)};
    private static final Kind[] WEB = {new Kind(ONLINE_SHOP, 40, 320, .9), new Kind(DIGITAL, 25, 85, .6), new Kind(TELECOM, 20, 60, .6), new Kind(BILLS, 10, 330, .6), new Kind(AIRLINE, 3, 2100, .6)};

    private record Shop(String id, String terminal, Kind kind, int country) {
    }

    private static final class Holder {
        String number, hash;
        double perDay, wealth, webShare;
        List<Shop> favourites = new ArrayList<>();
        int tripLeft, tripCountry, opens;
    }

    private final Random random;
    private final List<Holder> holders = new ArrayList<>();
    private final List<List<Shop>> streets = new ArrayList<>();  // by kind, in Morocco
    private final List<List<Shop>> webs = new ArrayList<>();     // by kind, Moroccan and foreign
    private final double fraudPerCardAndDay;
    private int shops, today = -1;

    public World(int cards, long seed, double fraudPerCardAndDay, CardNumbers numbers) {
        this.random = new Random(seed);
        this.fraudPerCardAndDay = fraudPerCardAndDay;
        for (Kind kind : STREET) streets.add(open(kind, Math.max(4, (int) (cards * kind.weight / 900)), false));
        for (Kind kind : WEB) webs.add(open(kind, Math.max(6, (int) (cards * kind.weight / 1500)), true));
        for (int i = 0; i < cards; i++) {
            Holder h = new Holder();
            h.number = CardNumbers.number(i);
            h.hash = numbers.hash(h.number);
            h.perDay = Math.exp(random.nextGaussian() * .7 - .35);
            h.wealth = Math.exp(random.nextGaussian() * .5);
            h.webShare = Math.pow(random.nextDouble(), 2) * .7;
            for (int k = 0; k < 6; k++) h.favourites.add(one(streets.get(pick(STREET))));
            h.opens = random.nextDouble() < .3 ? random.nextInt(150) : 0; // banks give new cards every day
            holders.add(h);
        }
    }

    private List<Shop> open(Kind kind, int count, boolean web) {
        List<Shop> list = new ArrayList<>();
        for (int i = 0; i < count; i++) list.add(shop(kind, web && random.nextDouble() < .45 ? one(ABROAD) : Payment.MOROCCO));
        return list;
    }

    private Shop shop(Kind kind, int country) {
        int id = shops++;
        return new Shop("SHOP%011d".formatted(id), "T%07d".formatted(id), kind, country);
    }

    /** Everything that happens on one day, in order. Call it day after day. */
    public List<Event> day(long start) {
        List<Event> events = new ArrayList<>();
        today++;
        for (Holder h : holders) {
            if (h.opens > today) continue;
            if (h.tripLeft > 0) h.tripLeft--;
            else if (random.nextDouble() < .0018) {
                h.tripLeft = 3 + random.nextInt(9);
                h.tripCountry = one(ABROAD);
            }
            live(h, start, events);
            if (random.nextDouble() < fraudPerCardAndDay) steal(h, start, events);
        }
        if (random.nextDouble() < holders.size() * fraudPerCardAndDay / 25) testCards(start, events);
        events.sort(Comparator.comparingLong(e -> e.payment.time()));
        return events;
    }

    private void live(Holder h, long start, List<Event> events) {
        int count = poisson(h.perDay * (h.tripLeft > 0 ? 2.2 : 1));
        for (int i = 0; i < count; i++) {
            long time = start + awake();
            if (random.nextDouble() < h.webShare) {
                Shop shop = one(webs.get(pick(WEB)));
                events.add(honest(h, time, shop, Entry.ONLINE));
            } else if (h.tripLeft > 0) {
                events.add(honest(h, time, shop(STREET[pick(STREET)], h.tripCountry), random.nextDouble() < .12 ? Entry.SWIPE : Entry.CHIP));
            } else {
                Shop shop = random.nextDouble() < .7 ? one(h.favourites) : one(streets.get(pick(STREET)));
                events.add(honest(h, time, shop, touch()));
            }
        }
        if (random.nextDouble() < .012) { // a shopping day, before a feast or a new school year
            long time = start + 10 * HOUR + (long) (random.nextDouble() * 8 * HOUR);
            for (int i = 3 + random.nextInt(6); i > 0; i--) {
                int kind = random.nextDouble() < .5 ? 5 : pick(STREET);
                events.add(honest(h, time, one(streets.get(kind)), touch()));
                time += (long) (random.nextDouble() * 25 * MINUTE);
            }
        }
    }

    private Event honest(Holder h, long time, Shop shop, Entry entry) {
        double amount = price(shop.kind) * h.wealth;
        if (random.nextDouble() < .012) amount *= 3 + random.nextDouble() * 9; // a new fridge, a wedding gift
        return event(h, time, shop, entry, amount, Truth.HONEST);
    }

    private void steal(Holder h, long start, List<Event> events) {
        boolean careful = random.nextDouble() < .25;
        double kind = random.nextDouble();
        long time = start + awake();
        if (kind < .35) { // the wallet is gone: buy quickly what can be sold again
            int[] wanted = {7, 7, 8, 6, 5, 0, 7};
            for (int i = 1 + random.nextInt(careful ? 2 : 6); i > 0; i--) {
                Shop shop = one(streets.get(careful ? pick(STREET) : one(wanted)));
                Entry entry = random.nextDouble() < .55 ? Entry.CONTACTLESS : random.nextDouble() < .6 ? Entry.CHIP : Entry.SWIPE;
                events.add(event(h, time, shop, entry, price(shop.kind) * (careful ? h.wealth : 1.6), Truth.STOLEN_CARD));
                time += (long) ((4 + random.nextDouble() * 50) * MINUTE);
            }
        } else if (kind < .8) { // only the number is known: buy on the web, often at night
            if (!careful && random.nextDouble() < .5) time = start + (long) (random.nextDouble() * 6 * HOUR);
            for (int i = 1 + random.nextInt(careful ? 2 : 7); i > 0; i--) {
                Shop shop = one(webs.get(random.nextDouble() < .55 ? 0 : 1));
                events.add(event(h, time, shop, Entry.ONLINE, price(shop.kind) * (careful ? h.wealth : 2.6), Truth.STOLEN_NUMBER));
                time += (long) ((1 + random.nextDouble() * (careful ? 600 : 25)) * MINUTE);
            }
        } else { // a copy of the magnetic strip, used abroad while the owner is at home
            int country = one(ABROAD);
            for (int i = 1 + random.nextInt(careful ? 2 : 5); i > 0; i--) {
                Shop shop = shop(STREET[random.nextDouble() < .5 ? 7 : pick(STREET)], country);
                events.add(event(h, time, shop, Entry.SWIPE, price(shop.kind) * (careful ? 1 : 1.8), Truth.CLONED_CARD));
                time += (long) ((5 + random.nextDouble() * 60) * MINUTE);
            }
        }
    }

    /** A robot tries many stolen numbers in one small web shop, with tiny amounts, then uses the ones that work. */
    private void testCards(long start, List<Event> events) {
        Shop target = one(webs.get(0));
        long time = start + (long) (random.nextDouble() * 20 * HOUR);
        for (int i = 15 + random.nextInt(50); i > 0; i--) {
            Holder h = one(holders);
            if (h.opens > today) continue;
            events.add(event(h, time, target, Entry.ONLINE, 5 + random.nextDouble() * 13, Truth.CARD_TEST));
            if (random.nextDouble() < .25) {
                Shop shop = one(webs.get(random.nextDouble() < .6 ? 0 : 1));
                long later = time + (long) ((20 + random.nextDouble() * 200) * MINUTE);
                events.add(event(h, later, shop, Entry.ONLINE, price(shop.kind) * 3, Truth.STOLEN_NUMBER));
            }
            time += (long) ((3 + random.nextDouble() * 40) * 1000);
        }
    }

    private Event event(Holder h, long time, Shop shop, Entry entry, double amount, Truth truth) {
        long centimes = Math.max(100, Math.round(amount * 100));
        if (shop.kind.category == CASH) centimes = Math.max(1, Math.round(amount / 100)) * 10_000; // cash comes in notes
        return new Event(new Payment(time, h.hash, centimes, shop.id, shop.kind.category, shop.country, entry), h.number, shop.terminal, truth);
    }

    private double price(Kind kind) {
        return kind.typical * Math.exp(random.nextGaussian() * kind.variety);
    }

    private Entry touch() {
        double r = random.nextDouble();
        return r < .5 ? Entry.CONTACTLESS : r < .97 ? Entry.CHIP : Entry.SWIPE;
    }

    /** People pay around midday and in the evening, rarely at night. */
    private long awake() {
        double hour = random.nextDouble() < .45 ? 13 + random.nextGaussian() * 2.2 : 19 + random.nextGaussian() * 2.4;
        if (random.nextDouble() < .04) hour = random.nextDouble() * 24;
        return (long) (Math.clamp(hour, 0, 23.99) * HOUR);
    }

    private int poisson(double mean) {
        double limit = Math.exp(-mean), product = random.nextDouble();
        int n = 0;
        while (product > limit) {
            product *= random.nextDouble();
            n++;
        }
        return n;
    }

    private int pick(Kind[] kinds) {
        double total = 0;
        for (Kind kind : kinds) total += kind.weight;
        double r = random.nextDouble() * total;
        for (int i = 0; i < kinds.length; i++) if ((r -= kinds[i].weight) < 0) return i;
        return kinds.length - 1;
    }

    private <T> T one(List<T> list) {
        return list.get(random.nextInt(list.size()));
    }

    private int one(int[] values) {
        return values[random.nextInt(values.length)];
    }
}
