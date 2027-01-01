package local.gamebot;

/** Reward shaping for spacing and the hit, exit, recharge, reenter sequence. */
public final class SwordCycle {
    public enum Phase { SEEK, EXIT, RECHARGE, READY }
    private Phase phase = Phase.SEEK;
    private int nearTicks;
    private boolean exitRewardAvailable;

    public void reset() { phase = Phase.SEEK; nearTicks = 0; exitRewardAvailable = false; }
    public void hit() { phase = Phase.EXIT; exitRewardAvailable = true; }
    public Phase phase() { return phase; }
    public int lingerBand() { return nearTicks <= 8 ? 0 : nearTicks <= 20 ? 1 : 2; }

    public double step(double range, float charge, int ticks) {
        if (!Double.isFinite(range)) {
            nearTicks = 0;
            return 0;
        }
        double reward = 0;
        if (range < 2.5) {
            reward -= (0.6 + Math.min(1.0, 2.5 - range) * 0.4) * ticks / 4.0;
            nearTicks = 0;
        } else if (range <= 3.05) {
            nearTicks += ticks;
            if (nearTicks > 8) reward -= Math.min(0.4, 0.08 * (nearTicks - 8) / 4.0) * ticks / 4.0;
        } else {
            nearTicks = 0;
        }

        switch (phase) {
            case EXIT -> {
                if (range > 3.05) {
                    if (exitRewardAvailable) reward += 0.2;
                    exitRewardAvailable = false;
                    phase = charge >= 0.99F ? Phase.READY : Phase.RECHARGE;
                }
            }
            case RECHARGE -> {
                if (range <= 3.05) {
                    reward -= 0.4;
                    phase = Phase.EXIT;
                } else if (charge >= 0.99F) {
                    phase = Phase.READY;
                }
            }
            case READY -> {
                if (range <= 3.05) {
                    // Entering range alone is not a hit and should not pay out.
                    if (charge < 0.99F) reward -= 0.4;
                    phase = Phase.SEEK;
                }
            }
            case SEEK -> {}
        }
        return reward;
    }
}
