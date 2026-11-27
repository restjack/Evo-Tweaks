package dev.restjack.evotweaks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * Puts the Travel sidebar button in the gap under the weather button. FTB Library has no way for a mod to ask for a
 * spot (new buttons go to the end), so its saved layout is edited once, before it reads it. After that the marker
 * file stops us, and wherever the player drags the button is where it stays. Runs at startup on the client.
 */
public final class SidebarPlacement {
    private SidebarPlacement() {}

    // Pack layout: row 1 uses columns 0-3 (one hidden unless the team has lives), so 4 is the first free one.
    static final String ENTRY = "\"evotweaks:travel\": {\n        enabled: true,\n        x: 4,\n        y: 1,\n      },";
    private static final Pattern OURS = Pattern.compile("\"evotweaks:travel\"\\s*:\\s*\\{[^{}]*\\}\\s*,?");
    private static final Pattern BUTTONS = Pattern.compile("\\bsidebar\\s*:\\s*\\{\\s*(?:/\\*.*?\\*/\\s*)*buttons\\s*:\\s*\\{", Pattern.DOTALL);

    /** The layout file with our button placed, or null if it has no saved sidebar layout yet. */
    static String place(String config) {
        Matcher ours = OURS.matcher(config);
        if (ours.find()) return config.substring(0, ours.start()) + ENTRY + config.substring(ours.end());
        Matcher buttons = BUTTONS.matcher(config);
        if (!buttons.find()) return null;
        return config.substring(0, buttons.end()) + "\n      " + ENTRY + config.substring(buttons.end());
    }

    static void run(Path gameDir) {
        Path marker = gameDir.resolve("evotweaks/travel_button_placed");
        if (Files.exists(marker)) return;
        boolean placed = false;
        // local/ is the player's own override of the pack file, when present.
        for (String name : new String[]{"config/ftblibrary-client.json5", "local/ftblibrary-client.json5"}) {
            Path file = gameDir.resolve(name);
            if (!Files.exists(file)) continue;
            try {
                String changed = place(Files.readString(file));
                if (changed == null) continue;
                Files.writeString(file, changed);
                placed = true;
                LOG.info("Placed the Travel sidebar button in {}", name);
            } catch (IOException e) {
                LOG.warn("Could not place the Travel sidebar button in {}", name, e);
            }
        }
        if (!placed) return; // no layout yet (first start): try again next time
        try {
            Files.createDirectories(marker.getParent());
            Files.writeString(marker, "Delete this file to move the Travel button back to its default spot.\n");
        } catch (IOException e) {
            LOG.warn("Could not write {}", marker, e);
        }
    }
}
