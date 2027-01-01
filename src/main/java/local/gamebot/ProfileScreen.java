package local.gamebot;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import java.util.function.Consumer;
import java.util.Locale;

/** Server-owned learning profiles and their training settings. */
final class ProfileScreen extends Screen {
    private static final int BG = 0xF0101721, PANEL = 0xFF202C39, MUTED = 0xFFA8B6C5;
    private static final int TEAL = 0xFF52C7B8, WHITE = 0xFFE8EEF5, DARK = 0xFF354454;
    private ProfilePayload data;
    private final Consumer<ProfileRequest> localRequest;
    private final Consumer<String> importRequest;
    private TextFieldWidget name;
    private int page, scroll;
    private boolean training, neural, curriculum;
    private int focus;
    private static final String[] FOCUS = {"Full duel", "Aim", "Movement", "Timing"};
    private final int[] values = new int[6];
    private String message = "";
    private final String[] labels = {"Replay updates", "Exploration", "Aim assist", "Smoothing", "Round delay", "Timeout"};
    private final int[] min = {0, -1, 0, 0, 0, 0}, max = {16, 100, 100, 100, 30, 1800};

    ProfileScreen(ProfilePayload data) { this(data, null, null); }
    ProfileScreen(ProfilePayload data, Consumer<ProfileRequest> localRequest) {
        this(data, localRequest, null);
    }
    ProfileScreen(ProfilePayload data, Consumer<ProfileRequest> localRequest, Consumer<String> importRequest) {
        super(Text.literal("BotLearn profiles")); this.localRequest = localRequest; this.importRequest = importRequest; update(data);
    }
    void notice(String text) { message = text; }
    void update(ProfilePayload p) {
        data = p; training = p.training(); neural = p.neural(); curriculum = p.curriculum(); focus = p.focus();
        values[0] = p.replay(); values[1] = p.explore(); values[2] = p.aim();
        values[3] = p.smooth(); values[4] = p.delay(); values[5] = p.timeout();
        message = p.message();
        if (name != null && message.startsWith("Active profile:")) name.setText("");
    }
    private int left() { return Math.max(8, (width - 560) / 2); }
    private int right() { return width - left(); }
    private int rowHeight() { return Math.max(14, Math.min(26, (height - 126) / (localRequest == null ? 6 : 4))); }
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
        d.fill(x, y + 18, x + w, y + 20, selected ? TEAL : PANEL);
        text(d, s, x + 5, y + 6, selected ? TEAL : WHITE);
    }
    private String value(int i) {
        if (i == 1 && values[i] < 0) return "Auto";
        return values[i] + (i == 4 || i == 5 ? "s" : i == 1 || i == 2 || i == 3 ? "%" : "");
    }
    @Override public void render(DrawContext d, int mouseX, int mouseY, float delta) {
        int l = left(), r = right();
        d.fill(0, 0, width, height, BG); d.fill(0, 0, width, 3, TEAL);
        text(d, localRequest == null ? "BotLearn  /  Profiles" : "Local  /  Profiles", l, 10, TEAL);
        button(d, "Profiles", r - (localRequest == null ? 204 : 144), 7, 70, page == 0);
        button(d, "Settings", r - (localRequest == null ? 134 : 70), 7, 70, page == 1);
        if (localRequest == null) button(d, "Skills", r - 64, 7, 64, page == 2);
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
                d.fill(l, y + 21, r, y + 22, DARK);
                if (active) d.fill(l, y, l + 3, y + 22, TEAL);
                text(d, id, l + 9, y + 7, active ? TEAL : WHITE);
                if (importRequest != null) button(d, "Import", r - 127, y + 1, 64, false);
                button(d, active ? "Active" : "Select", r - 59, y + 1, 57, active);
                y += 25;
            }
            d.disableScissor();
            button(d, "Create", r - 70, height - 49, 70, false);
        } else if (page == 1) {
            int h = rowHeight(), y = 78, w = (r - l) / (localRequest == null ? 3 : 2);
            button(d, "Learn " + (training ? "On" : "Off"), l, 52, w - 3, training);
            button(d, "Neural " + (neural ? "On" : "Off"), l + w, 52, w - 3, neural);
            if (localRequest == null) button(d, "Auto " + (curriculum ? "On" : "Off"), l + 2 * w, 52, w - 3, curriculum);
            for (int i = 0; i < (localRequest == null ? values.length : 4); i++) {
                d.fill(l, y, r, y + h - 1, PANEL);
                text(d, labels[i], l + 4, y + 5, WHITE);
                int start = l + 96, end = r - 70, mid = y + h / 2;
                d.fill(start, mid - 2, end, mid + 2, DARK);
                int pos = start + (int) ((long) (end - start) * (values[i] - min[i]) / (max[i] - min[i]));
                d.fill(start, mid - 2, pos, mid + 2, TEAL); d.fill(pos - 2, mid - 5, pos + 3, mid + 5, TEAL);
                text(d, value(i), r - 63, y + 5, MUTED);
                y += h;
            }
            button(d, "Apply", r - 70, height - 45, 70, true);
            button(d, "Reload", r - 145, height - 45, 70, false);
        } else {
            int stage = Math.max(0, Math.min(3, data.stage()));
            d.fill(l, 52, r, 85, PANEL);
            d.fill(l, 52, l + 2, 85, TEAL);
            text(d, "Curriculum  /  " + Curriculum.STAGES[stage], l + 4, 56, TEAL);
            text(d, data.rounds() + " rounds  ·  " + percent(data.wins()) + " learner wins", l + 4, 72, MUTED);
            String[] names = {"Aim on target", "Useful range", "Charged hits / swings"};
            double[] scores = {data.aimScore(), data.moveScore(), data.timingScore()};
            for (int i = 0; i < 3; i++) {
                int y = 93 + i * 27;
                d.fill(l, y - 2, r, y + 22, PANEL);
                text(d, names[i] + "  " + percent(scores[i]), l + 4, y, WHITE);
                d.fill(l + 4, y + 12, r - 4, y + 16, DARK);
                d.fill(l + 4, y + 12, l + 4 + (int) ((r - l - 8) * Math.max(0, Math.min(1, scores[i]))), y + 16, TEAL);
            }
            text(d, data.evaluations() == 0 ? "Benchmark starts at saved-opponent stage"
                : "Fixed benchmark  " + percent(data.evaluationWins()) + " wins  ·  " + data.evaluations() + " tests", l + 4, 174, MUTED);
            button(d, "Practice: " + FOCUS[Math.max(0, Math.min(3, focus))], l, height - 45, 115, false);
            button(d, "Apply", r - 70, height - 45, 70, true);
            button(d, "Refresh", r - 145, height - 45, 70, false);
        }
        super.render(d, mouseX, mouseY, delta);
    }
    private static String percent(double value) { return String.format(Locale.ROOT, "%.0f%%", 100 * value); }
    private void clampScroll() {
        scroll = Math.max(0, Math.min(scroll, Math.max(0, data.names().size() * 25 + 4 - (height - 117))));
    }
    private void send(String action, String id) {
        var request = new ProfileRequest(action, id, training, neural, curriculum, focus, values[0], values[1], values[2], values[3], values[4], values[5]);
        if (localRequest != null) { localRequest.accept(request); return; }
        if (!ClientPlayNetworking.canSend(ProfileRequest.ID)) { message = "Server does not support profiles."; return; }
        ClientPlayNetworking.send(request);
        message = "Waiting for server...";
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (page == 1) {
            int i = ((int) y - 78) / rowHeight();
            if (y >= 78 && i >= 0 && i < (localRequest == null ? 6 : 4) && x >= left() && x < right()) {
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
        int tabStart = r - (localRequest == null ? 204 : 144);
        if (y >= 7 && y < 27 && x >= tabStart && x < r) {
            page = x < tabStart + 70 ? 0 : localRequest == null && x >= r - 64 ? 2 : 1;
            name.setVisible(page == 0); name.setFocused(false);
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
                if (index >= 0 && index < data.names().size()) {
                    String id = data.names().get(index);
                    if (importRequest != null && x >= r - 127 && x < r - 63) importRequest.accept(id);
                    else send("select", id);
                    return true;
                }
            }
        } else if (page == 1) {
            if (y >= 52 && y < 72 && x >= l && x < r) {
                int w = (r - l) / (localRequest == null ? 3 : 2), which = Math.min(2, (x - l) / w);
                if (which == 0) training = !training;
                else if (which == 1) neural = !neural;
                else if (localRequest == null) curriculum = !curriculum;
                return true;
            }
            if (y >= height - 45 && y < height - 25 && x >= r - 145 && x < r) {
                if (x >= r - 70) send("apply", data.active()); else send("refresh", "");
                return true;
            }
            int i = (y - 78) / rowHeight();
            int start = l + 96, end = r - 70;
            if (y >= 78 && i >= 0 && i < (localRequest == null ? values.length : 4) && x >= start && x <= end && end > start) {
                values[i] = min[i] + (int) Math.round((double) (x - start) * (max[i] - min[i]) / (end - start));
                return true;
            }
        } else if (y >= height - 45 && y < height - 25) {
            if (x >= l && x < l + 115) { focus = (focus + 1) % 4; return true; }
            if (x >= r - 70 && x < r) { send("apply", data.active()); return true; }
            if (x >= r - 145 && x < r - 75) { send("refresh", ""); return true; }
        }
        return super.mouseClicked(click, doubled);
    }
}
