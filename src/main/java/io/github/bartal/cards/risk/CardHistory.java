package io.github.bartal.cards.risk;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * What we remember about a card: its habits, and its last payments. Never changes: a payment gives a new history.
 * Fits in about 400 bytes, so Redis reads and writes it in one go.
 */
public final class CardHistory {
    static final int RECENT = 24;
    static final int COUNTRIES = 6;
    public static final CardHistory EMPTY = new CardHistory(0, 0, 0, 0, 0, 0, new int[0], new long[0], new int[0]);
    private static final byte VERSION = 1;

    final long payments;
    final double mean;          // of the logarithm of the amounts
    final double spread;        // sum of squared distances to the mean
    final int categories;       // one bit per kind of shop already visited
    final long lastSeenThere;   // last time the card itself was in a shop
    final int lastCountryThere;
    final int[] countries;      // most recent last
    final long[] times;         // of the last payments, oldest first
    final int[] amounts;        // same payments, in centimes

    private CardHistory(long payments, double mean, double spread, int categories, long lastSeenThere, int lastCountryThere,
                        int[] countries, long[] times, int[] amounts) {
        this.payments = payments;
        this.mean = mean;
        this.spread = spread;
        this.categories = categories;
        this.lastSeenThere = lastSeenThere;
        this.lastCountryThere = lastCountryThere;
        this.countries = countries;
        this.times = times;
        this.amounts = amounts;
    }

    /**
     * Every attempt counts, accepted or not. Training does not know what the live system would have answered,
     * so remembering answers would make the live histories different from the ones the model learned from.
     */
    public CardHistory after(Payment p) {
        double log = Math.log1p(p.dirhams());
        // After 200 payments, old habits slowly fade
        double weight = 1.0 / Math.min(payments + 1, 200);
        double distance = log - mean;
        double newMean = mean + weight * distance;
        double newSpread = (1 - weight) * (spread + weight * distance * distance);
        boolean there = p.entry().cardIsThere();
        return new CardHistory(payments + 1, newMean, newSpread, categories | 1 << Categories.group(p.category()),
                there ? p.time() : lastSeenThere, there ? p.country() : lastCountryThere, remember(countries, p.country()),
                append(times, p.time()), append(amounts, (int) Math.min(p.centimes(), Integer.MAX_VALUE)));
    }

    boolean knows(int country) {
        for (int known : countries) {
            if (known == country) return true;
        }
        return false;
    }

    private static int[] remember(int[] countries, int country) {
        int kept = 0;
        int[] result = new int[countries.length + 1];
        for (int known : countries) {
            if (known != country) result[kept++] = known;
        }
        result[kept++] = country;
        return Arrays.copyOfRange(result, Math.max(0, kept - COUNTRIES), kept);
    }

    private static long[] append(long[] values, long value) {
        int from = values.length == RECENT ? 1 : 0;
        long[] result = Arrays.copyOfRange(values, from, values.length + 1);
        result[result.length - 1] = value;
        return result;
    }

    private static int[] append(int[] values, int value) {
        int from = values.length == RECENT ? 1 : 0;
        int[] result = Arrays.copyOfRange(values, from, values.length + 1);
        result[result.length - 1] = value;
        return result;
    }

    public byte[] toBytes() {
        ByteBuffer out = ByteBuffer.allocate(47 + 4 * countries.length + 12 * times.length);
        out.put(VERSION).putLong(payments).putDouble(mean).putDouble(spread).putInt(categories).putLong(lastSeenThere).putInt(lastCountryThere);
        out.put((byte) countries.length).put((byte) times.length);
        for (int country : countries) out.putInt(country);
        for (long time : times) out.putLong(time);
        for (int amount : amounts) out.putInt(amount);
        return Arrays.copyOf(out.array(), out.position());
    }

    public static CardHistory fromBytes(byte[] bytes) {
        ByteBuffer in = ByteBuffer.wrap(bytes);
        if (in.get() != VERSION) return EMPTY; // written by another version: start again rather than misread it
        long payments = in.getLong();
        double mean = in.getDouble(), spread = in.getDouble();
        int categories = in.getInt();
        long lastSeen = in.getLong();
        int lastCountry = in.getInt();
        int[] countries = new int[in.get()];
        int recent = in.get();
        for (int i = 0; i < countries.length; i++) countries[i] = in.getInt();
        long[] times = new long[recent];
        int[] amounts = new int[recent];
        for (int i = 0; i < recent; i++) times[i] = in.getLong();
        for (int i = 0; i < recent; i++) amounts[i] = in.getInt();
        return new CardHistory(payments, mean, spread, categories, lastSeen, lastCountry, countries, times, amounts);
    }
}
