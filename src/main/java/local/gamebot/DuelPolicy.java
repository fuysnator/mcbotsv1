package local.gamebot;

/** Limits exploration to plausible pursuit, aiming and short disengagement actions. */
public final class DuelPolicy {
    private int searchDirection = 1;

    public void reset() { searchDirection = 1; }
    public int searchDirection() { return searchDirection; }

    public static int rangeBand(double range) {
        return !Double.isFinite(range) ? 6 : range < 2.5 ? 0 : range <= 3.05 ? 1
            : range <= 3.6 ? 2 : range <= 3.8 ? 3 : range <= 4.0 ? 4 : 5;
    }

    public boolean[] options(int bearing, double range, SwordCycle.Phase phase, boolean aimed) {
        if (bearing < 3) searchDirection = -1;
        else if (bearing > 3 && bearing <= 6) searchDirection = 1;
        boolean[] allowed = new boolean[TabularAgent.ACTIONS.size()];
        boolean closing = Double.isFinite(range) && bearing != 9 && range > 3.05
            && (range > 4.0 || phase == SwordCycle.Phase.SEEK || phase == SwordCycle.Phase.READY);
        for (int i = 0; i < allowed.length; i++) {
            var a = TabularAgent.ACTIONS.get(i);
            if (a.use()) continue;
            boolean still = a.forward() == 0 && a.strafe() == 0 && !a.jump() && !a.sprint() && !a.attack();
            if (!Double.isFinite(range) || bearing == 9) {
                allowed[i] = still && Math.signum(a.yaw()) == searchDirection && Math.abs(a.yaw()) >= 24;
                continue;
            }
            if (closing) {
                // Turn in place until the target is ahead, then approach directly.
                // Lateral-only actions here can sustain an endless orbit.
                if (a.attack() || a.strafe() != 0 || a.forward() < 0) continue;
                if (a.forward() > 0) allowed[i] = bearing >= 2 && bearing <= 4;
                else allowed[i] = bearing != 3 && !a.jump() && !a.sprint();
                continue;
            }
            if (a.attack() && (!aimed || range > 3.05)) continue;
            // Turning, strafing and moving can happen together. Avoid advancing blind.
            if ((bearing <= 1 || bearing >= 5) && !aimed && a.forward() > 0) continue;
            if (range < 2.5 && a.forward() > 0) continue;
            if (a.forward() < 0 && !(range < 2.5 || ((phase == SwordCycle.Phase.EXIT || phase == SwordCycle.Phase.RECHARGE) && range <= 3.8))) continue;
            if (phase == SwordCycle.Phase.RECHARGE && range > 3.05 && range <= 3.8
                && a.forward() > 0) continue;
            allowed[i] = true;
        }
        return allowed;
    }

    public static double pursuitReward(double previous, double current, SwordCycle.Phase phase) {
        return pursuitReward(previous, current, phase, 4);
    }

    public static double pursuitReward(double previous, double current, SwordCycle.Phase phase, int ticks) {
        boolean wasVisible = Double.isFinite(previous), visible = Double.isFinite(current);
        if (!visible) return wasVisible ? -0.5 : -0.12 * ticks / 4.0;
        if (!wasVisible || phase == SwordCycle.Phase.EXIT || phase == SwordCycle.Phase.RECHARGE) return 0;
        // Only progress toward the attack band earns shaping reward. Holding the band earns zero.
        double before = Math.min(8, Math.max(0, previous - 3.05));
        double after = Math.min(8, Math.max(0, current - 3.05));
        double progress = Math.max(-0.5, Math.min(0.5, before - after)) * 0.25;
        // A wide orbit can hold distance without closing it. Charge a small time cost
        // while both observations remain outside the useful range.
        if (previous > 3.05 && current > 3.05) progress -= 0.025 * ticks / 4.0;
        return progress;
    }
}
