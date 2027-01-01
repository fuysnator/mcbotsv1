package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

public record SelfPlayStatsPayload(boolean running, List<Row> arenas) implements CustomPayload {
    public static final int MAX_ARENAS = 512;
    public record Row(int id, long numberA, long numberB, boolean enabled, boolean resetting, String dimension, int x, int y, int z,
                      long rounds, long winsA, long winsB, long draws, double totalA, double totalB,
                      double lastA, double lastB, int comboA, int comboB, int bestA, int bestB) {}
    public static final Id<SelfPlayStatsPayload> ID = new Id<>(Identifier.of("gamebot", "selfplay_stats"));
    public static final PacketCodec<RegistryByteBuf, SelfPlayStatsPayload> CODEC =
        PacketCodec.of(SelfPlayStatsPayload::write, SelfPlayStatsPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeBoolean(running);
        buf.writeVarInt(arenas.size());
        for (Row r : arenas) {
            buf.writeVarInt(r.id); buf.writeVarLong(r.numberA); buf.writeVarLong(r.numberB);
            buf.writeBoolean(r.enabled); buf.writeBoolean(r.resetting);
            buf.writeString(r.dimension, 128); buf.writeInt(r.x); buf.writeInt(r.y); buf.writeInt(r.z);
            buf.writeVarLong(r.rounds); buf.writeVarLong(r.winsA); buf.writeVarLong(r.winsB); buf.writeVarLong(r.draws);
            buf.writeDouble(r.totalA); buf.writeDouble(r.totalB); buf.writeDouble(r.lastA); buf.writeDouble(r.lastB);
            buf.writeVarInt(r.comboA); buf.writeVarInt(r.comboB); buf.writeVarInt(r.bestA); buf.writeVarInt(r.bestB);
        }
    }

    private static SelfPlayStatsPayload read(RegistryByteBuf buf) {
        boolean running = buf.readBoolean();
        int size = buf.readVarInt();
        if (size < 0 || size > MAX_ARENAS) throw new IllegalArgumentException("Invalid arena count");
        List<Row> rows = new ArrayList<>(size);
        for (int i = 0; i < size; i++) rows.add(new Row(buf.readVarInt(), buf.readVarLong(), buf.readVarLong(),
            buf.readBoolean(), buf.readBoolean(),
            buf.readString(128), buf.readInt(), buf.readInt(), buf.readInt(), buf.readVarLong(), buf.readVarLong(),
            buf.readVarLong(), buf.readVarLong(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
            buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt()));
        return new SelfPlayStatsPayload(running, List.copyOf(rows));
    }
    @Override public Id<SelfPlayStatsPayload> getId() { return ID; }
}
