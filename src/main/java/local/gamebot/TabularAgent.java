package local.gamebot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Comparator;
import java.util.LinkedHashSet;

/** Small, persistent, epsilon-greedy Q learner. No Minecraft dependencies. */
public final class TabularAgent {
    public record Action(int forward, int strafe, float yaw, float pitch,
                         boolean jump, boolean sprint, boolean attack, boolean use) {}

    public static final List<Action> ACTIONS = makeActions();
    private static final int V13_ACTION_COUNT = 54;
    private static final double ALPHA = 0.18;
    private static final double GAMMA = Math.pow(0.94, DuelTiming.STEP_TICKS / 4.0);
    private static final int REPLAY_CAPACITY = 12000;
    private static final int REPLAY_WARMUP = 32;
    private record Experience(String state, int action, double reward, String next, boolean terminal, boolean[] allowed, double discount) {}
    private final Map<String, double[]> values = new HashMap<>();
    private final Map<String, PriorityReplay<Experience>> replays = new HashMap<>();
    private NeuralValue neural;
    private boolean neuralEnabled;
    private final Random random;
    private long decisions;
    // Measured in two-tick intervals to preserve exploration decay across versions.
    private double explorationAge;
    private long updates;
    private int replayUpdates = 4;
    private int explorationPercent = -1;

    public TabularAgent(Random random) {
        this.random = random;
    }

    private static List<Action> makeActions() {
        List<Action> actions = new ArrayList<>();
        // Angles are mouse-look changes over one decision interval.
        for (float turn : new float[] {-24, 0, 24}) {
            for (int forward : new int[] {0, 1}) {
                for (boolean attack : new boolean[] {false, true}) {
                    actions.add(new Action(forward, 0, turn, 0, false, false, attack, false));
                }
            }
        }
        actions.add(new Action(-1, 0, 0, 0, false, false, false, false));
        actions.add(new Action(0, -1, 0, 0, false, false, true, false));
        actions.add(new Action(0, 1, 0, 0, false, false, true, false));
        actions.add(new Action(1, 0, 0, 0, true, false, false, false));
        actions.add(new Action(1, 0, 0, 0, false, true, false, false));
        actions.add(new Action(0, 0, 0, -15, false, false, true, false));
        actions.add(new Action(0, 0, 0, 15, false, false, true, false));
        actions.add(new Action(0, 0, 0, 0, false, false, false, true));
        actions.add(new Action(0, 0, 0, 0, true, false, false, false));
        actions.add(new Action(1, 0, 0, 0, true, false, true, false));
        actions.add(new Action(0, 0, 0, 0, true, false, true, false));
        actions.add(new Action(-1, 0, 0, 0, false, false, true, false));
        actions.add(new Action(1, -1, 0, 0, false, false, true, false));
        actions.add(new Action(1, 1, 0, 0, false, false, true, false));
        actions.add(new Action(-1, -1, 0, 0, false, false, false, false));
        actions.add(new Action(-1, 1, 0, 0, false, false, false, false));
        actions.add(new Action(1, 0, 0, -15, false, false, true, false));
        actions.add(new Action(1, 0, 0, 15, false, false, true, false));
        actions.add(new Action(0, 0, -3, 0, false, false, false, false));
        actions.add(new Action(0, 0, 3, 0, false, false, false, false));
        actions.add(new Action(1, 0, -3, 0, false, false, true, false));
        actions.add(new Action(1, 0, 3, 0, false, false, true, false));
        actions.add(new Action(0, 0, 0, -3, false, false, true, false));
        actions.add(new Action(0, 0, 0, 3, false, false, true, false));
        // Independent look actions let the duel learner aim without swinging.
        for (float yaw : new float[] {-9, 9})
            for (int forward : new int[] {0, 1})
                actions.add(new Action(forward, 0, yaw, 0, false, false, false, false));
        for (float pitch : new float[] {-9, -3, 3, 9})
            for (int forward : new int[] {0, 1})
                actions.add(new Action(forward, 0, 0, pitch, false, false, false, false));
        for (float yaw : new float[] {-3, 3}) {
            actions.add(new Action(1, 0, yaw, 0, false, false, false, false));
            for (float pitch : new float[] {-3, 3})
                actions.add(new Action(0, 0, yaw, pitch, false, false, false, false));
        }
        // Keep the original indices intact so saved policies can be extended in place.
        if (actions.size() != V13_ACTION_COUNT) throw new IllegalStateException("Legacy action count changed");
        var combined = new LinkedHashSet<>(actions);
        float[][] turns = {{0, 0}, {-3, 0}, {3, 0}, {-9, 0}, {9, 0}, {0, -3}, {0, 3},
            {-3, -3}, {-3, 3}, {3, -3}, {3, 3}};
        for (int forward : new int[] {-1, 0, 1}) {
            for (int strafe : new int[] {-1, 0, 1}) {
                for (float[] turn : turns) {
                    for (boolean attack : new boolean[] {false, true}) {
                        combined.add(new Action(forward, strafe, turn[0], turn[1], false, false, attack, false));
                    }
                }
            }
        }
        for (int strafe : new int[] {-1, 0, 1}) {
            for (float yaw : new float[] {-3, 0, 3}) {
                for (boolean attack : new boolean[] {false, true}) {
                    combined.add(new Action(1, strafe, yaw, 0, true, false, attack, false));
                    combined.add(new Action(1, strafe, yaw, 0, false, true, attack, false));
                }
            }
        }
        var expanded = new ArrayList<>(actions);
        var seen = new LinkedHashSet<>(actions);
        for (Action action : combined) if (seen.add(action)) expanded.add(action);
        return List.copyOf(expanded);
    }

