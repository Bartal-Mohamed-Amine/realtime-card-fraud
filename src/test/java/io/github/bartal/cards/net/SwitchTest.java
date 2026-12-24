package io.github.bartal.cards.net;

import static io.github.bartal.cards.net.IsoMessage.*;
import static org.junit.jupiter.api.Assertions.*;

import io.github.bartal.cards.risk.Decision;
import io.github.bartal.cards.risk.Judge;
import io.github.bartal.cards.risk.LocalMemory;
import io.github.bartal.cards.risk.Memory;
import io.github.bartal.cards.risk.Model;
import io.github.bartal.cards.risk.Payment;
import io.github.bartal.cards.world.CardNumbers;
import io.github.bartal.cards.world.Terminal;
import io.github.bartal.cards.world.World;
import java.net.Socket;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class SwitchTest {
    private static final long DAY = 86_400_000L, START = Instant.parse("2026-12-20T00:00:00Z").toEpochMilli();
    private final CardNumbers numbers = new CardNumbers("a-secret-for-the-tests");
    private final List<Switch.Report> reports = Collections.synchronizedList(new ArrayList<>());

    private Switch at(String now, Memory memory) {
        return new Switch(memory, new Judge(Model.load()), numbers, Clock.fixed(Instant.parse(now), ZoneOffset.UTC), reports::add);
    }

    private static IsoMessage payment() {
        return new IsoMessage("0100").set(CARD, "9999990000000014").set(AMOUNT, 8_000).set(SENT_AT, "1220120000").set(TRACE, 1).set(CATEGORY, 5411)
                .set(COUNTRY, 504).set(ENTRY, "051").set(REFERENCE, "000000000001").set(TERMINAL, "T0000001").set(SHOP, "SHOP00000000001").set(CURRENCY, "504");
    }

    @Test
    void anOrdinaryPaymentIsApproved() {
        IsoMessage answer = at("2026-12-20T12:00:01Z", new LocalMemory(true)).handle(payment());
        assertEquals("0110", answer.type);
        assertEquals("00", answer.get(ANSWER));
        assertEquals("000001", answer.get(TRACE));
        assertNotNull(answer.get(38), "an approval has a code");
        assertNull(answer.get(CARD), "the card number does not travel twice");
    }

    @Test
    void aRepeatedMessageIsOnePayment() {
        Switch it = at("2026-12-20T12:00:01Z", new LocalMemory(true));
        IsoMessage first = it.handle(payment()), second = it.handle(payment());
        assertArrayEquals(first.toBytes(), second.toBytes());
        assertEquals(1, reports.size());
    }

    @Test
    void wrongMessagesGetAnAnswerNotACrash() {
        Switch it = at("2026-12-20T12:00:01Z", new LocalMemory(true));
        assertEquals("14", it.handle(payment().set(CARD, "9999990000000015")).get(ANSWER));
        assertEquals("30", it.handle(payment().set(CURRENCY, "978")).get(ANSWER));
        assertEquals("30", it.handle(payment().set(SENT_AT, "1340120000")).get(ANSWER));
        assertEquals("30", it.handle(payment().set(AMOUNT, 0)).get(ANSWER));
        assertEquals("30", it.handle(new IsoMessage("0100")).get(ANSWER));
        assertEquals("30", it.handle(new IsoMessage("0200")).get(ANSWER));
        assertEquals("00", it.handle(new IsoMessage("0800").set(NETWORK, "301")).get(ANSWER));
        assertTrue(reports.isEmpty());
    }

    @Test
    void onlyAKnownPaymentCanBeCancelled() {
        Switch it = at("2026-12-20T12:00:01Z", new LocalMemory(true));
        IsoMessage cancel = new IsoMessage("0400").set(TERMINAL, "T0000001").set(REFERENCE, "000000000001").set(TRACE, 2);
        assertEquals("25", it.handle(cancel).get(ANSWER));
        it.handle(payment());
        assertEquals("00", it.handle(cancel).get(ANSWER));
    }

    @Test
    void newYearIsNotAYearAway() {
        at("2027-01-01T00:00:05Z", new LocalMemory(true)).handle(payment().set(SENT_AT, "1231235959"));
        assertEquals(Instant.parse("2026-12-31T23:59:59Z").toEpochMilli(), reports.getFirst().payment().time());
    }

    @Test
    void withoutMemorySmallPaymentsStillWork() {
        Memory broken = new Memory() {
            @Override
            public Decision decide(String id, Payment p, Function<Before, Decision> judge) {
                throw new IllegalStateException("Redis is down");
            }

            @Override
            public Optional<Decision> answered(String id) {
                throw new IllegalStateException("Redis is down");
            }
        };
        Switch it = at("2026-12-20T12:00:01Z", broken);
        assertEquals("00", it.handle(payment()).get(ANSWER));
        assertEquals("91", it.handle(payment().set(AMOUNT, 900_000)).get(ANSWER));
        assertTrue(reports.getFirst().blind());
    }

    @Test
    void aDayOfPaymentsThroughTheNetwork() throws Exception {
        World world = new World(300, 5, .02, numbers);
        Terminal terminal = new Terminal();
        LocalMemory memory = new LocalMemory(true);
        Switch it = at("2026-12-20T12:00:00Z", memory);
        for (int day = 25; day > 0; day--) for (World.Event event : world.day(START - day * DAY)) it.handle(terminal.write(event));
        int before = reports.size();
        try (IsoServer server = new IsoServer(0, it::handle); IsoClient client = new IsoClient("localhost", server.port())) {
            List<World.Event> events = world.day(START);
            List<CompletableFuture<IsoMessage>> answers = events.stream().map(event -> client.send(terminal.write(event))).toList();
            for (CompletableFuture<IsoMessage> answer : answers) assertEquals("0110", answer.get(10, TimeUnit.SECONDS).type);
            assertEquals(before + events.size(), reports.size());
        }
        assertTrue(reports.stream().noneMatch(report -> report.toString().matches(".*999999[0-9]{10}.*")), "a full card number leaked");
    }

    @Test
    void nonsenseOnlyClosesItsOwnConnection() throws Exception {
        try (IsoServer server = new IsoServer(0, at("2026-12-20T12:00:01Z", new LocalMemory(true))::handle)) {
            try (Socket socket = new Socket("localhost", server.port())) {
                socket.setSoTimeout(5000);
                socket.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".getBytes());
                assertEquals(-1, socket.getInputStream().read());
            }
            try (IsoClient client = new IsoClient("localhost", server.port())) {
                assertEquals("00", client.send(payment()).get(5, TimeUnit.SECONDS).get(ANSWER));
            }
        }
    }
}
