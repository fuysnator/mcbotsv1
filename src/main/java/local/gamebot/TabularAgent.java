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
    private record Experience(String state, int action, double reward, String next, boolean terminal, boolean[] allowed) {}
    private static final class Replay {
        final Experience[] entries = new Experience[REPLAY_CAPACITY];
        int size;
        int cursor;
        void add(Experience entry) {
            entries[cursor] = entry;
            cursor = (cursor + 1) % entries.length;
            if (size < entries.length) size++;
        }
    }
    private final Map<String, double[]> values = new HashMap<>();
    private final Map<String, Replay> replays = new HashMap<>();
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
        double[] legacy = values.get(legacyState);
        if (legacy != null && !values.containsKey(state)) {
            double[] seed = legacy.clone();
            for (int i = 0; i < seed.length; i++) seed[i] *= 0.25;
            values.put(state, seed);
        }
    }

    public int choose(String state, boolean training, boolean swordOnly, boolean[] allowed, boolean[] guided, double ageIncrement) {
        double[] row = values.computeIfAbsent(state, ignored -> new double[ACTIONS.size()]);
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
        double best = Double.NEGATIVE_INFINITY;
        int chosen = 0;
        int ties = 0;
        for (int i : candidates) {
            if (row[i] > best) {
                best = row[i];
                chosen = i;
                ties = 1;
            } else if (row[i] == best && random.nextInt(++ties) == 0) {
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
        double[] row = values.computeIfAbsent(state, ignored -> new double[ACTIONS.size()]);
        List<Integer> indices = candidates(swordOnly, allowed);
        indices.sort(Comparator.<Integer>comparingDouble(i -> row[i]).reversed());
        String[] labels = new String[DecisionPayload.BARS];
        float[] scores = new float[DecisionPayload.BARS];
        for (int i = 0; i < labels.length; i++) {
            if (i >= indices.size()) { labels[i] = "—"; continue; }
            int index = indices.get(i);
            labels[i] = label(ACTIONS.get(index));
            scores[i] = (float) row[index];
        }
        return new DecisionPayload(label(ACTIONS.get(selected)), state, reward, (float) epsilon(), decisions, labels, scores);
    }

    public DecisionPayload describePair(String state, int head, int body, float reward, boolean[] allowed) {
        DecisionPayload result = describe(state, body, reward, true, allowed);
        Action look = ACTIONS.get(head);
        String label = "Look " + (int) look.yaw() + "/" + (int) look.pitch() + " + " + label(ACTIONS.get(body));
        return new DecisionPayload(label, result.state(), reward, result.epsilon(), result.steps(), result.labels(), result.values());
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
        update(state, action, reward, next, terminal, nextAllowed);
        if (replayUpdates == 0) return;
        int separator = state.indexOf(',');
        String task = separator < 0 ? state : state.substring(0, separator);
        Replay replay = replays.computeIfAbsent(task, ignored -> new Replay());
        if (replay.size >= REPLAY_WARMUP) {
            for (int i = 0; i < replayUpdates; i++) {
                Experience e = replay.entries[random.nextInt(replay.size)];
                update(e.state, e.action, e.reward, e.next, e.terminal, e.allowed);
            }
        }
        replay.add(new Experience(state, action, reward, next, terminal, nextAllowed == null ? null : nextAllowed.clone()));
    }

    private void update(String state, int action, double reward, String next, boolean terminal, boolean[] nextAllowed) {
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
        row[action] += ALPHA * (reward + GAMMA * future - row[action]);
        updates++;
    }

    public void save(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        List<String> lines = new ArrayList<>();
        lines.add("gamebot-q-v1\t" + decisions + "\t" + explorationAge);
        for (var entry : values.entrySet()) {
            StringBuilder line = new StringBuilder(entry.getKey());
            for (double value : entry.getValue()) line.append('\t').append(value);
            lines.add(line.toString());
        }
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        Files.write(temporary, lines, StandardCharsets.UTF_8);
        try {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public void load(Path path) throws IOException {
        if (!Files.exists(path)) return;
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (lines.isEmpty()) throw new IOException("Empty model");
        String[] header = lines.get(0).split("\t");
        if ((header.length != 2 && header.length != 3) || !header[0].equals("gamebot-q-v1")) throw new IOException("Unknown model format");
        Map<String, double[]> loaded = new HashMap<>();
        try {
            long loadedDecisions = Long.parseLong(header[1]);
            if (loadedDecisions < 0) throw new NumberFormatException();
            double loadedAge = header.length == 3 ? Double.parseDouble(header[2]) : loadedDecisions;
            if (!Double.isFinite(loadedAge) || loadedAge < 0) throw new NumberFormatException();
            for (int i = 1; i < lines.size(); i++) {
                String[] fields = lines.get(i).split("\t");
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
            replays.clear();
            updates = 0;
            decisions = loadedDecisions;
            explorationAge = loadedAge;
        } catch (NumberFormatException e) {
            throw new IOException("Invalid model data", e);
        }
    }
}