    public double epsilon() {
        if (explorationPercent >= 0) return explorationPercent / 100.0;
        return Math.max(0.05, 0.9 * Math.exp(-explorationAge / 12000.0));
    }

    public void setReplayUpdates(int value) {
        if (value < 0 || value > 16) throw new IllegalArgumentException("Replay updates must be 0–16");
        replayUpdates = value;
        if (value == 0) replays.clear();
    }

    public void setExplorationPercent(int value) {
        if (value < -1 || value > 100) throw new IllegalArgumentException("Exploration must be auto or 0–100");
        explorationPercent = value;
    }

    public int replayUpdates() { return replayUpdates; }
    public boolean neuralEnabled() { return neuralEnabled; }
    public void setNeuralEnabled(boolean enabled) {
        if (neuralEnabled == enabled) return;
        neuralEnabled = enabled;
        if (enabled && neural == null) neural = new NeuralValue();
        replays.clear();
    }
    public void clearReplay() { replays.clear(); }
    public int explorationPercent() { return explorationPercent; }
    public long updates() { return updates; }

    public long decisions() { return decisions; }
    public int states() { return values.size(); }

    /** Combine independently trained tables when importing an older world. */
    public void mergeFrom(TabularAgent other) {
        long ownSteps = decisions, otherSteps = other.decisions;
        double weight = (double) Math.max(1, otherSteps) / ((double) Math.max(1, ownSteps) + Math.max(1, otherSteps));
        for (var entry : other.values.entrySet()) {
            double[] existing = values.get(entry.getKey());
            if (existing == null) {
                values.put(entry.getKey(), entry.getValue().clone());
                continue;
            }
            double[] incoming = entry.getValue();
            for (int i = 0; i < existing.length; i++) {
                if (existing[i] == 0) existing[i] = incoming[i];
                else if (incoming[i] != 0) existing[i] += weight * (incoming[i] - existing[i]);
            }
        }
        decisions = Math.addExact(ownSteps, otherSteps);
        explorationAge += other.explorationAge;
        replays.clear();
    }

    public int choose(String state, boolean training) {
        return choose(state, training, false);
    }

    public int choose(String state, boolean training, boolean swordOnly) {
        return choose(state, training, swordOnly, null);
    }

    public int choose(String state, boolean training, boolean swordOnly, boolean[] allowed) {
        return choose(state, training, swordOnly, allowed, null);
    }

