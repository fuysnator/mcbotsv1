package local.gamebot;

/** Converts desired turns into whole mouse counts using Java Edition sensitivity. */
public final class MouseQuantizer {
    private MouseQuantizer() {}
    public record TenthStep(int counts, float degrees) {}

    public static double scale(double sensitivity, boolean spyglass) {
        double base = sensitivity * 0.6F + 0.2F;
        double cubic = base * base * base;
        return spyglass ? cubic : cubic * 8.0;
    }

    public static int counts(float degrees, double scale) {
        double degreesPerCount = scale * 0.15F;
        int magnitude = (int) Math.round(Math.abs(degrees) / degreesPerCount);
        return degrees < 0 ? -magnitude : magnitude;
    }

    /**
     * Finds a mouse-count increment that also turns by a tenth of a degree.
     * Some sensitivity settings have no small compatible increment.
     */
    public static TenthStep tenthStep(double scale) {
        for (int counts = 1; counts <= 8192; counts++) {
            float angle = (float) (counts * scale) * 0.15F;
            if (angle > 24.00001F) break;
            float degrees = snap(angle);
            if (degrees > 0 && Math.abs(angle - degrees) <= 0.00001F)
                return new TenthStep(counts, degrees);
        }
        return null;
    }

    /**
     * Whole-count step for any sensitivity. Prefers an exact tenth-degree step and
     * otherwise picks the closest one so custom sensitivity settings stay usable.
     */
    public static TenthStep controlStep(double scale) {
        TenthStep exact = tenthStep(scale);
        if (exact != null || !(scale > 0) || !Double.isFinite(scale)) return exact;
        int bestCounts = 0;
        float bestDegrees = 0;
        double bestError = Double.POSITIVE_INFINITY;
        for (int counts = 1; counts <= 8192; counts++) {
            float angle = (float) (counts * scale) * 0.15F;
            if (angle > 24.00001F) break;
            float degrees = snap(angle);
            if (degrees <= 0) continue;
            double error = Math.abs(angle - degrees);
            if (error < bestError) {
                bestError = error;
                bestCounts = counts;
                bestDegrees = degrees;
            }
        }
        return bestCounts > 0 ? new TenthStep(bestCounts, bestDegrees) : null;
    }

    public static int tenthUnits(float degrees, TenthStep step) {
        int units = Math.round(Math.abs(degrees) / step.degrees());
        return degrees < 0 ? -units : units;
    }

    public static float snap(float angle) { return Math.round(angle * 10F) / 10F; }

    public static boolean nearTenth(float angle) {
        return Float.isFinite(angle) && Math.abs(angle - snap(angle)) <= 0.001F;
    }

    /** Splits a count into whole-count pieces whose sum is the original count. */
    public static int portion(int count, int tick, int ticks) {
        int magnitude = Math.abs(count);
        // Apply the first available increment immediately, including for a one-unit turn.
        int part = (magnitude * (tick + 1) + ticks - 1) / ticks
            - (magnitude * tick + ticks - 1) / ticks;
        return count < 0 ? -part : part;
    }
}
