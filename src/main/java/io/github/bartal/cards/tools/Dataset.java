package io.github.bartal.cards.tools;

import io.github.bartal.cards.risk.Decision;
import io.github.bartal.cards.risk.Features;
import io.github.bartal.cards.risk.LocalMemory;
import io.github.bartal.cards.risk.Memory;
import io.github.bartal.cards.risk.Rules;
import io.github.bartal.cards.world.CardNumbers;
import io.github.bartal.cards.world.World;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

/** Lives several months in the simulated world and writes what the engine would have seen before each payment. */
public final class Dataset {
    static final long START = 1_767_225_600_000L; // 1 January 2026
    static final long DAY = 86_400_000L;

    public static void main(String[] args) throws IOException {
        Path file = Path.of(args.length > 0 ? args[0] : "model/payments.csv");
        int cards = args.length > 1 ? Integer.parseInt(args[1]) : 20000, days = args.length > 2 ? Integer.parseInt(args[2]) : 150;
        World world = new World(cards, 7, .00045, new CardNumbers("only-used-for-simulation"));
        Memory memory = new LocalMemory(false);
        Map<World.Truth, Integer> counts = new EnumMap<>(World.Truth.class);
        try (BufferedWriter out = Files.newBufferedWriter(file)) {
            out.write("day,truth,rules," + String.join(",", Features.NAMES) + "\n");
            for (int day = 0; day < days; day++) {
                for (World.Event event : world.day(START + day * DAY)) {
                    Memory.Before[] seen = new Memory.Before[1];
                    memory.decide("", event.payment(), before -> {
                        seen[0] = before;
                        return Decision.of(Decision.Answer.APPROVED);
                    });
                    counts.merge(event.truth(), 1, Integer::sum);
                    if (day < 30) continue; // the first month only builds the habits
                    double[] features = Features.of(event.payment(), seen[0].card(), seen[0].shop());
                    StringBuilder line = new StringBuilder().append(day).append(',').append(event.truth()).append(',').append(Rules.refuse(features).isPresent() ? 1 : 0);
                    for (double value : features) {
                        line.append(',').append(value == Math.rint(value) ? Long.toString((long) value) : Double.toString((float) value));
                    }
                    out.append(line).append('\n');
                }
            }
        }
        System.out.println(counts);
    }
}
