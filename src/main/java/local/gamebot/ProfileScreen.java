package local.gamebot;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import java.util.function.Consumer;

/** Server-owned learning profiles and their training settings. */
final class ProfileScreen extends Screen {
    private static final int BG = 0xF0101721, PANEL = 0xFF202C39, MUTED = 0xFFA8B6C5;
    private static final int TEAL = 0xFF52C7B8, WHITE = 0xFFE8EEF5, DARK = 0xFF354454;
    private ProfilePayload data;
    private final Consumer<ProfileRequest> localRequest;
    private TextFieldWidget name;
    private int page, scroll;
    private boolean training;
    private final int[] values = new int[6];
    private String message = "";
    private final String[] labels = {"Replay updates", "Exploration", "Aim assist", "Smoothing", "Round delay", "Timeout"};
    private final int[] min = {0, -1, 0, 0, 0, 0}, max = {16, 100, 100, 100, 30, 1800};

    ProfileScreen(ProfilePayload data) { this(data, null); }
    ProfileScreen(ProfilePayload data, Consumer<ProfileRequest> localRequest) {
        super(Text.literal("BotLearn profiles")); this.localRequest = localRequest; update(data);
    }
    void update(ProfilePayload p) {
        data = p; training = p.training();
        values[0] = p.replay(); values[1] = p.explore(); values[2] = p.aim();
        values[3] = p.smooth(); values[4] = p.delay(); values[5] = p.timeout();
        message = p.message();
        if (name != null && message.startsWith("Active profile:")) name.setText("");
    }
    private int left() { return Math.max(8, (width - 560) / 2); }
    private int right() { return width - left(); }
    private int rowHeight() { return Math.max(15, Math.min(26, (height - 100) / 7)); }
    private int fieldWidth() { return Math.max(60, right() - left() - 88); }

