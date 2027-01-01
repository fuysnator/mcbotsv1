package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record ProfileChunk(String name, int offset, int total, byte[] bytes, String error) implements CustomPayload {
    static final int CHUNK_SIZE = 32768;
    public static final Id<ProfileChunk> ID = new Id<>(Identifier.of("gamebot", "profile_chunk"));
    public static final PacketCodec<RegistryByteBuf, ProfileChunk> CODEC = PacketCodec.of(ProfileChunk::write, ProfileChunk::read);

    private void write(RegistryByteBuf b) {
        b.writeString(name, 24); b.writeVarInt(offset); b.writeVarInt(total);
        b.writeByteArray(bytes); b.writeString(error, 160);
    }
    private static ProfileChunk read(RegistryByteBuf b) {
        return new ProfileChunk(b.readString(24), b.readVarInt(), b.readVarInt(), b.readByteArray(CHUNK_SIZE), b.readString(160));
    }
    @Override public Id<ProfileChunk> getId() { return ID; }
}
