package local.gamebot;

/** Predictable vanilla inputs for the first two curriculum stages. */
final class DrillPolicy {
    private DrillPolicy() {}
    static int head(DuelAim.Sample aim, boolean[] mask) {
        double y = aim == null ? 24 : Math.max(-24, Math.min(24, aim.yawError()));
        double p = aim == null ? 0 : Math.max(-15, Math.min(15, aim.pitchError()));
        int best = 0; double error = Double.POSITIVE_INFINITY;
        for (int i = 0; i < mask.length; i++) if (mask[i]) {
            var a = TabularAgent.ACTIONS.get(i); double d = Math.hypot(a.yaw() - y, a.pitch() - p);
            if (d < error) { error = d; best = i; }
        }
        return best;
    }
    static int body(int stage, long tick) {
        int strafe = stage == 0 ? 0 : (tick / 12 % 2 == 0 ? -1 : 1);
        for (int i = 0; i < TabularAgent.ACTIONS.size(); i++) {
            var a = TabularAgent.ACTIONS.get(i);
            if (a.forward() == 0 && a.strafe() == strafe && a.yaw() == 0 && a.pitch() == 0
                && !a.jump() && !a.sprint() && !a.attack() && !a.use()) return i;
        }
        throw new IllegalStateException("Missing drill input");
    }
}
