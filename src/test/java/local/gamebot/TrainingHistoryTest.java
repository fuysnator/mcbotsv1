package local.gamebot;

import java.nio.file.Files;

final class TrainingHistoryTest {
    static void run() throws Exception {
        var dir = Files.createTempDirectory("botlearn-history-test");
        var file = dir.resolve("history.tsv");
        long now = System.currentTimeMillis() / 1000;
        try {
            var history = new TrainingHistory(file);
            history.add(now - 30, new NpcBrain.Metrics(10, 4.5, 8, 4, 20, 2));
            history.add(now - 7200, new NpcBrain.Metrics(20, -3, 10, 2, 60, 1));
            history.checkpoint(now, true);
            var restored = new TrainingHistory(file);
            var shortRange = restored.chart(now, 1);
            var longRange = restored.chart(now, 8);
            if (shortRange.stream().mapToLong(TrainingHistory.Point::choices).sum() != 10
                || longRange.stream().mapToLong(TrainingHistory.Point::choices).sum() != 30
                || Math.abs(longRange.stream().mapToDouble(TrainingHistory.Point::carrots).sum() - 1.5) > 0.0001)
                throw new AssertionError("Training history persistence and ranges");
        } finally {
            Files.deleteIfExists(file); Files.deleteIfExists(dir.resolve("history.tsv.tmp")); Files.deleteIfExists(dir);
        }
        var allowed = new DuelPolicy().options(3, 5, SwordCycle.Phase.SEEK, false);
        var guided = DuelAim.explorationActions(allowed, new DuelAim.Sample(10, -5, false));
        if (guided == null) throw new AssertionError("No guided look actions");
        for (int i = 0; i < guided.length; i++) if (guided[i]) {
            var a = TabularAgent.ACTIONS.get(i);
            if (!allowed[i] || a.yaw() < 0 || a.pitch() > 0 || (a.yaw() == 0 && a.pitch() == 0))
                throw new AssertionError("Invalid guided look action");
        }
    }
}
