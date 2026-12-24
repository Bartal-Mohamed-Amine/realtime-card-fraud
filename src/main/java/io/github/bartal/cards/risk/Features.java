package io.github.bartal.cards.risk;

import java.util.List;

/**
 * The numbers that describe a payment. This class prepares the training data and judges the live payments,
 * so the model always sees in production exactly what it learned from.
 */
public final class Features {
    public static final List<String> NAMES = List.of(
            "amount", "amount_vs_usual", "count_10min", "count_1h", "count_24h", "spent_24h", "tiny_1h", "minutes_since_last",
            "abroad", "new_country", "minutes_since_other_country", "online", "swiped", "hour", "category", "new_category", "resellable",
            "payments_known", "shop_10min", "shop_tiny_10min");
    static final double NEVER = 100_000;
    static final long MINUTE = 60_000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
    public static final long TINY = 2_000; // centimes

    private Features() {
    }

    public static double[] of(Payment p, CardHistory card, ShopActivity shop) {
        int in10 = 0, in60 = 0, inDay = 0, tiny = 0;
        double spent = 0;
        long last = Long.MIN_VALUE;
        for (int i = 0; i < card.times.length; i++) {
            long ago = p.time() - card.times[i];
            last = Math.max(last, card.times[i]);
            if (ago < 0 || ago > DAY) continue;
            inDay++;
            spent += card.amounts[i] / 100.0;
            if (ago <= HOUR) {
                in60++;
                if (card.amounts[i] < TINY) tiny++;
            }
            if (ago <= 10 * MINUTE) in10++;
        }
        boolean moved = p.entry().cardIsThere() && card.lastSeenThere > 0 && card.lastCountryThere != p.country();
        double usual = Math.sqrt(Math.max(card.spread, .09));
        return new double[]{
                p.dirhams(),
                card.payments < 3 ? 0 : (Math.log1p(p.dirhams()) - card.mean) / usual,
                in10, in60, inDay, spent, tiny,
                card.payments == 0 ? NEVER : minutes(p.time() - last),
                p.country() == Payment.MOROCCO ? 0 : 1,
                card.payments > 0 && !card.knows(p.country()) ? 1 : 0,
                moved ? minutes(p.time() - card.lastSeenThere) : NEVER,
                p.entry() == Payment.Entry.ONLINE ? 1 : 0,
                p.entry() == Payment.Entry.SWIPE ? 1 : 0,
                Math.floorMod(p.time() / HOUR + 1, 24), // close enough to Moroccan time, all year
                Categories.group(p.category()),
                card.payments > 0 && (card.categories >> Categories.group(p.category()) & 1) == 0 ? 1 : 0,
                Categories.easyToResell(p.category()) ? 1 : 0,
                Math.min(card.payments, 1000),
                shop.payments(), shop.tiny()};
    }

    private static double minutes(long milliseconds) {
        return Math.min(NEVER, Math.max(0, milliseconds) / (double) MINUTE);
    }
}
