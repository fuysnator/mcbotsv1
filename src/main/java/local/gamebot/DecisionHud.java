package local.gamebot;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

import java.util.ArrayDeque;
import java.util.Locale;

public final class DecisionHud {
    private boolean enabled;
    private DecisionPayload latest;
    private final ArrayDeque<Float> rewards = new ArrayDeque<>();
    private final ArrayDeque<Integer> actions = new ArrayDeque<>();

    public void enable(boolean value) {
        enabled = value;
        if (!value) clear();
    }

    public boolean enabled() { return enabled; }

    public void clear() {
        latest = null;
        rewards.clear();
        actions.clear();
    }

    public void accept(DecisionPayload payload) {
        latest = payload;
        rewards.addLast(payload.reward());
        String action = payload.action();
        actions.addLast(action.contains("Hit") ? 0xFFE6A456
            : action.contains("Turn") || action.contains("Look") ? 0xFF849FE8
            : action.equals("Idle") ? 0xFF68727D : 0xFF52C7B8);
        while (rewards.size() > 24) rewards.removeFirst();
        while (actions.size() > 24) actions.removeFirst();
    }

    public void render(DrawContext draw) {
        var client = MinecraftClient.getInstance();
        if (!enabled || client.world == null || client.options.hudHidden) return;
        int width = 216;
        int x = Math.max(2, client.getWindow().getScaledWidth() - width - 5);
        int y = 5;
        var font = client.textRenderer;
        draw.fill(x, y, x + width, y + 173, 0xD0141A22);
        draw.fill(x, y, x + width, y + 2, 0xFF52C7B8);
        draw.drawTextWithShadow(font, "BotLearn  /  Decisions", x + 7, y + 6, 0xFF76E1D2);
        if (latest == null) {
            draw.drawTextWithShadow(font, "Waiting for bot decisions...", x + 7, y + 22, 0xFFBBBBBB);
            return;
        }
        if (latest.state().contains(",AIM,")) {
            boolean aimed = latest.state().contains(",AIM,1");
            draw.drawTextWithShadow(font, aimed ? "Aim: yes" : "Aim: no", x + 160, y + 6, aimed ? 0xFF52C7B8 : 0xFFAAAAAA);
        }
        draw.drawTextWithShadow(font, font.trimToWidth("Action: " + latest.action(), width - 14),
            x + 7, y + 20, 0xFFFFFFFF);
        draw.drawTextWithShadow(font, String.format(Locale.ROOT, "Reward %.2f   Explore %.0f%%",
            latest.reward(), latest.epsilon() * 100), x + 7, y + 32, 0xFFE0E0E0);
        draw.drawTextWithShadow(font, "Q values", x + 7, y + 45, 0xFFAAAAAA);
        float max = 0.001f;
        for (float value : latest.values()) max = Math.max(max, Math.abs(value));
        for (int i = 0; i < DecisionPayload.BARS; i++) {
            int rowY = y + 57 + i * 12;
            String label = font.trimToWidth(latest.labels()[i], 91);
            draw.drawTextWithShadow(font, label, x + 7, rowY, 0xFFE5E5E5);
            int left = x + 103;
            int center = left + 27;
            draw.fill(left, rowY + 2, left + 55, rowY + 7, 0xFF303944);
            int length = Math.round(Math.abs(latest.values()[i]) / max * 26);
            if (latest.values()[i] >= 0) draw.fill(center, rowY + 2, center + length, rowY + 7, 0xFF52C7B8);
            else draw.fill(center - length, rowY + 2, center, rowY + 7, 0xFFDE7777);
            draw.drawTextWithShadow(font, String.format(Locale.ROOT, "%.2f", latest.values()[i]),
                x + 163, rowY, 0xFFCCCCCC);
        }
        draw.drawTextWithShadow(font, "Action history", x + 7, y + 107, 0xFFAAAAAA);
        int actionX = x + 8;
        for (int color : actions) {
            draw.fill(actionX, y + 119, actionX + 6, y + 125, color);
            actionX += 8;
        }
        draw.drawTextWithShadow(font, "Recent rewards", x + 7, y + 129, 0xFFAAAAAA);
        int chartY = y + 151;
        draw.fill(x + 7, chartY, x + width - 7, chartY + 1, 0xFF69717C);
        float peak = 0.1f;
        for (float reward : rewards) peak = Math.max(peak, Math.abs(reward));
        int column = 0;
        for (float reward : rewards) {
            int height = Math.round(Math.abs(reward) / peak * 10);
            int bx = x + 8 + column++ * 8;
            if (reward >= 0) draw.fill(bx, chartY - height, bx + 5, chartY, 0xFF52C7B8);
            else draw.fill(bx, chartY + 1, bx + 5, chartY + 1 + height, 0xFFDE7777);
        }
        draw.drawTextWithShadow(font, "Steps " + latest.steps(), x + 7, y + 162, 0xFFAAAAAA);
    }
}
