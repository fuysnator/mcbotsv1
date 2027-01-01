package local.gamebot;

/** Small optional corrections alongside the learner's own look actions. */
public final class DuelAim {
    public record Sample(float yawError, float pitchError, boolean aimed, double optimalError,
                         float assistYawError, float assistPitchError) {
        public Sample(float yawError, float pitchError, boolean aimed) {
            this(yawError, pitchError, aimed, Math.hypot(yawError, pitchError), yawError, pitchError);
        }
        public Sample(float yawError, float pitchError, boolean aimed, double optimalError) {
            this(yawError, pitchError, aimed, optimalError, yawError, pitchError);
        }
    }

    /** Accumulates sub-step corrections while keeping every applied turn on the mouse grid. */
    public static final class Assist {
        public record Turn(int yaw, int pitch) {}
        private double yawRemainder, pitchRemainder;
        public void reset() { yawRemainder = pitchRemainder = 0; }
        public Turn apply(Sample aim, MouseQuantizer.TenthStep step, int percent) {
            if (aim == null || step == null || percent <= 0) { reset(); return new Turn(0, 0); }
            double y = accumulate(aim.assistYawError(), step, percent, yawRemainder);
            double p = accumulate(aim.assistPitchError(), step, percent, pitchRemainder);
            int yaw = (int) y, pitch = (int) p;
            yawRemainder = y - yaw; pitchRemainder = p - pitch;
            return new Turn(yaw, pitch);
        }
        private static double accumulate(float error, MouseQuantizer.TenthStep step, int percent, double remainder) {
            if (Math.abs(error) <= Math.max(2.5, step.degrees() * .5)) return 0;
            if (Math.signum(remainder) != Math.signum(error)) remainder = 0;
            double max = maxUnits(step, percent);
            double requested = Math.min(max, Math.abs(error) * percent / (100.0 * step.degrees()));
            return remainder + Math.copySign(requested, error);
        }
    }

    private DuelAim() {}

    private static int maxUnits(MouseQuantizer.TenthStep step, int percent) {
        // Keep the existing angular cap when the mouse grid becomes finer.
        return Math.max(1, (int) Math.floor(3.0 / step.degrees() + 1e-5)) * Math.max(1, (percent + 24) / 25);
    }

    public static int assistUnits(float error, MouseQuantizer.TenthStep step, int percent) {
        if (percent <= 0) return 0;
        int maxUnits = maxUnits(step, percent);
        int magnitude = Math.min(maxUnits, Math.round(Math.abs(error) * percent / (100.0F * step.degrees())));
        return error < 0 ? -magnitude : magnitude;
    }

    public static int errorBand(float error) {
        float magnitude = Math.abs(error);
        int band = magnitude <= 1.5F ? 0 : magnitude <= 4 ? 1 : magnitude <= 12 ? 2 : magnitude <= 30 ? 3 : 4;
        return error < 0 ? -band : band;
    }

    /** A subset for exploratory samples only. The policy still selects and learns every action. */
    public static boolean[] explorationActions(boolean[] allowed, Sample aim) {
        if (allowed == null || aim == null || aim.optimalError() <= 2.5) return null;
        boolean[] guided = new boolean[allowed.length];
        boolean any = false;
        for (int i = 0; i < allowed.length; i++) {
            if (!allowed[i]) continue;
            var a = TabularAgent.ACTIONS.get(i);
            float y = a.yaw(), p = a.pitch();
            if (y == 0 && p == 0) continue;
            if (y != 0 && (Math.signum(y) != Math.signum(aim.yawError())
                || Math.abs(y) > Math.abs(aim.yawError()) + 3)) continue;
            if (p != 0 && (Math.signum(p) != Math.signum(aim.pitchError())
                || Math.abs(p) > Math.abs(aim.pitchError()) + 3)) continue;
            guided[i] = true; any = true;
        }
        return any ? guided : null;
    }

    public static double improvement(Sample previous, Sample current) {
        return improvement(previous, current, null, 0);
    }

    public static double improvement(Sample previous, Sample current, MouseQuantizer.TenthStep step, int assistPercent) {
        if (previous == null || current == null) return 0;
        double before = previous.optimalError();
        double after = current.optimalError();
        double assistGain = 0;
        if (step != null && assistPercent > 0) {
            double max = maxUnits(step, assistPercent) * step.degrees();
            double yaw = Math.copySign(Math.min(max, Math.abs(previous.assistYawError()) * assistPercent / 100), previous.assistYawError());
            double pitch = Math.copySign(Math.min(max, Math.abs(previous.assistPitchError()) * assistPercent / 100), previous.assistPitchError());
            double angularBefore = Math.hypot(previous.assistYawError(), previous.assistPitchError());
            double angularAfter = Math.hypot(previous.assistYawError() - yaw, previous.assistPitchError() - pitch);
            assistGain = Math.max(0, angularBefore - angularAfter);
        }
        return Math.max(-12, Math.min(12, before - after - assistGain)) * 0.05;
    }
}
