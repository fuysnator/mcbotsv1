package local.gamebot;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayDeque;
import java.util.Locale;

public final class DecisionHud {
    private boolean enabled;
    private DecisionPayload latest;
    private final ArrayDeque<Float> rewards = new ArrayDeque<>();

    public void enable(boolean value) {
        enabled = value;
        if (!value) clear();
    }

    public boolean enabled() { return enabled; }
    DecisionPayload latest() { return latest; }

    public void clear() {
        latest = null;
        rewards.clear();
    }

    public void accept(DecisionPayload payload) {
        latest = payload;
        rewards.addLast(payload.reward());
        while (rewards.size() > 40) rewards.removeFirst();
    }

    void chart(DrawContext d, int x, int y, int w, int h) {
        d.fill(x, y, x + w, y + h, 0xFF18222D);
        int mid = y + h / 2;
        d.fill(x, mid, x + w, mid + 1, 0xFF405062);
        float peak = .1f;
        for (float r : rewards) peak = Math.max(peak, Math.abs(r));
        int i = 0, count = Math.max(1, rewards.size());
        for (float r : rewards) {
            int left = x + i * w / count, right = x + (i + 1) * w / count;
            int length = Math.round(Math.abs(r) / peak * Math.max(1, h / 2 - 1));
            if (r > 0) d.fill(left, mid - length, Math.max(left + 1, right - 1), mid, 0xFF52C7B8);
            if (r < 0) d.fill(left, mid + 1, Math.max(left + 1, right - 1), mid + 1 + length, 0xFFE87991);
            i++;
        }
    }

    public void render(DrawContext d) {
        var client = MinecraftClient.getInstance();
        if (!enabled || client.world == null || client.options.hudHidden) return;
        int w = Math.min(244, client.getWindow().getScaledWidth() - 10);
        if (w < 120) return;
        int x = client.getWindow().getScaledWidth() - w - 5, y = 5, h = latest == null ? 36 : 148;
        TextRenderer font = client.textRenderer;
        d.fill(x, y, x + w, y + h, 0xE0141C26);
        d.fill(x, y, x + w, y + 2, 0xFF52C7B8);
        d.drawTextWithShadow(font, "BotLearn  /  Decisions", x + 8, y + 7, 0xFF76E1D2);
        if (latest == null) {
            d.drawTextWithShadow(font, "Waiting for decisions...", x + 8, y + 22, 0xFFB8C6D3);
            return;
        }
        d.drawTextWithShadow(font, font.trimToWidth(latest.action(), w - 16), x + 8, y + 21, 0xFFE8EEF5);
        d.fill(x + 8, y + 34, x + w - 8, y + 35, 0xFF354454);
        if (latest.network() != null) {
            d.drawTextWithShadow(font, "Body network  ·  inputs → hidden → Q", x + 8, y + 39, 0xFF9BAEBF);
            NeuralDiagram.render(d, font, latest.network(), x + 8, y + 51, w - 16, 48, true, -1, -1);
        } else {
            d.drawTextWithShadow(font, "Action values  ·  tabular policy", x + 8, y + 39, 0xFF9BAEBF);
            for (int i = 0; i < DecisionPayload.BARS; i++) {
                int row = y + 50 + i * 12;
                d.drawTextWithShadow(font, font.trimToWidth(latest.labels()[i], w - 65), x + 8, row, 0xFFD8E1EA);
                d.drawTextWithShadow(font, String.format(Locale.ROOT, "%.2f", latest.values()[i]), x + w - 48, row, 0xFF76E1D2);
            }
        }
        d.drawTextWithShadow(font, String.format(Locale.ROOT, "Reward %+.2f  ·  Explore %.0f%%", latest.reward(), latest.epsilon() * 100),
            x + 8, y + 101, 0xFFD8E1EA);
        chart(d, x + 8, y + 114, w - 16, 17);
        d.drawTextWithShadow(font, "F9  ·  Inspect network", x + 8, y + 135, 0xFF9BAEBF);
    }
}
