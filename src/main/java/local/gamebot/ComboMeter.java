package local.gamebot;

/** Consecutive confirmed hits without a reply, within one second. */
final class ComboMeter {
    private static final long WINDOW = 20;
    private long lastHit = Long.MIN_VALUE;
    private int dealt, taken, best;

    void reset() { lastHit = Long.MIN_VALUE; dealt = taken = best = 0; }
    private void expire(long tick) {
        if (lastHit != Long.MIN_VALUE && (tick < lastHit || tick - lastHit > WINDOW)) dealt = taken = 0;
    }
    double dealt(long tick) {
        expire(tick);
        dealt++; taken = 0; lastHit = tick; best = Math.max(best, dealt);
        return Math.min(4, dealt - 1);
    }
    double taken(long tick) {
        if (tick == lastHit && taken > 0) return 0;
        expire(tick);
        taken++; dealt = 0; lastHit = tick;
        return -Math.min(5, taken - 0.5);
    }
    int dealtAt(long tick) { expire(tick); return dealt; }
    int takenAt(long tick) { expire(tick); return taken; }
    int best() { return best; }
    int state(long tick) { return Math.min(5, dealtAt(tick)) * 6 + Math.min(5, takenAt(tick)); }
}
