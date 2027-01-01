package local.gamebot;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Global self-play chart, using real recorded minute buckets. */
final class TrainingChart {
    private enum Metric { CARROTS, CHOICES, AIM }
    private static final int[] HOURS = {1, 8, 24, 168};
    private static final String[] RANGES = {"1h", "8h", "24h", "7d"};
    private Metric metric = Metric.CARROTS;
    private int hours = 8;
    private int left, right;
    private static final int ACCENT = 0xFF52C7B8, BLUE = 0xFF849FE8;

    int hours() { return hours; }
    private void label(DrawContext d, TextRenderer f, String s, int x, int y, int color) {
        d.drawTextWithShadow(f, s, x, y, color);
    }
    private void button(DrawContext d, TextRenderer f, String s, int x, int y, int w, boolean selected) {
        d.fill(x, y, x + w, y + 17, selected ? 0xFF28675F : 0xFF26323F);
        if (selected) d.fill(x, y + 15, x + w, y + 17, ACCENT);
        label(d, f, s, x + 5, y + 4, selected ? 0xFF8BF0DF : 0xFFCBD4DD);
    }
    private int buttonWidth() { return Math.max(32, Math.min(65, (right - left - 12) / 4)); }

    boolean click(Click c, IntConsumer request) {
        int w = buttonWidth(), x = (int) c.x(), y = (int) c.y();
        if (x < left || x >= right) return false;
        if (y >= 53 && y < 70) {
            int i = (x - left) / w;
            if (i < 3) { metric = Metric.values()[i]; return true; }
        }
        if (y >= 75 && y < 92) {
            int i = (x - left) / w;
            if (i < 4) {
                if (hours != HOURS[i]) { hours = HOURS[i]; request.accept(hours); }
                return true;
            }
        }
        return false;
    }

    void render(DrawContext d, TextRenderer f, SelfPlayHistoryPayload history, int l, int r, int height, int mouseX, int mouseY) {
        left = l; right = r;
        int w = buttonWidth();
        String[] metrics = {"Carrots", "Choices", "Aim"};
        for (int i = 0; i < 3; i++) button(d, f, metrics[i], l + i * w, 53, w - 3, metric.ordinal() == i);
        for (int i = 0; i < 4; i++) button(d, f, RANGES[i], l + i * w, 75, w - 3, hours == HOURS[i]);
        if (history == null || history.hours() != hours || history.points().isEmpty()) {
            label(d, f, history == null || history.hours() != hours ? "Loading training history..." : "No recorded history in this range yet.",
                l + 5, 110, 0xFFE6C47E);
            return;
        }
        var points = history.points();
        double carrots = 0, error = 0;
        long choices = 0, samples = 0, aimed = 0, hits = 0;
        var values = new ArrayList<Double>(points.size());
        double min = 0, max = 0;
        for (var p : points) {
            carrots += p.carrots(); choices += p.choices(); samples += p.samples(); aimed += p.aimed();
            error += p.error(); hits += p.hits();
            double v = switch (metric) {
                case CARROTS -> carrots;
                case CHOICES -> choices;
                case AIM -> p.samples() == 0 ? 0 : 100.0 * p.aimed() / p.samples();
            };
            values.add(v); min = Math.min(min, v); max = Math.max(max, v);
        }
        if (metric == Metric.AIM) { min = 0; max = 100; }
        if (max == min) max = min + 1;
        String summary = switch (metric) {
            case CARROTS -> String.format(Locale.ROOT, "Net carrots %+.2f", carrots);
            case CHOICES -> String.format(Locale.ROOT, "Choices %,d  |  Hits %,d", choices, hits);
            case AIM -> samples == 0 ? "Aim samples 0" : String.format(Locale.ROOT,
                "Aimed %.1f%%  |  Mean error %.1f°", 100.0 * aimed / samples, error / samples);
        };
        label(d, f, summary, l, 99, ACCENT);
        int x0 = l + 49, x1 = r - 8, y0 = 119, y1 = Math.max(y0 + 20, height - 66);
        d.fill(x0, y0, x1, y1 + 1, 0xFF1B2531);
        for (int i = 0; i <= 4; i++) {
            int y = y1 - (y1 - y0) * i / 4;
            d.fill(x0, y, x1, y + 1, 0xFF394550);
            double value = min + (max - min) * i / 4;
            String s = metric == Metric.AIM ? String.format(Locale.ROOT, "%.0f%%", value)
                : compact(value);
            label(d, f, s, l, y - 4, 0xFF9BA8B4);
        }
        long end = System.currentTimeMillis() / 1000, start = end - hours * 3600L;
        int lastX = -1, lastY = -1, hover = -1, distance = Integer.MAX_VALUE;
        for (int i = 0; i < points.size(); i++) {
            long t = points.get(i).time();
            int x = x0 + (int) ((x1 - x0) * Math.max(0, Math.min(1, (t - start) / (double) (end - start))));
            int y = y1 - (int) ((y1 - y0) * (values.get(i) - min) / (max - min));
            if (lastX >= 0) line(d, lastX, lastY, x, y, metric == Metric.AIM ? BLUE : ACCENT);
            else d.fill(x, y - 1, x + 2, y + 2, ACCENT);
            lastX = x; lastY = y;
            if (Math.abs(mouseX - x) < distance) { distance = Math.abs(mouseX - x); hover = i; }
        }
        var fmt = DateTimeFormatter.ofPattern(hours == 168 ? "MM-dd HH:mm" : "HH:mm").withZone(ZoneId.systemDefault());
        label(d, f, fmt.format(Instant.ofEpochSecond(start)), x0, y1 + 4, 0xFF9BA8B4);
        String endLabel = fmt.format(Instant.ofEpochSecond(end));
        label(d, f, endLabel, x1 - f.getWidth(endLabel), y1 + 4, 0xFF9BA8B4);
        if (hover >= 0 && distance < 12 && mouseY >= y0 && mouseY <= y1) {
            String v = String.format(Locale.ROOT, "%s  %.2f%s", fmt.format(Instant.ofEpochSecond(points.get(hover).time())),
                values.get(hover), metric == Metric.AIM ? "%" : "");
            label(d, f, v, l + 5, y1 + 17, 0xFFFFFFFF);
        }
    }

    private static String compact(double v) {
        if (Math.abs(v) >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", v / 1_000_000);
        if (Math.abs(v) >= 1_000) return String.format(Locale.ROOT, "%.1fk", v / 1_000);
        return String.format(Locale.ROOT, "%.0f", v);
    }
    private static void line(DrawContext d, int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        for (;;) {
            d.fill(x0, y0, x0 + 2, y0 + 2, color);
            if (x0 == x1 && y0 == y1) break;
            int e = 2 * err;
            if (e >= dy) { err += dy; x0 += sx; }
            if (e <= dx) { err += dx; y0 += sy; }
        }
    }
}
