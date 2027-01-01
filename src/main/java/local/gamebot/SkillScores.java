package local.gamebot;

/** Counts used for reporting skills, independent of carrot rewards. */
final class SkillScores {
    record Snapshot(long visible, long aimed, long movement, long attempts, long charged) {
        Snapshot plus(Snapshot b) { return new Snapshot(visible + b.visible, aimed + b.aimed,
            movement + b.movement, attempts + b.attempts, charged + b.charged); }
        double aim() { return visible == 0 ? 0 : (double) aimed / visible; }
        double move() { return visible == 0 ? 0 : (double) movement / visible; }
        double timing() { return attempts == 0 ? 0 : (double) charged / attempts; }
    }
    private long visible, aimed, movement, attempts, charged;
    void reset() { visible = aimed = movement = attempts = charged = 0; }
    void observe(boolean onTarget, double range) {
        if (!Double.isFinite(range)) return;
        visible++; if (onTarget) aimed++;
        if (range >= 2.5 && range <= 3.8) movement++;
    }
    void attempt() { attempts++; }
    void hit(float charge) { if (CombatRewards.fullyCharged(charge)) charged++; }
    Snapshot snapshot() { return new Snapshot(visible, aimed, movement, attempts, charged); }
}
