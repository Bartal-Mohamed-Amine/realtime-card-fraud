package io.github.bartal.cards.risk;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Keeps everything in this program. For training and tests: it never forgets, so it would fill up in production. */
public final class LocalMemory implements Memory {
    private final Map<String, CardHistory> cards = new ConcurrentHashMap<>();
    private final Map<String, long[]> shops = new ConcurrentHashMap<>();
    private final Map<String, Decision> answers = new ConcurrentHashMap<>();
    private final boolean keepAnswers;

    public LocalMemory(boolean keepAnswers) {
        this.keepAnswers = keepAnswers;
    }

    @Override
    public Decision decide(String messageId, Payment p, Function<Before, Decision> judge) {
        Decision[] result = new Decision[1];
        cards.compute(p.card(), (card, known) -> { // one payment at a time for each card
            result[0] = keepAnswers ? answers.get(messageId) : null;
            if (result[0] != null) return known;
            CardHistory history = known == null ? CardHistory.EMPTY : known;
            result[0] = judge.apply(new Before(history, visit(p)));
            if (keepAnswers) answers.put(messageId, result[0]);
            return history.after(p);
        });
        return result[0];
    }

    /** Counts this payment in its shop, and gives the counts before it. */
    private ShopActivity visit(Payment p) {
        long slice = p.time() / ShopActivity.SLICE;
        ShopActivity[] before = {ShopActivity.NONE};
        // Kept for each shop: slice, payments and tiny payments in it, then the same for the slice before
        shops.compute(p.merchant(), (merchant, s) -> {
            if (s == null || slice - s[0] > 1) s = new long[]{slice, 0, 0, 0, 0};
            else if (slice - s[0] == 1) s = new long[]{slice, 0, 0, s[1], s[2]};
            before[0] = new ShopActivity(s[1] + s[3], s[2] + s[4]);
            return new long[]{s[0], s[1] + 1, s[2] + (p.tiny() ? 1 : 0), s[3], s[4]};
        });
        return before[0];
    }

    @Override
    public Optional<Decision> answered(String messageId) {
        return Optional.ofNullable(answers.get(messageId));
    }
}
