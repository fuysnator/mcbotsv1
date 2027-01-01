package local.gamebot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** A portable snapshot of the policy and settings shared by both learners. */
final class ProfileArchive {
    static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final String[] SETTINGS = {"training", "neural", "replay", "explore", "aimassist", "smooth"};

    static void write(Path archive, Path model, Properties settings) throws IOException {
        if (!Files.isRegularFile(model)) throw new IOException("No saved policy available.");
        Path neural = NeuralValue.sidecar(model);
        long size = Files.size(model) + (Files.exists(neural) ? Files.size(neural) : 0);
        if (size > MAX_BYTES - 16384) throw new IOException("Profile exceeds the transfer size limit.");
        Properties shared = sharedSettings(settings);
        try (var zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("settings.properties")); shared.store(zip, "BotLearn profile"); zip.closeEntry();
            zip.putNextEntry(new ZipEntry("model.tsv")); Files.copy(model, zip); zip.closeEntry();
            if (Files.exists(neural)) {
                zip.putNextEntry(new ZipEntry("model.tsv.nn")); Files.copy(neural, zip); zip.closeEntry();
            }
        }
        if (Files.size(archive) > MAX_BYTES) throw new IOException("Profile exceeds the transfer size limit.");
    }

    static Properties read(Path archive, Path model) throws IOException {
        Files.createDirectories(model.getParent());
        Properties settings = new Properties();
        boolean hasModel = false, hasSettings = false, hasNeural = false;
        long remaining = MAX_BYTES;
        try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                Path target = switch (entry.getName()) {
                    case "model.tsv" -> { if (hasModel) throw new IOException("Duplicate policy."); hasModel = true; yield model; }
                    case "model.tsv.nn" -> { if (hasNeural) throw new IOException("Duplicate neural policy."); hasNeural = true; yield NeuralValue.sidecar(model); }
                    case "settings.properties" -> { if (hasSettings) throw new IOException("Duplicate settings."); hasSettings = true; yield null; }
                    default -> throw new IOException("Unknown profile entry.");
                };
                var bytes = target == null ? new java.io.ByteArrayOutputStream() : null;
                try (var out = target == null ? bytes : Files.newOutputStream(target)) {
                    int count; long entrySize = 0;
                    while ((count = zip.read(buffer)) != -1) {
                        remaining -= count; entrySize += count;
                        if (remaining < 0 || (target == null && entrySize > 16384)) throw new IOException("Profile is too large.");
                        out.write(buffer, 0, count);
                    }
                }
                if (bytes != null) settings.load(new java.io.ByteArrayInputStream(bytes.toByteArray()));
            }
        }
        if (!hasModel || !hasSettings) throw new IOException("Incomplete profile.");
        new TabularAgent(new Random(0)).load(model);
        return sharedSettings(settings);
    }

    private static Properties sharedSettings(Properties source) {
        Properties result = new Properties();
        for (String key : SETTINGS) if (source.getProperty(key) != null) result.setProperty(key, source.getProperty(key));
        return result;
    }
}
