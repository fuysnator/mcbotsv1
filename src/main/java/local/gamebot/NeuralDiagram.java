package local.gamebot;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

import java.util.Locale;

/** Renders a slice of a real forward pass. Green and pink links have opposite signs. */
final class NeuralDiagram {
    private static final int POS = 0x52C7B8, NEG = 0xE87991, BLUE = 0x849FE8;
    private record Node(int x, int y, int index, String detail) {}

    static String render(DrawContext d, TextRenderer font, NetworkView v, int x, int y, int w, int h,
                         boolean compact, int mouseX, int mouseY) {
        int ni = compact ? 5 : NetworkView.INPUTS, nh = compact ? 5 : NetworkView.HIDDEN;
        int nq = NetworkView.OUTPUTS;
        int ix = x + (int) (w * (compact ? .12 : .24));
        int hx = x + (int) (w * .51);
        int qx = x + (int) (w * (compact ? .88 : .75));
        Node[] in = new Node[ni], hidden = new Node[nh], out = new Node[nq];
        for (int i = 0; i < ni; i++) {
            int j = compact ? i * (NetworkView.INPUTS - 1) / (ni - 1) : i;
            in[i] = new Node(ix, position(y, h, i, ni), j, v.inputs()[j] + "  " + number(v.inputValues()[j]));
        }
        for (int i = 0; i < nh; i++) {
            int j = compact ? i * (NetworkView.HIDDEN - 1) / (nh - 1) : i;
            hidden[i] = new Node(hx, position(y, h, i, nh), j,
                "Neuron " + v.hiddenIds()[j] + "  " + number(v.hiddenValues()[j]));
        }
        for (int i = 0; i < nq; i++)
            out[i] = new Node(qx, position(y, h, i, nq), i, v.outputs()[i] + "  " + number(v.outputValues()[i]));
        float maxIn = .00001f, maxOut = .00001f;
        for (Node a : in) for (Node b : hidden) maxIn = Math.max(maxIn, Math.abs(v.inputLinks()[a.index * NetworkView.HIDDEN + b.index]));
        for (Node a : hidden) for (Node b : out) maxOut = Math.max(maxOut, Math.abs(v.outputLinks()[a.index * NetworkView.OUTPUTS + b.index]));
        for (Node a : in) for (Node b : hidden)
            link(d, a, b, v.inputLinks()[a.index * NetworkView.HIDDEN + b.index], maxIn);
        for (Node a : hidden) for (Node b : out)
            link(d, a, b, v.outputLinks()[a.index * NetworkView.OUTPUTS + b.index], maxOut);
        String hover = null;
        for (Node[] layer : new Node[][] {in, hidden, out}) {
            int color = layer == in ? POS : layer == hidden ? BLUE : 0xE6A456;
            for (Node n : layer) {
                boolean over = !compact && Math.abs(mouseX - n.x) <= 7 && Math.abs(mouseY - n.y) <= 7;
                d.fill(n.x - 4, n.y - 4, n.x + 5, n.y + 5, 0xFF17212B);
                d.fill(n.x - 3, n.y - 3, n.x + 4, n.y + 4, 0xFF000000 | color);
                if (over) hover = n.detail;
                if (!compact && layer == in)
                    d.drawTextWithShadow(font, font.trimToWidth(n.detail, Math.max(12, ix - x - 8)), x, n.y - 4, 0xFFB8C6D3);
                if (!compact && layer == hidden)
                    d.drawTextWithShadow(font, "#" + v.hiddenIds()[n.index], n.x + 7, n.y - 4, 0xFF91A2B5);
                if (!compact && layer == out)
                    d.drawTextWithShadow(font, font.trimToWidth(v.outputs()[n.index], Math.max(12, x + w - n.x - 9)),
                        n.x + 8, n.y - 4, 0xFFE6C47E);
            }
        }
        return hover;
    }

    private static int position(int y, int h, int i, int count) {
        return y + Math.round((i + .5f) * h / count);
    }

    private static void link(DrawContext d, Node a, Node b, float value, float max) {
        float strength = Math.min(1, Math.abs(value) / max);
        if (strength < .10f) return;
        int color = ((int) (35 + 145 * strength) << 24) | (value >= 0 ? POS : NEG);
        float dx = b.x - a.x, dy = b.y - a.y;
        int length = Math.round((float) Math.hypot(dx, dy));
        var matrices = d.getMatrices();
        matrices.pushMatrix();
        matrices.translate(a.x, a.y);
        matrices.rotate((float) Math.atan2(dy, dx));
        d.fill(0, 0, length, 1, color);
        matrices.popMatrix();
    }

    private static String number(float n) { return String.format(Locale.ROOT, "%+.2f", n); }
}
