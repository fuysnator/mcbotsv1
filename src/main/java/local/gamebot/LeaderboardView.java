package local.gamebot;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

import java.util.List;
import java.util.Locale;

/** Scrollable match rankings with a podium for established leaders. */
final class LeaderboardView {
    private static final int[] MEDALS = {0xFFE9BD62, 0xFFBAC9D8, 0xFFCB936C};
    private static final int ROW = 40;
    private double scroll;
    private SelfPlayStatsPayload cached;
    private List<BotLeaderboard.Entry> entries = List.of();

    private void update(SelfPlayStatsPayload data) {
        if (data != cached) { cached = data; entries = BotLeaderboard.from(data); }
    }
    void scroll(double amount) { scroll -= amount * 36; }
    private static String rate(BotLeaderboard.Entry e) { return String.format(Locale.ROOT, "%.1f%%", e.winRate() * 100); }
    private static void text(DrawContext d, TextRenderer f, String s, int x, int y, int c, int width) {
        d.drawTextWithShadow(f, f.trimToWidth(s, Math.max(0, width)), x, y, c);
    }

    void render(DrawContext d, TextRenderer f, SelfPlayStatsPayload data, int l, int r, int height) {
        update(data);
        int ranked = (int) entries.stream().filter(BotLeaderboard.Entry::ranked).count();
        boolean podium = ranked > 0 && r - l >= 330;
        int podiumHeight = podium ? 83 : 0;
        int content = 38 + podiumHeight + entries.size() * ROW;
        int viewport = Math.max(0, height - 34 - 48);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, content - viewport)));
        d.enableScissor(l, 48, r, height - 34);
        int y = 52 - (int) scroll;
        text(d, f, "Bot leaderboard", l + 5, y, 0xFF85E4D4, r - l - 10);
        text(d, f, "Win rate · minimum " + BotLeaderboard.MIN_ROUNDS + " rounds for ranking", l + 5, y + 13, 0xFFA8B6C5, r - l - 10);
        y += 34;
        if (podium) {
            int w = (r - l - 12) / 3;
            for (int i = 0; i < Math.min(3, ranked); i++) {
                var e = entries.get(i);
                int x = l + 3 + i * w, end = x + w - 4;
                d.fill(x, y, end, y + 76, 0xFF202C39);
                d.fill(x, y, end, y + 3, MEDALS[i]);
                d.fill(x + 7, y + 9, x + 24, y + 26, MEDALS[i]);
                text(d, f, "#" + (i + 1), x + 9, y + 13, 0xFF17202A, 16);
                text(d, f, e.name(), x + 7, y + 32, 0xFFE8EEF5, w - 18);
                text(d, f, rate(e) + " win rate", x + 7, y + 45, MEDALS[i], w - 18);
                text(d, f, e.wins() + " wins", x + 7, y + 59, 0xFFA8B6C5, w - 18);
            }
            y += podiumHeight;
        }
        for (int i = 0; i < entries.size(); i++, y += ROW) {
            var e = entries.get(i);
            if (y + ROW < 48 || y >= height - 34) continue;
            d.fill(l + 2, y, r - 2, y + ROW - 3, i % 2 == 0 ? 0xFF202B37 : 0xFF1B2530);
            String rank = e.ranked() ? "#" + (i + 1) : "P";
            int color = i < 3 && e.ranked() ? MEDALS[i] : 0xFF91A4B5;
            text(d, f, rank, l + 8, y + 5, color, 30);
            text(d, f, e.name() + "  ·  Arena " + e.arena(), l + 42, y + 4, 0xFFE5EDF4, r - l - 125);
            text(d, f, e.wins() + "W  " + e.losses() + "L  " + e.draws() + "D  ·  "
                + String.format(Locale.ROOT, "%+.1f carrots", e.carrots()), l + 42, y + 17, 0xFF9BAEBE, r - l - 52);
            text(d, f, e.ranked() ? rate(e) : "Provisional", r - 75, y + 5, color, 70);
            int width = Math.max(0, r - l - 58);
            d.fill(l + 42, y + 30, l + 42 + width, y + 33, 0xFF3B4957);
            d.fill(l + 42, y + 30, l + 42 + (int) (width * e.winRate()), y + 33, color);
        }
        if (entries.isEmpty()) text(d, f, "No arenas registered yet.", l + 5, y + 4, 0xFFE6C47E, r - l - 10);
        d.disableScissor();
    }
}
