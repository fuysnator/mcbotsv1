package local.gamebot;

import com.mojang.authlib.GameProfile;
import net.minecraft.block.Blocks;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.network.packet.s2c.play.PlayerListS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerRemoveS2CPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

/** Independent, repeating self-play arenas. All methods run on the server thread. */
final class SelfPlay {
    private static final int RADIUS = 6;
    private static final int MAX_RUNNING = 32;
    private final Path file;
    private final NpcBrain policy;
    private TrainingHistory history;
    private Curriculum curriculum;
    private boolean automaticCurriculum = true;
    private final Map<UUID, Integer> historyViewers = new HashMap<>();
    private long historySentMinute = -1;
    private final Map<Integer, Arena> arenas = new LinkedHashMap<>();
    private final Map<UUID, Arena> participants = new HashMap<>();
    private final Map<ChunkKey, Lease> chunks = new HashMap<>();
    private int nextId = 1;
    private int aimAssist;
    private int smoothing = 35;
    private boolean training;
    private int delay;
    private int timeout;
    private boolean publishedRunning;
    private final ArrayDeque<CreateBatch> creationQueue = new ArrayDeque<>();
    private int nextCreationTick;

    private static final class CreateBatch {
        final String dimension;
        final BlockPos origin;
        final UUID requester;
        final int requested;
        int remaining;
        CreateBatch(String dimension, BlockPos origin, UUID requester, int count) {
            this.dimension = dimension; this.origin = origin; this.requester = requester;
            requested = remaining = count;
        }
    }

    private record ChunkKey(ServerWorld world, int x, int z) {}
    private static final class Lease {
        int count = 1;
        final boolean originallyForced;
        Lease(boolean originallyForced) { this.originallyForced = originallyForced; }
    }

