package local.gamebot;

/** Converts desired turns into whole mouse counts using Java Edition sensitivity. */
public final class MouseQuantizer {
    private MouseQuantizer() {}
    public record WholeStep(int counts, int degrees) {}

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
     * Finds a mouse-count increment that also turns by a whole number of degrees.
     * Some sensitivity settings have no small compatible increment.
     */
    public static WholeStep wholeStep(double scale) {
        for (int counts = 1; counts <= 8192; counts++) {
            float angle = (float) (counts * scale) * 0.15F;
            if (angle > 24.00001F) break;
            int degrees = Math.round(angle);
            if (degrees > 0 && Math.abs(angle - degrees) <= 0.00001F)
                return new WholeStep(counts, degrees);
        }
        return null;
    }

    public static int wholeUnits(float degrees, WholeStep step) {
        int units = Math.round(Math.abs(degrees) / step.degrees());
        return degrees < 0 ? -units : units;
    }

    public static boolean nearWhole(float angle) {
        return Math.abs(angle - Math.round(angle)) <= 0.001F;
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
