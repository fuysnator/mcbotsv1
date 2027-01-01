package local.gamebot;

/** Smooths requested inputs while keeping mouse counts and keys discrete. */
public final class ControlSmoother {
    public record Controls(TabularAgent.Action action, int yaw, int pitch) {}
    private int percent = 35;
    private int yaw, pitch, forward, strafe, forwardPending, strafePending;
    private int forwardWait, strafeWait, sprintWait, attackWait, jumpWait;
    private boolean jumpDown;

    public void setPercent(int value) {
        if (value < 0 || value > 100) throw new IllegalArgumentException("Smoothing must be 0–100");
        if (percent != value) { percent = value; reset(); }
    }

    public int percent() { return percent; }
    public void reset() {
        yaw = pitch = forward = strafe = forwardPending = strafePending = 0;
        forwardWait = strafeWait = sprintWait = attackWait = jumpWait = 0;
        jumpDown = false;
    }

    private int turn(int previous, int requested, float degreesPerUnit) {
        if (percent == 0 || requested == 0) return requested;
        if (Integer.signum(previous) != Integer.signum(requested)) previous = 0;
        int oldChange = Math.max(1, (int) Math.ceil(8 * (100 - percent) / 100.0));
        int change = Math.max(1, (int) Math.ceil(oldChange * 3.0 / degreesPerUnit - 1e-6));
        int magnitude = Math.max(Math.abs(previous) - change,
            Math.min(Math.abs(requested), Math.abs(previous) + change));
        return Integer.signum(requested) * magnitude;
    }

    public Controls apply(TabularAgent.Action requested, int requestedYaw, int requestedPitch) {
        return apply(requested, requestedYaw, requestedPitch, 3);
    }

    public Controls apply(TabularAgent.Action requested, int requestedYaw, int requestedPitch, float degreesPerUnit) {
        if (percent == 0) return new Controls(requested, requestedYaw, requestedPitch);
        yaw = turn(yaw, requestedYaw, degreesPerUnit);
        pitch = turn(pitch, requestedPitch, degreesPerUnit);
        int need = 1 + (percent + 49) / 50;
        if (requested.forward() == 0 || requested.forward() == forward) {
            forward = requested.forward(); forwardPending = forwardWait = 0;
        } else if (forward != 0) {
            forward = 0; forwardPending = requested.forward(); forwardWait = 1;
        } else if (forwardPending == requested.forward()) {
            if (++forwardWait >= need) { forward = forwardPending; forwardPending = forwardWait = 0; }
        } else {
            forward = requested.forward(); forwardPending = forwardWait = 0;
        }
        if (requested.strafe() == 0 || requested.strafe() == strafe) {
            strafe = requested.strafe(); strafePending = strafeWait = 0;
        } else if (strafe != 0) {
            strafe = 0; strafePending = requested.strafe(); strafeWait = 1;
        } else if (strafePending == requested.strafe()) {
            if (++strafeWait >= need) { strafe = strafePending; strafePending = strafeWait = 0; }
        } else {
            strafe = requested.strafe(); strafePending = strafeWait = 0;
        }
        if (!requested.sprint() || forward <= 0) sprintWait = 0;
        else sprintWait = Math.min(4, sprintWait + 1);
        boolean sprint = requested.sprint() && forward > 0 && sprintWait >= need;
        boolean jump = requested.jump() && (jumpDown || jumpWait == 0);
        if (jumpDown && !requested.jump()) jumpWait = need;
        else if (jumpWait > 0) jumpWait--;
        jumpDown = jump;
        boolean attack = requested.attack() && attackWait == 0;
        if (attack) attackWait = 1 + percent / 25;
        else if (attackWait > 0) attackWait--;
        var action = new TabularAgent.Action(forward, strafe, 0, 0, jump, sprint, attack, requested.use());
        return new Controls(action, yaw, pitch);
    }
}
