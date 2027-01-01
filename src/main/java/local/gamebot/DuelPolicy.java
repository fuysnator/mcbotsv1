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
        for (int i = 0; i < allowed.length; i++) {
            var a = TabularAgent.ACTIONS.get(i);
            if (a.use()) continue;
            boolean still = a.forward() == 0 && a.strafe() == 0 && !a.jump() && !a.sprint() && !a.attack();
            if (!Double.isFinite(range) || bearing == 9) {
                allowed[i] = still && Math.signum(a.yaw()) == searchDirection && Math.abs(a.yaw()) >= 24;
                continue;
            }
            if (a.attack() && (!aimed || range > 3.05)) continue;
            // Turning, strafing and moving can happen together. Avoid advancing blind.
            if ((bearing <= 1 || bearing >= 5) && !aimed && a.forward() > 0) continue;
            if (range > 4.0 || (range > 3.05 && (phase == SwordCycle.Phase.SEEK || phase == SwordCycle.Phase.READY))) {
                allowed[i] = a.forward() > 0 || (a.forward() == 0 &&
                    (a.strafe() != 0 || a.yaw() != 0 || a.pitch() != 0));
                continue;
            }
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
        if (!visible) return wasVisible ? -1.0 : -0.12 * ticks / 4.0;
        if (!wasVisible) return 0.25 - Math.min(0.4, Math.max(0, current - 4.0) * 0.08);
        double progress = Math.max(-0.5, Math.min(0.5, previous - current));
        if (progress < 0 && previous <= 4.2 && current <= 4.2
            && (phase == SwordCycle.Phase.EXIT || phase == SwordCycle.Phase.RECHARGE)) progress *= 0.2;
        return progress * 0.5 - Math.min(0.4, Math.max(0, current - 4.0) * 0.08) * ticks / 4.0;
    }
}
