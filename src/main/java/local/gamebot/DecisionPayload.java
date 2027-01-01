package local.gamebot;

import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public record DecisionPayload(String action, String state, float reward, float epsilon, long steps,
                              String[] labels, float[] values, NetworkView network, NetworkView lookNetwork) implements CustomPayload {
    public static final int BARS = 4;
    public static final Id<DecisionPayload> ID = new Id<>(Identifier.of("gamebot", "decision_v2"));
    public static final PacketCodec<RegistryByteBuf, DecisionPayload> CODEC =
        PacketCodec.of(DecisionPayload::write, DecisionPayload::read);

    private void write(RegistryByteBuf buf) {
        buf.writeString(shortLabel(action), 48);
        buf.writeString(state, 256);
        buf.writeFloat(reward);
        buf.writeFloat(epsilon);
        buf.writeVarLong(steps);
        for (int i = 0; i < BARS; i++) {
            buf.writeString(shortLabel(labels[i]), 48);
            buf.writeFloat(values[i]);
        }
        writeNetwork(buf, network);
        writeNetwork(buf, lookNetwork);
    }

    private static void writeNetwork(RegistryByteBuf buf, NetworkView view) {
        buf.writeBoolean(view != null);
        if (view == null) return;
        for (int i = 0; i < NetworkView.INPUTS; i++) {
            buf.writeString(view.inputs()[i], 32);
            buf.writeFloat(view.inputValues()[i]);
        }
        for (int i = 0; i < NetworkView.HIDDEN; i++) {
            buf.writeVarInt(view.hiddenIds()[i]);
            buf.writeFloat(view.hiddenValues()[i]);
        }
        for (int i = 0; i < NetworkView.OUTPUTS; i++) {
            buf.writeString(shortLabel(view.outputs()[i]), 48);
            buf.writeFloat(view.outputValues()[i]);
        }
        for (float v : view.inputLinks()) buf.writeFloat(v);
        for (float v : view.outputLinks()) buf.writeFloat(v);
    }

    private static String shortLabel(String value) {
        return value.length() <= 48 ? value : value.substring(0, 47) + "…";
    }

    private static NetworkView readNetwork(RegistryByteBuf buf) {
        if (!buf.readBoolean()) return null;
        String[] inputs = new String[NetworkView.INPUTS], outputs = new String[NetworkView.OUTPUTS];
        float[] x = new float[NetworkView.INPUTS], h = new float[NetworkView.HIDDEN], q = new float[NetworkView.OUTPUTS];
        int[] ids = new int[NetworkView.HIDDEN];
        float[] xh = new float[NetworkView.INPUTS * NetworkView.HIDDEN], hq = new float[NetworkView.HIDDEN * NetworkView.OUTPUTS];
        for (int i = 0; i < x.length; i++) { inputs[i] = buf.readString(32); x[i] = buf.readFloat(); }
        for (int i = 0; i < h.length; i++) { ids[i] = buf.readVarInt(); h[i] = buf.readFloat(); }
        for (int i = 0; i < q.length; i++) { outputs[i] = buf.readString(48); q[i] = buf.readFloat(); }
        for (int i = 0; i < xh.length; i++) xh[i] = buf.readFloat();
        for (int i = 0; i < hq.length; i++) hq[i] = buf.readFloat();
        return new NetworkView(inputs, x, ids, h, outputs, q, xh, hq);
    }

    private static DecisionPayload read(RegistryByteBuf buf) {
        String action = buf.readString(48);
        String state = buf.readString(256);
        float reward = buf.readFloat();
        float epsilon = buf.readFloat();
        long steps = buf.readVarLong();
        String[] labels = new String[BARS];
        float[] values = new float[BARS];
        for (int i = 0; i < BARS; i++) {
            labels[i] = buf.readString(48);
            values[i] = buf.readFloat();
        }
        return new DecisionPayload(action, state, reward, epsilon, steps, labels, values, readNetwork(buf), readNetwork(buf));
    }

    @Override public Id<DecisionPayload> getId() { return ID; }
}
