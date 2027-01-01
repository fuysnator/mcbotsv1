package local.gamebot;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.ArrayDeque;
import java.util.Random;
import java.util.Set;
import java.util.Properties;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class GameBotClient implements ClientModInitializer {
    private enum Mode { OFF, DUEL, CONTROL, FOLLOW, GO }
    private record Observation(String state, LivingEntity target, double distance,
                               float targetHealth, float health, double x, double z,
                               double combatRange, float charge, int bearing, DuelAim.Sample aim, boolean sprinting) {}
    private record HitSample(LivingEntity target, float health, double distance, float charge,
                             boolean critical, boolean sprinting, double aimError, long tick) {}
    private record PendingPolicy(Mode mode, String name) {}
    private record LocalPolicy(TabularAgent agent, boolean training, boolean canSave, int aimAssist, int smoothing) {}

    private static final int STEP_TICKS = DuelTiming.STEP_TICKS;
    private static final double NEAREST_DUEL_RANGE = 64.0;
    private TabularAgent agent = new TabularAgent(new Random());
    private final DecisionHud hud = new DecisionHud();
    private final ControlSmoother smoother = new ControlSmoother();
    private final DuelAim.Assist aimCorrection = new DuelAim.Assist();
    private final AimAnchor aimAnchor = new AimAnchor();
    private final OpponentMemory memory = new OpponentMemory();
    private final DuelReturns returns = new DuelReturns();
    private TabularAgent.Action appliedAction;
    private final Set<Long> visited = new HashSet<>();
    private Path model = FabricLoader.getInstance().getConfigDir().resolve("gamebot-q.tsv");
    private LearningProfiles profiles;
    private final ProfileDownload profileDownload = new ProfileDownload();
    private PendingPolicy pendingPolicy;
    private LocalPolicy localPolicy;
    private final Path learningConfig = FabricLoader.getInstance().getConfigDir().resolve("gamebot-training.properties");
    private Mode mode = Mode.OFF;
    private boolean training = true;
    private boolean canSave = true;
    private boolean ownsKeys;
    private boolean localControl;
    private boolean localHud = true;
    private int aimAssist = 10;
    private boolean arrived;
    private String playerName = "";
    private int goalX;
    private int goalZ;
    private int stepTicks;
    private int actionIndex;
    private int headIndex;
    private int mouseX;
    private int mouseY;
    private int mouseInvert;
    private double mouseScale;
    private MouseQuantizer.TenthStep mouseStep;
    private double lastScale = -1;
    private boolean exactGrid = true;
    private int ticksSinceAttack = 100;
    private double lastReward;
    private double hitBonuses;
    private long combatTick;
    private final ArrayDeque<HitSample> pendingHits = new ArrayDeque<>();
    private final SwordCycle swordCycle = new SwordCycle();
    private final ComboMeter combo = new ComboMeter();
    private final ClickDiscipline clicks = new ClickDiscipline();
    private final DuelPolicy duelPolicy = new DuelPolicy();
    private String previousState;
    private String previousHeadState;
    private Observation previous;
    private KeyBinding stopKey;
    private KeyBinding statsKey;
    private KeyBinding decisionKey;
    private KeyBinding duelNearestKey;
    private SelfPlayStatsPayload selfPlayStats;
    private SelfPlayHistoryPayload selfPlayHistory;
    private boolean openStatsRequested;
    private boolean openProfilesRequested;
    private boolean openDecisionsRequested;

    @Override
    public void onInitializeClient() {
        loadLearningSettings();
        try {
            profiles = new LearningProfiles(FabricLoader.getInstance().getConfigDir().resolve("botlearn/client"), model, "client-q.tsv");
            applyLocalProfileSettings(profiles.settings(profiles.active()));
            model = profiles.model(profiles.active());
        } catch (IOException | IllegalArgumentException e) {
            profiles = null;
            System.err.println("[Game Bot] Could not open local profiles: " + e);
        }
        try {
            agent.load(model);
        } catch (IOException e) {
            canSave = false;
            System.err.println("[Game Bot] Could not load model; existing file will be preserved: " + e);
        }
        var controlsCategory = KeyBinding.Category.create(Identifier.of("gamebot", "controls"));
        stopKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.gamebot.stop", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F8,
            controlsCategory));
        statsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.gamebot.selfplay_stats", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_O,
            controlsCategory));
        decisionKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.gamebot.decisions", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F9,
            controlsCategory));
        duelNearestKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.gamebot.duel_nearest", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K,
            controlsCategory));
        ClientPlayNetworking.registerGlobalReceiver(SelfPlayStatsPayload.ID, (payload, context) -> {
            selfPlayStats = payload;
        });
        ClientPlayNetworking.registerGlobalReceiver(SelfPlayHistoryPayload.ID, (payload, context) -> selfPlayHistory = payload);
        ClientPlayNetworking.registerGlobalReceiver(ProfilePayload.ID, (payload, context) -> {
            var client = context.client();
            if (payload.open()) client.setScreen(new ProfileScreen(payload, null, this::requestProfileImport));
            else if (client.currentScreen instanceof ProfileScreen screen) screen.update(payload);
            selfPlayHistory = null;
        });
        ClientPlayNetworking.registerGlobalReceiver(ProfileChunk.ID, (payload, context) -> receiveProfileChunk(context.client(), payload));
        ClientPlayNetworking.registerGlobalReceiver(BotCommandPayload.ID, (payload, context) -> {
            if (localControl) return;
            MinecraftClient client = context.client();
            switch (payload.command()) {
                case "hud_on" -> hud.enable(true);
                case "hud_off" -> hud.enable(false);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(DecisionPayload.ID, (payload, context) -> {
            if (!localControl) hud.accept(payload);
        });
        HudElementRegistry.addLast(Identifier.of("gamebot", "decisions"), (draw, tickCounter) -> hud.render(draw));
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            MinecraftClient client = MinecraftClient.getInstance();
            if (usesDuelPolicy() && player == client.player && hand == Hand.MAIN_HAND
                && player.getMainHandStack().isIn(ItemTags.SWORDS)
                && entity instanceof LivingEntity target && (mode == Mode.CONTROL ? target instanceof HostileEntity
                    : target.getName().getString().equalsIgnoreCase(playerName))) {
                EntityHitResult ray = hit != null ? hit :
                    client.crosshairTarget instanceof EntityHitResult crosshair ? crosshair : null;
                if (ray != null && ray.getEntity() == entity) {
                    float charge = player.getAttackCooldownProgress(0.5F);
                    boolean critical = charge > 0.9F && criticalMovement(player);
                    pendingHits.addLast(new HitSample(target, target.getHealth(),
                        player.getEyePos().distanceTo(ray.getPos()), charge, critical, player.isSprinting(),
                        DuelSight.optimalError(player, target,
                            aimAnchor.sample(target.getUuid(), world.getTime(), !target.isOnGround())), combatTick));
                    while (pendingHits.size() > 8) pendingHits.removeFirst();
                }
            }
            return ActionResult.PASS;
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(literal("gamebot")
                .then(literal("profiles").executes(context -> { openProfilesRequested = true; return 1; }))
                .then(literal("stats").executes(context -> {
                    openStatsRequested = true;
                    return 1;
                }))
                .then(literal("stop").executes(context -> {
                    userStop(MinecraftClient.getInstance());
                    return 1;
                }))
                .then(literal("status").executes(context -> {
                    MinecraftClient client = MinecraftClient.getInstance();
                    say(client, String.format(java.util.Locale.ROOT,
                        "Mode %s | policy %s | learning %s | steps %d | states %d | epsilon %.2f | replay %d | aim assist %d%% | updates %d | last reward %.2f",
                        mode, localPolicy == null ? "local" : "BotLearn", training ? "on" : "off", agent.decisions(), agent.states(), agent.epsilon(), agent.replayUpdates(), aimAssist, agent.updates(), lastReward));
                    return 1;
                }))
                .then(literal("learn").then(literal("on").executes(context -> {
                    stop(MinecraftClient.getInstance(), false);
                    training = true;
                    saveLocalProfileSettings();
                    say(MinecraftClient.getInstance(), "Learning on.");
                    return 1;
                })).then(literal("off").executes(context -> {
                    stop(MinecraftClient.getInstance(), false);
                    training = false;
                    saveLocalProfileSettings();
                    say(MinecraftClient.getInstance(), "Learning off. Start a mode to use the saved policy.");
                    return 1;
                })).then(literal("aimassist").then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(context ->
                    setAimAssist(IntegerArgumentType.getInteger(context, "percent")))))
                  .then(literal("smooth").then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(context ->
                    setSmoothing(IntegerArgumentType.getInteger(context, "percent")))))
                  .then(literal("replay").then(argument("updates", IntegerArgumentType.integer(0, 16)).executes(context ->
                    learningSettings(IntegerArgumentType.getInteger(context, "updates"), agent.explorationPercent()))))
                  .then(literal("explore")
                    .then(literal("auto").executes(context -> learningSettings(agent.replayUpdates(), -1)))
                    .then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(context ->
                        learningSettings(agent.replayUpdates(), IntegerArgumentType.getInteger(context, "percent"))))))
                .then(literal("control").executes(context -> {
                    startLocal(MinecraftClient.getInstance(), Mode.CONTROL, "");
                    return 1;
                }).then(argument("player", StringArgumentType.word()).executes(context -> {
                    startLocal(MinecraftClient.getInstance(), Mode.DUEL, StringArgumentType.getString(context, "player"));
                    return 1;
                })))
                .then(literal("duel").then(argument("player", StringArgumentType.word()).executes(context -> {
                    startLocal(MinecraftClient.getInstance(), Mode.DUEL, StringArgumentType.getString(context, "player"));
                    return 1;
                })))
                .then(literal("follow").then(argument("player", StringArgumentType.word()).executes(context -> {
                    startLocal(MinecraftClient.getInstance(), Mode.FOLLOW, StringArgumentType.getString(context, "player"));
                    return 1;
                })))
                .then(literal("hud")
                    .then(literal("on").executes(context -> localHud(MinecraftClient.getInstance(), true)))
                    .then(literal("off").executes(context -> localHud(MinecraftClient.getInstance(), false))))
                .then(literal("decisions").executes(context -> localHud(MinecraftClient.getInstance(), !localHud))
                    .then(literal("view").executes(context -> {
                        openDecisionsRequested = true; return 1;
                    })))
                .then(literal("go").then(argument("x", IntegerArgumentType.integer())
                    .then(argument("z", IntegerArgumentType.integer()).executes(context -> {
                        MinecraftClient client = MinecraftClient.getInstance();
                        startLocal(client, Mode.GO, "");
                        goalX = IntegerArgumentType.getInteger(context, "x");
                        goalZ = IntegerArgumentType.getInteger(context, "z");
                        return 1;
                    }))))));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            profileDownload.close();
            stop(client, false);
            hud.enable(false);
            selfPlayStats = null;
            selfPlayHistory = null;
            openStatsRequested = false;
        });
    }

    private void startLocal(MinecraftClient client, Mode next, String name) {
        if ((next == Mode.DUEL || next == Mode.CONTROL) && ClientPlayNetworking.canSend(PolicySyncRequest.ID)) {
            if (client.player == null || client.world == null) return;
            if (profileDownload.name() != null && pendingPolicy == null) {
                say(client, "Finish the profile import before starting GameBot."); return;
            }
            stop(client, false);
            try {
                profileDownload.start("active");
                pendingPolicy = new PendingPolicy(next, name);
                ClientPlayNetworking.send(new PolicySyncRequest(0));
                say(client, "Loading the active BotLearn policy...");
            } catch (IOException e) {
                profileDownload.close(); pendingPolicy = null;
                say(client, "Could not load the BotLearn policy.");
            }
            return;
        }
        if ((next == Mode.DUEL || next == Mode.CONTROL) && client.world != null)
            say(client, "BotLearn sync unavailable. Using the local GameBot policy.");
        beginLocal(client, next, name);
    }

    private boolean beginLocal(MinecraftClient client, Mode next, String name) {
        if (start(client, next, name)) {
            localControl = true;
            hud.clear();
            hud.enable(localHud);
            return true;
        }
        return false;
    }

    private void startNearestDuel(MinecraftClient client) {
        var player = client.player;
        if (player == null || client.world == null) return;
        PlayerEntity target = null;
        double best = NEAREST_DUEL_RANGE;
        for (Entity entity : client.world.getEntities()) {
            if (!(entity instanceof PlayerEntity candidate) || candidate == player
                || !candidate.isAlive() || candidate.isSpectator()) continue;
            double distance = player.distanceTo(candidate);
            if (distance > best) continue;
            if (distance == best && target != null && !player.canSee(candidate)) continue;
            best = distance;
            target = candidate;
        }
        if (target == null) {
            say(client, "No player, bot or NPC within " + (int) NEAREST_DUEL_RANGE + " blocks.");
            return;
        }
        startLocal(client, Mode.DUEL, target.getName().getString());
    }

    private void loadLearningSettings() {
        if (!Files.exists(learningConfig)) return;
        try (var in = Files.newInputStream(learningConfig)) {
            Properties p = new Properties();
            p.load(in);
            int replay = Integer.parseInt(p.getProperty("replay", "4"));
            int explore = Integer.parseInt(p.getProperty("explore", "-1"));
            agent.setReplayUpdates(Math.max(0, Math.min(16, replay)));
            agent.setExplorationPercent(Math.max(-1, Math.min(100, explore)));
            aimAssist = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("aimassist", "10"))));
            smoother.setPercent(Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("smooth", "35")))));
        } catch (IOException | NumberFormatException e) {
            System.err.println("[Game Bot] Could not load training settings: " + e);
        }
    }

    private int learningSettings(int replay, int explore) {
        if (localPolicy != null || pendingPolicy != null) stop(MinecraftClient.getInstance(), false);
        agent.setReplayUpdates(replay);
        agent.setExplorationPercent(explore);
        if (profiles != null) {
            saveLocalProfileSettings();
            say(MinecraftClient.getInstance(), "Replay " + replay + " | exploration " + (explore < 0 ? "auto" : explore + "%")
                + " | aim assist " + aimAssist + "% | smoothing " + smoother.percent() + "%");
            return 1;
        }
        Properties p = new Properties();
        p.setProperty("replay", "" + replay);
        p.setProperty("explore", "" + explore);
        p.setProperty("aimassist", "" + aimAssist);
        p.setProperty("smooth", "" + smoother.percent());
        try {
            Files.createDirectories(learningConfig.getParent());
            try (var out = Files.newOutputStream(learningConfig)) { p.store(out, "Game Bot training"); }
        } catch (IOException e) { System.err.println("[Game Bot] Could not save training settings: " + e); }
        say(MinecraftClient.getInstance(), "Replay " + replay + " | exploration " + (explore < 0 ? "auto" : explore + "%")
            + " | aim assist " + aimAssist + "% | smoothing " + smoother.percent() + "%");
        return 1;
    }

    private Properties localProfileSettings() {
        Properties p = new Properties();
        p.setProperty("training", "" + training); p.setProperty("replay", "" + agent.replayUpdates());
        p.setProperty("explore", "" + agent.explorationPercent()); p.setProperty("aimassist", "" + aimAssist);
        p.setProperty("smooth", "" + smoother.percent());
        p.setProperty("neural", "" + agent.neuralEnabled());
        return p;
    }

    private void profileNotice(MinecraftClient client, String message) {
        if (client.currentScreen instanceof ProfileScreen screen) screen.notice(message);
        say(client, message);
    }

    private void requestProfileImport(String name) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (profiles == null || !ClientPlayNetworking.canSend(ProfileRequest.ID)) {
            profileNotice(client, "Profile import is unavailable on this server."); return;
        }
        if (profileDownload.name() != null) { profileNotice(client, "A profile import is already in progress."); return; }
        try {
            profileDownload.start(name);
            ClientPlayNetworking.send(ProfileRequest.export(name, 0));
            profileNotice(client, "Importing " + name + "...");
        } catch (IOException | IllegalArgumentException e) {
            profileDownload.close(); profileNotice(client, "Could not start profile import.");
        }
    }

    private void receiveProfileChunk(MinecraftClient client, ProfileChunk chunk) {
        if (profileDownload.name() == null) return;
        try {
            if (!profileDownload.accept(chunk)) {
                if (pendingPolicy != null) ClientPlayNetworking.send(new PolicySyncRequest(profileDownload.received()));
                else ClientPlayNetworking.send(ProfileRequest.export(profileDownload.name(), profileDownload.received()));
                return;
            }
            if (pendingPolicy != null) {
                finishPolicySync(client);
                return;
            }
            String imported = profiles.importArchive(profileDownload.name(), profileDownload.file());
            profileDownload.close();
            stop(client, false);
            handleLocalProfile(ProfileRequest.select(imported));
            if (profiles.active().equals(imported)) {
                client.setScreen(new ProfileScreen(localSnapshot("Imported and selected: " + imported), this::handleLocalProfile));
                say(client, "Imported and selected " + imported + ".");
            } else profileNotice(client, "Imported as " + imported + ". Select it in /gamebot profiles.");
        } catch (IOException | IllegalArgumentException e) {
            profileDownload.close();
            pendingPolicy = null;
            System.err.println("[Game Bot] Profile import failed: " + e);
            profileNotice(client, "Profile import failed: " + (e.getMessage() == null ? "check the log" : e.getMessage()));
        }
    }

    private void finishPolicySync(MinecraftClient client) throws IOException {
        PendingPolicy pending = pendingPolicy;
        Path work = Files.createTempDirectory("gamebot-policy-");
        Path model = work.resolve("model.tsv");
        try {
            Properties settings = ProfileArchive.read(profileDownload.file(), model);
            var replacement = new TabularAgent(new Random());
            replacement.load(model);
            pendingPolicy = null;
            profileDownload.close();
            if (!beginLocal(client, pending.mode(), pending.name())) return;
            localPolicy = new LocalPolicy(agent, training, canSave, aimAssist, smoother.percent());
            agent = replacement;
            applyLocalProfileSettings(settings);
            training = false;
            canSave = false;
            say(client, "Using the active BotLearn policy. F8 stops GameBot.");
        } finally {
            Files.deleteIfExists(NeuralValue.sidecar(model));
            Files.deleteIfExists(model);
            Files.deleteIfExists(work);
        }
    }

    private void saveLocalProfileSettings() {
        if (profiles == null) return;
        try { profiles.saveSettings(profiles.active(), localProfileSettings()); }
        catch (IOException e) { System.err.println("[Game Bot] Could not save local profile settings: " + e); }
    }

    private void applyLocalProfileSettings(Properties p) {
        if (p.isEmpty()) return;
        training = Boolean.parseBoolean(p.getProperty("training", "" + training));
        agent.setNeuralEnabled(Boolean.parseBoolean(p.getProperty("neural", "" + agent.neuralEnabled())));
        agent.setReplayUpdates(LearningProfiles.number(p, "replay", agent.replayUpdates(), 0, 16));
        agent.setExplorationPercent(LearningProfiles.number(p, "explore", agent.explorationPercent(), -1, 100));
        aimAssist = LearningProfiles.number(p, "aimassist", aimAssist, 0, 100);
        smoother.setPercent(LearningProfiles.number(p, "smooth", smoother.percent(), 0, 100));
    }

    private ProfilePayload localSnapshot(String message) throws IOException {
        return new ProfilePayload(false, profiles.active(), profiles.names(), training, agent.neuralEnabled(), false, 0, agent.replayUpdates(),
            agent.explorationPercent(), aimAssist, smoother.percent(), 0, 0, -1, 0, 0, 0, 0, 0, 0, 0, message);
    }

    private void handleLocalProfile(ProfileRequest request) {
        if (localPolicy != null || pendingPolicy != null) stop(MinecraftClient.getInstance(), false);
        String message = "";
        try {
            if (request.action().equals("create") || request.action().equals("select")) {
                String id = LearningProfiles.normalize(request.name());
                if (request.action().equals("create")) {
                    id = profiles.create(id); profiles.saveSettings(id, localProfileSettings());
                }
                if (!profiles.names().contains(id)) throw new IllegalArgumentException("Unknown profile.");
                if (!id.equals(profiles.active())) {
                    Properties settings = profiles.settings(id);
                    var replacement = new TabularAgent(new Random());
                    replacement.load(profiles.model(id));
                    profiles.saveSettings(profiles.active(), localProfileSettings());
                    if (canSave && agent.decisions() > 0) agent.save(model);
                    profiles.activate(id);
                    model = profiles.model(id); agent = replacement; canSave = true;
                    applyLocalProfileSettings(settings);
                    previous = null; returns.clear(); pendingHits.clear(); hitBonuses = 0;
                    smoother.reset(); aimCorrection.reset(); aimAnchor.reset(); swordCycle.reset(); duelPolicy.reset(); stepTicks = 0;
                }
                message = "Active profile: " + id;
            } else if (request.action().equals("apply")) {
                if (!request.name().equals(profiles.active())) throw new IllegalArgumentException("Active profile changed. Reload settings.");
                if (request.replay() < 0 || request.replay() > 16 || request.explore() < -1 || request.explore() > 100
                    || request.aim() < 0 || request.aim() > 100 || request.smooth() < 0 || request.smooth() > 100)
                    throw new IllegalArgumentException("Settings are outside their allowed ranges.");
                training = request.training(); agent.setReplayUpdates(request.replay()); agent.setExplorationPercent(request.explore());
                agent.setNeuralEnabled(request.neural());
                aimAssist = request.aim(); aimCorrection.reset(); smoother.setPercent(request.smooth()); agent.clearReplay(); previous = null; returns.clear();
                profiles.saveSettings(profiles.active(), localProfileSettings()); message = "Settings saved.";
            } else message = "Settings refreshed.";
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[Game Bot] Local profile operation failed: " + e);
            message = e instanceof IllegalArgumentException ? e.getMessage() : "Profile operation failed. Check the log.";
        }
        try {
            if (MinecraftClient.getInstance().currentScreen instanceof ProfileScreen screen) screen.update(localSnapshot(message));
        } catch (IOException e) { System.err.println("[Game Bot] Could not list local profiles: " + e); }
    }

    private int setAimAssist(int percent) {
        if (localPolicy != null || pendingPolicy != null) stop(MinecraftClient.getInstance(), false);
        if (aimAssist != percent) {
            aimAssist = percent;
            aimCorrection.reset();
            agent.clearReplay();
            previous = null;
            returns.clear();
            stepTicks = 0;
        }
        return learningSettings(agent.replayUpdates(), agent.explorationPercent());
    }

    private int setSmoothing(int percent) {
        if (localPolicy != null || pendingPolicy != null) stop(MinecraftClient.getInstance(), false);
        smoother.setPercent(percent);
        agent.clearReplay();
        previous = null;
        returns.clear();
        stepTicks = 0;
        return learningSettings(agent.replayUpdates(), agent.explorationPercent());
    }

    private int localHud(MinecraftClient client, boolean value) {
        localHud = value;
        hud.clear();
        hud.enable(value);
        say(client, "Local decision HUD " + (value ? "on" : "off") + ".");
        return 1;
    }

    private void openDecisionScreen(MinecraftClient client) {
        if (client.world == null || client.currentScreen != null) return;
        if (!hud.enabled()) hud.enable(true);
        client.setScreen(new DecisionScreen(hud, decisionKey));
    }

    private boolean start(MinecraftClient client, Mode next, String name) {
        if (client.player == null || client.world == null) return false;
        if ((next == Mode.DUEL || next == Mode.FOLLOW) &&
            client.player.getName().getString().equalsIgnoreCase(name)) {
            say(client, "Choose another player.");
            return false;
        }
        stop(client, false);
        String problem = aimProblem(client, false);
        if (problem != null) {
            say(client, problem);
            return false;
        }
        client.player.setYaw(MouseQuantizer.snap(client.player.getYaw()));
        client.player.setPitch(MouseQuantizer.snap(client.player.getPitch()));
        mode = next;
        playerName = name;
        previous = null;
        returns.clear();
        visited.clear();
        arrived = false;
        stepTicks = 0;
        ticksSinceAttack = 100;
        lastReward = 0;
        hitBonuses = 0;
        pendingHits.clear();
        swordCycle.reset();
        combo.reset();
        clicks.reset();
        duelPolicy.reset();
        say(client, "Mode: " + mode + ". F8 stops.");
        return true;
    }

    private String aimProblem(MinecraftClient client) { return aimProblem(client, true); }

    private String aimProblem(MinecraftClient client, boolean requireTenthAngles) {
        if (client.options.smoothCameraEnabled) return "Disable smooth camera for tenth-degree rotation.";
        if (requireTenthAngles && exactGrid
            && (!MouseQuantizer.nearTenth(client.player.getYaw()) || !MouseQuantizer.nearTenth(client.player.getPitch())))
            return "Camera rotation left the 0.1-degree grid. Restart control to round it.";
        boolean spyglass = client.options.getPerspective().isFirstPerson() && client.player.isUsingSpyglass();
        double scale = MouseQuantizer.scale(client.options.getMouseSensitivity().getValue(), spyglass);
        if (scale != lastScale) {
            mouseStep = MouseQuantizer.controlStep(scale);
            exactGrid = MouseQuantizer.tenthStep(scale) != null;
            lastScale = scale;
        }
        return mouseStep == null ? "This sensitivity cannot produce a usable mouse step." : null;
    }

    private void stop(MinecraftClient client, boolean announce) {
        if (pendingPolicy != null) { pendingPolicy = null; profileDownload.close(); }
        smoother.reset();
        aimCorrection.reset();
        aimAnchor.reset();
        memory.reset();
        if (previous != null && client.player != null && client.world != null) {
            Observation current = observe(client);
            settle(current, true, 0);
        }
        previous = null;
        mode = Mode.OFF;
        returns.clear();
        if (localControl) hud.enable(false);
        localControl = false;
        pendingHits.clear();
        hitBonuses = 0;
        swordCycle.reset();
        clicks.reset();
        release(client);
        save();
        if (localPolicy != null) {
            agent = localPolicy.agent(); training = localPolicy.training(); canSave = localPolicy.canSave();
            aimAssist = localPolicy.aimAssist(); smoother.setPercent(localPolicy.smoothing());
            localPolicy = null;
        }
        if (announce) say(client, "Stopped.");
    }

    private void userStop(MinecraftClient client) {
        stop(client, true);
    }

    private void say(MinecraftClient client, String message) {
        if (client.player != null) client.player.sendMessage(Text.literal("[Game Bot] " + message), false);
    }

    private void save() {
        if (!canSave || !training || agent.decisions() == 0) return;
        try {
            agent.save(model);
        } catch (IOException e) {
            System.err.println("[Game Bot] Could not save model: " + e);
        }
    }

    private void release(MinecraftClient client) {
        smoother.reset();
        aimCorrection.reset();
        if (!ownsKeys || client.options == null) return;
        var options = client.options;
        options.forwardKey.setPressed(false);
        options.backKey.setPressed(false);
        options.leftKey.setPressed(false);
        options.rightKey.setPressed(false);
        options.jumpKey.setPressed(false);
        options.sprintKey.setPressed(false);
        options.useKey.setPressed(false);
        ownsKeys = false;
        KeyBinding.updatePressedStates();
    }

    private void tick(MinecraftClient client) {
        if (profileDownload.expired()) {
            boolean syncing = pendingPolicy != null;
            pendingPolicy = null; profileDownload.close();
            profileNotice(client, (syncing ? "BotLearn sync" : "Profile import") + " timed out. Try again with matching mod versions.");
        }
        if (openProfilesRequested && client.world != null && client.currentScreen == null) {
            openProfilesRequested = false;
            if (localPolicy != null || pendingPolicy != null) stop(client, false);
            if (profiles != null) try { client.setScreen(new ProfileScreen(localSnapshot(""), this::handleLocalProfile)); }
            catch (IOException e) { say(client, "Could not open local profiles."); }
            else say(client, "Local profiles are unavailable. Check the log.");
        }
        while (stopKey.wasPressed()) userStop(client);
        while (duelNearestKey.wasPressed()) startNearestDuel(client);
        while (decisionKey.wasPressed()) openDecisionsRequested = true;
        if (openDecisionsRequested && client.world != null && client.currentScreen == null) {
            openDecisionsRequested = false;
            openDecisionScreen(client);
        }
        while (statsKey.wasPressed()) {
            if (client.world != null && client.currentScreen == null) openStatsRequested = true;
        }
        if (openStatsRequested && client.world != null && client.currentScreen == null) {
            openStatsRequested = false;
            requestHistory(8);
            client.setScreen(new SelfPlayScreen(() -> selfPlayStats, statsKey, () -> selfPlayHistory, this::requestHistory));
        }
        if (mode == Mode.OFF) return;
        combatTick++;
        collectHitBonuses();
        if (client.player == null || client.world == null) {
            stop(client, false);
            return;
        }
        if (!client.player.isAlive()) {
            if (previous != null) settle(observe(client), true, -8);
            stop(client, false);
            return;
        }
        if (client.currentScreen != null || client.isPaused()) {
            release(client);
            // Discard the partial step while a menu is open.
            previous = null;
            returns.clear();
            pendingHits.clear();
            hitBonuses = 0;
            stepTicks = 0;
            return;
        }
        String aimProblem = aimProblem(client);
        if (aimProblem != null) {
            userStop(client);
            say(client, aimProblem);
            return;
        }
        // Remove floating-point noise after a legal tenth-degree mouse movement.
        if (exactGrid) {
            client.player.setYaw(MouseQuantizer.snap(client.player.getYaw()));
            client.player.setPitch(MouseQuantizer.snap(client.player.getPitch()));
        }
        if (stepTicks != 0 && mouseScale != lastScale) stepTicks = 0;
        if (stepTicks == 0) {
            Observation current = observe(client);
            boolean reached = mode == Mode.GO && current.distance < 1.2;
            if (previous != null) settle(current, reached, reached ? 5 : 0);
            if (reached) {
                stop(client, false);
                say(client, "Destination reached.");
                return;
            }
            DuelDecisions.Masks masks = usesDuelPolicy() ? duelMasks(current) : null;
            String base = stateKey(current);
            if (masks != null) {
                previousHeadState = DuelDecisions.headKey(base);
                previousState = DuelDecisions.bodyKey(base);
                agent.seedFrom(previousHeadState, base);
                agent.seedFrom(previousState, base);
                headIndex = agent.choose(previousHeadState, training, true, masks.head(),
                    DuelAim.explorationActions(masks.head(), current.aim), STEP_TICKS / 4.0);
                actionIndex = agent.choose(previousState, training, true, masks.body(), null, STEP_TICKS / 4.0);
            } else {
                previousState = base;
                actionIndex = mode == Mode.GO ? agent.choose(previousState, training, false, MovementPractice.actions())
                    : agent.choose(previousState, training, false);
            }
            previous = current;
            var action = TabularAgent.ACTIONS.get(actionIndex);
            var look = masks == null ? action : TabularAgent.ACTIONS.get(headIndex);
            if (hud.enabled() && combatTick % 4 == 0)
                hud.accept(masks == null ? agent.describe(previousState, actionIndex, (float) lastReward, false,
                    mode == Mode.GO ? MovementPractice.actions() : null)
                    : agent.describePair(previousState, headIndex, actionIndex, (float) lastReward, masks.head(), masks.body()));
            boolean spyglass = client.options.getPerspective().isFirstPerson()
                && client.player.isUsingSpyglass();
            mouseScale = MouseQuantizer.scale(client.options.getMouseSensitivity().getValue(), spyglass);
            mouseInvert = client.options.getInvertMouseY().getValue() ? -1 : 1;
            var correction = aimCorrection.apply(current.aim, mouseStep, aimAssist);
            int rawX = MouseQuantizer.tenthUnits(look.yaw(), mouseStep) + correction.yaw();
            int rawY = MouseQuantizer.tenthUnits(look.pitch(), mouseStep) + correction.pitch();
            var controls = smoother.apply(action, rawX, rawY, mouseStep.degrees());
            appliedAction = controls.action();
            mouseX = controls.yaw();
            mouseY = controls.pitch() * mouseInvert;
            if (appliedAction.attack() && !client.options.attackKey.isUnbound()) {
                KeyBinding.onKeyPressed(InputUtil.fromTranslationKey(client.options.attackKey.getBoundKeyTranslationKey()));
                if (usesDuelPolicy())
                    hitBonuses -= clicks.penalty(client.world.getTime(), client.player.getAttackCooldownProgress(0.5F));
                ticksSinceAttack = 0;
            }
            if (appliedAction.use() && !client.options.useKey.isUnbound()) {
                KeyBinding.onKeyPressed(InputUtil.fromTranslationKey(client.options.useKey.getBoundKeyTranslationKey()));
            }
        }
        apply(client, appliedAction);
        ticksSinceAttack++;
        stepTicks = (stepTicks + 1) % STEP_TICKS;
    }

    private void requestHistory(int hours) {
        if (hours != 0) selfPlayHistory = null;
        if (ClientPlayNetworking.canSend(SelfPlayRequestPayload.ID))
            ClientPlayNetworking.send(new SelfPlayRequestPayload(hours));
    }

    private void apply(MinecraftClient client, TabularAgent.Action action) {
        var options = client.options;
        options.forwardKey.setPressed(action.forward() > 0);
        options.backKey.setPressed(action.forward() < 0);
        options.leftKey.setPressed(action.strafe() < 0);
        options.rightKey.setPressed(action.strafe() > 0);
        options.jumpKey.setPressed(action.jump());
        options.sprintKey.setPressed(action.sprint());
        options.useKey.setPressed(action.use());
        ownsKeys = true;
        // Each tick uses a tenth-degree-compatible group of mouse counts.
        double dx = MouseQuantizer.portion(mouseX, stepTicks, STEP_TICKS) * mouseStep.counts() * mouseScale;
        double dy = MouseQuantizer.portion(mouseY, stepTicks, STEP_TICKS) * mouseStep.counts() * mouseScale;
        client.player.changeLookDirection(dx, dy * mouseInvert);
        if (MouseQuantizer.nearTenth(client.player.getYaw()) && MouseQuantizer.nearTenth(client.player.getPitch())) {
            client.player.setYaw(MouseQuantizer.snap(client.player.getYaw()));
            client.player.setPitch(MouseQuantizer.snap(client.player.getPitch()));
        }
    }

    private Observation observe(MinecraftClient client) {
        var player = client.player;
        LivingEntity target = null;
        double distance = Double.POSITIVE_INFINITY;
        if (mode == Mode.DUEL || mode == Mode.FOLLOW || mode == Mode.CONTROL) {
            for (Entity entity : client.world.getEntities()) {
                if (!(entity instanceof LivingEntity living) || entity == player || !living.isAlive()) continue;
                boolean matches = mode == Mode.CONTROL ? entity instanceof HostileEntity
                    : entity instanceof net.minecraft.entity.player.PlayerEntity
                        && entity.getName().getString().equalsIgnoreCase(playerName);
                if (!matches || !player.canSee(entity)) continue;
                double candidate = player.distanceTo(entity);
                if (candidate > (mode == Mode.DUEL ? 24 : 12) || candidate >= distance) continue;
                double bearing = Math.toDegrees(Math.atan2(entity.getZ() - player.getZ(), entity.getX() - player.getX())) - 90;
                if (Math.abs(MathHelper.wrapDegrees((float) bearing - player.getYaw())) > 90) continue;
                target = living;
                distance = candidate;
            }
        }
        if (usesDuelPolicy() && target != null) memory.observe(target.getUuid(), client.world.getTime(), target.getX(), target.getZ());
        else { memory.reset(); aimAnchor.reset(); }
        DuelAim.Sample aim = usesDuelPolicy() && target != null
            ? DuelSight.sample(player, target, memory.leadX(), memory.leadZ(),
                aimAnchor.sample(target.getUuid(), client.world.getTime(), !target.isOnGround())) : null;
        double dx = 0, dz = 0, dy = 0;
        if (target != null) {
            dx = target.getX() - player.getX();
            dz = target.getZ() - player.getZ();
            dy = target.getEyeY() - player.getEyeY();
        } else if (mode == Mode.GO) {
            dx = goalX + 0.5 - player.getX();
            dz = goalZ + 0.5 - player.getZ();
            distance = Math.hypot(dx, dz);
        }
        boolean hasGoal = target != null || mode == Mode.GO;
        int bearing = 9;
        int vertical = 1;
        int range = 4;
        if (hasGoal) {
            float desiredYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            float relative = MathHelper.wrapDegrees(desiredYaw - player.getYaw());
            if (usesDuelPolicy()) {
                bearing = relative < -60 ? 0 : relative < -30 ? 1 : relative < -8 ? 2 :
                    relative <= 8 ? 3 : relative <= 30 ? 4 : relative <= 60 ? 5 : 6;
            } else bearing = Math.floorMod(Math.round(relative / 45f), 8);
            float desiredPitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
            float pitchError = aim != null ? aim.pitchError() : desiredPitch - player.getPitch();
            vertical = pitchError < -15 ? 0 : pitchError > 15 ? 2 : 1;
            range = distance < 2.5 ? 0 : distance < 5 ? 1 : distance < 9 ? 2 : 3;
        }
        boolean block = client.crosshairTarget != null && client.crosshairTarget.getType() == HitResult.Type.BLOCK
            && client.crosshairTarget.getPos().squaredDistanceTo(player.getEyePos()) < 4;
        int healthBand = player.getHealth() > 14 ? 2 : player.getHealth() > 7 ? 1 : 0;
        double combatRange = Double.POSITIVE_INFINITY;
        float charge = player.getAttackCooldownProgress(0.5F);
        if (usesDuelPolicy() && target != null) {
            var box = target.getBoundingBox().expand(target.getTargetingMargin());
            var eye = player.getEyePos();
            double bx = MathHelper.clamp(eye.x, box.minX, box.maxX);
            double by = MathHelper.clamp(eye.y, box.minY, box.maxY);
            double bz = MathHelper.clamp(eye.z, box.minZ, box.maxZ);
            combatRange = eye.distanceTo(new net.minecraft.util.math.Vec3d(bx, by, bz));
        }
        if (usesDuelPolicy()) range = combatRange < 2.5 ? 0 : combatRange < 2.9 ? 1 :
            combatRange <= 3.05 ? 2 : combatRange <= 4.5 ? 3 : Double.isFinite(combatRange) ? 4 : 5;
        String state = (usesDuelPolicy() ? "DUEL" : mode.toString()) + "," + bearing + "," + vertical + "," + range + ","
            + (block ? 1 : 0) + "," + (player.isOnGround() ? 1 : 0) + "," + healthBand;
        if (usesDuelPolicy()) {
            int chargeBand = charge < 0.5F ? 0 : charge <= 0.9F ? 1 : charge < 0.99F ? 2 : 3;
            int air = player.isOnGround() ? 0 : criticalMovement(player) ? 3 : player.getVelocity().y > 0 ? 1 : 2;
            state += "," + chargeBand + "," + air + ",AIM," + (aim != null && aim.aimed() ? 1 : 0)
                + ",Y," + (aim == null ? 0 : DuelAim.errorBand(aim.yawError()))
                + ",V," + (aim == null ? 0 : DuelAim.errorBand(aim.pitchError()));
        }
        if (mode == Mode.GO) state += ",SPRINT," + (player.isSprinting() ? 1 : 0);
        return new Observation(state, target, distance, target == null ? 0 : target.getHealth(),
            player.getHealth() + player.getAbsorptionAmount(), player.getX(), player.getZ(), combatRange, charge, bearing, aim,
            player.isSprinting());
    }

    private String stateKey(Observation observation) {
        return usesDuelPolicy() ? DuelDecisions.policyKey(observation.state, swordCycle.phase(), swordCycle.lingerBand(),
            duelPolicy.searchDirection(), observation.combatRange, combo.state(combatTick), memory.bands(), 0)
            : observation.state;
    }

    private DuelDecisions.Masks duelMasks(Observation o) {
        boolean[] legal = duelPolicy.options(o.bearing, o.combatRange, swordCycle.phase(), o.aim != null && o.aim.aimed());
        return DuelDecisions.stabilize(DuelDecisions.split(legal, Double.isFinite(o.combatRange) && o.bearing != 9), o.aim);
    }

    private boolean usesDuelPolicy() { return mode == Mode.DUEL || (mode == Mode.CONTROL && localPolicy != null); }

    private static boolean criticalMovement(net.minecraft.entity.player.PlayerEntity player) {
        return player.fallDistance > 0 && !player.isOnGround() && !player.isClimbing()
            && !player.isTouchingWater() && !player.hasStatusEffect(StatusEffects.BLINDNESS)
            && !player.hasVehicle() && !player.isSprinting();
    }

    private void settle(Observation current, boolean terminal, double bonus) {
        if (previous == null) return;
        collectHitBonuses();
        double reward = -0.01 * STEP_TICKS / 4.0 + bonus + hitBonuses;
        hitBonuses = 0;
        reward -= Math.max(0, previous.health - current.health) * 1.2;
        if (usesDuelPolicy() && current.health < previous.health) reward += combo.taken(combatTick);
        if (!usesDuelPolicy()) {
            double travel = Math.hypot(current.x - previous.x, current.z - previous.z);
            reward += Math.min(travel, 0.5) * 0.03;
            int cellX = (int) Math.floor(current.x / 2);
            int cellZ = (int) Math.floor(current.z / 2);
            long cell = ((long) cellX << 32) ^ (cellZ & 0xffffffffL);
            if (visited.add(cell)) reward += 0.12;
        }
        boolean sameTarget = previous.target != null && previous.target == current.target;
        if (!usesDuelPolicy() && (sameTarget || mode == Mode.GO) && Double.isFinite(previous.distance) && Double.isFinite(current.distance)) {
            double progress = MathHelper.clamp(previous.distance - current.distance, -0.5, 0.5);
            reward += progress * 0.5;
        }
        if (mode == Mode.GO)
            reward += MovementPractice.sprintBonus(previous.distance, current.distance, current.sprinting);
        if (previous.target != null && ticksSinceAttack <= 16) {
            float remaining = previous.target.getHealth();
            reward += Math.max(0, previous.targetHealth - remaining);
            if (previous.targetHealth > 0 && remaining <= 0) reward += 3;
        }
        if (mode == Mode.FOLLOW) {
            boolean close = current.distance < 2.5;
            if (close && !arrived) reward += 1;
            arrived = close;
        }
        if (usesDuelPolicy()) {
            reward += DuelPolicy.pursuitReward(previous.combatRange, current.combatRange, swordCycle.phase(), STEP_TICKS);
            reward += DuelAim.improvement(previous.aim, current.aim, mouseStep, aimAssist);
            reward += swordCycle.step(current.combatRange, current.charge, STEP_TICKS);
        }
        lastReward = reward;
        if (training) {
            if (usesDuelPolicy()) {
                var masks = duelMasks(current);
                String base = stateKey(current), head = DuelDecisions.headKey(base), body = DuelDecisions.bodyKey(base);
                agent.seedFrom(head, base);
                agent.seedFrom(body, base);
                returns.add(new DuelReturns.Step(previousHeadState, headIndex, previousState, actionIndex, reward,
                    head, body, masks.head(), masks.body(), terminal), agent);
            } else agent.learn(previousState, actionIndex, reward, stateKey(current), terminal,
                mode == Mode.GO ? MovementPractice.actions() : null);
            if (agent.decisions() % 600 == 0) save();
        }
        previous = null;
    }

    private void collectHitBonuses() {
        pendingHits.removeIf(hit -> combatTick - hit.tick() > 20);
        for (HitSample hit : pendingHits) {
            if (hit.target().getHealth() < hit.health()) {
                hitBonuses += 1.0 + CombatRewards.bonus(hit.distance(), hit.charge(), hit.critical())
                    + CombatRewards.precisionBonus(hit.aimError())
                    + CombatRewards.sprintBonus(hit.sprinting(), hit.charge());
                swordCycle.hit();
                hitBonuses += combo.dealt(combatTick);
                pendingHits.clear();
                return;
            }
        }
    }
}
