package local.gamebot;

import net.minecraft.block.Block;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.storage.NbtReadView;
import net.minecraft.util.ErrorReporter;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;

/** Explicitly selected, bounded arena blocks and block-entity data. */
public final class ArenaSnapshot {
    public static final int LIMIT = 32768;
    private final Path file;

    public ArenaSnapshot(Path file) { this.file = file; }
    public boolean exists() { return Files.isRegularFile(file); }

    public static long volume(BlockPos a, BlockPos b) {
        return (Math.abs((long) a.getX() - b.getX()) + 1)
            * (Math.abs((long) a.getY() - b.getY()) + 1)
            * (Math.abs((long) a.getZ() - b.getZ()) + 1);
    }

    public void capture(ServerWorld world, BlockPos a, BlockPos b) throws IOException {
        if (volume(a, b) > LIMIT) throw new IOException("Arena exceeds " + LIMIT + " blocks");
        BlockPos min = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
        BlockPos max = new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
        NbtCompound root = new NbtCompound();
        root.putString("world", world.getRegistryKey().getValue().toString());
        root.putIntArray("bounds", new int[] {min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ()});
        NbtList blocks = new NbtList();
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            NbtCompound entry = new NbtCompound();
            entry.put("state", NbtHelper.fromBlockState(world.getBlockState(pos)));
            var blockEntity = world.getBlockEntity(pos);
            if (blockEntity != null) entry.put("entity", blockEntity.createNbtWithIdentifyingData(world.getRegistryManager()));
            blocks.add(entry);
        }
        root.put("blocks", blocks);
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        NbtIo.writeCompressed(root, temporary);
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public String worldId() throws IOException {
        return read().getString("world", "");
    }

    private NbtCompound read() throws IOException {
        return NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
    }

    public void restore(ServerWorld world) throws IOException {
        NbtCompound root = read();
        if (!world.getRegistryKey().getValue().toString().equals(root.getString("world", ""))) {
            throw new IOException("Arena dimension does not match");
        }
        int[] bounds = root.getIntArray("bounds").orElseThrow(() -> new IOException("Missing arena bounds"));
        if (bounds.length != 6) throw new IOException("Invalid arena bounds");
        BlockPos min = new BlockPos(bounds[0], bounds[1], bounds[2]);
        BlockPos max = new BlockPos(bounds[3], bounds[4], bounds[5]);
        long count = volume(min, max);
        if (count > LIMIT) throw new IOException("Arena exceeds block limit");
        NbtList blocks = root.getList("blocks").orElseThrow(() -> new IOException("Missing arena blocks"));
        if (blocks.size() != count) throw new IOException("Incomplete arena snapshot");
        var lookup = world.getRegistryManager().getOrThrow(RegistryKeys.BLOCK);
        int i = 0;
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            var state = NbtHelper.toBlockState(lookup, blocks.getCompoundOrEmpty(i++).getCompoundOrEmpty("state"));
            if (!world.getBlockState(pos).equals(state)) {
                world.setBlockState(pos, state, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
            }
        }
        i = 0;
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            NbtCompound entry = blocks.getCompoundOrEmpty(i++);
            if (!entry.contains("entity")) continue;
            var blockEntity = world.getBlockEntity(pos);
            if (blockEntity != null) {
                blockEntity.read(NbtReadView.create(ErrorReporter.EMPTY, world.getRegistryManager(),
                    entry.getCompoundOrEmpty("entity")));
                blockEntity.markDirty();
                world.getChunkManager().markForUpdate(pos);
            }
        }
        Box box = new Box(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
        for (var entity : world.getOtherEntities(null, box, e -> e instanceof ItemEntity || e instanceof ProjectileEntity)) {
            entity.discard();
        }
    }
}
