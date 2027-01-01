package local.gamebot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Properties;
import java.util.Random;
import java.util.UUID;

/** Short-lived server snapshots, one per requesting player. */
final class ProfileExports {
    private record Session(String name, Path archive, int total, int next, long touched) {}
    private final HashMap<UUID, Session> sessions = new HashMap<>();
    private static final long TTL = 60_000_000_000L;

    ProfileChunk next(UUID player, String name, int offset, LearningProfiles profiles, NpcBrain brain,
                      Properties activeSettings) throws IOException {
        long now = System.nanoTime();
        for (var entry : java.util.List.copyOf(sessions.entrySet()))
            if (now - entry.getValue().touched() > TTL) close(entry.getKey());
        String id = LearningProfiles.normalize(name);
        if (!profiles.names().contains(id)) throw new IllegalArgumentException("Unknown server profile.");
        if (offset == 0) {
            close(player);
            if (sessions.size() >= 4) throw new IllegalArgumentException("Too many profile transfers. Try again shortly.");
            Path archive = Files.createTempFile("botlearn-export-", ".zip");
            Path work = Files.createTempDirectory("botlearn-snapshot-");
            try {
                Path model = work.resolve("model.tsv");
                boolean active = id.equals(profiles.active());
                if (active) brain.exportPolicy(model);
                else if (Files.exists(profiles.model(id))) {
                    model = profiles.model(id);
                } else new TabularAgent(new Random(0)).save(model);
                ProfileArchive.write(archive, model, active ? activeSettings : profiles.settings(id));
                sessions.put(player, new Session(id, archive, Math.toIntExact(Files.size(archive)), 0, now));
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(archive);
                throw e;
            } finally {
                try (var files = Files.list(work)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
                Files.deleteIfExists(work);
            }
        }
        Session session = sessions.get(player);
        if (session == null || !session.name().equals(id) || session.next() != offset)
            throw new IllegalArgumentException("Transfer expired. Start the import again.");
        int length = Math.min(ProfileChunk.CHUNK_SIZE, session.total() - offset);
        byte[] bytes;
        try (var in = Files.newInputStream(session.archive())) {
            in.skipNBytes(offset); bytes = in.readNBytes(length);
        }
        if (bytes.length != length || length <= 0) { close(player); throw new IOException("Invalid transfer."); }
        if (offset + length == session.total()) close(player);
        else sessions.put(player, new Session(id, session.archive(), session.total(), offset + length, now));
        return new ProfileChunk(id, offset, session.total(), bytes, "");
    }

    void close(UUID player) {
        Session session = sessions.remove(player);
        if (session != null) try { Files.deleteIfExists(session.archive()); }
        catch (IOException e) { System.err.println("[BotLearn] Could not remove export: " + e); }
    }
    void closeAll() { for (UUID player : java.util.List.copyOf(sessions.keySet())) close(player); }
}
