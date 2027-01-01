package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record DecisionPayload(String action, String state, float reward, float epsilon, long steps,
                              String[] labels, float[] values) implements CustomPayload {
    public static final int BARS = 4;
    public static final Id<DecisionPayload> ID = new Id<>(Identifier.of("gamebot", "decision"));
    public static final PacketCodec<RegistryByteBuf, DecisionPayload> CODEC =
        PacketCodec.of(DecisionPayload::write, DecisionPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeString(action, 48);
        buf.writeString(state, 96);
        buf.writeFloat(reward);
        buf.writeFloat(epsilon);
        buf.writeVarLong(steps);
        for (int i = 0; i < BARS; i++) {
            buf.writeString(labels[i], 48);
            buf.writeFloat(values[i]);
        }
    }

    private static DecisionPayload read(RegistryByteBuf buf) {
        String action = buf.readString(48);
        String state = buf.readString(96);
        float reward = buf.readFloat();
        float epsilon = buf.readFloat();
        long steps = buf.readVarLong();
        String[] labels = new String[BARS];
        float[] values = new float[BARS];
        for (int i = 0; i < BARS; i++) {
            labels[i] = buf.readString(48);
            values[i] = buf.readFloat();
        }
        return new DecisionPayload(action, state, reward, epsilon, steps, labels, values);
    }

    @Override public Id<DecisionPayload> getId() { return ID; }
}
