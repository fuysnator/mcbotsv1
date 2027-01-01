package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record SelfPlayRequestPayload(int hours) implements CustomPayload {
    public static final Id<SelfPlayRequestPayload> ID = new Id<>(Identifier.of("gamebot", "training_request"));
    public static final PacketCodec<RegistryByteBuf, SelfPlayRequestPayload> CODEC =
        PacketCodec.of(SelfPlayRequestPayload::write, SelfPlayRequestPayload::read);
    private void write(RegistryByteBuf buf) { buf.writeVarInt(hours); }
    private static SelfPlayRequestPayload read(RegistryByteBuf buf) { return new SelfPlayRequestPayload(buf.readVarInt()); }
    @Override public Id<SelfPlayRequestPayload> getId() { return ID; }
}
