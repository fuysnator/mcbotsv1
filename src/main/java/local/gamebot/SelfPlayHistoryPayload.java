package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

public record SelfPlayHistoryPayload(int hours, List<TrainingHistory.Point> points) implements CustomPayload {
    public static final Id<SelfPlayHistoryPayload> ID = new Id<>(Identifier.of("gamebot", "training_history"));
    public static final PacketCodec<RegistryByteBuf, SelfPlayHistoryPayload> CODEC =
        PacketCodec.of(SelfPlayHistoryPayload::write, SelfPlayHistoryPayload::read);
    private void write(RegistryByteBuf b) {
        b.writeVarInt(hours); b.writeVarInt(points.size());
        for (var p : points) {
            b.writeVarLong(p.time()); b.writeDouble(p.carrots()); b.writeVarLong(p.choices());
            b.writeVarLong(p.samples()); b.writeVarLong(p.aimed()); b.writeDouble(p.error()); b.writeVarLong(p.hits());
        }
    }
    private static SelfPlayHistoryPayload read(RegistryByteBuf b) {
        int hours = b.readVarInt(), n = b.readVarInt();
        if (n < 0 || n > 722) throw new IllegalArgumentException("Invalid history size");
        List<TrainingHistory.Point> points = new ArrayList<>(n);
        for (int i = 0; i < n; i++) points.add(new TrainingHistory.Point(b.readVarLong(), b.readDouble(),
            b.readVarLong(), b.readVarLong(), b.readVarLong(), b.readDouble(), b.readVarLong()));
        return new SelfPlayHistoryPayload(hours, List.copyOf(points));
    }
    @Override public Id<SelfPlayHistoryPayload> getId() { return ID; }
}
