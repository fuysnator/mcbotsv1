package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record BotCommandPayload(String command, String target, boolean training, float bonus) implements CustomPayload {
    public static final Id<BotCommandPayload> ID = new Id<>(Identifier.of("gamebot", "command"));
    public static final PacketCodec<RegistryByteBuf, BotCommandPayload> CODEC =
        PacketCodec.of(BotCommandPayload::write, BotCommandPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeString(command, 24);
        buf.writeString(target, 32);
        buf.writeBoolean(training);
        buf.writeFloat(bonus);
    }

    private static BotCommandPayload read(RegistryByteBuf buf) {
        return new BotCommandPayload(buf.readString(24), buf.readString(32), buf.readBoolean(), buf.readFloat());
    }

    @Override public Id<BotCommandPayload> getId() { return ID; }
}
