package local.gamebot;

import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.text.Text;

import java.util.Locale;

/** Expanded inspector for the most recent decision snapshot. */
final class DecisionScreen extends Screen {
    private static final int BG = 0xF0101721, PANEL = 0xFF202C39, LINE = 0xFF354454;
    private static final int TEAL = 0xFF52C7B8, TEXT = 0xFFE8EEF5, MUTED = 0xFFA8B6C5;
    private final DecisionHud hud;
    private final KeyBinding key;
    private boolean look;
    private int scroll, tabX, tabY, panelWidth;

    DecisionScreen(DecisionHud hud, KeyBinding key) {
        super(Text.literal("BotLearn decisions"));
        this.hud = hud; this.key = key;
    }

    @Override public boolean shouldPause() { return false; }
    @Override public boolean keyPressed(KeyInput input) {
        if (key.matchesKey(input)) { close(); return true; }
        return super.keyPressed(input);
    }
    @Override public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() == 0 && click.y() >= tabY && click.y() < tabY + 20
            && click.x() >= tabX && click.x() < tabX + 140) {
            look = click.x() >= tabX + 70;
            return true;
        }
        return super.mouseClicked(click, doubled);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        scroll = Math.max(0, Math.min(Math.max(0, 451 - height), scroll - (int) (vertical * 24)));
        return true;
    }
    private void text(DrawContext d, String s, int x, int y, int color) {
        d.drawTextWithShadow(textRenderer, s, x, y, color);
    }
    private void tab(DrawContext d, String s, int x, int y, boolean active) {
        d.fill(x, y, x + 67, y + 20, active ? 0xFF28675F : LINE);
        text(d, s, x + 8, y + 6, active ? TEAL : TEXT);
    }
    @Override public void render(DrawContext d, int mouseX, int mouseY, float delta) {
        d.fill(0, 0, width, height, BG);
        int left = Math.max(6, (width - 700) / 2), right = width - left;
        panelWidth = right - left;
        d.fill(0, 0, width, 3, TEAL);
        text(d, "BotLearn  /  Decision inspector", left, 10, TEAL);
        text(d, "Latest policy snapshot", left, 24, MUTED);
        d.fill(left, 39, right, 40, LINE);
        d.enableScissor(left, 42, right, height - 23);
        int y = 46 - scroll;
        var data = hud.latest();
        if (data == null) {
            text(d, "Waiting for decisions", left + 6, y + 8, TEXT);
            text(d, "Start a bot or enable /botlearn hud on on the server.", left + 6, y + 24, MUTED);
        } else {
            d.fill(left, y, right, y + 39, PANEL);
            text(d, textRenderer.trimToWidth("Action  /  " + data.action(), panelWidth - 16), left + 8, y + 6, TEXT);
            text(d, String.format(Locale.ROOT, "Reward %+.2f    Explore %.0f%%    Choices %d",
                data.reward(), data.epsilon() * 100, data.steps()), left + 8, y + 22, MUTED);
            y += 46;
            d.fill(left, y, right, y + 20, PANEL);
            text(d, "Policy network", left + 8, y + 6, TEXT);
            tabX = right - 145; tabY = y;
            tab(d, "Body", tabX, y, !look);
            tab(d, "Look", tabX + 70, y, look);
            y += 24;
            NetworkView view = look ? data.lookNetwork() : data.network();
            int graphH = 146;
            d.fill(left, y, right, y + graphH + 31, PANEL);
            text(d, "Inputs", left + 8, y + 5, TEAL);
            text(d, "Hidden", left + panelWidth / 2 - 18, y + 5, 0xFF849FE8);
            text(d, "Actions / Q", left + (int) (panelWidth * .75), y + 5, 0xFFE6C47E);
            if (view == null) {
                text(d, "No neural forward pass for this decision.", left + 8, y + 32, MUTED);
                text(d, "Enable Neural in profile settings to inspect the network.", left + 8, y + 48, MUTED);
            } else {
                String hover = NeuralDiagram.render(d, textRenderer, view, left + 8, y + 18, panelWidth - 16,
                    graphH, false, mouseX, mouseY);
                text(d, textRenderer.trimToWidth(hover != null ? hover :
                    "Green: positive  ·  Pink: negative  ·  Strongest contributions shown", panelWidth - 16),
                    left + 8, y + graphH + 19, MUTED);
            }
            y += graphH + 37;
            d.fill(left, y, right, y + 85, PANEL);
            text(d, "Body action values", left + 8, y + 5, TEXT);
            float peak = .001f;
            for (float v : data.values()) peak = Math.max(peak, Math.abs(v));
            for (int i = 0; i < DecisionPayload.BARS; i++) {
                int row = y + 18 + i * 15, bar = left + panelWidth / 2, span = Math.max(8, (right - bar - 55) / 2);
                text(d, textRenderer.trimToWidth(data.labels()[i], Math.max(12, bar - left - 12)), left + 8, row, MUTED);
                int center = bar + span, length = Math.round(Math.abs(data.values()[i]) / peak * span);
                d.fill(bar, row + 4, bar + span * 2, row + 8, LINE);
                if (data.values()[i] >= 0) d.fill(center, row + 4, center + length, row + 8, TEAL);
                else d.fill(center - length, row + 4, center, row + 8, 0xFFE87991);
                text(d, String.format(Locale.ROOT, "%+.2f", data.values()[i]), right - 46, row, TEXT);
            }
            y += 91;
            d.fill(left, y, right, y + 38, PANEL);
            text(d, "Recent rewards", left + 8, y + 5, TEXT);
            hud.chart(d, left + 8, y + 18, panelWidth - 16, 15);
        }
        d.disableScissor();
        text(d, textRenderer.trimToWidth(key.getBoundKeyLocalizedText().getString() + " or Esc to close  ·  Scroll for details", panelWidth),
            left, height - 16, MUTED);
    }
}
