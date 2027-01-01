package local.gamebot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Receives one sequential profile snapshot at a time. */
final class ProfileDownload {
    private String name;
    private Path file;
    private int received, total;
    private long touched;

    void start(String name) throws IOException {
        close();
        this.name = LearningProfiles.normalize(name);
        file = Files.createTempFile("gamebot-import-", ".zip");
        touched = System.nanoTime();
    }
    boolean accept(ProfileChunk chunk) throws IOException {
        if (file == null || !chunk.name().equals(name)) throw new IOException("Unexpected profile transfer.");
        if (!chunk.error().isEmpty()) throw new IOException(chunk.error());
        if (chunk.offset() != received || chunk.total() <= 0 || chunk.total() > ProfileArchive.MAX_BYTES
            || (total != 0 && total != chunk.total()) || chunk.bytes().length == 0
            || chunk.bytes().length > ProfileChunk.CHUNK_SIZE || chunk.bytes().length > chunk.total() - received)
            throw new IOException("Invalid profile transfer.");
        total = chunk.total();
        Files.write(file, chunk.bytes(), StandardOpenOption.APPEND);
        received += chunk.bytes().length; touched = System.nanoTime();
        return received == total;
    }
    String name() { return name; }
    Path file() { return file; }
    int received() { return received; }
    boolean expired() { return file != null && System.nanoTime() - touched > 45_000_000_000L; }
    void close() {
        if (file != null) try { Files.deleteIfExists(file); }
        catch (IOException e) { System.err.println("[Game Bot] Could not remove download: " + e); }
        file = null; name = null; received = 0; total = 0;
    }
}
