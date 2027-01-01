package local.gamebot;

/** Scores repeated in-game input attempts using Minecraft's cooldown meter. */
final class ClickDiscipline {
    private long last = Long.MIN_VALUE;
    private int streak;

    void reset() { last = Long.MIN_VALUE; streak = 0; }

    double penalty(long tick, float charge) {
        float progress = Float.isFinite(charge) ? Math.max(0, Math.min(1, charge)) : 0;
        boolean recent = last != Long.MIN_VALUE && tick >= last && tick - last <= 4;
        streak = recent ? Math.min(4, streak + 1) : 1;
        last = tick;
        if (progress >= .99f && !recent) return 0;
        double uncharged = progress < .99f ? 1.5 + 2 * (1 - progress) : 0;
        return uncharged + (recent ? Math.min(3, streak - 1) : 0);
    }
}
