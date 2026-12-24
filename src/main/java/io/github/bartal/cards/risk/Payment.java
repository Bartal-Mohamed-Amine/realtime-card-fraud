package io.github.bartal.cards.risk;

/** One card payment, as the risk engine sees it. The card is a hash: the real number never gets this far. */
public record Payment(long time, String card, long centimes, String merchant, int category, int country, Entry entry) {

    /** How the card was read. */
    public enum Entry {
        CHIP, CONTACTLESS, SWIPE, ONLINE;

        public boolean cardIsThere() {
            return this != ONLINE;
        }
    }

    public static final int MOROCCO = 504;
    static final long TINY = 2_000;

    /** Less than 20 dirhams. Robots use such amounts to test stolen cards. */
    public boolean tiny() {
        return centimes < TINY;
    }

    public double dirhams() {
        return centimes / 100.0;
    }
}
