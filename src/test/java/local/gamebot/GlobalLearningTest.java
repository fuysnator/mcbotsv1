package local.gamebot;

import java.nio.file.Files;
import java.util.Comparator;
import java.util.Random;

final class GlobalLearningTest {
    static void run() throws Exception {
        var root = Files.createTempDirectory("botlearn-global-test");
        try {
            var saves = Files.createDirectories(root.resolve("saves"));
            var a = Files.createDirectories(saves.resolve("a"));
            var b = Files.createDirectories(saves.resolve("b"));
            var config = root.resolve("config").resolve("botlearn");
            long now = System.currentTimeMillis() / 1000;
            for (var world : new java.nio.file.Path[] {a, b}) {
                var agent = new TabularAgent(new Random(1));
                String state = world.getFileName().toString();
                int action = agent.choose(state, true);
                agent.learn(state, action, 2, state, true);
                agent.save(world.resolve("gamebot-npc-q.tsv"));
                var history = new TrainingHistory(world.resolve("gamebot-training-history.tsv"));
                history.add(now, new NpcBrain.Metrics(10, 3, 5, 2, 10, 1));
                history.checkpoint(now, true);
            }
            var store = GlobalLearning.open(config, a);
            var merged = new TabularAgent(new Random(2));
            merged.load(store.model());
            if (merged.decisions() != 2 || merged.states() != 2
                || store.history().chart(now, 1).stream().mapToLong(TrainingHistory.Point::choices).sum() != 20)
                throw new AssertionError("World learning was not combined");
            var again = GlobalLearning.open(config, b);
            merged.load(again.model());
            if (merged.decisions() != 2
                || again.history().chart(now, 1).stream().mapToLong(TrainingHistory.Point::choices).sum() != 20
                || !Files.exists(a.resolve("gamebot-npc-q.tsv")) || !Files.exists(b.resolve("gamebot-npc-q.tsv")))
                throw new AssertionError("World import repeated or removed original data");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
