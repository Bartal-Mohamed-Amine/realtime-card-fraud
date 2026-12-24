package io.github.bartal.cards.app;

import io.github.bartal.cards.net.Switch;
import java.util.List;

/** What is written in Kafka about each payment. No card number: only its hash, and four last digits for people. */
public record PaymentEvent(long time, String card, String number, double dirhams, String shop, int category, int country, String entry, String answer, double chance,
                           List<String> reasons, boolean blind, long micros) {

    static PaymentEvent of(Switch.Report r) {
        return new PaymentEvent(r.payment().time(), r.payment().card(), r.hiddenNumber(), r.payment().dirhams(), r.payment().merchant(), r.payment().category(),
                r.payment().country(), r.payment().entry().name(), r.decision().answer().name(), Math.round(r.decision().chance() * 1e4) / 1e4, r.decision().reasons(), r.blind(), r.micros());
    }
}
