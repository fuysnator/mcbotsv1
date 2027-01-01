package local.gamebot;

import java.nio.file.Files;
import java.util.Comparator;
import java.util.Random;
import java.util.UUID;

final class TrainingUpgradeTest {
    static void run() throws Exception {
        var replay = new PriorityReplay<String>(4);
        replay.add("low", 0); replay.add("high", 0);
        replay.update(0, 0); replay.update(1, 100);
        int high = 0; var random = new Random(7);
        for (int i = 0; i < 1000; i++) if (replay.sample(random).value().equals("high")) high++;
        if (high < 850) throw new AssertionError("Prioritized replay");

        var memory = new OpponentMemory(); var id = UUID.randomUUID();
        memory.observe(id, 1, 0, 0); memory.observe(id, 2, .4, 0);
        if (memory.leadX() <= 0 || !memory.bands().startsWith("1,")) throw new AssertionError("Motion prediction");
        memory.observe(UUID.randomUUID(), 3, 10, 10);
        if (memory.leadX() != 0) throw new AssertionError("Target memory reset");

        var net = new NeuralValue(); String state = "DUEL,3,1,2,H2";
        float initial = net.predict(state)[0];
        for (int i = 0; i < 500; i++) net.learn(state, 0, 2, state, true, null, 1, .98);
        if (net.predict(state)[0] <= initial + .3f) throw new AssertionError("Neural learning");
        var dir = Files.createTempDirectory("botlearn-upgrades-test");
        try {
            var file = dir.resolve("model.tsv"); net.save(file);
            var loaded = NeuralValue.load(file);
            if (loaded.steps() != 500 || Math.abs(loaded.predict(state)[0] - net.predict(state)[0]) > 1e-6)
                throw new AssertionError("Neural persistence");
            var agent = new TabularAgent(new Random(3));
            agent.setNeuralEnabled(true);
            int action = agent.choose(state, true, true);
            agent.learn(state, action, 1, state, true);
            if (agent.states() != 0) throw new AssertionError("Neural mode grew the Q table");
            var saved = dir.resolve("agent.tsv"); agent.save(saved);
            var restored = new TabularAgent(new Random(4)); restored.load(saved); restored.setNeuralEnabled(true);
            if (restored.decisions() != 1) throw new AssertionError("Neural agent restore");
            var curriculum = new Curriculum(file);
            for (int i = 0; i < 12; i++) curriculum.record(0, new SkillScores.Snapshot(10, 5, 6, 2, 1), null, true);
            if (curriculum.stage() != 1 || curriculum.report().skills().aim() != .5)
                throw new AssertionError("Curriculum progression");
            if (new Curriculum(file).stage() != 1) throw new AssertionError("Curriculum persistence");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
