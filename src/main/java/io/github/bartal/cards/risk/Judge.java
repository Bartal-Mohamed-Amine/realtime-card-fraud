package io.github.bartal.cards.risk;

import io.github.bartal.cards.risk.Decision.Answer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/** Says yes or no to a payment, and why. */
public final class Judge {
    private final Model model;

    public Judge(Model model) {
        this.model = model;
    }

    public Decision decide(Payment payment, Memory.Before before) {
        double[] features = Features.of(payment, before.card(), before.shop());
        double chance = model.chance(features);
        if (!model.refuse(chance, payment.dirhams())) return new Decision(Answer.APPROVED, chance, List.of());
        return new Decision(Answer.SUSPECTED_FRAUD, chance, reasons(features));
    }

    /** When the histories cannot be read, small payments in Moroccan shops still work. The rest waits. */
    public static Decision blind(Payment payment) {
        boolean safe = payment.country() == Payment.MOROCCO && payment.entry().cardIsThere() && payment.entry() != Payment.Entry.SWIPE && payment.dirhams() <= 400;
        return new Decision(safe ? Answer.APPROVED : Answer.UNAVAILABLE, 0, List.of());
    }

    private List<String> reasons(double[] f) {
        double[] pushes = model.pushes(f);
        List<String> reasons = new ArrayList<>();
        IntStream.range(0, f.length).boxed().sorted(Comparator.comparingDouble(i -> -pushes[i])).takeWhile(i -> pushes[i] > .3).forEach(i -> {
            String reason = explain(Features.NAMES.get(i), f[i]);
            if (reason != null && reasons.size() < 3 && !reasons.contains(reason)) reasons.add(reason);
        });
        return reasons;
    }

    private static String explain(String feature, double v) {
        return switch (feature) {
            case "amount" -> say("Amount of %.0f DH", v);
            case "amount_vs_usual" -> v > 1 ? "Far more than this card usually pays" : null;
            case "count_10min", "count_1h" -> v >= 1 ? say("%.0f other payments in the last " + (feature.equals("count_1h") ? "hour" : "ten minutes"), v) : null;
            case "count_24h", "spent_24h" -> v >= 1 ? "Unusual activity in the last day" : null;
            case "tiny_1h" -> v >= 1 ? "A tiny payment just before, as when a card is tested" : null;
            case "minutes_since_last" -> v < 60 ? say("Last payment %.0f minutes ago", v) : null;
            case "abroad", "new_country" -> v == 1 ? feature.equals("abroad") ? "Paid abroad" : "A country new to this card" : null;
            case "minutes_since_other_country" -> v < 1440 ? say("The card was in another country %.0f hours ago", Math.max(1, v / 60)) : null;
            case "online" -> v == 1 ? "Online, without the card" : null;
            case "swiped" -> v == 1 ? "Magnetic strip, which is easy to copy" : null;
            case "hour" -> v < 7 ? "In the middle of the night" : null;
            case "category", "resellable" -> "A kind of shop that thieves like";
            case "new_category" -> v == 1 ? "A kind of shop new to this card" : null;
            case "shop_10min", "shop_tiny_10min" -> v >= 5 ? "A rush of small payments in this shop" : null;
            default -> null;
        };
    }

    private static String say(String pattern, double value) {
        return String.format(Locale.ROOT, pattern, value);
    }
}
