package local.gamebot;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Random;

/** Server-side counterpart of the client duel learner. */
public final class NpcBrain {
    record Metrics(long choices, double carrots, long samples, long aimed, double error, long hits) {
        Metrics minus(Metrics b) {
            return new Metrics(choices - b.choices, carrots - b.carrots, samples - b.samples,
                aimed - b.aimed, error - b.error, hits - b.hits);
        }
        static final Metrics ZERO = new Metrics(0, 0, 0, 0, 0, 0);
    }
    private record Observation(String state, int bearing, float health, float charge, double range, DuelAim.Sample aim, int combo) {}
    private final TabularAgent agent;
    private final NpcBrain modelOwner;
    private final SwordCycle cycle = new SwordCycle();
    private final ComboMeter combo = new ComboMeter();
    private final DuelPolicy policy = new DuelPolicy();
    private final Path model;
    private final double scale = MouseQuantizer.scale(0.5, false);
    private final MouseQuantizer.WholeStep mouse = MouseQuantizer.wholeStep(scale);
    private boolean training;
    private boolean running;
    private boolean canSave = true;
    private int step;
    private int actionIndex;
    private int yawUnits;
    private int pitchUnits;
    private String previousState;
    private Observation previous;
    private double hitReward;
    private double lastReward;
    private double roundCarrots;
    private long choicesTotal, aimSamples, aimedSamples, hitsTotal;
    private double carrotsTotal, aimErrorTotal;
    private int aimAssist = 10;

    public NpcBrain(Path model) {
        this.model = model;
        this.agent = new TabularAgent(new Random());
        this.modelOwner = this;
        try { agent.load(model); }
        catch (IOException e) {
            canSave = false;
            System.err.println("[BotLearn] Could not load NPC model: " + e);
        }
    }

    private NpcBrain(NpcBrain owner) {
        modelOwner = owner.modelOwner;
        model = modelOwner.model;
        agent = modelOwner.agent;
        aimAssist = owner.aimAssist;
    }

    /** Independent controls and rewards, with a shared policy on the server thread. */
    public NpcBrain fork() { return new NpcBrain(this); }
    public void flush() { save(); }

    public void configureLearning(int replay, int exploration) {
        agent.setReplayUpdates(replay);
        agent.setExplorationPercent(exploration);
    }

    public double epsilon() { return agent.epsilon(); }
    public long updates() { return agent.updates(); }
    public int comboNow(long tick) { return combo.dealtAt(tick); }
    public int bestCombo() { return combo.best(); }
    Metrics metrics() { return new Metrics(choicesTotal, carrotsTotal, aimSamples, aimedSamples, aimErrorTotal, hitsTotal); }
    public void receivedHit(long tick) {
        if (running) hitReward += combo.taken(tick);
    }
    public void setAimAssist(int percent) {
        if (percent < 0 || percent > 100) throw new IllegalArgumentException("Aim assist must be 0–100");
        if (aimAssist != percent) {
            aimAssist = percent;
            agent.clearReplay();
            previous = null;
            step = 0;
        }
    }

    public void start(boolean training) {
        this.training = training;
        running = true;
        step = 0;
        previous = null;
        hitReward = 0;
        lastReward = 0;
        roundCarrots = 0;
        cycle.reset();
        combo.reset();
        policy.reset();
    }

    public void setTraining(boolean value) {
        if (training == value) return;
        training = value;
        previous = null;
        step = 0;
        if (modelOwner == this) save();
    }

    public double finish(ArenaNpc bot, ServerPlayerEntity target, double bonus) {
        return finish(bot, target, bonus, true);
    }

    public double finish(ArenaNpc bot, ServerPlayerEntity target, double bonus, boolean checkpoint) {
        if (running && previous != null && target != null) settle(observe(bot, target), true, bonus);
        else if (running) { roundCarrots += bonus; carrotsTotal += bonus; }
        running = false;
        previous = null;
        bot.releaseInput();
        if (checkpoint) save();
        return roundCarrots;
    }

    private void save() {
        if (modelOwner != this) { modelOwner.save(); return; }
        if (!canSave || agent.decisions() == 0) return;
        try { agent.save(model); }
        catch (IOException e) { System.err.println("[BotLearn] Could not save NPC model: " + e); }
    }

