package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

public record ProfilePayload(boolean open, String active, List<String> names, boolean training, boolean neural, boolean curriculum,
                             int focus, int replay, int explore, int aim, int smooth, int delay, int timeout,
                             int stage, long rounds, double wins, double aimScore, double moveScore, double timingScore,
                             long evaluations, double evaluationWins, String message) implements CustomPayload {
    public static final Id<ProfilePayload> ID = new Id<>(Identifier.of("gamebot", "profiles"));
    public static final PacketCodec<RegistryByteBuf, ProfilePayload> CODEC = PacketCodec.of(ProfilePayload::write, ProfilePayload::read);
    private void write(RegistryByteBuf b) {
        b.writeBoolean(open); b.writeString(active, 24); b.writeVarInt(names.size());
        for (String name : names) b.writeString(name, 24);
        b.writeBoolean(training); b.writeBoolean(neural); b.writeBoolean(curriculum); b.writeVarInt(focus); b.writeVarInt(replay); b.writeInt(explore); b.writeVarInt(aim);
        b.writeVarInt(smooth); b.writeVarInt(delay); b.writeVarInt(timeout); b.writeInt(stage); b.writeVarLong(rounds);
        b.writeDouble(wins); b.writeDouble(aimScore); b.writeDouble(moveScore); b.writeDouble(timingScore);
        b.writeVarLong(evaluations); b.writeDouble(evaluationWins); b.writeString(message, 160);
    }
    private static ProfilePayload read(RegistryByteBuf b) {
        boolean open = b.readBoolean(); String active = b.readString(24); int count = b.readVarInt();
        if (count < 0 || count > 32) throw new IllegalArgumentException("Invalid profile count");
        var names = new ArrayList<String>();
        for (int i = 0; i < count; i++) names.add(b.readString(24));
        return new ProfilePayload(open, active, List.copyOf(names), b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readInt(),
            b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readInt(), b.readVarLong(),
            b.readDouble(), b.readDouble(), b.readDouble(), b.readDouble(), b.readVarLong(), b.readDouble(), b.readString(160));
    }
    @Override public Id<ProfilePayload> getId() { return ID; }
}
