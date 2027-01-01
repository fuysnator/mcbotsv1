package local.gamebot;

import java.nio.file.Files;
import java.util.Comparator;
import java.util.Properties;
import java.util.Random;

final class LearningProfilesTest {
    static void run() throws Exception {
        var root = Files.createTempDirectory("botlearn-profiles-test");
        try {
            var profiles = new LearningProfiles(root);
            var original = new TabularAgent(new Random(1));
            original.choose("old-state", true);
            original.save(profiles.model("default"));
            String fresh = profiles.create("Practice");
            if (!fresh.equals("practice") || Files.exists(profiles.model(fresh))) throw new AssertionError("Fresh profile");
            var settings = new Properties(); settings.setProperty("smooth", "72");
            profiles.saveSettings(fresh, settings); profiles.activate(fresh);
            var reopened = new LearningProfiles(root);
            if (!reopened.active().equals(fresh) || !reopened.settings(fresh).equals(settings)
                || !Files.exists(reopened.model("default"))) throw new AssertionError("Profile persistence");
            var empty = new TabularAgent(new Random(2)); empty.load(reopened.model(fresh));
            if (empty.decisions() != 0) throw new AssertionError("Profile learning leaked");
            reopened.activate("default"); empty.load(reopened.model("default"));
            if (empty.decisions() != original.decisions()) throw new AssertionError("Original learning lost");
            try { profiles.create("../escape"); throw new AssertionError("Invalid name accepted"); }
            catch (IllegalArgumentException expected) { }
            try { profiles.create("practice"); throw new AssertionError("Duplicate accepted"); }
            catch (IllegalArgumentException expected) { }
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
