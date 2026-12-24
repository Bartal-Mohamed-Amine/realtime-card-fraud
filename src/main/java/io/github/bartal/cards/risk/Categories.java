package io.github.bartal.cards.risk;

/** Kinds of shops, from the four-digit category code (MCC) sent with every payment. */
public final class Categories {
    public static final int GROCERY = 5411, RESTAURANT = 5812, CAFE = 5814, FUEL = 5541, PHARMACY = 5912, CLOTHES = 5651, ELECTRONICS = 5732,
            AIRLINE = 4511, HOTEL = 7011, TELECOM = 4814, ONLINE_SHOP = 5999, DIGITAL = 5816, JEWELLERY = 5944, CASH = 6011, BILLS = 4900;
    private static final int[] KNOWN = {GROCERY, RESTAURANT, CAFE, FUEL, PHARMACY, CLOTHES, ELECTRONICS, AIRLINE, HOTEL, TELECOM, ONLINE_SHOP, DIGITAL,
            JEWELLERY, CASH, BILLS};

    private Categories() {
    }

    /** A small number for each kind of shop. 0 means any other shop. */
    public static int group(int category) {
        for (int i = 0; i < KNOWN.length; i++) {
            if (KNOWN[i] == category) return i + 1;
        }
        return 0;
    }

    /** Things that are easy to sell again for cash. */
    static boolean easyToResell(int category) {
        return category == ELECTRONICS || category == JEWELLERY || category == CASH || category == DIGITAL;
    }
}
