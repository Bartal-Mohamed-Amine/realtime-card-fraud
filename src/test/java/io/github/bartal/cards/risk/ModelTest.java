package io.github.bartal.cards.risk;

import static org.junit.jupiter.api.Assertions.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class ModelTest {
    private final Model model = Model.load();

    @Test
    void javaAndPythonGiveTheSameScores() throws IOException {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(ModelTest.class.getResourceAsStream("/scored.csv")))) {
            List<String> lines = in.lines().toList();
            assertEquals(301, lines.size());
            for (String line : lines.subList(1, lines.size())) {
                double[] values = Arrays.stream(line.split(",")).mapToDouble(Double::parseDouble).toArray();
                double expected = values[values.length - 1];
                assertEquals(expected, model.chance(Arrays.copyOf(values, values.length - 1)), 1e-6);
            }
        }
    }

    @Test
    void theLimitDependsOnTheAmount() {
        assertFalse(model.refuse(.2, 20), "a coffee is not worth an angry customer");
        assertTrue(model.refuse(.2, 9000), "a television is");
    }

    @Test
    void aStolenCardIsRefusedWithReasons() {
        long night = 1_780_000_000_000L / 86_400_000 * 86_400_000 + 2 * 3_600_000;
        CardHistory history = CardHistory.EMPTY;
        for (int day = 40; day > 0; day--) history = history.after(new Payment(night - day * 86_400_000L + 36_000_000, "card", 8_000, "shop", Categories.GROCERY, 504, Payment.Entry.CHIP));
        Payment theft = new Payment(night, "card", 900_000, "web", Categories.ONLINE_SHOP, 840, Payment.Entry.ONLINE);
        Decision decision = new Judge(model).decide(theft, new Memory.Before(history, ShopActivity.NONE));
        assertEquals(Decision.Answer.SUSPECTED_FRAUD, decision.answer());
        assertFalse(decision.reasons().isEmpty());
        assertEquals(decision.reasons(), Decision.fromText(decision.toText()).reasons());

        Payment bread = new Payment(night + 36_000_000, "card", 7_500, "shop", Categories.GROCERY, 504, Payment.Entry.CHIP);
        assertTrue(new Judge(model).decide(bread, new Memory.Before(history, ShopActivity.NONE)).approved());
    }
}
