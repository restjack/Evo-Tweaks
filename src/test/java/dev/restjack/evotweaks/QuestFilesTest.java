package dev.restjack.evotweaks;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * FTB Quests parses ids as signed longs: an id starting 8-F is thrown away and replaced on load,
 * which orphans its lang keys and dependency links (happened in 1.0.0: "Unnamed" chapter, lost locks).
 */
class QuestFilesTest {
    private static final String ROOT = "evotweaks/install/config/ftbquests/quests/";

    private static String read(String path) throws Exception {
        try (InputStream in = QuestFilesTest.class.getClassLoader().getResourceAsStream(ROOT + path)) {
            assertNotNull(in, path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void idsValidAndLinked() throws Exception {
        String chapter = read("chapters/draconic_evolution.json5");
        String lang = read("lang/en_us/chapters/draconic_evolution.json5");
        Set<String> ids = new HashSet<>();
        Matcher m = Pattern.compile("\"id\": \"([0-9A-F]{16})\"").matcher(chapter);
        while (m.find()) {
            assertTrue(m.group(1).charAt(0) <= '7', "id out of FTB's range: " + m.group(1));
            assertTrue(ids.add(m.group(1)), "duplicate id " + m.group(1));
        }
        Matcher deps = Pattern.compile("\"dependencies\": \\[([^\\]]*)\\]").matcher(chapter);
        while (deps.find()) {
            Matcher d = Pattern.compile("\"([0-9A-F]{16})\"").matcher(deps.group(1));
            while (d.find()) assertTrue(ids.contains(d.group(1)), "dependency on unknown quest " + d.group(1));
        }
        Matcher keys = Pattern.compile("\"(?:chapter|quest|task)\\.([0-9A-F]{16})\\.").matcher(lang);
        while (keys.find()) assertTrue(ids.contains(keys.group(1)), "lang key for unknown object " + keys.group(1));
    }
}
