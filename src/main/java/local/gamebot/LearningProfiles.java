package local.gamebot;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** Instance-wide profiles. The default profile keeps the pre-profile learning files. */
final class LearningProfiles {
    private final Path root, index, defaultModel;
    private final String modelName;
    private String active = "default";

    LearningProfiles(Path root) throws IOException {
        this(root, root.resolve("npc-q.tsv"), "npc-q.tsv");
    }

    LearningProfiles(Path root, Path defaultModel, String modelName) throws IOException {
        this.root = root;
        this.defaultModel = defaultModel;
        this.modelName = modelName;
        index = root.resolve("active-profile.properties");
        Files.createDirectories(root.resolve("profiles"));
        if (Files.exists(index)) {
            Properties p = read(index);
            String selected = normalize(p.getProperty("active", "default"));
            if (names().contains(selected)) active = selected;
        }
    }

    static String normalize(String name) {
        String id = name.toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,24}")) throw new IllegalArgumentException("Use 1–24 letters, numbers, underscores or hyphens.");
        return id;
    }

    static int number(Properties p, String name, int fallback, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(p.getProperty(name, "" + fallback)))); }
        catch (NumberFormatException e) { return fallback; }
    }

    String active() { return active; }
    Path directory(String id) { return id.equals("default") ? root : root.resolve("profiles").resolve(normalize(id)); }
    Path model(String id) { return id.equals("default") ? defaultModel : directory(id).resolve(modelName); }
    TrainingHistory history(String id) { return new TrainingHistory(directory(id).resolve("training-history.tsv")); }

    List<String> names() throws IOException {
        var result = new ArrayList<String>();
        result.add("default");
        try (var dirs = Files.list(root.resolve("profiles"))) {
            dirs.filter(Files::isDirectory).map(p -> p.getFileName().toString())
                .filter(s -> s.matches("[a-z0-9_-]{1,24}") && !s.equals("default"))
                .sorted().forEach(result::add);
        }
        return List.copyOf(result);
    }

    String create(String name) throws IOException {
        String id = normalize(name);
        if (names().size() >= 32) throw new IOException("Maximum of 32 profiles reached.");
        if (names().contains(id)) throw new IllegalArgumentException("Profile already exists.");
        Files.createDirectory(directory(id));
        return id;
    }

    String importArchive(String sourceName, Path archive) throws IOException {
        String source = normalize(sourceName);
        List<String> existing = names();
        if (existing.size() >= 32) throw new IOException("Maximum of 32 profiles reached.");
        String base = ("server-" + source);
        base = base.substring(0, Math.min(24, base.length()));
        String id = base;
        for (int n = 2; existing.contains(id); n++) {
            String suffix = "-" + n;
            id = base.substring(0, Math.min(base.length(), 24 - suffix.length())) + suffix;
        }
        Path staging = Files.createTempDirectory(root.resolve("profiles"), ".import-");
        try {
            Properties settings = ProfileArchive.read(archive, staging.resolve(modelName));
            write(staging.resolve("settings.properties"), settings);
            try { Files.move(staging, directory(id), StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException e) { Files.move(staging, directory(id)); }
            return id;
        } finally {
            if (Files.exists(staging)) {
                try (var files = Files.list(staging)) {
                    for (Path file : files.toList()) Files.deleteIfExists(file);
                }
                Files.deleteIfExists(staging);
            }
        }
    }

    void activate(String id) throws IOException {
        if (!names().contains(id)) throw new IOException("Unknown profile.");
        Properties p = new Properties(); p.setProperty("active", id);
        write(index, p);
        active = id;
    }

    Properties settings(String id) throws IOException { return read(directory(id).resolve("settings.properties")); }
    void saveSettings(String id, Properties settings) throws IOException {
        if (!settings(id).equals(settings)) write(directory(id).resolve("settings.properties"), settings);
    }

    private static Properties read(Path path) throws IOException {
        Properties p = new Properties();
        if (Files.exists(path)) try (var in = Files.newInputStream(path)) { p.load(in); }
        return p;
    }

    private static void write(Path path, Properties p) throws IOException {
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(temp)) { p.store(out, "BotLearn profiles"); }
        try { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING); }
    }
}
