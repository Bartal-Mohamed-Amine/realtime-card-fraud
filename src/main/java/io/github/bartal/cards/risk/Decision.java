package io.github.bartal.cards.risk;

import java.util.List;

/** The answer, the chance of fraud, and the reasons when we refuse. */
public record Decision(Answer answer, double chance, List<String> reasons) {

    /** The two characters that every payment system in the world understands (ISO 8583, field 39). */
    public enum Answer {
        APPROVED("00"), INVALID_CARD("14"), UNKNOWN_PAYMENT("25"), FORMAT_ERROR("30"), SUSPECTED_FRAUD("59"), UNAVAILABLE("91");

        public final String code;

        Answer(String code) {
            this.code = code;
        }

        static Answer of(String code) {
            for (Answer answer : values()) if (answer.code.equals(code)) return answer;
            throw new IllegalArgumentException(code);
        }
    }

    public static Decision of(Answer answer) {
        return new Decision(answer, 0, List.of());
    }

    public boolean approved() {
        return answer == Answer.APPROVED;
    }

    public String toText() {
        return answer.code + '|' + (float) chance + '|' + String.join("|", reasons);
    }

    public static Decision fromText(String text) {
        String[] parts = text.split("\\|");
        return new Decision(Answer.of(parts[0]), Double.parseDouble(parts[1]), List.of(parts).subList(2, parts.length));
    }
}
