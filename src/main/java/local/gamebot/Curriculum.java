package local.gamebot;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Properties;
import java.util.Random;

/** Profile-specific curriculum, checkpoint opponents and measured training skills. */
final class Curriculum {
    static final String[] STAGES = {"Stationary", "Moving", "Saved opponent", "Self-play"};
    record Report(int stage, long rounds, double wins, SkillScores.Snapshot skills, long evaluations, double evaluationWins) {}
    private final Path directory, file;
    private int stage, window, windowWins, nextCheckpoint;
    private long rounds, wins;
    private long evaluations, evaluationWins;
    private int benchmark = -1;
    private SkillScores.Snapshot skills = new SkillScores.Snapshot(0, 0, 0, 0, 0);
    private final ArrayList<Integer> checkpoints = new ArrayList<>();
    private final java.util.Map<Integer, TabularAgent> cached = new java.util.HashMap<>();
    private final java.util.Map<Integer, Boolean> modes = new java.util.HashMap<>();

    Curriculum(Path model) {
        directory = model.resolveSibling("checkpoints");
        file = model.resolveSibling("curriculum.properties");
        if (!Files.exists(file)) return;
        try (var in = Files.newInputStream(file)) {
            Properties p = new Properties(); p.load(in);
            stage = Math.max(0, Math.min(3, Integer.parseInt(p.getProperty("stage", "0"))));
            window = Integer.parseInt(p.getProperty("window", "0")); windowWins = Integer.parseInt(p.getProperty("windowWins", "0"));
            nextCheckpoint = Integer.parseInt(p.getProperty("next", "0"));
            rounds = Long.parseLong(p.getProperty("rounds", "0")); wins = Long.parseLong(p.getProperty("wins", "0"));
            evaluations = num(p, "evaluations"); evaluationWins = num(p, "evaluationWins");
            benchmark = Integer.parseInt(p.getProperty("benchmark", "-1"));
            skills = new SkillScores.Snapshot(num(p, "visible"), num(p, "aimed"), num(p, "movement"), num(p, "attempts"), num(p, "charged"));
            for (String id : p.getProperty("checkpoints", "").split(",")) if (!id.isEmpty()) checkpoints.add(Integer.parseInt(id));
            for (String id : p.getProperty("neuralCheckpoints", "").split(",")) if (!id.isEmpty()) modes.put(Integer.parseInt(id), true);
            if (benchmark < 0 && !checkpoints.isEmpty()) benchmark = checkpoints.get(0);
        } catch (IOException | RuntimeException e) { System.err.println("[BotLearn] Could not read curriculum: " + e); }
    }
    private static long num(Properties p, String key) { return Long.parseLong(p.getProperty(key, "0")); }
    int stage() { return stage; }
    Report report() { return new Report(stage, rounds, rounds == 0 ? 0 : (double) wins / rounds, skills,
        evaluations, evaluations == 0 ? 0 : (double) evaluationWins / evaluations); }

    void recordEvaluation(int result) {
        evaluations++; if (result == 0) evaluationWins++;
        try { save(); } catch (IOException e) { System.err.println("[BotLearn] Could not save evaluation: " + e); }
    }

    void record(int result, SkillScores.Snapshot sample, NpcBrain policy, boolean automatic) {
        rounds++; if (result == 0) wins++; skills = skills.plus(sample);
        if (automatic) { window++; if (result == 0) windowWins++; }
        int old = stage;
        if (automatic && window >= 12) {
            if (stage < 3 && windowWins >= Math.ceil(window * .65)) stage++;
            else if (stage > 0 && stage < 3 && window >= 20 && windowWins < window * .25) stage--;
            if (stage != old || window >= 24) { window = 0; windowWins = 0; }
        }
        if (stage != old || rounds % 20 == 0) {
            try {
                if (automatic && stage >= 2 && (stage != old || (window > 0 && (double) windowWins / window >= .6))) checkpoint(policy);
                save();
            }
            catch (IOException e) { System.err.println("[BotLearn] Could not save curriculum: " + e); }
        }
    }
    private Path checkpointPath(int id) { return directory.resolve("checkpoint-" + id + ".tsv"); }
    private void checkpoint(NpcBrain policy) throws IOException {
        Files.createDirectories(directory);
        int id = nextCheckpoint++;
        policy.saveCheckpoint(checkpointPath(id));
        modes.put(id, policy.neuralEnabled());
        if (benchmark < 0) benchmark = id;
        checkpoints.add(id);
        if (checkpoints.size() > 4) {
            int removed = checkpoints.remove(0);
            if (removed != benchmark) { cached.remove(removed); modes.remove(removed); }
        }
    }
    TabularAgent opponent(NpcBrain policy, long seed) {
        try {
            if (checkpoints.isEmpty()) { checkpoint(policy); save(); }
            int id = checkpoints.get(Math.floorMod(seed, checkpoints.size()));
            return loadOpponent(id);
        } catch (IOException e) { System.err.println("[BotLearn] Could not load checkpoint opponent: " + e); return null; }
    }
    TabularAgent benchmark() {
        if (benchmark < 0) return null;
        try { return loadOpponent(benchmark); }
        catch (IOException e) { System.err.println("[BotLearn] Could not load benchmark: " + e); return null; }
    }
    private TabularAgent loadOpponent(int id) throws IOException {
        TabularAgent agent = cached.get(id);
        if (agent == null) {
            if (!Files.exists(checkpointPath(id))) throw new IOException("Checkpoint missing");
            agent = new TabularAgent(new Random(id)); agent.load(checkpointPath(id));
            agent.setNeuralEnabled(modes.getOrDefault(id, Files.exists(NeuralValue.sidecar(checkpointPath(id)))));
            cached.put(id, agent);
        }
        return agent;
    }
    void save() throws IOException {
        Files.createDirectories(file.getParent());
        Properties p = new Properties();
        p.setProperty("stage", "" + stage); p.setProperty("window", "" + window); p.setProperty("windowWins", "" + windowWins);
        p.setProperty("next", "" + nextCheckpoint); p.setProperty("rounds", "" + rounds); p.setProperty("wins", "" + wins);
        p.setProperty("visible", "" + skills.visible()); p.setProperty("aimed", "" + skills.aimed());
        p.setProperty("movement", "" + skills.movement()); p.setProperty("attempts", "" + skills.attempts()); p.setProperty("charged", "" + skills.charged());
        p.setProperty("checkpoints", String.join(",", checkpoints.stream().map(Object::toString).toList()));
        p.setProperty("benchmark", "" + benchmark); p.setProperty("evaluations", "" + evaluations); p.setProperty("evaluationWins", "" + evaluationWins);
        p.setProperty("neuralCheckpoints", String.join(",", modes.entrySet().stream().filter(java.util.Map.Entry::getValue)
            .map(e -> e.getKey().toString()).toList()));
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(temp)) { p.store(out, "BotLearn curriculum"); }
        try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
    }
}
