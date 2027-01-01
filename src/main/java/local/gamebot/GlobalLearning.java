package local.gamebot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.Random;
import java.util.UUID;
import java.util.LinkedHashSet;

/** Instance-wide learning files and one-time imports of older world files. */
final class GlobalLearning {
    record Store(Path model, TrainingHistory history) {}

    static Store open(Path directory, Path world) {
        Path model = directory.resolve("npc-q.tsv");
        Path history = directory.resolve("training-history.tsv");
        Path markers = directory.resolve("world-imports.properties");
        try {
            Files.createDirectories(directory);
            Properties imported = new Properties();
            if (Files.exists(markers)) try (var in = Files.newInputStream(markers)) { imported.load(in); }
            var worlds = new LinkedHashSet<Path>();
            Path current = world.toAbsolutePath().normalize();
            Path parent = current.getParent();
            if (parent != null && parent.getFileName() != null && parent.getFileName().toString().equalsIgnoreCase("saves")
                && Files.isDirectory(parent)) {
                try (var siblings = Files.list(parent)) {
                    siblings.filter(Files::isDirectory).sorted().forEach(worlds::add);
                }
            }
            worlds.add(current);
            for (Path source : worlds) {
                try { importWorld(directory, model, history, markers, imported, source); }
                catch (IOException | RuntimeException e) {
                    System.err.println("[BotLearn] Could not import learning from " + source + ": " + e);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[BotLearn] Could not import old world learning: " + e);
        }
        return new Store(model, new TrainingHistory(history));
    }

    private static void importWorld(Path directory, Path model, Path history, Path markers,
                                    Properties imported, Path world) throws IOException {
        String identity = world.toAbsolutePath().normalize().toString();
        if (java.io.File.separatorChar == '\\') identity = identity.toLowerCase(java.util.Locale.ROOT);
        String id = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
        Path oldModel = world.resolve("gamebot-npc-q.tsv");
        Path oldHistory = world.resolve("gamebot-training-history.tsv");
        if (Files.exists(oldModel) && !imported.containsKey(id + ".model")) {
            var legacy = new TabularAgent(new Random(0));
            legacy.load(oldModel);
            var combined = new TabularAgent(new Random(0));
            combined.load(model);
            if (Files.exists(model)) {
                Path backup = directory.resolve("npc-q.before-" + id + ".bak");
                if (!Files.exists(backup)) Files.copy(model, backup);
                combined.mergeFrom(legacy);
            } else combined = legacy;
            combined.save(model);
            imported.setProperty(id + ".model", "true");
            saveMarkers(markers, imported);
            System.out.println("[BotLearn] Imported world NPC learning into " + model);
        }
        if (Files.exists(oldHistory) && !imported.containsKey(id + ".history")) {
            var combined = new TrainingHistory(history);
            combined.mergeFrom(new TrainingHistory(oldHistory));
            if (!combined.checkpoint(System.currentTimeMillis() / 1000, true))
                throw new IOException("Could not save imported history");
            imported.setProperty(id + ".history", "true");
            saveMarkers(markers, imported);
            System.out.println("[BotLearn] Imported world training history into " + history);
        }
    }

    private static void saveMarkers(Path file, Properties p) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(temp)) { p.store(out, "BotLearn world imports"); }
        try { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
    }
}
