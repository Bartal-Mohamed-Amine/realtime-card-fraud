package io.github.bartal.cards.risk;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** The trained trees, in flat arrays: a payment is scored in microseconds, with no other library. */
public final class Model {
    private final int[] roots, feature, left, right;
    private final double[] limit, value;
    private final double stretch, shift, angry, handling;

    private Model(List<String> lines) {
        if (!Arrays.asList(lines.getFirst().split(" ")).equals(Features.NAMES)) {
            throw new IllegalStateException("The model was trained on other features. Run model/train.py again.");
        }
        double[] head = Arrays.stream(lines.get(1).split(" ")).mapToDouble(Double::parseDouble).toArray();
        stretch = head[0];
        shift = head[1];
        angry = head[2];
        handling = head[3];
        List<String[]> trees = lines.stream().skip(2).map(line -> line.split(" ")).toList();
        int size = trees.stream().mapToInt(tree -> tree.length).sum();
        roots = new int[trees.size()];
        feature = new int[size];
        left = new int[size];
        right = new int[size];
        limit = new double[size];
        value = new double[size];
        int at = 0;
        for (int t = 0; t < roots.length; t++) {
            roots[t] = at;
            for (String node : trees.get(t)) {
                String[] parts = node.split(",");
                feature[at] = Integer.parseInt(parts[0]);
                limit[at] = Double.parseDouble(parts[1]);
                left[at] = roots[t] + Integer.parseInt(parts[2]);
                right[at] = roots[t] + Integer.parseInt(parts[3]);
                value[at++] = Double.parseDouble(parts[4]);
            }
        }
    }

    public static Model load() {
        try (InputStream in = Model.class.getResourceAsStream("/model.txt")) {
            if (in == null) throw new IllegalStateException("model.txt is missing. Run model/train.py first.");
            return new Model(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The chance that this payment is a fraud, between 0 and 1. */
    public double chance(double[] features) {
        double sum = 0;
        for (int root : roots) sum += value[leaf(root, features, null)];
        return 1 / (1 + Math.exp(-(stretch * sum + shift)));
    }

    /** Refuse when the money we would probably lose is more than what an angry customer costs. */
    public boolean refuse(double chance, double dirhams) {
        return chance * (dirhams + handling) > (1 - chance) * angry;
    }

    /** How much each number pushed the score up or down: at every branch, the score before and after. */
    public double[] pushes(double[] features) {
        double[] pushes = new double[features.length];
        for (int root : roots) leaf(root, features, pushes);
        return pushes;
    }

    private int leaf(int node, double[] features, double[] pushes) {
        while (feature[node] >= 0) {
            int next = features[feature[node]] <= limit[node] ? left[node] : right[node];
            if (pushes != null) pushes[feature[node]] += value[next] - value[node];
            node = next;
        }
        return node;
    }
}
