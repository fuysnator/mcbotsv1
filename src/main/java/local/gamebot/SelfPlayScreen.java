package local.gamebot;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.util.Locale;
import java.util.function.Supplier;
import java.util.function.IntConsumer;

/** Live, scrollable self-play statistics. Opening it does not pause the world. */
final class SelfPlayScreen extends Screen {
    private final Supplier<SelfPlayStatsPayload> stats;
    private final KeyBinding key;
    private final Supplier<SelfPlayHistoryPayload> history;
    private final IntConsumer requestHistory;
    private final TrainingChart chart = new TrainingChart();
    private final LeaderboardView leaderboard = new LeaderboardView();
    private int page;
    private int tabLeft, tabRight;
    private double scroll;
    private static final int CARD = 112;
    private static final int TEAL = 0xFF52C7B8, BLUE = 0xFF849FE8;

    SelfPlayScreen(Supplier<SelfPlayStatsPayload> stats, KeyBinding key,
                   Supplier<SelfPlayHistoryPayload> history, IntConsumer requestHistory) {
        super(Text.literal("BotLearn self-play"));
        this.stats = stats; this.key = key;
        this.history = history; this.requestHistory = requestHistory;
    }

    @Override public boolean shouldPause() { return false; }

    @Override public boolean keyPressed(KeyInput input) {
        if (key.matchesKey(input)) { close(); return true; }
        return super.keyPressed(input);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (page == 0) return false;
        if (page == 2) { leaderboard.scroll(vertical); return true; }
        scroll -= vertical * 32;
        clamp();
        return true;
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        int x = (int) click.x(), y = (int) click.y();
        if (click.button() == 0 && y >= 9 && y < 28 && x >= tabLeft && x < tabRight) {
            page = Math.min(2, (x - tabLeft) / 68);
            return true;
        }
        if (page == 0 && click.button() == 0 && chart.click(click, requestHistory)) return true;
        return super.mouseClicked(click, doubled);
    }

    @Override public void removed() {
        requestHistory.accept(0);
        super.removed();
    }

