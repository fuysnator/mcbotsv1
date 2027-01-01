package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record ProfileRequest(String action, String name, boolean training, int replay, int explore,
                             int aim, int smooth, int delay, int timeout) implements CustomPayload {
    public static final Id<ProfileRequest> ID = new Id<>(Identifier.of("gamebot", "profile_request"));
    public static final PacketCodec<RegistryByteBuf, ProfileRequest> CODEC = PacketCodec.of(ProfileRequest::write, ProfileRequest::read);
    private void write(RegistryByteBuf b) {
        b.writeString(action, 12); b.writeString(name, 24); b.writeBoolean(training); b.writeVarInt(replay);
        b.writeInt(explore); b.writeVarInt(aim); b.writeVarInt(smooth); b.writeVarInt(delay); b.writeVarInt(timeout);
    }
    private static ProfileRequest read(RegistryByteBuf b) {
        return new ProfileRequest(b.readString(12), b.readString(24), b.readBoolean(), b.readVarInt(), b.readInt(),
            b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt());
    }
    @Override public Id<ProfileRequest> getId() { return ID; }
}