    public DecisionPayload tick(ArenaNpc bot, ServerPlayerEntity target) {
        return tick(bot, target, true);
    }

    public DecisionPayload tick(ArenaNpc bot, ServerPlayerEntity target, boolean describe) {
        if (!running || !bot.isAlive() || target == null || !target.isAlive()
            || bot.getEntityWorld() != target.getEntityWorld()) return null;
        if (step == 0) {
            Observation current = observe(bot, target);
            if (previous != null) settle(current, false, 0);
            boolean[] allowed = options(current);
            previousState = key(current);
            actionIndex = agent.choose(previousState, training, true, allowed, DuelAim.explorationActions(allowed, current.aim));
            choicesTotal++;
            if (current.aim != null) {
                aimSamples++;
                if (current.aim.aimed()) aimedSamples++;
                aimErrorTotal += Math.hypot(current.aim.yawError(), current.aim.pitchError());
            }
            previous = current;
            var action = TabularAgent.ACTIONS.get(actionIndex);
            yawUnits = MouseQuantizer.wholeUnits(action.yaw(), mouse)
                + (current.aim == null ? 0 : DuelAim.assistUnits(current.aim.yawError(), mouse, aimAssist));
            pitchUnits = MouseQuantizer.wholeUnits(action.pitch(), mouse)
                + (current.aim == null ? 0 : DuelAim.assistUnits(current.aim.pitchError(), mouse, aimAssist));
            apply(bot, action);
            if (action.attack()) attack(bot, target);
            if (!running) return null;
            step = 1;
            return describe ? agent.describe(previousState, actionIndex, (float) lastReward, true, allowed) : null;
        }
        apply(bot, TabularAgent.ACTIONS.get(actionIndex));
        step = (step + 1) % DuelTiming.STEP_TICKS;
        return null;
    }

    private void apply(ArenaNpc bot, TabularAgent.Action action) {
        bot.input(action);
        double dx = MouseQuantizer.portion(yawUnits, step, DuelTiming.STEP_TICKS) * mouse.counts() * scale;
        double dy = MouseQuantizer.portion(pitchUnits, step, DuelTiming.STEP_TICKS) * mouse.counts() * scale;
        bot.changeLookDirection(dx, dy);
        bot.setYaw(Math.round(bot.getYaw()));
        bot.setPitch(Math.round(bot.getPitch()));
        bot.setHeadYaw(bot.getYaw());
    }