    private static final class Arena {
        final int id;
        final String dimension;
        final BlockPos floor;
        long numberA, numberB;
        boolean enabled;
        boolean trainB = true;
        boolean evaluation;
        final SelfPlayScore score = new SelfPlayScore();
        ArenaNpc a, b;
        NpcBrain brainA, brainB;
        NpcBrain.Metrics previousA = NpcBrain.Metrics.ZERO, previousB = NpcBrain.Metrics.ZERO;
        final List<ChunkKey> held = new ArrayList<>();
        int result = -1; // 0 = A wins, 1 = B wins, 2 = timeout
        int resetAt = -1, deadline = -1;
        Arena(int id, String dimension, BlockPos floor) {
            this.id = id; this.dimension = dimension; this.floor = floor;
            numberA = 2L * id - 1; numberB = 2L * id;
        }
        ServerWorld world(MinecraftServer server) {
            return server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(dimension)));
        }
    }

    SelfPlay(Path file, NpcBrain policy, TrainingHistory history) {
        this.file = file; this.policy = policy;
        this.history = history;
        curriculum = new Curriculum(policy.modelPath());
    }

    void setCurriculum(boolean enabled) { automaticCurriculum = enabled; }
    Curriculum.Report curriculumReport() { return curriculum.report(); }

    void checkpointProfile() throws IOException {
        for (Arena arena : arenas.values()) collect(arena);
        if (!history.checkpoint(System.currentTimeMillis() / 1000, true)) throw new IOException("Could not save profile history.");
        curriculum.save();
    }

    void switchHistory(TrainingHistory next) {
        history = next;
        curriculum = new Curriculum(policy.modelPath());
        historySentMinute = -1;
        for (Arena arena : arenas.values()) {
            if (arena.brainA != null) {
                arena.brainA.resetLearningState(); arena.brainB.resetLearningState();
                arena.previousA = arena.brainA.metrics(); arena.previousB = arena.brainB.metrics();
            }
        }
    }

    void settings(boolean training, int aimAssist, int smoothing, int delay, int timeout) {
        boolean freeze = this.training && !training;
        this.training = training; this.aimAssist = aimAssist;
        this.smoothing = smoothing;
        this.delay = delay; this.timeout = timeout;
        for (Arena arena : arenas.values()) {
            if (arena.brainA != null) {
                arena.brainA.setAimAssist(aimAssist); arena.brainB.setAimAssist(aimAssist);
                arena.brainA.setSmoothing(smoothing); arena.brainB.setSmoothing(smoothing);
                arena.brainA.setTraining(training && !arena.evaluation); arena.brainB.setTraining(training && arena.trainB);
            }
        }
        if (freeze) policy.flush();
    }

    int create(MinecraftServer server, ServerPlayerEntity creator) throws IOException {
        return create(server, creator.getEntityWorld(), creator.getBlockPos().up(7));
    }

    private int create(MinecraftServer server, ServerWorld world, BlockPos origin) throws IOException {
        if (arenas.size() >= SelfPlayStatsPayload.MAX_ARENAS) throw new IOException("Arena registration limit reached.");
        if (runningCount() + pendingCount() >= MAX_RUNNING) throw new IOException("At most " + MAX_RUNNING + " self-play arenas may run at once.");
        if (!world.isPvpEnabled()) throw new IOException("Enable PvP before creating a self-play arena.");
        BlockPos floor = null;
        // Search a grid above the creator so repeated commands create separate arenas.
        search: for (int ring = 0; ring <= 3; ring++) {
            for (int dx = -ring; dx <= ring; dx++) for (int dz = -ring; dz <= ring; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                BlockPos candidate = origin.add(dx * 18, 0, dz * 18);
                if (clear(server, world, candidate)) { floor = candidate; break search; }
            }
        }
        if (floor == null) throw new IOException("No clear space above you. Move to an open area and try again.");
        Arena arena = new Arena(nextId++, world.getRegistryKey().getValue().toString(), floor);
        assignNumbers(arena);
        build(world, floor);
        arenas.put(arena.id, arena);
        try { start(server, arena); }
        catch (IOException e) { arenas.remove(arena.id); save(); throw e; }
        save(); return arena.id;
    }

    int queueCreate(MinecraftServer server, ServerPlayerEntity creator, int count) throws IOException {
        if (count < 1 || count > MAX_RUNNING) throw new IOException("Choose 1–" + MAX_RUNNING + " arenas.");
        if (runningCount() + pendingCount() + count > MAX_RUNNING)
            throw new IOException("Only " + (MAX_RUNNING - runningCount() - pendingCount()) + " running slots remain.");
        if (arenas.size() + pendingCount() + count > SelfPlayStatsPayload.MAX_ARENAS)
            throw new IOException("Arena registration limit reached.");
        var world = creator.getEntityWorld();
        if (!world.isPvpEnabled()) throw new IOException("Enable PvP before creating a self-play arena.");
        creationQueue.add(new CreateBatch(world.getRegistryKey().getValue().toString(),
            creator.getBlockPos().up(7), creator.getUuid(), count));
        nextCreationTick = server.getTicks();
        return pendingCount();
    }

    int pendingCount() { return creationQueue.stream().mapToInt(b -> b.remaining).sum(); }

    int cancelCreation() {
        int count = pendingCount();
        creationQueue.clear();
        return count;
    }

    private void batchMessage(MinecraftServer server, CreateBatch batch, String message) {
        var player = server.getPlayerManager().getPlayer(batch.requester);
        if (player != null) player.sendMessage(Text.literal("[BotLearn] " + message), false);
        else System.out.println("[BotLearn] " + message);
    }

    private void processCreation(MinecraftServer server) {
        if (creationQueue.isEmpty() || server.getTicks() < nextCreationTick) return;
        CreateBatch batch = creationQueue.peek();
        batch.remaining--; // Release this slot before creating the arena.
        try {
            var world = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(batch.dimension)));
            if (world == null) throw new IOException("Creation dimension is missing.");
            int id = create(server, world, batch.origin);
            batchMessage(server, batch, "Created arena #" + id + " (" + (batch.requested - batch.remaining) + "/" + batch.requested + ").");
            if (batch.remaining == 0) creationQueue.remove();
        } catch (IOException e) {
            creationQueue.remove();
            batchMessage(server, batch, "Batch stopped after " + (batch.requested - batch.remaining - 1) + "/" + batch.requested + ". " + e.getMessage());
        }
        nextCreationTick = server.getTicks() + 5;
    }

    private void assignNumbers(Arena arena) {
        var used = new HashSet<Long>();
        for (Arena a : arenas.values()) { used.add(a.numberA); used.add(a.numberB); }
        long n = 1;
        while (used.contains(n)) n++;
        arena.numberA = n++;
        while (used.contains(n)) n++;
        arena.numberB = n;
    }

    private boolean clear(MinecraftServer server, ServerWorld world, BlockPos floor) {
        String dimension = world.getRegistryKey().getValue().toString();
        for (Arena a : arenas.values()) {
            if (a.dimension.equals(dimension) && Math.abs(a.floor.getY() - floor.getY()) < 8
                && Math.abs(a.floor.getX() - floor.getX()) < 2 * RADIUS + 3
                && Math.abs(a.floor.getZ() - floor.getZ()) < 2 * RADIUS + 3) return false;
        }
        for (int x = -RADIUS; x <= RADIUS; x++) for (int z = -RADIUS; z <= RADIUS; z++)
            for (int y = 0; y <= 4; y++) {
                BlockPos pos = floor.add(x, y, z);
                if (world.isOutOfHeightLimit(pos) || !world.getWorldBorder().contains(pos)
                    || !world.getBlockState(pos).isAir()) return false;
            }
        return true;
    }

    private void build(ServerWorld world, BlockPos floor) {
        for (int x = -RADIUS; x <= RADIUS; x++) for (int z = -RADIUS; z <= RADIUS; z++) {
            world.setBlockState(floor.add(x, 0, z), Blocks.SMOOTH_STONE.getDefaultState(), 3);
            if (Math.abs(x) == RADIUS || Math.abs(z) == RADIUS)
                for (int y = 1; y <= 3; y++)
                    world.setBlockState(floor.add(x, y, z), Blocks.GLASS.getDefaultState(), 3);
        }
    }

    private void hold(Arena arena, ServerWorld world) {
        for (int x = (arena.floor.getX() - RADIUS) >> 4; x <= (arena.floor.getX() + RADIUS) >> 4; x++)
            for (int z = (arena.floor.getZ() - RADIUS) >> 4; z <= (arena.floor.getZ() + RADIUS) >> 4; z++) {
                ChunkKey key = new ChunkKey(world, x, z);
                Lease lease = chunks.get(key);
                if (lease == null) {
                    boolean forced = world.getForcedChunks().contains(ChunkPos.toLong(x, z));
                    chunks.put(key, new Lease(forced));
                    if (!forced) world.setChunkForced(x, z, true);
                } else lease.count++;
                arena.held.add(key);
            }
    }

    private void release(Arena arena) {
        for (ChunkKey key : arena.held) {
            Lease lease = chunks.get(key);
            if (lease != null && --lease.count == 0) {
                if (!lease.originallyForced) key.world.setChunkForced(key.x, key.z, false);
                chunks.remove(key);
            }
        }
        arena.held.clear();
    }

    private ArenaNpc spawn(MinecraftServer server, Arena arena, ServerWorld world, boolean sideA) throws IOException {
        String name = BotNames.numbered(sideA ? arena.numberA : arena.numberB);
        if (name.length() > 16 || server.getPlayerManager().getPlayer(name) != null)
            throw new IOException("Bot name is unavailable: " + name);
        UUID uuid = UUID.nameUUIDFromBytes(("BotLearnSelf:" + name).getBytes(StandardCharsets.UTF_8));
        ArenaNpc npc = new ArenaNpc(world, new GameProfile(uuid, name));
        npc.refreshPositionAndAngles(arena.floor.getX() + 0.5 + (sideA ? -2.5 : 2.5),
            arena.floor.getY() + 1, arena.floor.getZ() + 0.5, sideA ? -90 : 90, 0);
        var packet = PlayerListS2CPacket.entryFromPlayer(List.of(npc));
        for (var player : server.getPlayerManager().getPlayerList()) player.networkHandler.sendPacket(packet);
        world.onPlayerConnected(npc);
        GameBotArena.giveKit(npc);
        participants.put(uuid, arena);
        return npc;
    }

    private void start(MinecraftServer server, Arena arena) throws IOException {
        if (arena.enabled) return;
        if (runningCount() >= MAX_RUNNING) throw new IOException("Self-play running limit reached.");
        ServerWorld world = arena.world(server);
        if (world == null || !world.isPvpEnabled()) throw new IOException("Arena dimension is missing or PvP is disabled.");
        try {
            hold(arena, world);
            arena.a = spawn(server, arena, world, true);
            arena.b = spawn(server, arena, world, false);
            arena.brainA = policy.fork(); arena.brainB = policy.fork();
            arena.previousA = NpcBrain.Metrics.ZERO; arena.previousB = NpcBrain.Metrics.ZERO;
            arena.brainA.setAimAssist(aimAssist); arena.brainB.setAimAssist(aimAssist);
            arena.brainA.setSmoothing(smoothing); arena.brainB.setSmoothing(smoothing);
            arena.enabled = true;
            reset(server, arena);
        } catch (IOException e) { stop(server, arena); throw e; }
    }

    private void reset(MinecraftServer server, Arena a) throws IOException {
        var world = a.world(server);
        if (world == null || a.a == null || a.b == null || a.a.isRemoved() || a.b.isRemoved())
            throw new IOException("Arena bots or dimension are missing.");
        int focus = policy.focus();
        a.a.refreshPositionAndAngles(a.floor.getX() + (focus == 0 ? -2.0 : -1.5), a.floor.getY() + 1, a.floor.getZ() + 0.5, -90, 0);
        a.b.refreshPositionAndAngles(a.floor.getX() + (focus == 0 ? 3.0 : 1.7), a.floor.getY() + 1, a.floor.getZ() + 0.5, 90, 0);
        for (ArenaNpc npc : List.of(a.a, a.b)) {
            npc.setVelocity(net.minecraft.util.math.Vec3d.ZERO); npc.fallDistance = 0;
            GameBotArena.giveKit(npc);
        }
        a.result = -1; a.resetAt = -1;
        a.deadline = timeout == 0 ? -1 : server.getTicks() + timeout * 20;
        a.brainA.setOpponent(-1, null);
        int stage = focus != 0 ? 0 : automaticCurriculum ? curriculum.stage() : 3;
        TabularAgent frozen = null;
        a.evaluation = training && focus == 0 && automaticCurriculum && stage >= 2 && a.score.rounds % 10 == 9;
        if (a.evaluation) { frozen = curriculum.benchmark(); if (frozen == null) a.evaluation = false; }
        if (frozen == null && (stage == 2 || (stage == 3 && automaticCurriculum && a.score.rounds % 3 == 0)))
            frozen = curriculum.opponent(policy, a.id + a.score.rounds);
        if (stage == 0 || stage == 1) a.brainB.setOpponent(stage, null);
        else if (stage == 2 && frozen == null) a.brainB.setOpponent(1, null);
        else a.brainB.setOpponent(-1, frozen);
        a.trainB = stage == 3 && frozen == null && !a.evaluation;
        a.brainA.start(training && !a.evaluation); a.brainB.start(training && a.trainB);
    }

    boolean allowDamage(ServerPlayerEntity victim, DamageSource source) {
        Arena v = participants.get(victim.getUuid());
        Arena attacker = source.getAttacker() == null ? null : participants.get(source.getAttacker().getUuid());
        if (v == null) return attacker == null;
        if (!v.enabled || v.result >= 0 || v.resetAt >= 0 || attacker != v) return false;
        return (victim == v.a && source.getAttacker() == v.b) || (victim == v.b && source.getAttacker() == v.a);
    }

    boolean death(ServerPlayerEntity p) {
        Arena a = participants.get(p.getUuid());
        if (a == null) return false;
        p.setHealth(1);
        if (a.result < 0 && a.resetAt < 0) a.result = p == a.a ? 1 : 0;
        return true;
    }

    void receivedHit(ServerPlayerEntity victim, DamageSource source) {
        Arena a = participants.get(victim.getUuid());
        if (a == null || !a.enabled || a.result >= 0 || a.resetAt >= 0) return;
        if (victim == a.a && source.getAttacker() == a.b) a.brainA.receivedHit(victim.getEntityWorld().getTime());
        if (victim == a.b && source.getAttacker() == a.a) a.brainB.receivedHit(victim.getEntityWorld().getTime());
    }

    void tick(MinecraftServer server) {
        processCreation(server);
        for (Arena a : arenas.values()) {
            if (!a.enabled) continue;
            if (a.a == null || a.b == null || a.a.isRemoved() || a.b.isRemoved()) {
                stop(server, a); broadcast(server, "Arena #" + a.id + " stopped because a bot was removed."); save(); continue;
            }
            if (a.resetAt >= 0) {
                if (server.getTicks() >= a.resetAt) {
                    try { reset(server, a); }
                    catch (IOException e) { stop(server, a); broadcast(server, "Arena #" + a.id + " stopped: " + e.getMessage()); save(); }
                }
                continue;
            }
            if (a.result < 0 && a.deadline >= 0 && server.getTicks() >= a.deadline) a.result = 2;
            if (a.result < 0) {
                a.brainA.tick(a.a, a.b, false);
                if (a.result < 0) a.brainB.tick(a.b, a.a, false);
            }
            if (a.result >= 0) complete(server, a);
            collect(a);
        }
        publish(server);
        long now = System.currentTimeMillis() / 1000;
        history.checkpoint(now, false);
        if (now / 60 != historySentMinute) {
            historySentMinute = now / 60;
            historyViewers.entrySet().removeIf(e -> server.getPlayerManager().getPlayer(e.getKey()) == null);
            for (var e : historyViewers.entrySet()) {
                var player = server.getPlayerManager().getPlayer(e.getKey());
                if (player != null) sendHistory(player, e.getValue(), now);
            }
        }
    }

    private void collect(Arena a) {
        if (a.brainA == null || a.brainB == null) return;
        long now = System.currentTimeMillis() / 1000;
        var ma = a.brainA.metrics(); var mb = a.brainB.metrics();
        if (!a.evaluation) history.add(now, ma.minus(a.previousA));
        if (a.trainB) history.add(now, mb.minus(a.previousB));
        a.previousA = ma; a.previousB = mb;
    }

    private void publish(MinecraftServer server) {
        boolean running = runningCount() > 0;
        if (running == publishedRunning && (!running || server.getTicks() % 20 != 0)) return;
        publishedRunning = running;
        var payload = stats(server);
        for (var player : server.getPlayerManager().getPlayerList())
            if (ServerPlayNetworking.canSend(player, SelfPlayStatsPayload.ID)) ServerPlayNetworking.send(player, payload);
    }

    void sendStats(ServerPlayerEntity player) {
        if (ServerPlayNetworking.canSend(player, SelfPlayStatsPayload.ID))
            ServerPlayNetworking.send(player, stats(player.getEntityWorld().getServer()));
    }

    void requestStats(ServerPlayerEntity player, int hours) {
        if (hours == 0) { historyViewers.remove(player.getUuid()); return; }
        if (hours != 1 && hours != 8 && hours != 24 && hours != 168) return;
        historyViewers.put(player.getUuid(), hours);
        sendStats(player);
        sendHistory(player, hours, System.currentTimeMillis() / 1000);
    }

    private void sendHistory(ServerPlayerEntity player, int hours, long now) {
        if (ServerPlayNetworking.canSend(player, SelfPlayHistoryPayload.ID))
            ServerPlayNetworking.send(player, new SelfPlayHistoryPayload(hours, history.chart(now, hours)));
    }

    private SelfPlayStatsPayload stats(MinecraftServer server) {
        boolean running = runningCount() > 0;
        List<SelfPlayStatsPayload.Row> rows = new ArrayList<>();
        for (Arena a : arenas.values()) {
            long tick = a.world(server) == null ? 0 : a.world(server).getTime();
            int ca = a.brainA == null ? 0 : a.brainA.comboNow(tick);
            int cb = a.brainB == null ? 0 : a.brainB.comboNow(tick);
            rows.add(new SelfPlayStatsPayload.Row(a.id, a.numberA, a.numberB, a.enabled, a.resetAt >= 0, a.dimension,
                a.floor.getX(), a.floor.getY(), a.floor.getZ(), a.score.rounds, a.score.winsA, a.score.winsB,
                a.score.draws, a.score.carrotsA, a.score.carrotsB, a.score.lastA, a.score.lastB, ca, cb,
                Math.max(a.score.bestA, a.brainA == null ? 0 : a.brainA.bestCombo()),
                Math.max(a.score.bestB, a.brainB == null ? 0 : a.brainB.bestCombo())));
        }
        return new SelfPlayStatsPayload(running, List.copyOf(rows));
    }

    private void complete(MinecraftServer server, Arena a) {
        double ca = a.brainA.finish(a.a, a.b, SelfPlayScore.bonus(a.result, true), false);
        double cb = a.brainB.finish(a.b, a.a, SelfPlayScore.bonus(a.result, false), false);
        a.score.bestA = Math.max(a.score.bestA, a.brainA.bestCombo());
        a.score.bestB = Math.max(a.score.bestB, a.brainB.bestCombo());
        a.score.record(a.result, ca, cb);
        if (a.evaluation && training) curriculum.recordEvaluation(a.result);
        else if (training) curriculum.record(a.result, a.brainA.skillScores(), policy, automaticCurriculum && policy.focus() == 0);
        String outcome = a.result == 2 ? "timeout" : (a.result == 0 ? a.a : a.b).getName().getString() + " wins";
        broadcast(server, String.format(Locale.ROOT, "Arena #%d round %d: %s | %s %+.2f carrots | %s %+.2f carrots",
            a.id, a.score.rounds, outcome, a.a.getName().getString(), ca, a.b.getName().getString(), cb));
        a.resetAt = server.getTicks() + delay * 20;
        if (a.score.rounds % 20 == 0) policy.flush();
        save();
    }

    private void broadcast(MinecraftServer server, String msg) {
        server.getPlayerManager().broadcast(Text.literal("[BotLearn] " + msg), false);
        System.out.println("[BotLearn] " + msg);
    }

    private void removeNpc(MinecraftServer server, ArenaNpc npc) {
        if (npc == null) return;
        participants.remove(npc.getUuid());
        if (!npc.isRemoved()) npc.getEntityWorld().removePlayer(npc, net.minecraft.entity.Entity.RemovalReason.DISCARDED);
        var packet = new PlayerRemoveS2CPacket(List.of(npc.getUuid()));
        for (var player : server.getPlayerManager().getPlayerList()) player.networkHandler.sendPacket(packet);
    }

    private void stop(MinecraftServer server, Arena a) {
        if (a.brainA != null && a.a != null) a.brainA.finish(a.a, a.b, 0, false);
        if (a.brainB != null && a.b != null) a.brainB.finish(a.b, a.a, 0, false);
        collect(a);
        removeNpc(server, a.a); removeNpc(server, a.b); release(a);
        a.a = null; a.b = null; a.brainA = null; a.brainB = null;
        a.enabled = false; a.result = -1; a.resetAt = -1;
    }

    void stopAll(MinecraftServer server) {
        cancelCreation();
        for (Arena a : arenas.values()) if (a.enabled) stop(server, a);
        policy.flush(); save();
    }

    void change(MinecraftServer server, int id, boolean run) throws IOException {
        if (id == 0 && !run) cancelCreation();
        if (id == 0) {
            List<String> failures = new ArrayList<>();
            for (Arena a : arenas.values()) {
                try {
                    if (run) startReserved(server, a); else if (a.enabled) stop(server, a);
                } catch (IOException e) { failures.add("#" + a.id + ": " + e.getMessage()); }
            }
            if (!failures.isEmpty()) { save(); throw new IOException(String.join(" | ", failures)); }
        } else {
            Arena a = arenas.get(id);
            if (a == null) throw new IOException("Unknown arena #" + id);
            if (run) startReserved(server, a); else if (a.enabled) stop(server, a);
        }
        if (!run) policy.flush();
        save();
    }

    private void startReserved(MinecraftServer server, Arena arena) throws IOException {
        if (!arena.enabled && runningCount() + pendingCount() >= MAX_RUNNING)
            throw new IOException("Running slots are reserved for queued arenas.");
        start(server, arena);
    }

    void delete(MinecraftServer server, int id) throws IOException {
        Arena a = arenas.get(id);
        if (a == null) throw new IOException("Unknown arena #" + id);
        if (a.enabled) stop(server, a);
        arenas.remove(id); policy.flush(); save();
    }

    void teleport(MinecraftServer server, int id, ServerPlayerEntity player) throws IOException {
        Arena a = arenas.get(id);
        if (a == null) throw new IOException("Unknown arena #" + id);
        ServerWorld world = a.world(server);
        if (world == null) throw new IOException("Arena dimension is missing.");
        BlockPos top = a.floor.add(RADIUS, 3, 0);
        if (!world.getBlockState(top).isOf(Blocks.GLASS) || !world.getBlockState(top.up()).isAir()
            || !world.getBlockState(top.up(2)).isAir()) throw new IOException("Viewing spot is obstructed.");
        player.teleport(world, top.getX() + 0.5, top.getY() + 1, top.getZ() + 0.5, java.util.Set.of(), 90, 20, true);
    }

    private int runningCount() { return (int) arenas.values().stream().filter(a -> a.enabled).count(); }

    List<String> summaries(int id) {
        List<String> lines = new ArrayList<>();
        for (Arena a : arenas.values()) if (id == 0 || id == a.id)
            lines.add(String.format(Locale.ROOT, "#%d %s %s (%d %d %d) | rounds %d | wins %d/%d | draws %d | carrots %+.2f/%+.2f",
                a.id, a.enabled ? "running" : "stopped", a.dimension, a.floor.getX(), a.floor.getY(), a.floor.getZ(),
                a.score.rounds, a.score.winsA, a.score.winsB, a.score.draws, a.score.carrotsA, a.score.carrotsB));
        return lines;
    }

    void join(ServerPlayerEntity player) {
        var bots = new ArrayList<ServerPlayerEntity>();
        for (Arena a : arenas.values()) if (a.enabled) { bots.add(a.a); bots.add(a.b); }
        if (!bots.isEmpty()) player.networkHandler.sendPacket(PlayerListS2CPacket.entryFromPlayer(bots));
    }

    void load(MinecraftServer server) {
        if (!Files.exists(file)) return;
        Properties p = new Properties();
        try (var in = Files.newInputStream(file)) { p.load(in); }
        catch (IOException e) { System.err.println("[BotLearn] Could not load self-play: " + e); return; }
        try { nextId = Math.max(1, Integer.parseInt(p.getProperty("next", "1"))); }
        catch (NumberFormatException ignored) { nextId = 1; }
        for (String idText : p.getProperty("ids", "").split(",")) {
            if (idText.isEmpty()) continue;
            try {
                int id = Integer.parseInt(idText); String prefix = id + ".";
                String[] xyz = p.getProperty(prefix + "pos").split(",");
                Arena a = new Arena(id, p.getProperty(prefix + "world"),
                    new BlockPos(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2])));
                a.numberA = Long.parseLong(p.getProperty(prefix + "numberA", "" + a.numberA));
                a.numberB = Long.parseLong(p.getProperty(prefix + "numberB", "" + a.numberB));
                a.score.rounds = Long.parseLong(p.getProperty(prefix + "rounds", "0"));
                a.score.winsA = Long.parseLong(p.getProperty(prefix + "winsA", "0"));
                a.score.winsB = Long.parseLong(p.getProperty(prefix + "winsB", "0"));
                a.score.draws = Long.parseLong(p.getProperty(prefix + "draws", "0"));
                a.score.carrotsA = Double.parseDouble(p.getProperty(prefix + "carrotsA", "0"));
                a.score.carrotsB = Double.parseDouble(p.getProperty(prefix + "carrotsB", "0"));
                a.score.lastA = Double.parseDouble(p.getProperty(prefix + "lastA", "0"));
                a.score.lastB = Double.parseDouble(p.getProperty(prefix + "lastB", "0"));
                a.score.bestA = Integer.parseInt(p.getProperty(prefix + "bestA", "0"));
                a.score.bestB = Integer.parseInt(p.getProperty(prefix + "bestB", "0"));
                arenas.put(id, a); nextId = Math.max(nextId, id + 1);
                if (Boolean.parseBoolean(p.getProperty(prefix + "enabled", "false"))) {
                    try { start(server, a); }
                    catch (IOException e) { System.err.println("[BotLearn] Could not resume arena #" + id + ": " + e); }
                }
            } catch (RuntimeException e) { System.err.println("[BotLearn] Invalid self-play arena: " + e); }
        }
    }

    private void save() {
        Properties p = new Properties(); p.setProperty("next", "" + nextId);
        p.setProperty("ids", String.join(",", arenas.keySet().stream().map(String::valueOf).toList()));
        for (Arena a : arenas.values()) {
            String k = a.id + ".";
            p.setProperty(k + "world", a.dimension);
            p.setProperty(k + "numberA", "" + a.numberA); p.setProperty(k + "numberB", "" + a.numberB);
            p.setProperty(k + "pos", a.floor.getX() + "," + a.floor.getY() + "," + a.floor.getZ());
            p.setProperty(k + "enabled", "" + a.enabled); p.setProperty(k + "rounds", "" + a.score.rounds);
            p.setProperty(k + "winsA", "" + a.score.winsA); p.setProperty(k + "winsB", "" + a.score.winsB);
            p.setProperty(k + "draws", "" + a.score.draws);
            p.setProperty(k + "carrotsA", "" + a.score.carrotsA); p.setProperty(k + "carrotsB", "" + a.score.carrotsB);
            p.setProperty(k + "lastA", "" + a.score.lastA); p.setProperty(k + "lastB", "" + a.score.lastB);
            p.setProperty(k + "bestA", "" + a.score.bestA); p.setProperty(k + "bestB", "" + a.score.bestB);
        }
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            try (var out = Files.newOutputStream(temporary)) { p.store(out, "BotLearn self-play"); }
            try { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException e) { System.err.println("[BotLearn] Could not save self-play: " + e); }
    }

    /** Preserve enabled arenas for the next server start while releasing live entities and chunks. */
    void shutdown(MinecraftServer server) {
        try { curriculum.save(); } catch (IOException e) { System.err.println("[BotLearn] Could not save curriculum: " + e); }
        save();
        for (Arena a : arenas.values()) if (a.enabled) stop(server, a);
        policy.flush();
        history.checkpoint(System.currentTimeMillis() / 1000, true);
    }
}
