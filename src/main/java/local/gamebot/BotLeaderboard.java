package local.gamebot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Match-based rankings for bots in registered self-play arenas. */
final class BotLeaderboard {
    static final int MIN_ROUNDS = 5;
    record Entry(String name, int arena, long wins, long losses, long draws, double carrots) {
        long rounds() { return wins + losses + draws; }
        double winRate() { return rounds() == 0 ? 0 : (double) wins / rounds(); }
        boolean ranked() { return rounds() >= MIN_ROUNDS; }
    }

    static List<Entry> from(SelfPlayStatsPayload stats) {
        if (stats == null) return List.of();
        List<Entry> entries = new ArrayList<>();
        for (var a : stats.arenas()) {
            entries.add(new Entry(BotNames.numbered(a.numberA()), a.id(), a.winsA(), a.winsB(), a.draws(), a.totalA()));
            entries.add(new Entry(BotNames.numbered(a.numberB()), a.id(), a.winsB(), a.winsA(), a.draws(), a.totalB()));
        }
        return rank(entries);
    }

    static List<Entry> rank(List<Entry> entries) {
        var sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(Entry::ranked).reversed()
            .thenComparing(Comparator.comparingDouble(Entry::winRate).reversed())
            .thenComparing(Comparator.comparingLong(Entry::wins).reversed())
            .thenComparing(Comparator.comparingDouble(Entry::carrots).reversed())
            .thenComparing(Entry::name));
        return List.copyOf(sorted);
    }
}
