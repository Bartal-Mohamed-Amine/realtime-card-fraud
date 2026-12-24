package io.github.bartal.cards.risk;

import java.util.Optional;
import java.util.function.Function;

/** Where histories are kept: Redis in production, a simple map for tests and training. */
public interface Memory {

    /** What was known before this payment. */
    record Before(CardHistory card, ShopActivity shop) {
    }

    /**
     * Judge a payment with what is known, and remember both, in one step that cannot be half done.
     * If the same message arrives twice, because the shop lost our answer, the first answer is given again.
     * The judge can be called more than once, when two payments of one card arrive at the same time.
     */
    Decision decide(String messageId, Payment payment, Function<Before, Decision> judge);

    /** The answer already given to a message. */
    Optional<Decision> answered(String messageId);
}