    @Override protected void init() {
        name = new TextFieldWidget(textRenderer, left(), height - 49, fieldWidth(), 20, Text.literal("New profile name"));
        name.setMaxLength(24); name.setVisible(page == 0);
        addDrawableChild(name);
    }
    @Override public boolean shouldPause() { return false; }
    private void text(DrawContext d, String s, int x, int y, int color) { d.drawTextWithShadow(textRenderer, s, x, y, color); }
    private void button(DrawContext d, String s, int x, int y, int w, boolean selected) {
        d.fill(x, y, x + w, y + 20, selected ? 0xFF28675F : DARK);
        text(d, s, x + 5, y + 6, selected ? TEAL : WHITE);
    }
    private String value(int i) {
        if (i == 1 && values[i] < 0) return "Auto";
        return values[i] + (i == 4 || i == 5 ? "s" : i == 1 || i == 2 || i == 3 ? "%" : "");
    }
    @Override public void render(DrawContext d, int mouseX, int mouseY, float delta) {
        int l = left(), r = right();
        d.fill(0, 0, width, height, BG); d.fill(0, 0, width, 3, TEAL);
        text(d, localRequest == null ? "BotLearn" : "Local", l, 10, TEAL);
        button(d, "Profiles", r - 144, 7, 70, page == 0);
        button(d, "Settings", r - 70, 7, 70, page == 1);
        text(d, "Active profile  /  " + data.active(), l, 32, WHITE);
        d.fill(l, 46, r, 47, TEAL);
        d.fill(l, height - 24, r, height - 23, DARK);
        text(d, textRenderer.trimToWidth(message.isEmpty() ? "Click sliders or scroll for fine changes  ·  Esc to close" : message, r - l), l, height - 17, MUTED);
        if (page == 0) {
            int bottom = height - 65;
            clampScroll();
            d.enableScissor(l, 52, r, bottom);
            int y = 54 - scroll;
            for (String id : data.names()) {
                boolean active = id.equals(data.active());
                d.fill(l, y, r, y + 22, PANEL);
                if (active) d.fill(l, y, l + 3, y + 22, TEAL);
                text(d, id, l + 9, y + 7, active ? TEAL : WHITE);
                button(d, active ? "Active" : "Select", r - 59, y + 1, 57, active);
                y += 25;
            }
            d.disableScissor();
            button(d, "Create", r - 70, height - 49, 70, false);
        } else {
            int h = rowHeight(), y = 53;
            text(d, "Learning", l + 4, y + 5, WHITE);
            button(d, training ? "On" : "Off", r - 48, y, 48, training);
            for (int i = 0; i < (localRequest == null ? values.length : 4); i++) {
                y += h;
                d.fill(l, y, r, y + h - 1, PANEL);
                text(d, labels[i], l + 4, y + 5, WHITE);
                int start = l + 96, end = r - 70, mid = y + h / 2;
                d.fill(start, mid - 2, end, mid + 2, DARK);
                int pos = start + (int) ((long) (end - start) * (values[i] - min[i]) / (max[i] - min[i]));
                d.fill(start, mid - 2, pos, mid + 2, TEAL); d.fill(pos - 2, mid - 5, pos + 3, mid + 5, TEAL);
                text(d, value(i), r - 63, y + 5, MUTED);
            }
            button(d, "Apply", r - 70, height - 45, 70, true);
            button(d, "Reload", r - 145, height - 45, 70, false);
        }
        super.render(d, mouseX, mouseY, delta);
    }
    private void clampScroll() {
        scroll = Math.max(0, Math.min(scroll, Math.max(0, data.names().size() * 25 + 4 - (height - 117))));
    }
    private void send(String action, String id) {
        var request = new ProfileRequest(action, id, training, values[0], values[1], values[2], values[3], values[4], values[5]);
        if (localRequest != null) { localRequest.accept(request); return; }
        if (!ClientPlayNetworking.canSend(ProfileRequest.ID)) { message = "Server does not support profiles."; return; }
        ClientPlayNetworking.send(request);
        message = "Waiting for server...";
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (page == 1) {
            int i = ((int) y - 53) / rowHeight() - 1;
            if (y >= 53 + rowHeight() && i >= 0 && i < (localRequest == null ? 6 : 4) && x >= left() && x < right()) {
                values[i] = Math.max(min[i], Math.min(max[i], values[i] + (int) Math.signum(vertical)));
                return true;
            }
            return super.mouseScrolled(x, y, horizontal, vertical);
        }
        scroll -= (int) Math.round(vertical * 25); clampScroll(); return true;
    }
    @Override public boolean mouseClicked(Click click, boolean doubled) {
        int x = (int) click.x(), y = (int) click.y(), l = left(), r = right();
        if (click.button() != 0) return super.mouseClicked(click, doubled);
        if (y >= 7 && y < 27 && x >= r - 144 && x < r) {
            page = x < r - 74 ? 0 : 1; name.setVisible(page == 0); name.setFocused(false);
            return true;
        }
        if (page == 0) {
            if (y >= height - 49 && y < height - 29 && x >= r - 70 && x < r) {
                String id = name.getText().trim();
                if (!id.matches("[A-Za-z0-9_-]{1,24}")) message = "Use 1–24 letters, numbers, underscores or hyphens.";
                else send("create", id);
                return true;
            }
            if (y >= 52 && y < height - 65 && x >= l && x < r) {
                int index = (y - 54 + scroll) / 25;
                if (index >= 0 && index < data.names().size()) { send("select", data.names().get(index)); return true; }
            }
        } else {
            if (y >= 53 && y < 53 + rowHeight() && x >= r - 60 && x < r) { training = !training; return true; }
            if (y >= height - 45 && y < height - 25 && x >= r - 145 && x < r) {
                if (x >= r - 70) send("apply", data.active()); else send("refresh", "");
                return true;
            }
            int i = (y - 53) / rowHeight() - 1;
            int start = l + 96, end = r - 70;
            if (y >= 53 + rowHeight() && i >= 0 && i < (localRequest == null ? values.length : 4) && x >= start && x <= end && end > start) {
                values[i] = min[i] + (int) Math.round((double) (x - start) * (max[i] - min[i]) / (end - start));
                return true;
            }
        }
        return super.mouseClicked(click, doubled);
    }
}
