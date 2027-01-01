package local.gamebot;

import java.util.UUID;

/** Smoothly selects a point within a player's hitbox as they jump and land. */
final class AimAnchor {
    static final double HEAD = .88, LEGS = .22;
    private UUID target;
    private long tick;
    private double height;

    void reset() { target = null; }

    double sample(UUID id, long now, boolean airborne) {
        double desired = airborne ? LEGS : HEAD;
        if (!id.equals(target) || now < tick) {
            target = id; tick = now; height = desired;
        } else if (now > tick) {
            double change = Math.min(3, now - tick) * .10;
            height += Math.max(-change, Math.min(change, desired - height));
            tick = now;
        }
        return height;
    }

    static double desired(boolean airborne) { return airborne ? LEGS : HEAD; }
}
