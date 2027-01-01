package local.gamebot;

/** Match totals are separate from the learner's Q values. */
final class SelfPlayScore {
    long rounds, winsA, winsB, draws;
    double carrotsA, carrotsB;
    double lastA, lastB;
    int bestA, bestB;

    static double bonus(int result, boolean sideA) {
        if (result == 2) return 0;
        if (result != 0 && result != 1) throw new IllegalArgumentException("Invalid match result");
        return (result == 0) == sideA ? 5 : -5;
    }

    void record(int result, double a, double b) {
        if (result < 0 || result > 2 || !Double.isFinite(a) || !Double.isFinite(b))
            throw new IllegalArgumentException("Invalid match score");
        rounds++;
        if (result == 0) winsA++;
        else if (result == 1) winsB++;
        else draws++;
        carrotsA += a;
        carrotsB += b;
        lastA = a; lastB = b;
    }
}
