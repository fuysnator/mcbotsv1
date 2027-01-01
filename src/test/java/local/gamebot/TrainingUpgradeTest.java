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

        var returns = new DuelReturns(); var learner = new TabularAgent(new Random(5)); learner.setReplayUpdates(0);
        for (int i = 0; i < 4; i++) {
            returns.add(new DuelReturns.Step("h" + i, 0, "b" + i, 0, i + 1,
                "h" + (i + 1), "b" + (i + 1), null, null, i == 3), learner);
            if (i == 1 && learner.updates() != 0) throw new AssertionError("Early return");
            if (i == 2 && learner.updates() != 2) throw new AssertionError("Three-step return");
        }
        if (learner.updates() != 8) throw new AssertionError("Terminal return flush");

        var net = new NeuralValue(); String state = "DUEL,3,1,2,H2";
        float initial = net.predict(state)[0];
        var view = net.view(state, new int[] {0, 1, 2, 3}, new String[] {"A", "B", "C", "D"});
        if (view.inputs().length != NetworkView.INPUTS || view.hiddenIds().length != NetworkView.HIDDEN
            || view.inputLinks().length != NetworkView.INPUTS * NetworkView.HIDDEN
            || view.outputLinks().length != NetworkView.HIDDEN * NetworkView.OUTPUTS
            || Math.abs(view.outputValues()[0] - initial) > 1e-6)
            throw new AssertionError("Network inspector snapshot");
        var hiddenIds = java.util.Arrays.stream(view.hiddenIds()).distinct().count();
        if (hiddenIds != NetworkView.HIDDEN) throw new AssertionError("Duplicate hidden neurons");
        for (int i = 0; i < 500; i++) net.learn(state, 0, 2, state, true, null, 1, .98);
        if (net.predict(state)[0] <= initial + .3f) throw new AssertionError("Neural learning");
        var dir = Files.createTempDirectory("botlearn-upgrades-test");
        try {
            var returnsFile = dir.resolve("returns.tsv"); learner.save(returnsFile);
            String first = Files.readAllLines(returnsFile).stream().filter(s -> s.startsWith("h0\t")).findFirst().orElseThrow();
            double actual = Double.parseDouble(first.split("\t")[1]);
            double gamma = TabularAgent.discount(), expected = .18 * (1 + gamma * 2 + gamma * gamma * 3);
            if (Math.abs(actual - expected) > 1e-9) throw new AssertionError("Discounted return");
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
            curriculum.recordEvaluation(0); curriculum.recordEvaluation(1);
            var report = new Curriculum(file).report();
            if (report.evaluations() != 2 || report.evaluationWins() != .5) throw new AssertionError("Benchmark reporting");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
