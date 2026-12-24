package io.github.bartal.cards.world;

import static io.github.bartal.cards.net.IsoMessage.*;

import io.github.bartal.cards.net.IsoMessage;
import io.github.bartal.cards.risk.Payment;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicLong;

/** Writes payments the way a shop terminal does. */
public final class Terminal {
    private static final DateTimeFormatter SENT = DateTimeFormatter.ofPattern("MMddHHmmss").withZone(ZoneOffset.UTC);
    private final AtomicLong count = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    public IsoMessage write(World.Event event) {
        Payment p = event.payment();
        long n = count.incrementAndGet();
        return new IsoMessage("0100").set(CARD, event.number()).set(3, "000000").set(AMOUNT, p.centimes()).set(SENT_AT, SENT.format(Instant.ofEpochMilli(p.time())))
                .set(TRACE, n % 1_000_000).set(CATEGORY, p.category()).set(COUNTRY, p.country()).set(ENTRY, switch (p.entry()) {
                    case CHIP -> "051";
                    case CONTACTLESS -> "071";
                    case SWIPE -> "901";
                    case ONLINE -> "812";
                }).set(REFERENCE, "%012d".formatted(n)).set(TERMINAL, event.terminal()).set(SHOP, event.payment().merchant()).set(CURRENCY, "504");
    }
}
