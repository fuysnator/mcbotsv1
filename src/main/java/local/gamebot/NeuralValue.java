package local.gamebot;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Random;
import java.util.Comparator;
import java.util.stream.IntStream;

/** Small online action-value network with a lagged target network. */
final class NeuralValue {
    private static final int INPUT = 64, HIDDEN = 24, MAGIC = 0x424C4E31;
    private static final float RATE = 0.002f;
    private final int actions = TabularAgent.ACTIONS.size();
    private final float[][] input = new float[HIDDEN][INPUT + 1], output = new float[actions][HIDDEN + 1];
    private final float[][] targetInput = new float[HIDDEN][INPUT + 1], targetOutput = new float[actions][HIDDEN + 1];
    private long steps;
    private final LinkedHashMap<String, float[]> features = new LinkedHashMap<>(1024, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, float[]> e) { return size() > 4096; }
    };

    NeuralValue() {
        Random r = new Random(4919);
        for (float[] row : input) for (int i = 0; i < row.length; i++) row[i] = (r.nextFloat() - .5f) * .12f;
        for (float[] row : output) for (int i = 0; i < row.length; i++) row[i] = (r.nextFloat() - .5f) * .04f;
        sync();
    }
    private void sync() {
        for (int i = 0; i < HIDDEN; i++) System.arraycopy(input[i], 0, targetInput[i], 0, INPUT + 1);
        for (int i = 0; i < actions; i++) System.arraycopy(output[i], 0, targetOutput[i], 0, HIDDEN + 1);
    }
    private float[] features(String state) {
        return features.computeIfAbsent(state, s -> {
            float[] x = new float[INPUT]; String[] tokens = s.split(",");
            for (int i = 0; i < tokens.length; i++) {
                try { x[Math.min(i, 47)] += (float) Math.tanh(Integer.parseInt(tokens[i]) / 4.0); }
                catch (NumberFormatException e) {
                    int hash = (tokens[i] + ":" + i).hashCode();
                    x[48 + Math.floorMod(hash, 16)] += (hash & 16) == 0 ? 1 : -1;
                }
            }
            return x;
        });
    }
    private float[] hidden(String state, float[][] weights) {
        float[] x = features(state), h = new float[HIDDEN];
        for (int j = 0; j < HIDDEN; j++) {
            float v = weights[j][INPUT];
            for (int i = 0; i < INPUT; i++) v += weights[j][i] * x[i];
            h[j] = (float) Math.tanh(v);
        }
        return h;
    }
    private float value(float[] h, float[] weights) {
        float v = weights[HIDDEN];
        for (int j = 0; j < HIDDEN; j++) v += h[j] * weights[j];
        return v;
    }
    float[] predict(String state) {
        float[] h = hidden(state, input), q = new float[actions];
        for (int a = 0; a < actions; a++) q[a] = value(h, output[a]);
        return q;
    }

    /** Select a small, reproducible slice of the actual forward pass for display. */
    NetworkView view(String state, int[] actionIds, String[] actionLabels) {
        float[] x = features(state), h = hidden(state, input);
        int[] hiddenIds = IntStream.range(0, HIDDEN).boxed()
            .sorted(Comparator.<Integer>comparingDouble(j -> {
                double importance = 0;
                for (int a : actionIds) if (a >= 0) importance += Math.abs(h[j] * output[a][j]);
                return importance;
            }).reversed().thenComparingInt(j -> j))
            .limit(NetworkView.HIDDEN).mapToInt(Integer::intValue).toArray();
        int[] inputIds = IntStream.range(0, INPUT).boxed()
            .sorted(Comparator.<Integer>comparingDouble(i -> {
                double importance = 0;
                for (int j : hiddenIds) importance += Math.abs(x[i] * input[j][i]);
                return importance;
            }).reversed().thenComparingInt(i -> i))
            .limit(NetworkView.INPUTS).mapToInt(Integer::intValue).toArray();
        String[] names = new String[NetworkView.INPUTS];
        float[] inputValues = new float[NetworkView.INPUTS], hiddenValues = new float[NetworkView.HIDDEN];
        float[] inputLinks = new float[NetworkView.INPUTS * NetworkView.HIDDEN];
        float[] outputLinks = new float[NetworkView.HIDDEN * NetworkView.OUTPUTS];
        float[] outputValues = new float[NetworkView.OUTPUTS];
        for (int i = 0; i < inputIds.length; i++) {
            names[i] = featureName(inputIds[i]);
            inputValues[i] = x[inputIds[i]];
            for (int j = 0; j < hiddenIds.length; j++)
                inputLinks[i * NetworkView.HIDDEN + j] = x[inputIds[i]] * input[hiddenIds[j]][inputIds[i]];
        }
        for (int j = 0; j < hiddenIds.length; j++) {
            hiddenValues[j] = h[hiddenIds[j]];
            for (int a = 0; a < actionIds.length; a++)
                if (actionIds[a] >= 0) outputLinks[j * NetworkView.OUTPUTS + a] = h[hiddenIds[j]] * output[actionIds[a]][hiddenIds[j]];
        }
        for (int a = 0; a < actionIds.length; a++)
            if (actionIds[a] >= 0) outputValues[a] = value(h, output[actionIds[a]]);
        return new NetworkView(names, inputValues, hiddenIds, hiddenValues, actionLabels.clone(),
            outputValues, inputLinks, outputLinks);
    }

    private static String featureName(int index) {
        return switch (index) {
            case 1 -> "Bearing"; case 2 -> "Height"; case 3 -> "Range";
            case 4 -> "Obstacle"; case 5 -> "Ground"; case 6 -> "Health";
            case 7 -> "Charge"; case 8 -> "Air"; case 10 -> "Aim";
            case 12 -> "Yaw error"; case 14 -> "Pitch error";
            default -> index >= 48 ? "Mix " + (index - 48) : "State " + index;
        };
    }
    double learn(String state, int action, double reward, String next, boolean terminal, boolean[] allowed, double weight, double gamma) {
        float[] h = hidden(state, input), x = features(state);
        double future = 0;
        if (!terminal) {
            // Select with the online network and evaluate with the lagged network.
            float[] online = hidden(next, input), target = hidden(next, targetInput);
            int best = -1; float bestValue = Float.NEGATIVE_INFINITY;
            for (int a = 0; a < actions; a++) if (allowed == null || allowed[a]) {
                float q = value(online, output[a]);
                if (q > bestValue) { bestValue = q; best = a; }
            }
            future = best < 0 ? 0 : value(target, targetOutput[best]);
        }
        double target = Math.max(-25, Math.min(25, reward + gamma * future));
        double error = target - value(h, output[action]);
        float gradient = (float) (Math.max(-1, Math.min(1, error)) * RATE * weight);
        float[] back = Arrays.copyOf(output[action], HIDDEN);
        for (int j = 0; j < HIDDEN; j++) output[action][j] += gradient * h[j];
        output[action][HIDDEN] += gradient;
        for (int j = 0; j < HIDDEN; j++) {
            float g = gradient * back[j] * (1 - h[j] * h[j]);
            for (int i = 0; i < INPUT; i++) input[j][i] += g * x[i];
            input[j][INPUT] += g;
        }
        if (++steps % 500 == 0) sync();
        return Math.abs(error);
    }
    long steps() { return steps; }
    static Path sidecar(Path model) { return model.resolveSibling(model.getFileName() + ".nn"); }
    void save(Path model) throws IOException {
        Path file = sidecar(model), temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
            out.writeInt(MAGIC); out.writeInt(actions); out.writeLong(steps);
            for (float[] row : input) for (float v : row) out.writeFloat(v);
            for (float[] row : output) for (float v : row) out.writeFloat(v);
        }
        try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
    }
    static NeuralValue load(Path model) throws IOException {
        Path file = sidecar(model); if (!Files.exists(file)) return null;
        var net = new NeuralValue();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != net.actions) throw new IOException("Invalid neural model");
            net.steps = in.readLong(); if (net.steps < 0) throw new IOException("Invalid neural steps");
            for (float[][] matrix : new float[][][] {net.input, net.output})
                for (float[] row : matrix) for (int i = 0; i < row.length; i++) {
                    row[i] = in.readFloat(); if (!Float.isFinite(row[i])) throw new IOException("Invalid neural weights");
                }
        }
        net.sync(); return net;
    }
}
