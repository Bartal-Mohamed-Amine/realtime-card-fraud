package io.github.bartal.cards.risk;

import static io.github.bartal.cards.risk.Features.*;

import java.util.Optional;

/** Hand-written rules, as banks used before models. Here they are the baseline to beat. */
public final class Rules {
    private static final int AMOUNT = at("amount"), UNUSUAL = at("amount_vs_usual"), IN_10 = at("count_10min"), OTHER_COUNTRY = at("minutes_since_other_country"),
            ONLINE = at("online"), HOUR = at("hour"), SWIPED = at("swiped"), RESELLABLE = at("resellable"), KNOWN = at("payments_known"), NEW_COUNTRY = at("new_country"), SHOP_TINY = at("shop_tiny_10min");

    private Rules() {
    }

    private static int at(String name) {
        return NAMES.indexOf(name);
    }

    /** The reason to refuse, if there is one. */
    public static Optional<String> refuse(double[] f) {
        if (f[OTHER_COUNTRY] < 240) return Optional.of("The card was in another country less than four hours ago");
        if (f[SWIPED] == 1 && f[NEW_COUNTRY] == 1 && f[AMOUNT] > 700) return Optional.of("The magnetic strip was used in a country new to this card");
        if (f[SHOP_TINY] >= 8 && f[ONLINE] == 1 && f[AMOUNT] < 20) return Optional.of("Many tiny payments in this shop: someone may be testing stolen cards");
        if (f[IN_10] >= 4 && (f[RESELLABLE] == 1 || f[ONLINE] == 1)) return Optional.of("Many payments in ten minutes");
        if (f[KNOWN] >= 10 && f[UNUSUAL] > 3.5 && f[AMOUNT] > 2000) return Optional.of("The amount is far above what this card usually pays");
        if (f[ONLINE] == 1 && f[HOUR] < 6 && f[AMOUNT] > 1200) return Optional.of("A large online payment at night");
        return Optional.empty();
    }
}
