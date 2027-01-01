package local.gamebot;

/** Small optional corrections alongside the learner's own look actions. */
public final class DuelAim {
    public record Sample(float yawError, float pitchError, boolean aimed, double optimalError) {
        public Sample(float yawError, float pitchError, boolean aimed) {
            this(yawError, pitchError, aimed, Math.hypot(yawError, pitchError));
        }
    }

    private DuelAim() {}

    public static int assistUnits(float error, MouseQuantizer.WholeStep step, int percent) {
        if (percent <= 0) return 0;
        int maxUnits = Math.max(1, (percent + 24) / 25);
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
        if (allowed == null || aim == null || aim.aimed()) return null;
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

    public static double improvement(Sample previous, Sample current, MouseQuantizer.WholeStep step, int assistPercent) {
        if (previous == null || current == null) return 0;
        double before = previous.optimalError();
        double after = current.optimalError();
        double assistGain = 0;
        if (step != null && assistPercent > 0) {
            double yaw = assistUnits(previous.yawError(), step, assistPercent) * step.degrees();
            double pitch = assistUnits(previous.pitchError(), step, assistPercent) * step.degrees();
            double angularBefore = Math.hypot(previous.yawError(), previous.pitchError());
            double angularAfter = Math.hypot(previous.yawError() - yaw, previous.pitchError() - pitch);
            assistGain = Math.max(0, angularBefore - angularAfter);
        }
        return Math.max(-12, Math.min(12, before - after - assistGain)) * 0.05;
    }
}
