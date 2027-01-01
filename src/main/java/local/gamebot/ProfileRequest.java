package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record ProfileRequest(String action, String name, boolean training, boolean neural, boolean curriculum, int focus, int replay, int explore,
                             int aim, int smooth, int delay, int timeout) implements CustomPayload {
    static ProfileRequest export(String name, int offset) {
        return new ProfileRequest("export", name, false, false, false, 0, 0, 0, 0, 0, 0, offset);
    }
    static ProfileRequest select(String name) {
        return new ProfileRequest("select", name, false, false, false, 0, 0, 0, 0, 0, 0, 0);
    }
    public static final Id<ProfileRequest> ID = new Id<>(Identifier.of("gamebot", "profile_request"));
    public static final PacketCodec<RegistryByteBuf, ProfileRequest> CODEC = PacketCodec.of(ProfileRequest::write, ProfileRequest::read);
    private void write(RegistryByteBuf b) {
        b.writeString(action, 12); b.writeString(name, 24); b.writeBoolean(training); b.writeBoolean(neural); b.writeBoolean(curriculum); b.writeVarInt(focus); b.writeVarInt(replay);
        b.writeInt(explore); b.writeVarInt(aim); b.writeVarInt(smooth); b.writeVarInt(delay); b.writeVarInt(timeout);
    }
    private static ProfileRequest read(RegistryByteBuf b) {
        return new ProfileRequest(b.readString(12), b.readString(24), b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readInt(),
            b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt());
    }
    @Override public Id<ProfileRequest> getId() { return ID; }
}