    private void attack(ArenaNpc bot, ServerPlayerEntity target) {
        Vec3d eye = bot.getEyePos();
        Vec3d end = eye.add(bot.getRotationVec(1).multiply(3.0));
        var ray = target.getBoundingBox().expand(target.getTargetingMargin()).raycast(eye, end);
        if (ray.isEmpty()) return;
        var block = bot.getEntityWorld().raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE,
            RaycastContext.FluidHandling.NONE, bot));
        double distance = eye.distanceTo(ray.get());
        if (block.getType() != HitResult.Type.MISS && eye.distanceTo(block.getPos()) < distance) return;
        float charge = bot.getAttackCooldownProgress(0.5F);
        boolean crit = charge > 0.9F && critical(bot);
        float before = target.getHealth() + target.getAbsorptionAmount();
        bot.attack(target);
        bot.resetTicksSinceLastAttack();
        bot.swingHand(Hand.MAIN_HAND);
        float after = target.getHealth() + target.getAbsorptionAmount();
        if (after < before) {
            hitsTotal++;
            hitReward += CombatRewards.bonus(distance, charge, crit) + combo.dealt(bot.getEntityWorld().getTime());
            cycle.hit();
        }
    }

    private static boolean critical(PlayerEntity p) {
        return p.fallDistance > 0 && !p.isOnGround() && !p.isClimbing() && !p.isTouchingWater()
            && !p.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.BLINDNESS)
            && !p.hasVehicle() && !p.isSprinting();
    }

    private Observation observe(ArenaNpc bot, ServerPlayerEntity target) {
        Vec3d eye = bot.getEyePos();
        var box = target.getBoundingBox().expand(target.getTargetingMargin());
        double bx = MathHelper.clamp(eye.x, box.minX, box.maxX);
        double by = MathHelper.clamp(eye.y, box.minY, box.maxY);
        double bz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
        double distance = eye.distanceTo(new Vec3d(bx, by, bz));
        double dx = target.getX() - bot.getX(), dz = target.getZ() - bot.getZ();
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        float relative = MathHelper.wrapDegrees(yaw - bot.getYaw());
        boolean visible = distance <= 24 && Math.abs(relative) <= 90 && bot.canSee(target);
        int bearing = !visible ? 9 : relative < -60 ? 0 : relative < -30 ? 1 : relative < -8 ? 2 :
            relative <= 8 ? 3 : relative <= 30 ? 4 : relative <= 60 ? 5 : 6;
        DuelAim.Sample aim = visible ? DuelSight.sample(bot, target) : null;
        float error = aim == null ? 0 : aim.pitchError();
        int vertical = !visible ? 1 : error < -15 ? 0 : error > 15 ? 2 : 1;
        double range = visible ? distance : Double.POSITIVE_INFINITY;
        int rangeBand = range < 2.5 ? 0 : range < 2.9 ? 1 : range <= 3.05 ? 2 :
            range <= 4.5 ? 3 : Double.isFinite(range) ? 4 : 5;
        float charge = bot.getAttackCooldownProgress(0.5F);
        int chargeBand = charge < 0.5F ? 0 : charge <= 0.9F ? 1 : charge < 0.99F ? 2 : 3;
        int air = bot.isOnGround() ? 0 : critical(bot) ? 3 : bot.getVelocity().y > 0 ? 1 : 2;
        Vec3d end = eye.add(bot.getRotationVec(1).multiply(2));
        boolean block = bot.getEntityWorld().raycast(new RaycastContext(eye, end,
            RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, bot)).getType() != HitResult.Type.MISS;
        int health = bot.getHealth() > 14 ? 2 : bot.getHealth() > 7 ? 1 : 0;
        String state = "DUEL," + bearing + "," + vertical + "," + rangeBand + "," + (block ? 1 : 0)
            + "," + (bot.isOnGround() ? 1 : 0) + "," + health + "," + chargeBand + "," + air
            + ",AIM," + (aim != null && aim.aimed() ? 1 : 0)
            + ",Y," + (aim == null ? 0 : DuelAim.errorBand(aim.yawError()))
            + ",V," + (aim == null ? 0 : DuelAim.errorBand(aim.pitchError()));
        return new Observation(state, bearing, bot.getHealth() + bot.getAbsorptionAmount(), charge, range, aim,
            combo.state(bot.getEntityWorld().getTime()));
    }

    private boolean[] options(Observation o) { return policy.options(o.bearing, o.range, cycle.phase(), o.aim != null && o.aim.aimed()); }
    private String key(Observation o) {
        return o.state + "," + cycle.phase().ordinal() + "," + cycle.lingerBand() + ",P4," + policy.searchDirection()
            + "," + DuelPolicy.rangeBand(o.range) + ",C," + o.combo + ",P5";
    }

    private void settle(Observation current, boolean terminal, double bonus) {
        double reward = -0.01 * DuelTiming.STEP_TICKS / 4.0 + bonus + hitReward + DuelPolicy.pursuitReward(previous.range, current.range, cycle.phase())
            + cycle.step(current.range, current.charge, DuelTiming.STEP_TICKS);
        hitReward = 0;
        reward += DuelAim.improvement(previous.aim, current.aim, mouse, aimAssist);
        if (current.aim != null && current.aim.aimed()) reward += 0.15 * DuelTiming.STEP_TICKS / 4.0;
        reward -= Math.max(0, previous.health - current.health) * 1.2;
        lastReward = reward;
        roundCarrots += reward;
        carrotsTotal += reward;
        if (training) {
            boolean[] allowed = options(current);
            agent.learn(previousState, actionIndex, reward, key(current), terminal, allowed);
            if (agent.decisions() % 200 == 0) save();
        }
    }
}
