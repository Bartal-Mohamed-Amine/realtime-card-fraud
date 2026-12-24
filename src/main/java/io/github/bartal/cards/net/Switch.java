package io.github.bartal.cards.net;

import static io.github.bartal.cards.net.IsoMessage.*;

import io.github.bartal.cards.net.IsoMessage.BadMessage;
import io.github.bartal.cards.risk.Decision;
import io.github.bartal.cards.risk.Decision.Answer;
import io.github.bartal.cards.risk.Judge;
import io.github.bartal.cards.risk.Memory;
import io.github.bartal.cards.risk.Payment;
import io.github.bartal.cards.risk.Payment.Entry;
import io.github.bartal.cards.world.CardNumbers;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Consumer;

/** Reads a message, asks the judge, writes the answer. Knows nothing about networks, Redis or Kafka. */
public final class Switch {
    /** What the rest of the bank hears about a payment, once the shop has its answer. */
    public record Report(Payment payment, String hiddenNumber, Decision decision, boolean blind, long micros) {
    }

    private final Memory memory;
    private final Judge judge;
    private final CardNumbers numbers;
    private final Clock clock;
    private final Consumer<Report> listener;

    public Switch(Memory memory, Judge judge, CardNumbers numbers, Clock clock, Consumer<Report> listener) {
        this.memory = memory;
        this.judge = judge;
        this.numbers = numbers;
        this.clock = clock;
        this.listener = listener;
    }

    public IsoMessage handle(IsoMessage message) {
        try {
            return switch (message.type) {
                case "0100", "0101" -> pay(message); // 0101: the shop repeats its question
                case "0400", "0401" -> cancel(message);
                case "0800" -> message.answer().set(ANSWER, Answer.APPROVED.code); // "are you there?"
                default -> throw new BadMessage("Type " + message.type + " is not supported");
            };
        } catch (BadMessage e) {
            return message.answer().set(ANSWER, Answer.FORMAT_ERROR.code);
        }
    }

    private IsoMessage pay(IsoMessage message) {
        long start = System.nanoTime();
        String number = message.need(CARD);
        if (!CardNumbers.valid(number)) return message.answer().set(ANSWER, Answer.INVALID_CARD.code);
        Payment payment = read(message, number);
        Decision decision;
        boolean blind = false;
        boolean[] judged = {false};
        try {
            decision = memory.decide(id(message), payment, before -> {
                judged[0] = true;
                return judge.decide(payment, before);
            });
        } catch (RuntimeException e) { // Redis is down or slow: a shop cannot wait
            decision = Judge.blind(payment);
            blind = true;
        }
        IsoMessage answer = message.answer().set(ANSWER, decision.answer().code);
        if (decision.approved()) answer.set(38, "%06d".formatted(Math.floorMod(id(message).hashCode(), 1_000_000)));
        // A repeated question gets the same answer, but it is not a second payment
        if (judged[0] || blind) listener.accept(new Report(payment, CardNumbers.hide(number), decision, blind, (System.nanoTime() - start) / 1000));
        return answer;
    }

    /** The shop takes a payment back. We can only cancel what we have seen. */
    private IsoMessage cancel(IsoMessage message) {
        Answer answer;
        try {
            answer = memory.answered(id(message)).isPresent() ? Answer.APPROVED : Answer.UNKNOWN_PAYMENT;
        } catch (RuntimeException e) {
            answer = Answer.UNAVAILABLE;
        }
        return message.answer().set(ANSWER, answer.code);
    }

    private static String id(IsoMessage message) {
        return message.need(TERMINAL) + message.need(REFERENCE);
    }

    private Payment read(IsoMessage m, String number) {
        if (!m.need(CURRENCY).equals("504")) throw new BadMessage("Amounts must be in dirhams");
        long amount = Long.parseLong(m.need(AMOUNT));
        if (amount == 0) throw new BadMessage("The amount is zero");
        Entry entry = switch (m.need(ENTRY).substring(0, 2)) {
            case "05" -> Entry.CHIP;
            case "07" -> Entry.CONTACTLESS;
            case "90", "02" -> Entry.SWIPE;
            case "01", "81" -> Entry.ONLINE;
            default -> throw new BadMessage("Unknown way to read the card");
        };
        return new Payment(time(m.need(SENT_AT)), numbers.hash(number), amount, m.need(SHOP).trim(), Integer.parseInt(m.need(CATEGORY)), Integer.parseInt(m.need(COUNTRY)), entry);
    }

    /** The message gives month, day and time, but no year: around New Year the nearest one is the right one. */
    private long time(String sent) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDateTime best = null;
        for (int year = now.getYear() - 1; year <= now.getYear() + 1; year++) {
            try {
                LocalDateTime time = LocalDateTime.of(year, two(sent, 0), two(sent, 2), two(sent, 4), two(sent, 6), two(sent, 8));
                if (best == null || Duration.between(time, now).abs().compareTo(Duration.between(best, now).abs()) < 0) best = time;
            } catch (DateTimeException e) {
                // 29 February exists only in some years
            }
        }
        if (best == null) throw new BadMessage("This date does not exist");
        return best.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static int two(String digits, int at) {
        return Integer.parseInt(digits.substring(at, at + 2));
    }
}