    public int choose(String state, boolean training, boolean swordOnly, boolean[] allowed, boolean[] guided) {
        return choose(state, training, swordOnly, allowed, guided, DuelTiming.STEP_TICKS / 2.0);
    }

    public void seedFrom(String state, String legacyState) {
        if (neuralEnabled && state.startsWith("DUEL,")) return;
        double[] legacy = values.get(legacyState);
        if (legacy == null && legacyState.contains(",M,")) {
            String old = legacyState.substring(0, legacyState.indexOf(",M,"));
            String suffix = state.endsWith(",H2") ? ",H2" : state.endsWith(",B2") ? ",B2" : "";
            legacy = values.get(old + suffix);
            if (legacy == null) legacy = values.get(old);
        }
        if (legacy != null && !values.containsKey(state)) {
            double[] seed = legacy.clone();
            for (int i = 0; i < seed.length; i++) seed[i] *= 0.25;
            values.put(state, seed);
        }
    }

    private double[] neuralPrior(String state) {
        double[] exact = values.get(state);
        if (exact != null) return exact;
        int motion = state.indexOf(",M,");
        if (motion < 0) return null;
        String old = state.substring(0, motion);
        String suffix = state.endsWith(",H2") ? ",H2" : state.endsWith(",B2") ? ",B2" : "";
        double[] prior = values.get(old + suffix);
        return prior != null ? prior : values.get(old);
    }

    public int choose(String state, boolean training, boolean swordOnly, boolean[] allowed, boolean[] guided, double ageIncrement) {
        boolean useNeural = neuralEnabled && state.startsWith("DUEL,");
        double[] row = useNeural || !training ? values.getOrDefault(state, new double[ACTIONS.size()])
            : values.computeIfAbsent(state, ignored -> new double[ACTIONS.size()]);
        if (!useNeural && !training && !values.containsKey(state)) {
            double[] priorRow = neuralPrior(state);
            if (priorRow != null) row = priorRow;
        }
        double[] prior = useNeural ? neuralPrior(state) : null;
        List<Integer> candidates = candidates(swordOnly, allowed);
        double exploration = training ? epsilon() : 0;
        if (training) {
            decisions++;
            explorationAge += ageIncrement;
        }
        if (random.nextDouble() < exploration) {
            if (guided != null && random.nextDouble() < 0.35) {
                List<Integer> preferred = candidates(swordOnly, guided);
                return preferred.get(random.nextInt(preferred.size()));
            }
            // Give combined controls enough practice even when an older policy favors single actions.
            if (swordOnly && random.nextDouble() < 0.4) {
                List<Integer> combined = new ArrayList<>();
                for (int i : candidates) {
                    Action a = ACTIONS.get(i);
                    if ((a.forward() != 0 || a.strafe() != 0) && (a.yaw() != 0 || a.pitch() != 0)) combined.add(i);
                }
                if (!combined.isEmpty()) return combined.get(random.nextInt(combined.size()));
            }
            return candidates.get(random.nextInt(candidates.size()));
        }
        float[] predicted = useNeural ? neural.predict(state) : null;
        double best = Double.NEGATIVE_INFINITY;
        int chosen = 0;
        int ties = 0;
        for (int i : candidates) {
            double score = predicted == null ? row[i] : predicted[i] + (prior == null ? 0 :
                .25 * Math.max(0, 1 - neural.steps() / 5000.0) * prior[i]);
            if (score > best) {
                best = score;
                chosen = i;
                ties = 1;
            } else if (score == best && random.nextInt(++ties) == 0) {
                chosen = i;
            }
        }
        return chosen;
    }

    public DecisionPayload describe(String state, int selected, float reward, boolean swordOnly) {
        return describe(state, selected, reward, swordOnly, null);
    }

