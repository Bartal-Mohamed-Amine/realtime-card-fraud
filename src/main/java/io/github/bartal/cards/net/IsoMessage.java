package io.github.bartal.cards.net;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * An ISO 8583 message (1987 version, in ASCII): the language that payment terminals and banks have spoken since the eighties.
 * Four digits say what it is, a bitmap says which fields follow, then come the fields with nothing between them.
 */
public final class IsoMessage {
    public static final int CARD = 2, AMOUNT = 4, SENT_AT = 7, TRACE = 11, CATEGORY = 18, COUNTRY = 19, ENTRY = 22, REFERENCE = 37, ANSWER = 39,
            TERMINAL = 41, SHOP = 42, CURRENCY = 49, NETWORK = 70;

    /** Length of a field. When `prefix` is above 0 the length changes, and that many digits announce it. */
    private record Shape(int length, int prefix, boolean digits) {
    }

    private static final Map<Integer, Shape> SHAPES = Map.ofEntries(
            Map.entry(CARD, new Shape(19, 2, true)), Map.entry(3, new Shape(6, 0, true)), Map.entry(AMOUNT, new Shape(12, 0, true)),
            Map.entry(SENT_AT, new Shape(10, 0, true)), Map.entry(TRACE, new Shape(6, 0, true)), Map.entry(12, new Shape(6, 0, true)),
            Map.entry(13, new Shape(4, 0, true)), Map.entry(CATEGORY, new Shape(4, 0, true)), Map.entry(COUNTRY, new Shape(3, 0, true)),
            Map.entry(ENTRY, new Shape(3, 0, true)), Map.entry(25, new Shape(2, 0, true)), Map.entry(32, new Shape(11, 2, true)),
            Map.entry(REFERENCE, new Shape(12, 0, false)), Map.entry(38, new Shape(6, 0, false)), Map.entry(ANSWER, new Shape(2, 0, false)),
            Map.entry(TERMINAL, new Shape(8, 0, false)), Map.entry(SHOP, new Shape(15, 0, false)), Map.entry(43, new Shape(40, 0, false)),
            Map.entry(CURRENCY, new Shape(3, 0, true)), Map.entry(NETWORK, new Shape(3, 0, true)));

    public final String type;
    private final SortedMap<Integer, String> fields = new TreeMap<>();

    public IsoMessage(String type) {
        if (!type.matches("[0-9]{4}")) throw new BadMessage("The type of a message is four digits");
        this.type = type;
    }

    public static final class BadMessage extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BadMessage(String why) {
            super(why, null, false, false);
        }
    }

    public IsoMessage set(int field, String value) {
        Shape shape = SHAPES.get(field);
        if (shape == null) throw new BadMessage("Field " + field + " is not supported");
        if (shape.prefix == 0 ? value.length() != shape.length : value.length() > shape.length) throw new BadMessage("Field " + field + " has a wrong length");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (shape.digits ? c < '0' || c > '9' : c < ' ' || c > '~') throw new BadMessage("Field " + field + " has a wrong character");
        }
        fields.put(field, value);
        return this;
    }

    public IsoMessage set(int field, long value) {
        return set(field, String.format("%0" + SHAPES.get(field).length + "d", value));
    }

    public String get(int field) {
        return fields.get(field);
    }

    public String need(int field) {
        String value = fields.get(field);
        if (value == null) throw new BadMessage("Field " + field + " is missing");
        return value;
    }

    /** The answer to a message has the same type plus 10, and repeats what identifies the question. */
    public IsoMessage answer() {
        IsoMessage answer = new IsoMessage("%04d".formatted(Integer.parseInt(type) + 10));
        for (int field : new int[]{3, AMOUNT, SENT_AT, TRACE, REFERENCE, TERMINAL, SHOP, CURRENCY, NETWORK}) {
            if (fields.containsKey(field)) answer.fields.put(field, fields.get(field));
        }
        return answer;
    }

    public byte[] toBytes() {
        long first = 0, second = 0;
        StringBuilder body = new StringBuilder();
        for (Map.Entry<Integer, String> entry : fields.entrySet()) {
            int field = entry.getKey(), prefix = SHAPES.get(field).prefix;
            if (field <= 64) first |= 1L << 64 - field;
            else second |= 1L << 128 - field;
            if (prefix > 0) body.append(String.format("%0" + prefix + "d", entry.getValue().length()));
            body.append(entry.getValue());
        }
        String bitmap = second == 0 ? "%016X".formatted(first) : "%016X%016X".formatted(first | 1L << 63, second);
        return (type + bitmap + body).getBytes(StandardCharsets.US_ASCII);
    }

    public static IsoMessage fromBytes(byte[] bytes) {
        Reader in = new Reader(new String(bytes, StandardCharsets.ISO_8859_1));
        IsoMessage message = new IsoMessage(in.take(4));
        long first = in.bitmap(), second = first < 0 ? in.bitmap() : 0;
        for (int field = 2; field <= 128; field++) {
            if (field == 65 || (field <= 64 ? first >>> 64 - field : second >>> 128 - field) % 2 == 0) continue;
            Shape shape = SHAPES.get(field);
            if (shape == null) throw new BadMessage("Field " + field + " is not supported");
            message.set(field, in.take(shape.prefix == 0 ? shape.length : in.number(shape.prefix)));
        }
        if (in.at != in.text.length()) throw new BadMessage("Something is left after the last field");
        return message;
    }

    private static final class Reader {
        final String text;
        int at;

        Reader(String text) {
            this.text = text;
        }

        String take(int length) {
            if (at + length > text.length()) throw new BadMessage("The message stops too early");
            return text.substring(at, at += length);
        }

        int number(int length) {
            String digits = take(length);
            if (!digits.matches("[0-9]+")) throw new BadMessage("A length must be a number");
            return Integer.parseInt(digits);
        }

        long bitmap() {
            try {
                return Long.parseUnsignedLong(take(16), 16);
            } catch (NumberFormatException e) {
                throw new BadMessage("The bitmap must be hexadecimal");
            }
        }
    }

    /** For logs: the card number stays hidden. */
    @Override
    public String toString() {
        SortedMap<Integer, String> shown = new TreeMap<>(fields);
        shown.computeIfPresent(CARD, (field, number) -> io.github.bartal.cards.world.CardNumbers.hide(number));
        return type + shown;
    }
}
