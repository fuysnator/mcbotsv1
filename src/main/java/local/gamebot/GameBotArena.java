package local.gamebot;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRemoveS2CPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.ErrorReporter;
import net.minecraft.storage.NbtReadView;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.command.CommandManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public final class GameBotArena implements ModInitializer {
    private record Spawn(String world, double x, double y, double z, float yaw, float pitch) {
        static Spawn at(ServerPlayerEntity p) {
            return new Spawn(p.getEntityWorld().getRegistryKey().getValue().toString(),
                p.getX(), p.getY(), p.getZ(), p.getYaw(), p.getPitch());
        }
        String encode() { return world + "|" + x + "|" + y + "|" + z + "|" + yaw + "|" + pitch; }
        static Spawn decode(String value) {
            String[] v = value.split("\\|");
            if (v.length != 6) throw new IllegalArgumentException("Invalid spawn");
            return new Spawn(v[0], Double.parseDouble(v[1]), Double.parseDouble(v[2]), Double.parseDouble(v[3]),
                Float.parseFloat(v[4]), Float.parseFloat(v[5]));
        }
        ServerWorld world(MinecraftServer server) {
            return server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(world)));
        }
        void teleport(MinecraftServer server, ServerPlayerEntity player, boolean snapRotation) throws IOException {
            ServerWorld destination = world(server);
            if (destination == null) throw new IOException("Missing spawn dimension " + world);
            float newYaw = snapRotation ? MouseQuantizer.snap(yaw) : yaw;
            float newPitch = snapRotation ? MouseQuantizer.snap(pitch) : pitch;
            if (player instanceof ArenaNpc) player.refreshPositionAndAngles(x, y, z, newYaw, newPitch);
            else player.teleport(destination, x, y, z, Set.of(), newYaw, newPitch, true);
            player.setVelocity(Vec3d.ZERO);
            player.fallDistance = 0;
        }
    }

    private String botName = "";
    private String playerName = "";
    private Spawn botSpawn;
    private Spawn playerSpawn;
    private boolean active;
    private ArenaNpc npc;
    private NpcBrain npcBrain;
    private SelfPlay selfPlay;
    private boolean auto = true;
    private boolean training = true;
    private int replayUpdates = 4;
    private int explorationPercent = -1;
    private int aimAssist = 10;
    private int smoothing = 35;
    private boolean neural, automaticCurriculum = true;
    private int focus;
    private boolean restoreArena = true;
    private int delay = 3;
    private int timeout = 120;
    private int roundEndsAt = -1;
    private long rounds;
    private long botWins;
    private int resetAt = -1;
    private BlockPos corner1;
    private BlockPos corner2;
    private String cornerWorld = "";
    private Path config;
    private LearningProfiles profiles;
    private final ProfileExports profileExports = new ProfileExports();
    private ArenaSnapshot snapshot;
    private final Set<UUID> viewers = new HashSet<>();
    private DecisionPayload latest;

    @Override public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(BotCommandPayload.ID, BotCommandPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(DecisionPayload.ID, DecisionPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(SelfPlayStatsPayload.ID, SelfPlayStatsPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(SelfPlayHistoryPayload.ID, SelfPlayHistoryPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(ProfilePayload.ID, ProfilePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(ProfileChunk.ID, ProfileChunk.CODEC);
        PayloadTypeRegistry.playC2S().register(ProfileRequest.ID, ProfileRequest.CODEC);
        PayloadTypeRegistry.playC2S().register(PolicySyncRequest.ID, PolicySyncRequest.CODEC);
        PayloadTypeRegistry.playC2S().register(SelfPlayRequestPayload.ID, SelfPlayRequestPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SelfPlayRequestPayload.ID, (payload, context) -> {
            if (selfPlay != null) selfPlay.requestStats(context.player(), payload.hours());
        });
        ServerPlayNetworking.registerGlobalReceiver(ProfileRequest.ID, (payload, context) -> {
            var player = context.player();
            if (CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK).test(player.getCommandSource()))
                handleProfileRequest(player, payload);
        });
        ServerPlayNetworking.registerGlobalReceiver(PolicySyncRequest.ID, (payload, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, ProfileChunk.ID)) return;
            try {
                if (profiles == null || npcBrain == null) throw new IOException("Profiles unavailable.");
                ProfileChunk chunk = profileExports.next(player.getUuid(), profiles.active(), payload.offset(), profiles, npcBrain, profileSettings());
                ServerPlayNetworking.send(player, new ProfileChunk("active", chunk.offset(), chunk.total(), chunk.bytes(), ""));
            } catch (IOException | IllegalArgumentException e) {
                profileExports.close(player.getUuid());
                System.err.println("[BotLearn] Policy sync failed: " + e);
                ServerPlayNetworking.send(player, new ProfileChunk("active", 0, 0, new byte[0], "Could not sync the active BotLearn policy."));
            }
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            config = server.getSavePath(WorldSavePath.ROOT).resolve("gamebot-arena.properties");
            snapshot = new ArenaSnapshot(server.getSavePath(WorldSavePath.ROOT).resolve("gamebot-arena.nbt"));
            load();
            var learning = GlobalLearning.open(FabricLoader.getInstance().getConfigDir().resolve("botlearn"),
                server.getSavePath(WorldSavePath.ROOT));
            try {
                profiles = new LearningProfiles(FabricLoader.getInstance().getConfigDir().resolve("botlearn"));
                applyProfileSettings(profiles.settings(profiles.active()));
            } catch (IOException | IllegalArgumentException e) {
                profiles = null;
                System.err.println("[BotLearn] Could not open profiles: " + e);
            }
            npcBrain = new NpcBrain(profiles == null ? learning.model() : profiles.model(profiles.active()));
            npcBrain.configureLearning(replayUpdates, explorationPercent);
            npcBrain.setNeural(neural);
            npcBrain.setFocus(focus);
            npcBrain.setAimAssist(aimAssist);
            npcBrain.setSmoothing(smoothing);
            selfPlay = new SelfPlay(server.getSavePath(WorldSavePath.ROOT).resolve("gamebot-selfplay.properties"),
                npcBrain, profiles == null ? learning.history() : profiles.history(profiles.active()));
            selfPlay.settings(training, aimAssist, smoothing, delay, timeout);
            selfPlay.setCurriculum(automaticCurriculum);
            selfPlay.load(server);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (selfPlay != null) selfPlay.shutdown(server);
            halt(server);
            despawn(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            profileExports.closeAll();
            active = false;
            resetAt = -1;
            viewers.clear();
            latest = null;
            selfPlay = null;
            profiles = null;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity p && selfPlay != null && !selfPlay.allowDamage(p, source)) return false;
            return !(resetAt >= 0 && entity instanceof ServerPlayerEntity p && participant(p));
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, damage, blocked) -> {
            if (!blocked && damage > 0 && entity instanceof ServerPlayerEntity p) recordIncoming(p, source);
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity p) recordIncoming(p, source);
            if (entity instanceof ServerPlayerEntity p && selfPlay != null && selfPlay.death(p)) return false;
            if (!active || !(entity instanceof ServerPlayerEntity p) || !participant(p)) return true;
            if (resetAt >= 0) return false;
            p.setHealth(1);
            rounds++;
            boolean botLost = p.getName().getString().equalsIgnoreCase(botName);
            if (!botLost) botWins++;
            var server = p.getEntityWorld().getServer();
            resetAt = server.getTicks() + delay * 20;
            sendBot(server, "end", botLost ? -5 : 5);
            announce(server, (botLost ? botName : playerName) + " lost the round. Resetting in " + delay + "s.");
            save();
            return false;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (selfPlay != null) selfPlay.tick(server);
            if (active && resetAt < 0 && roundEndsAt >= 0 && server.getTicks() >= roundEndsAt) {
                rounds++;
                resetAt = server.getTicks() + delay * 20;
                sendBot(server, "end", 0);
                announce(server, "Round timed out. Resetting in " + delay + "s.");
                save();
            }
            if (active && resetAt >= 0 && server.getTicks() >= resetAt) {
                resetAt = -1;
                try {
                    resetParticipants(server);
                    if (auto) startBot(server);
                    else active = false;
                } catch (IOException e) {
                    halt(server);
                    announce(server, "Arena reset failed. " + e.getMessage());
                }
            }
            if (active && resetAt < 0 && npc != null && npcBrain != null) {
                var decision = npcBrain.tick(npc, get(server, playerName));
                if (decision != null) relay(server, decision);
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (npc != null) handler.sendPacket(PlayerListS2CPacket.entryFromPlayer(List.of(npc)));
            if (selfPlay != null) selfPlay.join(handler.player);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            profileExports.close(handler.player.getUuid());
            viewers.remove(handler.player.getUuid());
            if (active && participant(handler.player)) halt(server);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) ->
            dispatcher.register(literal("botlearn").requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                .then(literal("help").executes(c -> help(c.getSource())))
                .then(literal("status").executes(c -> status(c.getSource())))
                .then(literal("profiles").executes(c -> openProfiles(c.getSource())))
                .then(literal("create")
                    .then(literal("1v1").executes(c -> createSelfPlay(c.getSource()))
                        .then(argument("count", IntegerArgumentType.integer(1, 32)).executes(c ->
                            queueSelfPlay(c.getSource(), IntegerArgumentType.getInteger(c, "count"))))))
                .then(literal("selfplay")
                    .then(literal("list").executes(c -> selfList(c.getSource(), 0)))
                    .then(literal("cancel").executes(c -> {
                        if (selfPlay == null) return error(c.getSource(), "Self-play is not ready.");
                        tell(c.getSource(), "Cancelled " + selfPlay.cancelCreation() + " queued arenas."); return 1;
                    }))
                    .then(literal("stats").then(argument("id", IntegerArgumentType.integer(1)).executes(c ->
                        selfList(c.getSource(), IntegerArgumentType.getInteger(c, "id")))))
                    .then(literal("tp").then(argument("id", IntegerArgumentType.integer(1)).executes(c ->
                        selfTp(c.getSource(), IntegerArgumentType.getInteger(c, "id")))))
                    .then(literal("start")
                        .then(literal("all").executes(c -> selfChange(c.getSource(), 0, true)))
                        .then(argument("id", IntegerArgumentType.integer(1)).executes(c ->
                            selfChange(c.getSource(), IntegerArgumentType.getInteger(c, "id"), true))))
                    .then(literal("stop")
                        .then(literal("all").executes(c -> selfChange(c.getSource(), 0, false)))
                        .then(argument("id", IntegerArgumentType.integer(1)).executes(c ->
                            selfChange(c.getSource(), IntegerArgumentType.getInteger(c, "id"), false))))
                    .then(literal("remove").then(argument("id", IntegerArgumentType.integer(1)).executes(c ->
                        selfRemove(c.getSource(), IntegerArgumentType.getInteger(c, "id"))))))
                .then(literal("start").executes(c -> begin(c.getSource())))
                .then(literal("spawn").executes(c -> spawn(c.getSource())))
                .then(literal("despawn").executes(c -> {
                    halt(c.getSource().getServer()); despawn(c.getSource().getServer());
                    tell(c.getSource(), "Bot removed."); return 1;
                }))
                .then(literal("mode")
                    .then(literal("npc").executes(c -> mode(c.getSource(), true)))
                    .then(literal("client").executes(c -> mode(c.getSource(), false))))
                .then(literal("stop").executes(c -> {
                    halt(c.getSource().getServer());
                    if (selfPlay != null) selfPlay.stopAll(c.getSource().getServer());
                    tell(c.getSource(), "Duels and self-play stopped."); return 1;
                }))
                .then(literal("reset").executes(c -> reset(c.getSource(), false)))
                .then(literal("next").executes(c -> reset(c.getSource(), true)))
                .then(literal("bot")
                    .then(literal("name").then(argument("name", StringArgumentType.word()).executes(c ->
                        setName(c.getSource(), true, StringArgumentType.getString(c, "name")))))
                    .then(literal("botspawnposition").executes(c -> setSpawn(c.getSource(), true)))
                    .then(literal("spawn").executes(c -> setSpawn(c.getSource(), true))))
                .then(literal("player")
                    .then(literal("name").then(argument("name", StringArgumentType.word()).executes(c ->
                        setName(c.getSource(), false, StringArgumentType.getString(c, "name")))))
                    .then(literal("playerspawnposition").executes(c -> setSpawn(c.getSource(), false)))
                    .then(literal("spawn").executes(c -> setSpawn(c.getSource(), false))))
                .then(literal("botspawnposition").executes(c -> setSpawn(c.getSource(), true)))
                .then(literal("playerspawnposition").executes(c -> setSpawn(c.getSource(), false)))
                .then(literal("swapspawns").executes(c -> {
                    if (botSpawn == null || playerSpawn == null) return error(c.getSource(), "Set both spawns first.");
                    halt(c.getSource().getServer());
                    Spawn temp = botSpawn; botSpawn = playerSpawn; playerSpawn = temp; save();
                    tell(c.getSource(), "Spawn positions swapped."); return 1;
                }))
                .then(literal("delay").then(argument("seconds", IntegerArgumentType.integer(0, 30)).executes(c -> {
                    delay = IntegerArgumentType.getInteger(c, "seconds"); save();
                    selfSettings();
                    tell(c.getSource(), "Reset delay: " + delay + "s."); return 1;
                })))
                .then(literal("timeout").then(argument("seconds", IntegerArgumentType.integer(0, 1800)).executes(c -> {
                    timeout = IntegerArgumentType.getInteger(c, "seconds"); save();
                    selfSettings();
                    if (active && resetAt < 0) setDeadline(c.getSource().getServer());
                    tell(c.getSource(), "Round timeout: " + timeout + "s (0 disables)."); return 1;
                })))
                .then(literal("auto")
                    .then(literal("on").executes(c -> auto(c.getSource(), true)))
                    .then(literal("off").executes(c -> auto(c.getSource(), false))))
                .then(literal("learn")
                    .then(literal("on").executes(c -> learning(c.getSource(), true)))
                    .then(literal("off").executes(c -> learning(c.getSource(), false)))
                    .then(literal("aimassist").then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(c ->
                        setAimAssist(c.getSource(), IntegerArgumentType.getInteger(c, "percent")))))
                    .then(literal("smooth").then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(c ->
                        setSmoothing(c.getSource(), IntegerArgumentType.getInteger(c, "percent")))))
                    .then(literal("replay").then(argument("updates", IntegerArgumentType.integer(0, 16)).executes(c ->
                        learningSettings(c.getSource(), IntegerArgumentType.getInteger(c, "updates"), explorationPercent))))
                    .then(literal("explore")
                        .then(literal("auto").executes(c -> learningSettings(c.getSource(), replayUpdates, -1)))
                        .then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(c ->
                            learningSettings(c.getSource(), replayUpdates, IntegerArgumentType.getInteger(c, "percent"))))))
                .then(literal("dissions").executes(c -> hud(c.getSource(), null)))
                .then(literal("decisions").executes(c -> hud(c.getSource(), null)))
                .then(literal("hud")
                    .then(literal("on").executes(c -> hud(c.getSource(), true)))
                    .then(literal("off").executes(c -> hud(c.getSource(), false))))
                .then(literal("kit")
                    .then(literal("apply").executes(c -> kit(c.getSource()))))
                .then(literal("arena")
                    .then(literal("pos1").executes(c -> corner(c.getSource(), true)))
                    .then(literal("pos2").executes(c -> corner(c.getSource(), false)))
                    .then(literal("save").executes(c -> capture(c.getSource())))
                    .then(literal("on").executes(c -> arena(c.getSource(), true)))
                    .then(literal("off").executes(c -> arena(c.getSource(), false))))
                .then(literal("rounds").executes(c -> {
                    tell(c.getSource(), "Completed rounds: " + rounds + " | Bot wins: " + botWins); return 1;
                }))));
    }

    private void recordIncoming(ServerPlayerEntity p, net.minecraft.entity.damage.DamageSource source) {
        if (selfPlay != null) selfPlay.receivedHit(p, source);
        if (p == npc && npcBrain != null && source.getAttacker() != null
            && source.getAttacker() == get(p.getEntityWorld().getServer(), playerName))
            npcBrain.receivedHit(p.getEntityWorld().getTime());
    }

    private boolean participant(ServerPlayerEntity p) {
        String name = p.getName().getString();
        return name.equalsIgnoreCase(botName) || name.equalsIgnoreCase(playerName);
    }
    private void tell(ServerCommandSource s, String msg) { s.sendFeedback(() -> Text.literal("[BotLearn] " + msg), false); }
    private int error(ServerCommandSource s, String msg) { s.sendError(Text.literal("[BotLearn] " + msg)); return 0; }
    private int help(ServerCommandSource s) {
        tell(s, "create 1v1 [1-32] | selfplay list | selfplay stats <id> | selfplay cancel");
        tell(s, "selfplay start/stop <id|all> | selfplay remove/tp <id>");
        tell(s, "spawn | despawn | mode npc (NPC arena)");
        tell(s, "Use /gamebot control or /gamebot duel <player> for local player control.");
        tell(s, "bot name <name> | player name <name> | bot botspawnposition | player playerspawnposition");
        tell(s, "start | stop | reset | next | status | rounds | delay <0-30> | timeout <seconds> | auto on/off");
        tell(s, "learn on/off | learn replay <0-16> | learn explore <0-100>/auto | learn aimassist <0-100> | learn smooth <0-100>");
        tell(s, "profiles opens learning profiles and settings.");
        tell(s, "dissions | hud on/off");
        tell(s, "decisions | kit apply | swapspawns");
        tell(s, "arena pos1 | pos2 | save | on | off (optional terrain reset)");
        return 1;
    }
    private int status(ServerCommandSource s) {
        if (selfPlay != null) for (String line : selfPlay.summaries(0)) tell(s, line);
        tell(s, "Mode npc | active " + active + " | auto " + auto
            + " | learning " + training + " | delay " + delay + "s | timeout " + timeout + "s");
        tell(s, "Bot " + botName + " | player " + playerName + " | spawns "
            + (botSpawn != null) + "/" + (playerSpawn != null) + " | terrain " + (restoreArena && snapshot != null && snapshot.exists()));
        tell(s, "Rounds " + rounds + " | bot wins " + botWins + (resetAt >= 0 ? " | reset pending" : ""));
        tell(s, "Replay " + replayUpdates + " | aim assist " + aimAssist + "% | smoothing " + smoothing + "% | explore " + (explorationPercent < 0 ? "auto" : explorationPercent + "%")
            + (npcBrain == null ? "" : String.format(java.util.Locale.ROOT, " | epsilon %.2f | updates %d", npcBrain.epsilon(), npcBrain.updates())));
        return 1;
    }
    private Properties profileSettings() {
        Properties p = new Properties();
        p.setProperty("training", "" + training); p.setProperty("replay", "" + replayUpdates);
        p.setProperty("explore", "" + explorationPercent); p.setProperty("aimassist", "" + aimAssist);
        p.setProperty("smooth", "" + smoothing); p.setProperty("delay", "" + delay); p.setProperty("timeout", "" + timeout);
        p.setProperty("neural", "" + neural); p.setProperty("curriculum", "" + automaticCurriculum);
        p.setProperty("focus", "" + focus);
        return p;
    }

    private static int setting(Properties p, String name, int fallback, int min, int max) {
        return LearningProfiles.number(p, name, fallback, min, max);
    }

    private void applyProfileSettings(Properties p) {
        if (p.isEmpty()) return;
        training = Boolean.parseBoolean(p.getProperty("training", "" + training));
        neural = Boolean.parseBoolean(p.getProperty("neural", "" + neural));
        automaticCurriculum = Boolean.parseBoolean(p.getProperty("curriculum", "" + automaticCurriculum));
        focus = setting(p, "focus", focus, 0, 3);
        replayUpdates = setting(p, "replay", replayUpdates, 0, 16);
        explorationPercent = setting(p, "explore", explorationPercent, -1, 100);
        aimAssist = setting(p, "aimassist", aimAssist, 0, 100);
        smoothing = setting(p, "smooth", smoothing, 0, 100);
        delay = setting(p, "delay", delay, 0, 30); timeout = setting(p, "timeout", timeout, 0, 1800);
    }

    private int openProfiles(ServerCommandSource s) {
        if (!(s.getEntity() instanceof ServerPlayerEntity player)) return error(s, "Open profiles as a player.");
        if (profiles == null) return error(s, "Profiles are unavailable. Check the server log.");
        if (!ServerPlayNetworking.canSend(player, ProfilePayload.ID)) return error(s, "Install BotLearn on the client to open profiles.");
        sendProfiles(player, true, ""); return 1;
    }

    private void sendProfiles(ServerPlayerEntity player, boolean open, String message) {
        if (profiles == null || !ServerPlayNetworking.canSend(player, ProfilePayload.ID)) return;
        try {
            Curriculum.Report report = selfPlay == null ? new Curriculum.Report(0, 0, 0, new SkillScores.Snapshot(0, 0, 0, 0, 0), 0, 0) : selfPlay.curriculumReport();
            ServerPlayNetworking.send(player, new ProfilePayload(open, profiles.active(), profiles.names(), training,
                neural, automaticCurriculum, focus, replayUpdates, explorationPercent, aimAssist, smoothing, delay, timeout,
                report.stage(), report.rounds(), report.wins(), report.skills().aim(), report.skills().move(), report.skills().timing(),
                report.evaluations(), report.evaluationWins(),
                message.substring(0, Math.min(160, message.length()))));
        } catch (IOException e) { System.err.println("[BotLearn] Could not list profiles: " + e); }
    }

    private void handleProfileRequest(ServerPlayerEntity player, ProfileRequest request) {
        if (profiles == null || npcBrain == null) return;
        if (request.action().equals("export")) {
            if (!ServerPlayNetworking.canSend(player, ProfileChunk.ID)) return;
            try {
                ServerPlayNetworking.send(player, profileExports.next(player.getUuid(), request.name(), request.timeout(), profiles, npcBrain, profileSettings()));
            } catch (IOException | IllegalArgumentException e) {
                profileExports.close(player.getUuid());
                System.err.println("[BotLearn] Profile export failed: " + e);
                String error = e instanceof IllegalArgumentException ? e.getMessage() : "Could not export the profile. Check the server log.";
                ServerPlayNetworking.send(player, new ProfileChunk(request.name(), 0, 0, new byte[0], error));
            }
            return;
        }
        try {
            switch (request.action()) {
                case "create", "select" -> {
                    String id = LearningProfiles.normalize(request.name());
                    if (request.action().equals("create")) {
                        id = profiles.create(id);
                        profiles.saveSettings(id, profileSettings());
                    }
                    if (!profiles.names().contains(id)) throw new IllegalArgumentException("Unknown profile.");
                    if (!id.equals(profiles.active())) {
                        String old = profiles.active();
                        Properties next = profiles.settings(id);
                        profiles.saveSettings(old, profileSettings());
                        if (selfPlay != null) selfPlay.checkpointProfile();
                        npcBrain.switchModel(profiles.model(id));
                        try { profiles.activate(id); }
                        catch (IOException e) { npcBrain.switchModel(profiles.model(old)); throw e; }
                        applyProfileSettings(next);
                        if (selfPlay != null) selfPlay.switchHistory(profiles.history(id));
                        configureProfile();
                        save();
                    }
                    sendProfiles(player, false, "Active profile: " + id);
                }
                case "apply" -> {
                    if (!request.name().equals(profiles.active())) throw new IllegalArgumentException("Active profile changed. Reload settings.");
                    if (request.focus() < 0 || request.focus() > 3 || request.replay() < 0 || request.replay() > 16 || request.explore() < -1 || request.explore() > 100
                        || request.aim() < 0 || request.aim() > 100 || request.smooth() < 0 || request.smooth() > 100
                        || request.delay() < 0 || request.delay() > 30 || request.timeout() < 0 || request.timeout() > 1800)
                        throw new IllegalArgumentException("Settings are outside their allowed ranges.");
                    training = request.training(); replayUpdates = request.replay(); explorationPercent = request.explore();
                    neural = request.neural(); automaticCurriculum = request.curriculum();
                    focus = request.focus();
                    aimAssist = request.aim(); smoothing = request.smooth(); delay = request.delay(); timeout = request.timeout();
                    configureProfile(); save(); sendProfiles(player, false, "Settings saved.");
                }
                case "refresh" -> sendProfiles(player, false, "Settings refreshed.");
                default -> sendProfiles(player, false, "Unknown profile action.");
            }
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("[BotLearn] Profile request failed: " + e);
            sendProfiles(player, false, e instanceof IllegalArgumentException ? e.getMessage() : "Profile operation failed. Check the server log.");
        }
    }

    private void configureProfile() {
        npcBrain.configureLearning(replayUpdates, explorationPercent);
        npcBrain.setNeural(neural);
        npcBrain.setFocus(focus);
        npcBrain.setAimAssist(aimAssist); npcBrain.setSmoothing(smoothing); npcBrain.setTraining(training);
        selfSettings();
        if (selfPlay != null) selfPlay.setCurriculum(automaticCurriculum);
    }

    private int setName(ServerCommandSource s, boolean bot, String name) {
        if (name.length() > 16 || !name.matches("[A-Za-z0-9_]+")) return error(s, "Use a Minecraft player name.");
        if (name.equalsIgnoreCase(bot ? playerName : botName)) return error(s, "Bot and player must be different.");
        halt(s.getServer());
        if (bot) despawn(s.getServer());
        if (bot) botName = name; else playerName = name;
        save(); tell(s, (bot ? "Bot" : "Player") + " set to " + name); return 1;
    }
    private int setSpawn(ServerCommandSource s, boolean bot) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        Spawn spawn = Spawn.at(s.getPlayerOrThrow());
        halt(s.getServer());
        if (bot) botSpawn = spawn;
        else {
            playerSpawn = spawn;
            if (playerName.isEmpty()) playerName = s.getPlayerOrThrow().getName().getString();
        }
        save(); tell(s, (bot ? "Bot" : "Player") + " spawn saved."); return 1;
    }
    private ServerPlayerEntity get(MinecraftServer server, String name) {
        if (name.equalsIgnoreCase(botName)) return npc != null && !npc.isRemoved() ? npc : null;
        return name.isEmpty() ? null : server.getPlayerManager().getPlayer(name);
    }
    private void prepareNpc(ServerCommandSource s) throws IOException {
        MinecraftServer server = s.getServer();
        ServerPlayerEntity player = playerName.isEmpty() ? s.getPlayer() : server.getPlayerManager().getPlayer(playerName);
        if (player == null) throw new IOException("Join as the duel player or set /botlearn player name <name>.");
        if (playerName.isEmpty()) playerName = player.getName().getString();
        if (botName.isEmpty()) botName = playerName.equalsIgnoreCase(BotNames.numbered(0)) ? BotNames.numbered(1) : BotNames.numbered(0);
        if (botName.equalsIgnoreCase(playerName) || server.getPlayerManager().getPlayer(botName) != null)
            throw new IOException("Choose a bot name that is different from every online player.");
        if (playerSpawn == null) playerSpawn = Spawn.at(player);
        if (botSpawn == null) {
            ServerWorld world = playerSpawn.world(server);
            if (world == null) throw new IOException("Player spawn dimension is missing.");
            int[][] offsets = {{4, 0}, {-4, 0}, {0, 4}, {0, -4}, {3, 3}, {-3, -3}, {3, -3}, {-3, 3}};
            search: for (int[] offset : offsets) {
                for (int dy : new int[] {0, 1, -1, 2, -2}) {
                    BlockPos pos = BlockPos.ofFloored(playerSpawn.x + offset[0], playerSpawn.y + dy, playerSpawn.z + offset[1]);
                    if (world.getWorldBorder().contains(pos) && world.getBlockState(pos).isAir()
                        && world.getBlockState(pos.up()).isAir() && world.getBlockState(pos.down()).isSolidBlock(world, pos.down())) {
                        double x = pos.getX() + 0.5, z = pos.getZ() + 0.5;
                        float yaw = MouseQuantizer.snap((float) Math.toDegrees(Math.atan2(playerSpawn.z - z, playerSpawn.x - x)) - 90);
                        botSpawn = new Spawn(playerSpawn.world, x, pos.getY(), z, yaw, 0);
                        break search;
                    }
                }
            }
            if (botSpawn == null) throw new IOException("No safe nearby bot spawn. Set /botlearn botspawnposition in the arena.");
        }
        ServerWorld world = botSpawn.world(server);
        if (world == null || playerSpawn.world(server) == null || !botSpawn.world.equals(playerSpawn.world))
            throw new IOException("Set both spawns in the same existing dimension.");
        if (npc != null && (npc.isRemoved() || npc.getEntityWorld() != world)) despawn(server);
        if (npc == null) {
            UUID id = UUID.nameUUIDFromBytes(("BotLearn:" + botName).getBytes(StandardCharsets.UTF_8));
            npc = new ArenaNpc(world, new GameProfile(id, botName));
        npc.refreshPositionAndAngles(botSpawn.x, botSpawn.y, botSpawn.z, MouseQuantizer.snap(botSpawn.yaw), MouseQuantizer.snap(botSpawn.pitch));
            var packet = PlayerListS2CPacket.entryFromPlayer(List.of(npc));
            for (var online : server.getPlayerManager().getPlayerList()) online.networkHandler.sendPacket(packet);
            world.onPlayerConnected(npc);
        }
        save();
    }
    private void despawn(MinecraftServer server) {
        if (npc == null) return;
        var old = npc;
        npc = null;
        if (npcBrain != null) npcBrain.finish(old, get(server, playerName), 0);
        old.getEntityWorld().removePlayer(old, net.minecraft.entity.Entity.RemovalReason.DISCARDED);
        var packet = new PlayerRemoveS2CPacket(List.of(old.getUuid()));
        for (var online : server.getPlayerManager().getPlayerList()) online.networkHandler.sendPacket(packet);
    }
    private int spawn(ServerCommandSource s) {
        try {
            prepareNpc(s);
            botSpawn.teleport(s.getServer(), npc, true);
            giveKit(npc);
            tell(s, "Bot spawned with a diamond kit."); return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int mode(ServerCommandSource s, boolean useNpc) {
        if (!useNpc) return error(s, "Player control is local. Use /gamebot duel <player> on that client.");
        tell(s, "NPC arena mode is active."); return 1;
    }
    private void relay(MinecraftServer server, DecisionPayload payload) {
        latest = payload;
        for (UUID id : viewers) {
            var viewer = server.getPlayerManager().getPlayer(id);
            if (viewer != null && ServerPlayNetworking.canSend(viewer, DecisionPayload.ID))
                ServerPlayNetworking.send(viewer, payload);
        }
    }
    private void sendBot(MinecraftServer server, String command, float bonus) {
        if (npc == null || npcBrain == null) return;
        switch (command) {
            case "start" -> npcBrain.start(training);
            case "stop" -> npcBrain.finish(npc, get(server, playerName), 0);
            case "end" -> npcBrain.finish(npc, get(server, playerName), bonus);
            case "learn_on", "learn_off" -> npcBrain.setTraining(training);
        }
    }
    private void announce(MinecraftServer server, String message) {
        for (String name : new String[] {botName, playerName}) {
            var p = get(server, name);
            if (p != null) p.sendMessage(Text.literal("[BotLearn] " + message), false);
        }
    }
    private void halt(MinecraftServer server) {
        if (active) sendBot(server, "stop", 0);
        active = false;
        resetAt = -1;
        roundEndsAt = -1;
        latest = null;
    }
    private void setDeadline(MinecraftServer server) {
        roundEndsAt = timeout == 0 ? -1 : server.getTicks() + timeout * 20;
    }
    private void startBot(MinecraftServer server) {
        setDeadline(server);
        sendBot(server, "start", 0);
    }
    private void validate(MinecraftServer server) throws IOException {
        if (botName.isEmpty() || playerName.isEmpty() || botName.equalsIgnoreCase(playerName)
            || botSpawn == null || playerSpawn == null) throw new IOException("Set both names and spawns first.");
        var bot = get(server, botName);
        var player = get(server, playerName);
        if (bot == null || player == null || bot != npc) throw new IOException("Spawn the NPC and join as the player first.");
        if (botSpawn.world(server) == null || playerSpawn.world(server) == null) throw new IOException("Spawn dimension is missing.");
        if (!botSpawn.world.equals(playerSpawn.world)) throw new IOException("Both duel spawns must be in the same dimension.");
        if (!botSpawn.world(server).isPvpEnabled()) throw new IOException("Enable the PvP game rule in the duel world.");
    }
    private int begin(ServerCommandSource s) {
        try {
            prepareNpc(s);
            validate(s.getServer());
            halt(s.getServer());
            resetParticipants(s.getServer());
            active = true;
            startBot(s.getServer());
            tell(s, "Duel started."); return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int reset(ServerCommandSource s, boolean continueDuel) {
        boolean wasActive = active;
        try {
            prepareNpc(s);
            validate(s.getServer());
            halt(s.getServer());
            resetParticipants(s.getServer());
            if (continueDuel && wasActive) {
                active = true;
                startBot(s.getServer());
            }
            tell(s, "Participants reset."); return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private void resetParticipants(MinecraftServer server) throws IOException {
        validate(server);
        if (restoreArena && snapshot != null && snapshot.exists()) {
            ServerWorld world = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(snapshot.worldId())));
            if (world == null) throw new IOException("Arena dimension is missing.");
            snapshot.restore(world);
        }
        var bot = get(server, botName);
        var player = get(server, playerName);
        botSpawn.teleport(server, bot, true);
        playerSpawn.teleport(server, player, false);
        giveKit(bot);
        giveKit(player);
    }
    static void giveKit(ServerPlayerEntity p) {
        p.closeHandledScreen();
        p.getInventory().clear();
        p.getInventory().setSelectedSlot(0);
        p.getInventory().setStack(0, new ItemStack(Items.DIAMOND_SWORD));
        p.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        p.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
        p.equipStack(EquipmentSlot.LEGS, new ItemStack(Items.DIAMOND_LEGGINGS));
        p.equipStack(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));
        p.setHealth(p.getMaxHealth());
        p.setAbsorptionAmount(0);
        p.hurtTime = 0;
        p.timeUntilRegen = 0;
        p.getHungerManager().setFoodLevel(20);
        p.getHungerManager().setSaturationLevel(20);
        p.getHungerManager().readData(NbtReadView.create(ErrorReporter.EMPTY, p.getEntityWorld().getRegistryManager(), new NbtCompound()));
        p.getHungerManager().setFoodLevel(20);
        p.getHungerManager().setSaturationLevel(20);
        p.clearStatusEffects();
        p.extinguish();
        p.setAir(p.getMaxAir());
        p.getInventory().markDirty();
        p.currentScreenHandler.sendContentUpdates();
        p.networkHandler.sendPacket(new UpdateSelectedSlotS2CPacket(0));
    }
    private int kit(ServerCommandSource s) {
        var bot = get(s.getServer(), botName);
        var player = get(s.getServer(), playerName);
        if (bot == null || player == null) return error(s, "Both participants must be online.");
        halt(s.getServer()); giveKit(bot); giveKit(player);
        tell(s, "Inventories replaced with diamond kits."); return 1;
    }
    private int auto(ServerCommandSource s, boolean value) {
        auto = value; save(); tell(s, "Automatic next round " + (value ? "on" : "off") + "."); return 1;
    }
    private int learning(ServerCommandSource s, boolean value) {
        training = value; save();
        selfSettings();
        if (active && resetAt < 0) sendBot(s.getServer(), value ? "learn_on" : "learn_off", 0);
        tell(s, "Learning " + (value ? "on" : "off") + "."); return 1;
    }
    private int learningSettings(ServerCommandSource s, int replay, int explore) {
        replayUpdates = replay;
        explorationPercent = explore;
        if (npcBrain != null) npcBrain.configureLearning(replay, explore);
        save();
        tell(s, "Replay " + replay + " | exploration " + (explore < 0 ? "auto" : explore + "%"));
        return 1;
    }
    private int setAimAssist(ServerCommandSource s, int percent) {
        aimAssist = percent;
        selfSettings();
        if (npcBrain != null) npcBrain.setAimAssist(percent);
        save();
        tell(s, "Aim assist " + percent + "%.");
        return 1;
    }
    private int setSmoothing(ServerCommandSource s, int percent) {
        smoothing = percent;
        if (npcBrain != null) npcBrain.setSmoothing(percent);
        selfSettings(); save();
        tell(s, "Control smoothing " + percent + "%."); return 1;
    }
    private void selfSettings() {
        if (selfPlay != null) selfPlay.settings(training, aimAssist, smoothing, delay, timeout);
    }
    private int createSelfPlay(ServerCommandSource s) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (selfPlay == null) return error(s, "Self-play is not ready.");
        try {
            int id = selfPlay.create(s.getServer(), s.getPlayerOrThrow());
            tell(s, "Arena #" + id + " created above you and started. Use /botlearn selfplay list.");
            return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int queueSelfPlay(ServerCommandSource s, int count) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (selfPlay == null) return error(s, "Self-play is not ready.");
        try {
            selfPlay.queueCreate(s.getServer(), s.getPlayerOrThrow(), count);
            tell(s, "Queued " + count + " arenas near your current position. Use /botlearn selfplay cancel to cancel pending creation.");
            return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int selfList(ServerCommandSource s, int id) {
        if (selfPlay == null) return error(s, "Self-play is not ready.");
        var lines = selfPlay.summaries(id);
        if (id == 0 && selfPlay.pendingCount() > 0) tell(s, "Queued arenas: " + selfPlay.pendingCount());
        if (lines.isEmpty()) return error(s, id == 0 ? "No self-play arenas." : "Unknown arena #" + id);
        for (String line : lines) tell(s, line);
        return 1;
    }
    private int selfChange(ServerCommandSource s, int id, boolean run) {
        if (selfPlay == null) return error(s, "Self-play is not ready.");
        try {
            selfPlay.change(s.getServer(), id, run);
            tell(s, "Self-play " + (id == 0 ? "all arenas" : "arena #" + id) + (run ? " started." : " stopped."));
            return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int selfRemove(ServerCommandSource s, int id) {
        if (selfPlay == null) return error(s, "Self-play is not ready.");
        try {
            selfPlay.delete(s.getServer(), id);
            tell(s, "Arena #" + id + " removed. Its platform remains in the world."); return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int selfTp(ServerCommandSource s, int id) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (selfPlay == null) return error(s, "Self-play is not ready.");
        try {
            selfPlay.teleport(s.getServer(), id, s.getPlayerOrThrow());
            tell(s, "Teleported to the wall of arena #" + id + "."); return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int hud(ServerCommandSource s, Boolean desired) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var p = s.getPlayerOrThrow();
        if (!ServerPlayNetworking.canSend(p, BotCommandPayload.ID)) return error(s, "Install the client mod to view the HUD.");
        boolean enabled = desired != null ? desired : !viewers.contains(p.getUuid());
        if (enabled) viewers.add(p.getUuid()); else viewers.remove(p.getUuid());
        ServerPlayNetworking.send(p, new BotCommandPayload(enabled ? "hud_on" : "hud_off", "", training, 0));
        if (enabled && latest != null && ServerPlayNetworking.canSend(p, DecisionPayload.ID)) ServerPlayNetworking.send(p, latest);
        tell(s, "Decision HUD " + (enabled ? "on" : "off") + "."); return 1;
    }
    private int corner(ServerCommandSource s, boolean first) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var p = s.getPlayerOrThrow();
        String world = p.getEntityWorld().getRegistryKey().getValue().toString();
        if (!cornerWorld.equals(world)) { corner1 = null; corner2 = null; cornerWorld = world; }
        if (first) corner1 = p.getBlockPos(); else corner2 = p.getBlockPos();
        tell(s, (first ? "Corner 1" : "Corner 2") + " set."); return 1;
    }
    private int capture(ServerCommandSource s) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (corner1 == null || corner2 == null || snapshot == null) return error(s, "Set both corners first.");
        var world = s.getPlayerOrThrow().getEntityWorld();
        if (!world.getRegistryKey().getValue().toString().equals(cornerWorld)) return error(s, "Stand in the arena dimension.");
        try {
            halt(s.getServer());
            snapshot.capture(world, corner1, corner2);
            restoreArena = true; save();
            tell(s, "Arena saved (" + ArenaSnapshot.volume(corner1, corner2) + " blocks)."); return 1;
        } catch (IOException e) { return error(s, e.getMessage()); }
    }
    private int arena(ServerCommandSource s, boolean enabled) {
        if (enabled && (snapshot == null || !snapshot.exists())) return error(s, "Save an arena first.");
        restoreArena = enabled; save(); tell(s, "Terrain reset " + (enabled ? "on" : "off") + "."); return 1;
    }
    private void load() {
        botName = ""; playerName = ""; botSpawn = null; playerSpawn = null;
        auto = true; training = true; replayUpdates = 4; explorationPercent = -1; aimAssist = 10; smoothing = 35;
        neural = false; automaticCurriculum = true; focus = 0;
        restoreArena = true; delay = 3; timeout = 120; rounds = 0; botWins = 0;
        if (config == null || !Files.exists(config)) return;
        try (var in = Files.newInputStream(config)) {
            Properties p = new Properties(); p.load(in);
            botName = p.getProperty("bot", ""); playerName = p.getProperty("player", "");
            if (p.containsKey("botSpawn")) botSpawn = Spawn.decode(p.getProperty("botSpawn"));
            if (p.containsKey("playerSpawn")) playerSpawn = Spawn.decode(p.getProperty("playerSpawn"));
            auto = Boolean.parseBoolean(p.getProperty("auto", "true"));
            training = Boolean.parseBoolean(p.getProperty("training", "true"));
            replayUpdates = Math.max(0, Math.min(16, Integer.parseInt(p.getProperty("replay", "4"))));
            explorationPercent = Math.max(-1, Math.min(100, Integer.parseInt(p.getProperty("explore", "-1"))));
            aimAssist = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("aimassist", "10"))));
            smoothing = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("smooth", "35"))));
            restoreArena = Boolean.parseBoolean(p.getProperty("terrain", "true"));
            delay = Math.max(0, Math.min(30, Integer.parseInt(p.getProperty("delay", "3"))));
            timeout = Math.max(0, Math.min(1800, Integer.parseInt(p.getProperty("timeout", "120"))));
            rounds = Long.parseLong(p.getProperty("rounds", "0"));
            botWins = Long.parseLong(p.getProperty("botWins", "0"));
        } catch (IOException | RuntimeException e) { System.err.println("[BotLearn] Could not load arena: " + e); }
    }
    private void save() {
        if (config == null) return;
        if (profiles != null) try { profiles.saveSettings(profiles.active(), profileSettings()); }
        catch (IOException e) { System.err.println("[BotLearn] Could not save profile settings: " + e); }
        Properties p = new Properties();
        p.setProperty("bot", botName); p.setProperty("player", playerName);
        if (botSpawn != null) p.setProperty("botSpawn", botSpawn.encode());
        if (playerSpawn != null) p.setProperty("playerSpawn", playerSpawn.encode());
        p.setProperty("auto", "" + auto); p.setProperty("training", "" + training);
        p.setProperty("replay", "" + replayUpdates); p.setProperty("explore", "" + explorationPercent);
        p.setProperty("aimassist", "" + aimAssist);
        p.setProperty("smooth", "" + smoothing);
        p.setProperty("terrain", "" + restoreArena); p.setProperty("delay", "" + delay);
        p.setProperty("timeout", "" + timeout);
        p.setProperty("rounds", "" + rounds); p.setProperty("botWins", "" + botWins);
        try (var out = Files.newOutputStream(config)) { p.store(out, "BotLearn arena"); }
        catch (IOException e) { System.err.println("[BotLearn] Could not save arena: " + e); }
    }
}
