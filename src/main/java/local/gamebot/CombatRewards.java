package local.gamebot;

/** Extra reward for a confirmed sword hit. Distance is eye to the raycast hit point. */
public final class CombatRewards {
    private CombatRewards() {}
    public static boolean atReach(double distance) { return distance >= 2.90 && distance <= 3.05; }
    public static boolean fullyCharged(float charge) { return charge >= 0.99F; }

    /** A bounded bonus for confirmed hits near the closest hitbox point. */
    public static double precisionBonus(double errorDegrees) {
        if (!Double.isFinite(errorDegrees) || errorDegrees < 0) return 0;
        return Math.max(0, Math.min(1, (8 - errorDegrees) / 7));
    }

    public static double bonus(double distance, float charge) {
        return bonus(distance, charge, false);
    }

    public static double bonus(double distance, float charge, boolean critical) {
        boolean reach = atReach(distance);
        boolean full = fullyCharged(charge);
        return (reach ? 2 : 0) + (full ? 2 : 0) + (reach && full ? 2 : 0)
            + (critical && charge > 0.9F ? 4 : 0);
    }

    /** Maximum-knockback sprint attack: full charge while sprinting at the swing. */
    public static double sprintBonus(boolean sprinting, float charge) {
        return sprinting && fullyCharged(charge) ? 3 : 0;
    }
}
