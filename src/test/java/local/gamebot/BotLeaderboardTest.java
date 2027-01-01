package local.gamebot;

import java.util.List;

final class BotLeaderboardTest {
    static void run() {
        var a = new BotLeaderboard.Entry("a", 1, 6, 4, 0, 10);
        var b = new BotLeaderboard.Entry("b", 2, 4, 1, 0, 4);
        var c = new BotLeaderboard.Entry("c", 3, 2, 0, 0, 99);
        var ranked = BotLeaderboard.rank(List.of(c, a, b));
        if (!ranked.equals(List.of(b, a, c)) || c.ranked() || !b.ranked())
            throw new AssertionError("Leaderboard ranking and provisional results");
    }
}
