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
    private boolean progress = true;
    private int tabLeft, tabRight;
    private double scroll;
    private static final int CARD = 96;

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
        if (progress) return false;
        scroll -= vertical * 32;
        clamp();
        return true;
    }

    @Override public boolean mouseClicked(Click click, boolean doubled) {
        int x = (int) click.x(), y = (int) click.y();
        if (click.button() == 0 && y >= 9 && y < 28 && x >= tabLeft && x < tabRight) {
            progress = x < tabLeft + 64;
            return true;
        }
        if (progress && click.button() == 0 && chart.click(click, requestHistory)) return true;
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
        d.fill(0, 0, width, height, 0xD0111720);
        int left = Math.max(8, (width - 560) / 2), right = width - left;
        var data = stats.get();
        text(d, "BotLearn  /  Self-play", left, 12, 0xFF76E1D2);
        tabRight = right; tabLeft = right - 128;
        d.fill(tabLeft, 9, tabLeft + 62, 27, progress ? 0xFF28675F : 0xFF303B48);
        d.fill(tabLeft + 64, 9, tabRight, 27, !progress ? 0xFF28675F : 0xFF303B48);
        text(d, "Progress", tabLeft + 5, 13, 0xFFDDDDDD);
        text(d, "Arenas", tabLeft + 69, 13, 0xFFDDDDDD);
        int active = data == null ? 0 : (int) data.arenas().stream().filter(SelfPlayStatsPayload.Row::enabled).count();
        text(d, active + " running arenas", left, 27, 0xFFDDDDDD);
        d.fill(left, 42, right, 44, 0xFF52C7B8);
        d.fill(left, height - 31, right, height - 30, 0xFF394550);
        text(d, (progress ? "All arenas combined" : "Scroll to view arenas") + "  |  " + key.getBoundKeyLocalizedText().getString() + " or Esc to close",
            left, height - 22, 0xFFB8C2CC);
        if (data == null) {
            text(d, ClientPlayNetworking.canSend(SelfPlayRequestPayload.ID)
                ? "Waiting for server statistics..." : "Server lacks the matching BotLearn stats channel.", left, 58, 0xFFE6C47E);
            text(d, "Install the updated mod on the server and client.", left, 73, 0xFFB8C2CC);
            return;
        }
        if (progress) {
            if (!ClientPlayNetworking.canSend(SelfPlayRequestPayload.ID)) {
                text(d, "Update the server to view training history.", left, 58, 0xFFE6C47E);
                return;
            }
            chart.render(d, textRenderer, history.get(), left, right, height, mouseX, mouseY);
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
        d.fill(left, y, right, y + CARD - 5, 0xED202A35);
        int status = a.enabled() ? 0xFF52C7B8 : 0xFF77818C;
        d.fill(left, y, left + 3, y + CARD - 5, status);
        String phase = !a.enabled() ? "stopped" : a.resetting() ? "resetting" : "fighting";
        text(d, "Arena #" + a.id() + "  ·  " + phase + "  ·  " + a.rounds() + " rounds", left + 9, y + 5, status);
        text(d, a.winsA() + " / " + a.winsB() + " wins  ·  " + a.draws() + " draws", left + 9, y + 18, 0xFFDDDDDD);
        long total = a.winsA() + a.winsB() + a.draws();
        int bar = right - left - 18;
        d.fill(left + 9, y + 30, right - 9, y + 34, 0xFF46515D);
        if (total > 0) {
            int wa = (int) (bar * (double) a.winsA() / total);
            int wb = (int) (bar * (double) a.winsB() / total);
            d.fill(left + 9, y + 30, left + 9 + wa, y + 34, 0xFF52C7B8);
            d.fill(right - 9 - wb, y + 30, right - 9, y + 34, 0xFF849FE8);
        }
        String[] names = { BotNames.numbered(a.numberA()), BotNames.numbered(a.numberB()) };
        String first = names[0] + "  |  " + points(a.totalA()) + " carrots  |  last " + points(a.lastA());
        String second = names[1] + "  |  " + points(a.totalB()) + " carrots  |  last " + points(a.lastB());
        text(d, textRenderer.trimToWidth(first, bar), left + 9, y + 39, 0xFF79DFD1);
        text(d, textRenderer.trimToWidth(second, bar), left + 9, y + 51, 0xFF9FB2F1);
        text(d, "Combo " + a.comboA() + " / " + a.comboB() + "  ·  Best " + a.bestA() + " / " + a.bestB(),
            left + 9, y + 65, 0xFFE6C47E);
        String location = a.dimension() + "  (" + a.x() + ", " + a.y() + ", " + a.z() + ")";
        text(d, textRenderer.trimToWidth(location, bar), left + 9, y + 77, 0xFF9BA8B4);
    }
}
