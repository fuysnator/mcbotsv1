package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Requests the currently active BotLearn policy, without selecting a profile. */
public record PolicySyncRequest(int offset) implements CustomPayload {
    public static final Id<PolicySyncRequest> ID = new Id<>(Identifier.of("gamebot", "policy_sync"));
    public static final PacketCodec<RegistryByteBuf, PolicySyncRequest> CODEC = PacketCodec.of(PolicySyncRequest::write, PolicySyncRequest::read);
    private void write(RegistryByteBuf buf) { buf.writeVarInt(offset); }
    private static PolicySyncRequest read(RegistryByteBuf buf) { return new PolicySyncRequest(buf.readVarInt()); }
    @Override public Id<PolicySyncRequest> getId() { return ID; }
}
