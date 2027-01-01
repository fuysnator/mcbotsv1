package local.gamebot;

/** Separate look and body choices can be applied together in one game tick. */
public final class DuelDecisions {
    private DuelDecisions() {}
    public record Masks(boolean[] head, boolean[] body) {}

    public static Masks split(boolean[] legal, boolean visible) {
        int size = TabularAgent.ACTIONS.size();
        boolean[] head = new boolean[size], body = new boolean[size];
        for (int i = 0; i < size; i++) {
            var a = TabularAgent.ACTIONS.get(i);
            if (a.use()) continue;
            boolean look = a.yaw() != 0 || a.pitch() != 0;
            boolean idleBody = a.forward() == 0 && a.strafe() == 0 && !a.jump() && !a.sprint() && !a.attack();
            if (idleBody && (visible || legal[i])) head[i] = true;
            if (!look && (legal[i] || (!visible && idleBody))) body[i] = true;
        }
        return new Masks(head, body);
    }

    public static String headKey(String state) { return state + ",H2"; }
    public static String bodyKey(String state) { return state + ",B2"; }
}