    private List<Integer> candidates(boolean swordOnly, boolean[] allowed) {
        if (allowed != null && allowed.length != ACTIONS.size()) throw new IllegalArgumentException("Invalid action mask");
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < ACTIONS.size(); i++)
            if ((!swordOnly || !ACTIONS.get(i).use()) && (allowed == null || allowed[i])) indices.add(i);
        if (indices.isEmpty()) throw new IllegalArgumentException("No available actions");
        return indices;
    }

    public DecisionPayload describe(String state, int selected, float reward, boolean swordOnly, boolean[] allowed) {
        double[] row;
        if (neuralEnabled && state.startsWith("DUEL,")) {
            float[] prediction = neural.predict(state); double[] prior = neuralPrior(state);
            row = new double[prediction.length];
            for (int i = 0; i < row.length; i++) row[i] = prediction[i] + (prior == null ? 0 :
                .25 * Math.max(0, 1 - neural.steps() / 5000.0) * prior[i]);
        } else row = values.computeIfAbsent(state, ignored -> new double[ACTIONS.size()]);
        List<Integer> indices = candidates(swordOnly, allowed);
        indices.sort(Comparator.<Integer>comparingDouble(i -> row[i]).reversed());
        String[] labels = new String[DecisionPayload.BARS];
        float[] scores = new float[DecisionPayload.BARS];
        int[] outputIds = new int[DecisionPayload.BARS];
        java.util.Arrays.fill(outputIds, -1);
        for (int i = 0; i < labels.length; i++) {
            if (i >= indices.size()) { labels[i] = "—"; continue; }
            int index = indices.get(i);
            outputIds[i] = index;
            labels[i] = label(ACTIONS.get(index));
            scores[i] = (float) row[index];
        }
        NetworkView network = neuralEnabled && state.startsWith("DUEL,") ? neural.view(state, outputIds, labels) : null;
        return new DecisionPayload(label(ACTIONS.get(selected)), state, reward, (float) epsilon(), decisions, labels, scores, network, null);
    }

    public DecisionPayload describePair(String state, int head, int body, float reward, boolean[] headAllowed, boolean[] bodyAllowed) {
        DecisionPayload result = describe(state, body, reward, true, bodyAllowed);
        String headState = state.endsWith(",B2") ? state.substring(0, state.length() - 3) + ",H2" : state;
        NetworkView lookNetwork = neuralEnabled ? describe(headState, head, reward, true, headAllowed).network() : null;
        Action look = ACTIONS.get(head);
        String label = "Look " + (int) look.yaw() + "/" + (int) look.pitch() + " + " + label(ACTIONS.get(body));
        return new DecisionPayload(label, result.state(), reward, result.epsilon(), result.steps(), result.labels(), result.values(),
            result.network(), lookNetwork);
    }

    private static String label(Action a) {
        List<String> parts = new ArrayList<>();
        if (a.forward() > 0) parts.add("Fwd");
        if (a.forward() < 0) parts.add("Back");
        if (a.strafe() < 0) parts.add("Left");
        if (a.strafe() > 0) parts.add("Right");
        if (a.yaw() < 0) parts.add("Turn L");
        if (a.yaw() > 0) parts.add("Turn R");
        if (a.pitch() < 0) parts.add("Look up");
        if (a.pitch() > 0) parts.add("Look down");
        if (a.jump()) parts.add("Jump");
        if (a.sprint()) parts.add("Sprint");
        if (a.attack()) parts.add("Hit");
        if (a.use()) parts.add("Use");
        return parts.isEmpty() ? "Idle" : String.join(" + ", parts);
    }

    public void learn(String state, int action, double reward, String next, boolean terminal) {
        learn(state, action, reward, next, terminal, null);
    }

    public void learn(String state, int action, double reward, String next, boolean terminal, boolean[] nextAllowed) {
        learn(state, action, reward, next, terminal, nextAllowed, 1);
    }

    static double discount() { return GAMMA; }
    public void learn(String state, int action, double reward, String next, boolean terminal, boolean[] nextAllowed, int ticks) {
        if (ticks < 1 || ticks > 10) throw new IllegalArgumentException("Invalid return horizon");
        double discount = Math.pow(GAMMA, ticks);
        double error = update(state, action, reward, next, terminal, nextAllowed, 1, discount);
        if (replayUpdates == 0) return;
        int separator = state.indexOf(',');
        String task = separator < 0 ? state : state.substring(0, separator);
        if (state.endsWith(",H2")) task += "/head";
        if (state.endsWith(",B2")) task += "/body";
        PriorityReplay<Experience> replay = replays.computeIfAbsent(task, ignored -> new PriorityReplay<>(REPLAY_CAPACITY));
        if (replay.size() >= REPLAY_WARMUP) {
            for (int i = 0; i < replayUpdates; i++) {
                var sample = replay.sample(random); Experience e = sample.value();
                double td = update(e.state, e.action, e.reward, e.next, e.terminal, e.allowed, sample.weight(), e.discount);
                replay.update(sample.slot(), td);
            }
        }
        replay.add(new Experience(state, action, reward, next, terminal, nextAllowed == null ? null : nextAllowed.clone(), discount), error);
    }

    private double update(String state, int action, double reward, String next, boolean terminal, boolean[] nextAllowed, double weight, double discount) {
        if (neuralEnabled && state.startsWith("DUEL,")) {
            double error = neural.learn(state, action, reward, next, terminal, nextAllowed, weight, discount);
            updates++; return error;
        }
        double[] row = values.computeIfAbsent(state, ignored -> new double[ACTIONS.size()]);
        double future = 0;
        if (!terminal) {
            double[] nextRow = values.computeIfAbsent(next, ignored -> new double[ACTIONS.size()]);
            future = Double.NEGATIVE_INFINITY;
            if (nextAllowed != null && nextAllowed.length != nextRow.length) throw new IllegalArgumentException("Invalid action mask");
            for (int i = 0; i < nextRow.length; i++)
                if (nextAllowed == null || nextAllowed[i]) future = Math.max(future, nextRow[i]);
            if (!Double.isFinite(future)) throw new IllegalArgumentException("No available actions");
        }
        double error = reward + discount * future - row[action];
        row[action] += ALPHA * weight * error;
        updates++;
        return Math.abs(error);
    }

    public void save(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            writer.write("gamebot-q-v1\t" + decisions + "\t" + explorationAge); writer.newLine();
            for (var entry : values.entrySet()) {
                StringBuilder line = new StringBuilder(entry.getKey());
                for (double value : entry.getValue()) line.append('\t').append(value);
                writer.write(line.toString()); writer.newLine();
            }
        }
        try {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
        if (neural != null) neural.save(path);
    }

    public void load(Path path) throws IOException {
        NeuralValue loadedNeural = NeuralValue.load(path);
        if (!Files.exists(path)) {
            neural = loadedNeural != null ? loadedNeural : (neuralEnabled ? new NeuralValue() : null);
            return;
        }
        Map<String, double[]> loaded = new HashMap<>();
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String first = reader.readLine();
            if (first == null) throw new IOException("Empty model");
            String[] header = first.split("\t");
            if ((header.length != 2 && header.length != 3) || !header[0].equals("gamebot-q-v1")) throw new IOException("Unknown model format");
            long loadedDecisions = Long.parseLong(header[1]);
            if (loadedDecisions < 0) throw new NumberFormatException();
            double loadedAge = header.length == 3 ? Double.parseDouble(header[2]) : loadedDecisions;
            if (!Double.isFinite(loadedAge) || loadedAge < 0) throw new NumberFormatException();
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split("\t");
                if (fields.length != ACTIONS.size() + 1 && fields.length != V13_ACTION_COUNT + 1
                    && fields.length != 21 && fields.length != 31 && fields.length != 38)
                    throw new NumberFormatException();
                double[] row = new double[ACTIONS.size()];
                for (int j = 0; j < fields.length - 1; j++) {
                    row[j] = Double.parseDouble(fields[j + 1]);
                    if (!Double.isFinite(row[j])) throw new NumberFormatException();
                }
                loaded.put(fields[0], row);
            }
            values.clear();
            values.putAll(loaded);
            neural = loadedNeural != null ? loadedNeural : (neuralEnabled ? new NeuralValue() : null);
            replays.clear();
            updates = 0;
            decisions = loadedDecisions;
            explorationAge = loadedAge;
        } catch (NumberFormatException e) {
            throw new IOException("Invalid model data", e);
        }
    }
}
