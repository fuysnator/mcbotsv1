package local.gamebot;

import java.nio.file.Files;
import java.util.Random;

public final class TabularAgentTest {
    public static void main(String[] args) throws Exception {
        LearningProfilesTest.run();
        TrainingUpgradeTest.run();
        if (MovementPractice.sprintBonus(10, 9.7, true) <= 0
            || MovementPractice.sprintBonus(10, 10, true) != 0
            || MovementPractice.sprintBonus(10, 9, false) != 0
            || MovementPractice.sprintBonus(10, 9, true) > .2)
            throw new AssertionError("Sprint movement reward");
        var movement = MovementPractice.actions();
        boolean canSprint = false;
        for (int i = 0; i < movement.length; i++) if (movement[i]) {
            var a = TabularAgent.ACTIONS.get(i);
            if (a.attack() || a.use()) throw new AssertionError("Non-movement action");
            canSprint |= a.sprint();
        }
        if (!canSprint) throw new AssertionError("Missing sprint action");
        var clicks = new ClickDiscipline();
        if (clicks.penalty(0, 1) != 0 || clicks.penalty(10, .5f) < 2)
            throw new AssertionError("Click discipline cooldown");
        double repeated = clicks.penalty(11, .5f);
        if (repeated <= 3 || clicks.penalty(12, .5f) <= repeated)
            throw new AssertionError("Escalating click penalty");
        if (clicks.penalty(30, 1) != 0) throw new AssertionError("Charged click penalty");
        clicks.reset();
        if (clicks.penalty(31, 1) != 0) throw new AssertionError("Click reset");
        var smooth = new ControlSmoother();
        smooth.setPercent(100);
        var input = new TabularAgent.Action(1, 0, 0, 0, true, true, true, false);
        var first = smooth.apply(input, 8, -8);
        var second = smooth.apply(input, 8, -8);
        if (first.yaw() != 1 || first.pitch() != -1 || second.yaw() != 2 || first.action().sprint()
            || first.action().attack() == second.action().attack()) throw new AssertionError("Control smoothing");
        var reverse = smooth.apply(new TabularAgent.Action(-1, 0, 0, 0, false, false, false, false), -8, 0);
        if (reverse.action().forward() != 0 || reverse.yaw() != -1 || reverse.pitch() != 0)
            throw new AssertionError("Direction reversal smoothing");
        smooth.setPercent(0);
        var bypass = smooth.apply(input, 8, -8);
        if (!bypass.action().equals(input) || bypass.yaw() != 8 || bypass.pitch() != -8)
            throw new AssertionError("Smoothing bypass");
        if (DuelTiming.STEP_TICKS != 1 || DuelTiming.DECISIONS_PER_TICK != 2)
            throw new AssertionError("Two decisions per game tick");
        TrainingHistoryTest.run();
        GlobalLearningTest.run();
        BotLeaderboardTest.run();
        var combo = new ComboMeter();
        if (combo.dealt(10) != 0 || combo.dealt(20) != 1 || combo.dealt(30) != 2 || combo.best() != 3)
            throw new AssertionError("Combo rewards");
        if (combo.taken(31) != -0.5 || combo.taken(31) != 0 || combo.taken(40) != -1.5
            || combo.taken(50) != -2.5 || combo.takenAt(71) != 0)
            throw new AssertionError("Combo penalties and expiry");
        combo.dealt(72); combo.taken(73);
        if (combo.dealt(74) != 0 || combo.takenAt(74) != 0) throw new AssertionError("Combo interruption");
        if (!BotNames.arena(1, true).equals("larrythegreate1")
            || !BotNames.arena(1, false).equals("larrythegreate2")
            || BotNames.arena(100, false).length() > 16) throw new AssertionError("Bot names");
        if (SelfPlayScore.bonus(0, true) != 5 || SelfPlayScore.bonus(0, false) != -5
            || SelfPlayScore.bonus(1, true) != -5 || SelfPlayScore.bonus(1, false) != 5
            || SelfPlayScore.bonus(2, true) != 0) throw new AssertionError("Self-play bonuses");
        var score = new SelfPlayScore();
        score.record(0, 7.5, -6); score.record(1, -3, 8); score.record(2, 0.5, -1);
        if (score.rounds != 3 || score.winsA != 1 || score.winsB != 1 || score.draws != 1
            || score.carrotsA != 5 || score.carrotsB != 1) throw new AssertionError("Self-play totals");
        if (CombatRewards.bonus(3.0, 1.0F) != 6) throw new AssertionError("Perfect charged hit bonus");
        if (CombatRewards.bonus(3.0, 0.5F) != 2) throw new AssertionError("Reach bonus");
        if (CombatRewards.bonus(2.0, 1.0F) != 2) throw new AssertionError("Charge bonus");
        if (CombatRewards.bonus(3.1, 0.98F) != 0) throw new AssertionError("No bonus outside thresholds");
        if (CombatRewards.bonus(3.0, 1.0F, true) != 10) throw new AssertionError("Critical hit bonus");
        if (CombatRewards.sprintBonus(true, 1.0F) != 3 || CombatRewards.sprintBonus(true, 0.99F) != 3
            || CombatRewards.sprintBonus(false, 1.0F) != 0 || CombatRewards.sprintBonus(true, 0.98F) != 0
            || CombatRewards.sprintBonus(true, Float.NaN) != 0)
            throw new AssertionError("Sprint hit bonus");
        var cycle = new SwordCycle();
        if (cycle.step(2.4, 1, 4) >= 0) throw new AssertionError("Close-range penalty");
        cycle.step(2.8, 1, 4);
        cycle.step(2.8, 1, 4);
        if (cycle.step(2.8, 1, 4) >= 0) throw new AssertionError("Linger penalty");
        cycle.hit();
        if (cycle.step(3.5, 0.3F, 4) <= 0 || cycle.phase() != SwordCycle.Phase.RECHARGE)
            throw new AssertionError("Disengage reward");
        cycle.step(3.5, 1, 4);
        if (cycle.phase() != SwordCycle.Phase.READY || cycle.step(2.9, 1, 4) > 0)
            throw new AssertionError("Charged reentry reward");
        cycle.reset();
        double stationary = 0;
        for (int i = 0; i < 200; i++) {
            stationary += cycle.step(2.95, 1, 1);
            stationary += DuelPolicy.pursuitReward(2.95, 2.95, cycle.phase(), 1);
        }
        if (stationary > 0) throw new AssertionError("Stationary reward farming");
        cycle.hit();
        if (cycle.step(3.5, 0.5F, 1) <= 0) throw new AssertionError("Confirmed hit exit reward");
        cycle.step(2.9, 0.5F, 1);
        if (cycle.step(3.5, 0.5F, 1) > 0) throw new AssertionError("Repeated exit reward farming");
        var pursuit = new DuelPolicy();
        for (var phase : SwordCycle.Phase.values()) {
            for (int bearing : new int[] {0, 1, 2, 3, 4, 5, 6, 9}) {
                for (double range : new double[] {2.0, 2.5, 3.05, 3.4, 3.8, 4.0, 5, 20, Double.POSITIVE_INFINITY}) {
                    boolean[] allowed = pursuit.options(bearing, range, phase, false);
                    var masks = DuelDecisions.split(allowed, Double.isFinite(range) && bearing != 9);
                    boolean headFound = false, bodyFound = false;
                    boolean found = false;
                    for (int i = 0; i < allowed.length; i++) {
                        if (masks.head()[i]) {
                            headFound = true;
                            var a = TabularAgent.ACTIONS.get(i);
                            if (a.forward() != 0 || a.strafe() != 0 || a.attack() || a.jump() || a.sprint())
                                throw new AssertionError("Head decision contains body controls");
                        }
                        if (masks.body()[i]) {
                            bodyFound = true;
                            var a = TabularAgent.ACTIONS.get(i);
                            if (a.yaw() != 0 || a.pitch() != 0) throw new AssertionError("Body decision contains look controls");
                        }
                        if (!allowed[i]) continue;
                        found = true;
                        var action = TabularAgent.ACTIONS.get(i);
                        if (action.use()) throw new AssertionError("Duel used an item");
                        if (Double.isFinite(range) && bearing != 9 && action.attack())
                            throw new AssertionError("Attacked without aiming at the player");
                        if (range > 4 && Double.isFinite(range) && bearing != 9
                            && (action.forward() < 0 || action.strafe() != 0))
                            throw new AssertionError("Orbit while pursuing");
                    }
                    if (!found) throw new AssertionError("No valid duel actions");
                    if (!headFound || !bodyFound) throw new AssertionError("Missing split decision");
                }
            }
        }
        if (DuelPolicy.pursuitReward(3, Double.POSITIVE_INFINITY, SwordCycle.Phase.SEEK) >= 0
            || DuelPolicy.pursuitReward(7, 6, SwordCycle.Phase.SEEK)
                <= DuelPolicy.pursuitReward(6, 7, SwordCycle.Phase.SEEK))
            throw new AssertionError("Pursuit rewards");
        for (int bearing : new int[] {0, 1, 2, 3, 4, 5, 6}) {
            var closing = DuelDecisions.split(pursuit.options(bearing, 5, SwordCycle.Phase.SEEK, false), true).body();
            boolean forward = false, idle = false;
            for (int i = 0; i < closing.length; i++) if (closing[i]) {
                var action = TabularAgent.ACTIONS.get(i);
                if (action.strafe() != 0 || action.forward() < 0) throw new AssertionError("Wide orbit allowed");
                forward |= action.forward() > 0;
                idle |= action.forward() == 0;
            }
            if (idle != (bearing != 3) || forward != (bearing >= 2 && bearing <= 4)) throw new AssertionError("Approach alignment");
        }
        if (DuelPolicy.pursuitReward(6, 6, SwordCycle.Phase.SEEK) >= 0
            || DuelPolicy.pursuitReward(6, 5, SwordCycle.Phase.SEEK) <= 0)
            throw new AssertionError("Orbit time cost");
        String key = DuelDecisions.policyKey("DUEL,3", SwordCycle.Phase.SEEK, 0, 1, 3, 0, "1,2", 0);
        if (!key.equals("DUEL,3,0,0,P4,1,1,C,0,P5,M,1,2")
            || !DuelDecisions.bodyKey(key).endsWith(",P5,M,1,2,B2"))
            throw new AssertionError("Shared policy state format");
        boolean[] aimedActions = pursuit.options(3, 2.9, SwordCycle.Phase.SEEK, true);
        boolean canHit = false;
        for (int i = 0; i < aimedActions.length; i++)
            canHit |= aimedActions[i] && TabularAgent.ACTIONS.get(i).attack();
        if (!canHit) throw new AssertionError("Aimed sword attacks unavailable");
        boolean movingLook = false, movingLookHit = false, strafeLook = false;
        for (int i = 0; i < aimedActions.length; i++) {
            if (!aimedActions[i]) continue;
            var a = TabularAgent.ACTIONS.get(i);
            boolean look = a.yaw() != 0 || a.pitch() != 0;
            movingLook |= a.forward() != 0 && look;
            movingLookHit |= a.forward() != 0 && look && a.attack();
            strafeLook |= a.strafe() != 0 && look;
        }
        if (!(movingLook && movingLookHit && strafeLook)) throw new AssertionError("Combined controls unavailable");
        double scale = MouseQuantizer.scale(0.5, false);
        if (Math.abs(scale - 1.0) > 0.000001) throw new AssertionError("Default sensitivity scale");
        if (MouseQuantizer.counts(0.43f, scale) != 3) throw new AssertionError("Whole mouse counts");
        var whole = MouseQuantizer.tenthStep(scale);
        if (whole == null || whole.counts() != 2 || Math.abs(whole.degrees() - .3f) > 1e-6)
            throw new AssertionError("Default tenth-degree step");
        if (MouseQuantizer.tenthUnits(24, whole) != 80 || MouseQuantizer.tenthUnits(-15, whole) != -50)
            throw new AssertionError("Tenth-degree action units");
        var customScale = MouseQuantizer.scale(0.37, false);
        var customStep = MouseQuantizer.controlStep(customScale);
        if (customStep == null || customStep.counts() < 1 || customStep.degrees() <= 0)
            throw new AssertionError("Custom sensitivity step");
        if (Math.abs(customStep.counts() * customScale * 0.15 - customStep.degrees()) > 0.001)
            throw new AssertionError("Custom sensitivity step accuracy");
        if (!MouseQuantizer.nearTenth(-20.1f) || MouseQuantizer.nearTenth(-20.21f)
            || Math.abs(MouseQuantizer.snap(-20.21f) + 20.2f) > 1e-5)
            throw new AssertionError("Tenth-degree rotation validation");
        if (DuelAim.assistUnits(90, whole, 10) != 10 || DuelAim.assistUnits(-90, whole, 100) != -40
            || DuelAim.assistUnits(90, whole, 0) != 0 || DuelAim.assistUnits(.5f, whole, 10) != 0)
            throw new AssertionError("Bounded angular assistance");
        if (DuelAim.improvement(new DuelAim.Sample(20, 0, false), new DuelAim.Sample(5, 0, true)) <= 0
            || DuelAim.improvement(new DuelAim.Sample(5, 0, true), new DuelAim.Sample(20, 0, false)) >= 0)
            throw new AssertionError("Aim improvement reward");
        if (CombatRewards.precisionBonus(0) != 1 || CombatRewards.precisionBonus(8) != 0
            || CombatRewards.precisionBonus(4) <= 0 || CombatRewards.precisionBonus(Double.NaN) != 0)
            throw new AssertionError("Optimal aim precision bonus");
        var correction = new DuelAim.Assist();
        var anchor = new AimAnchor();
        var opponent = java.util.UUID.randomUUID();
        if (anchor.sample(opponent, 0, false) != AimAnchor.HEAD) throw new AssertionError("Head anchor");
        double jumping = anchor.sample(opponent, 1, true);
        if (jumping >= AimAnchor.HEAD || jumping <= AimAnchor.LEGS
            || anchor.sample(opponent, 1, true) != jumping) throw new AssertionError("Smooth jump anchor");
        for (int tick = 2; tick < 12; tick++) anchor.sample(opponent, tick, true);
        if (Math.abs(anchor.sample(opponent, 12, true) - AimAnchor.LEGS) > 1e-6) throw new AssertionError("Leg anchor");
        var all = new boolean[TabularAgent.ACTIONS.size()]; java.util.Arrays.fill(all, true);
        var stable = DuelDecisions.stabilize(DuelDecisions.split(all, true), new DuelAim.Sample(0, 0, true));
        boolean idleLook = false;
        for (int i = 0; i < stable.head().length; i++) if (stable.head()[i]) {
            var a = TabularAgent.ACTIONS.get(i);
            if (a.yaw() != 0 || a.pitch() != 0) throw new AssertionError("Aligned look twitch");
            idleLook = true;
        }
        if (!idleLook) throw new AssertionError("Missing hold action");
        var small = new DuelAim.Sample(20, 20, true, 4, 4, 0);
        int turns = 0;
        for (int i = 0; i < 5; i++) {
            var turn = correction.apply(small, new MouseQuantizer.TenthStep(1, 1), 10);
            turns += turn.yaw();
            if (turn.pitch() != 0) throw new AssertionError("Unexpected pitch correction");
        }
        if (turns != 2) throw new AssertionError("Fractional assist correction");
        correction.reset();
        correction.apply(small, new MouseQuantizer.TenthStep(1, 1), 10);
        var reverseAssist = correction.apply(new DuelAim.Sample(0, 0, true, 4, -4, 0),
            new MouseQuantizer.TenthStep(1, 1), 10);
        if (reverseAssist.yaw() != 0) throw new AssertionError("Assist reversal");
        var offPoint = new DuelAim.Sample(2, 0, true, 6);
        var onPoint = new DuelAim.Sample(2, 0, true, 1);
        if (DuelAim.improvement(offPoint, onPoint) <= 0 || DuelAim.improvement(onPoint, onPoint) != 0)
            throw new AssertionError("Optimal point shaping");
        if (DuelAim.improvement(new DuelAim.Sample(30, 0, false), new DuelAim.Sample(27, 0, false), whole, 10) > 0.00001)
            throw new AssertionError("Assistance alone earned aim improvement reward");
        boolean[] aiming = pursuit.options(3, 5, SwordCycle.Phase.SEEK, false);
        boolean yawLeft = false, yawRight = false, pitchUp = false, pitchDown = false;
        for (int i = 0; i < aiming.length; i++) {
            if (!aiming[i]) continue;
            var action = TabularAgent.ACTIONS.get(i);
            yawLeft |= action.yaw() < 0; yawRight |= action.yaw() > 0;
            pitchUp |= action.pitch() < 0; pitchDown |= action.pitch() > 0;
        }
        if (!(yawLeft && yawRight && pitchUp && pitchDown)) throw new AssertionError("Learned aim actions blocked");
        for (int count : new int[] {-161, -3, 0, 3, 161}) {
            int total = 0;
            for (int tick = 0; tick < 4; tick++) total += MouseQuantizer.portion(count, tick, 4);
            if (total != count) throw new AssertionError("Mouse count distribution");
        }
        if (MouseQuantizer.portion(1, 0, DuelTiming.STEP_TICKS) != 1
            || MouseQuantizer.portion(-1, 0, DuelTiming.STEP_TICKS) != -1)
            throw new AssertionError("Look input should begin immediately");
        TabularAgent agent = new TabularAgent(new Random(7));
        var replayTest = new TabularAgent(new Random(11));
        for (int i = 0; i < 100; i++) replayTest.learn("DUEL,s", 0, 1, "DUEL,n", true);
        if (replayTest.updates() != 100 + 68 * 4) throw new AssertionError("Replay update count");
        replayTest.setReplayUpdates(0);
        replayTest.setExplorationPercent(35);
        if (Math.abs(replayTest.epsilon() - 0.35) > 0.00001) throw new AssertionError("Exploration override");
        long before = replayTest.updates();
        replayTest.learn("DUEL,s", 0, 1, "DUEL,n", true);
        if (replayTest.updates() != before + 1) throw new AssertionError("Replay disabled");
        replayTest.setExplorationPercent(-1);
        if (replayTest.epsilon() <= 0.35) throw new AssertionError("Automatic exploration");
        for (int i = 0; i < 1000; i++) {
            int action = agent.choose("sword-test", true, true);
            if (TabularAgent.ACTIONS.get(action).use()) throw new AssertionError("Sword mode used an item");
        }
        agent = new TabularAgent(new Random(7));
        int preferred = 3;
        for (int i = 0; i < 5000; i++) {
            int action = agent.choose("test", true);
            agent.learn("test", action, action == preferred ? 2 : -1, "test", true);
        }
        for (int i = 0; i < 100; i++) {
            if (agent.choose("test", false) != preferred) throw new AssertionError("Policy did not learn");
        }
        var directory = Files.createTempDirectory("gamebot-agent-test");
        var file = directory.resolve("model.tsv");
        try {
            agent.save(file);
            TabularAgent restored = new TabularAgent(new Random(8));
            restored.load(file);
            if (restored.decisions() != agent.decisions()) throw new AssertionError("Step count was not restored");
            if (Math.abs(restored.epsilon() - agent.epsilon()) > 1e-12)
                throw new AssertionError("Exploration age was not restored");
            if (restored.choose("test", false) != preferred) throw new AssertionError("Policy was not restored");
            if (restored.epsilon() >= 0.9) throw new AssertionError("Exploration did not decay");
            Files.writeString(file, "gamebot-q-v1\t123\nDUEL,legacy" + "\t0".repeat(37) + "\n");
            restored.load(file);
            if (restored.decisions() != 123) throw new AssertionError("Previous action table did not load");
            Files.writeString(file, "gamebot-q-v1\t124\nDUEL,legacy\t5" + "\t0".repeat(53) + "\n");
            restored.load(file);
            if (restored.decisions() != 124 || restored.choose("DUEL,legacy", false) != 0)
                throw new AssertionError("1.13 policy indices were not preserved");
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
        System.out.println("Q-learning and persistence tests passed.");
    }
}
