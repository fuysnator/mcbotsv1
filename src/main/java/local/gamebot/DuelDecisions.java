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

    static String policyKey(String state, SwordCycle.Phase phase, int linger, int direction,
                            double range, int combo, String motion, int focus) {
        return state + "," + phase.ordinal() + "," + linger + ",P4," + direction
            + "," + DuelPolicy.rangeBand(range) + ",C," + combo + ",P5,M," + motion
            + (focus == 0 ? "" : ",F," + focus);
    }

    /** Near the target, keep the look policy from repeatedly overshooting or reversing. */
    static Masks stabilize(Masks masks, DuelAim.Sample aim) {
        if (aim == null) return masks;
        boolean[] head = masks.head().clone();
        for (int i = 0; i < head.length; i++) if (head[i]) {
            var action = TabularAgent.ACTIONS.get(i);
            if (!nearTurn(action.yaw(), aim.yawError()) || !nearTurn(action.pitch(), aim.pitchError())) head[i] = false;
        }
        return new Masks(head, masks.body());
    }

    private static boolean nearTurn(float turn, float error) {
        if (turn == 0 || Math.abs(error) > 12) return true;
        if (Math.abs(error) <= 2.5f) return false;
        return Math.signum(turn) == Math.signum(error) && Math.abs(turn) <= Math.abs(error) + 2;
    }

    static Masks focus(Masks masks, int focus) {
        if (focus == 0) return masks;
        boolean[] body = masks.body().clone();
        for (int i = 0; i < body.length; i++) {
            var a = TabularAgent.ACTIONS.get(i);
            boolean move = a.forward() != 0 || a.strafe() != 0 || a.jump() || a.sprint();
            if ((focus == 1 || focus == 3) && move || (focus == 1 || focus == 2) && a.attack()) body[i] = false;
        }
        boolean any = false; for (boolean b : body) any |= b;
        if (!any) body[DrillPolicy.body(0, 0)] = true;
        return new Masks(masks.head(), body);
    }
}
