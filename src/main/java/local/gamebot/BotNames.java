package local.gamebot;

final class BotNames {
    private static final String BASE = "larrythegreate";
    private BotNames() {}

    static String numbered(long number) {
        String suffix = Long.toString(number);
        return BASE.substring(0, Math.min(BASE.length(), 16 - suffix.length())) + suffix;
    }

    static String arena(int id, boolean sideA) { return numbered(2L * id - (sideA ? 1 : 0)); }
}
