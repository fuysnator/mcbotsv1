package local.gamebot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Minute buckets of actual self-play experience, retained for seven days. */
final class TrainingHistory {
    static final long RETENTION_SECONDS = 7 * 24 * 3600;
    record Point(long time, double carrots, long choices, long samples, long aimed, double error, long hits) {
        Point plus(Point b) {
            return new Point(time, carrots + b.carrots, choices + b.choices, samples + b.samples,
                aimed + b.aimed, error + b.error, hits + b.hits);
        }
    }
    private final Path file;
    private final TreeMap<Long, Point> bins = new TreeMap<>();
    private boolean dirty;
    private boolean valid = true;
    private long savedMinute = -1;

    TrainingHistory(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.startsWith("#") || line.isBlank()) continue;
                String[] f = line.split("\t");
                if (f.length != 7) throw new IOException("Invalid history row");
                Point p = new Point(Long.parseLong(f[0]), Double.parseDouble(f[1]), Long.parseLong(f[2]),
                    Long.parseLong(f[3]), Long.parseLong(f[4]), Double.parseDouble(f[5]), Long.parseLong(f[6]));
                bins.put(p.time, p);
            }
            prune(System.currentTimeMillis() / 1000);
        } catch (IOException | RuntimeException e) {
            bins.clear();
            valid = false;
            System.err.println("[BotLearn] Could not load training history: " + e);
        }
    }

    void mergeFrom(TrainingHistory other) throws IOException {
        if (!valid || !other.valid) throw new IOException("Cannot merge invalid training history");
        for (Point p : other.bins.values()) bins.merge(p.time, p, Point::plus);
        if (!other.bins.isEmpty()) dirty = true;
    }

    void add(long seconds, NpcBrain.Metrics delta) {
        if (delta.choices() == 0 && delta.carrots() == 0 && delta.hits() == 0) return;
        long minute = Math.floorDiv(seconds, 60) * 60;
        Point p = new Point(minute, delta.carrots(), delta.choices(), delta.samples(), delta.aimed(), delta.error(), delta.hits());
        bins.merge(minute, p, Point::plus);
        dirty = true;
    }

    private void prune(long now) { bins.headMap(now - RETENTION_SECONDS, false).clear(); }

    List<Point> chart(long now, int hours) {
        prune(now);
        long start = now - hours * 3600L;
        long width = Math.max(60, ((hours * 3600L + 719) / 720 + 59) / 60 * 60);
        TreeMap<Long, Point> grouped = new TreeMap<>();
        for (Point p : bins.tailMap(start, true).values()) {
            long t = Math.floorDiv(p.time, width) * width;
            Point bucket = new Point(t, p.carrots, p.choices, p.samples, p.aimed, p.error, p.hits);
            grouped.merge(t, bucket, Point::plus);
        }
        return new ArrayList<>(grouped.values());
    }

    boolean checkpoint(long now, boolean force) {
        if (!valid) return false;
        long minute = now / 60;
        if (!dirty || (!force && minute == savedMinute)) return true;
        prune(now);
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        List<String> lines = new ArrayList<>();
        lines.add("# time_seconds\tcarrots\tchoices\taim_samples\taimed_samples\terror_sum\thits");
        for (Point p : bins.values()) lines.add(p.time + "\t" + p.carrots + "\t" + p.choices + "\t"
            + p.samples + "\t" + p.aimed + "\t" + p.error + "\t" + p.hits);
        try {
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
            dirty = false; savedMinute = minute;
            return true;
        } catch (IOException e) { System.err.println("[BotLearn] Could not save training history: " + e); return false; }
    }
}