    private void clamp() {
        int count = stats.get() == null ? 0 : stats.get().arenas().size();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, count * CARD - (height - 82))));
    }

    private void text(DrawContext d, String s, int x, int y, int color) {
        d.drawTextWithShadow(textRenderer, s, x, y, color);
    }
    private static String points(double n) { return String.format(Locale.ROOT, "%+.2f", n); }

    @Override public void render(DrawContext d, int mouseX, int mouseY, float delta) {
        d.fill(0, 0, width, height, 0xF0101721);
        int left = Math.max(8, (width - 560) / 2), right = width - left;
        var data = stats.get();
        d.fill(0, 0, width, 3, TEAL);
        text(d, width < 430 ? "BotLearn" : "BotLearn  /  Self-play", left, 10, 0xFF76E1D2);
        tabRight = right; tabLeft = right - 204;
        String[] tabs = {"Progress", "Arenas", "Leaders"};
        for (int i = 0; i < tabs.length; i++) {
            int x = tabLeft + i * 68;
            d.fill(x, 9, x + 65, 27, page == i ? 0xFF28675F : 0xFF26323F);
            if (page == i) d.fill(x, 25, x + 65, 27, TEAL);
            text(d, tabs[i], x + 6, 13, page == i ? 0xFF9EF1E2 : 0xFFB7C5D2);
        }
        int active = data == null ? 0 : (int) data.arenas().stream().filter(SelfPlayStatsPayload.Row::enabled).count();
        text(d, active + " running arenas", left, 27, 0xFFDDDDDD);
        d.fill(left, 42, right, 44, 0xFF52C7B8);
        d.fill(left, height - 31, right, height - 30, 0xFF394550);
        text(d, (page == 0 ? "All arenas combined" : page == 1 ? "Scroll to view arenas" : "Scroll to view rankings")
            + "  |  " + key.getBoundKeyLocalizedText().getString() + " or Esc to close",
            left, height - 22, 0xFFB8C2CC);
        if (data == null) {
            text(d, ClientPlayNetworking.canSend(SelfPlayRequestPayload.ID)
                ? "Waiting for server statistics..." : "Server lacks the matching BotLearn stats channel.", left, 58, 0xFFE6C47E);
            text(d, "Install the updated mod on the server and client.", left, 73, 0xFFB8C2CC);
            return;
        }
        if (page == 0) {
            if (!ClientPlayNetworking.canSend(SelfPlayRequestPayload.ID)) {
                text(d, "Update the server to view training history.", left, 58, 0xFFE6C47E);
                return;
            }
            chart.render(d, textRenderer, history.get(), left, right, height, mouseX, mouseY);
            return;
        }
        if (page == 2) {
            leaderboard.render(d, textRenderer, data, left, right, height);
            return;
        }
        if (!data.running()) {
            text(d, "No self-play arenas are running.", left, 58, 0xFFE6C47E);
            text(d, "Use /botlearn create 1v1 or /botlearn selfplay start all.", left, 73, 0xFFB8C2CC);
        }
        int top = data.running() ? 48 : 92;
        clamp();
        d.enableScissor(left, top, right, height - 34);
        int y = top + 2 - (int) scroll;
        for (var a : data.arenas()) {
            if (y + CARD >= 48 && y < height - 34) card(d, a, left, right, y);
            y += CARD;
        }
        d.disableScissor();
    }

    private void card(DrawContext d, SelfPlayStatsPayload.Row a, int left, int right, int y) {
        d.fill(left, y, right, y + CARD - 5, 0xFF1B2531);
        d.fill(left, y + CARD - 6, right, y + CARD - 5, 0xFF354454);
        int status = a.enabled() ? 0xFF52C7B8 : 0xFF77818C;
        d.fill(left, y, left + 3, y + CARD - 5, status);
        String phase = !a.enabled() ? "stopped" : a.resetting() ? "resetting" : "fighting";
        text(d, "Arena #" + a.id() + "  ·  " + a.rounds() + " rounds", left + 10, y + 6, 0xFFE8EEF5);
        text(d, phase, right - 58, y + 6, status);
        d.fill(left + 10, y + 21, right - 10, y + 22, 0xFF354454);
        int half = (right - left - 26) / 2;
        botPanel(d, left + 10, y + 27, half - 5, BotNames.numbered(a.numberA()),
            a.totalA(), a.lastA(), a.winsA(), a.winsB(), a.draws(), a.comboA(), a.bestA(), TEAL);
        botPanel(d, left + 15 + half, y + 27, half - 5, BotNames.numbered(a.numberB()),
            a.totalB(), a.lastB(), a.winsB(), a.winsA(), a.draws(), a.comboB(), a.bestB(), BLUE);
        String location = a.dimension() + "  (" + a.x() + ", " + a.y() + ", " + a.z() + ")";
        text(d, textRenderer.trimToWidth(location, right - left - 20), left + 10, y + 94, 0xFF9BA8B4);
    }

    private void botPanel(DrawContext d, int x, int y, int w, String name, double total, double last,
                          long wins, long losses, long draws, int combo, int best, int color) {
        text(d, textRenderer.trimToWidth(name, w), x, y, color);
        text(d, textRenderer.trimToWidth(points(total) + " carrots", w), x, y + 13, 0xFFE2E9F0);
        text(d, textRenderer.trimToWidth(wins + "W  " + losses + "L  " + draws + "D  ·  " + points(last) + " last", w),
            x, y + 26, 0xFFA8B6C5);
        d.fill(x, y + 39, x + w, y + 42, 0xFF354454);
        long games = wins + losses + draws;
        if (games > 0) d.fill(x, y + 39, x + (int) (w * (double) wins / games), y + 42, color);
        text(d, "Combo " + combo + "  ·  Best " + best, x, y + 46, 0xFFE6C47E);
    }
}
