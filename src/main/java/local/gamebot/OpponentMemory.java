package local.gamebot;

import java.util.UUID;
import java.util.LinkedHashMap;

/** Short-term, bounded motion estimates for the currently visible opponent. */
final class OpponentMemory {
    private UUID target;
    private long tick;
    private double x, z, vx, vz;
    private static final class Habit {
        int samples, moving, reversals;
        double dx, dz;
        void add(double x, double z) {
            double speed = Math.hypot(x, z);
            samples++;
            if (speed > .08) {
                moving++;
                if (dx * x + dz * z < -.01) reversals++;
                dx = x; dz = z;
            }
            if (samples >= 80) { samples /= 2; moving /= 2; reversals /= 2; }
        }
        int band() { return samples < 6 ? 0 : moving < samples * .25 ? 1 : reversals > moving * .18 ? 3 : 2; }
    }
    private final LinkedHashMap<UUID, Habit> habits = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<UUID, Habit> e) { return size() > 16; }
    };
    void reset() { target = null; vx = vz = 0; }
    void clear() { reset(); habits.clear(); }
    void observe(UUID id, long now, double nx, double nz) {
        if (!id.equals(target) || now < tick || now - tick > 5) { target = id; tick = now; x = nx; z = nz; vx = vz = 0; return; }
        if (now == tick) return;
        double dt = now - tick, dx = (nx - x) / dt, dz = (nz - z) / dt;
        if (Math.hypot(dx, dz) > 1.5) vx = vz = 0;
        else {
            vx = .55 * vx + .45 * dx; vz = .55 * vz + .45 * dz;
            habits.computeIfAbsent(id, ignored -> new Habit()).add(dx, dz);
        }
        x = nx; z = nz; tick = now;
    }
    private int habit() { Habit h = habits.get(target); return h == null ? 0 : h.band(); }
    private double leadScale() { return habit() == 3 ? .5 : 1; }
    double leadX() { return Math.max(-.35, Math.min(.35, vx * leadScale())); }
    double leadZ() { return Math.max(-.35, Math.min(.35, vz * leadScale())); }
    String bands() { return band(vx) + "," + band(vz) + "," + habit(); }
    private int band(double v) { return v < -.08 ? -1 : v > .08 ? 1 : 0; }
}
