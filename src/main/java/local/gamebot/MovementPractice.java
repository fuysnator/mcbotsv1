package local.gamebot;

/** Rewards actual progress during coordinate-only movement practice. */
final class MovementPractice {
    private static final boolean[] ACTIONS = makeActions();
    private MovementPractice() {}

    static boolean[] actions() { return ACTIONS; }

    private static boolean[] makeActions() {
        boolean[] allowed = new boolean[TabularAgent.ACTIONS.size()];
        for (int i = 0; i < allowed.length; i++) {
            var action = TabularAgent.ACTIONS.get(i);
            allowed[i] = !action.attack() && !action.use();
        }
        return allowed;
    }

    static double sprintBonus(double previousDistance, double distance, boolean sprinting) {
        if (!sprinting || !Double.isFinite(previousDistance) || !Double.isFinite(distance)) return 0;
        return Math.max(0, Math.min(.5, previousDistance - distance)) * .4;
    }
}
