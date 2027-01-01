package local.gamebot;

/** A bounded snapshot of one forward pass. Links contain signed contributions. */
public record NetworkView(String[] inputs, float[] inputValues, int[] hiddenIds, float[] hiddenValues,
                          String[] outputs, float[] outputValues, float[] inputLinks, float[] outputLinks) {
    public static final int INPUTS = 8, HIDDEN = 8, OUTPUTS = DecisionPayload.BARS;
}
