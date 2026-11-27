package dev.restjack.evotweaks;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * Runs once per game start, from the mod constructor (before Draconic Evolution, see neoforge.mods.toml ordering).
 * Managed files are overwritten whenever they differ from the copy inside this jar, so edit them here, not in game.
 * The previous version of each replaced file is kept in config/evotweaks/backup/.
 */
final class Installer {
    static final int CHAOS_ISLAND_SEPARATION = 2000; // fits the End world border on our server
    private static final Pattern CHAOS_LINE = Pattern.compile("(I:\"chaosIslandSeparation\"=)(-?\\d+)");
    /** Our old KubeJS versions of what this mod now does. Renamed, not deleted, so they can be put back. */
    private static final List<String> OLD_KUBEJS = List.of(
            "kubejs/startup_scripts/retrogen_hook.js",
            "kubejs/server_scripts/systems/retrogen.js",
            "kubejs/server_scripts/recipes/draconic_mystical_compat.js");
    private static final String OLD_KUBEJS_MARKER = "2026-11-25"; // in the header of all three; FTB's own scripts don't have it

    private Installer() {}

    static void run(Path gameDir) {
        try {
            installFiles(gameDir);
            patchDraconicConfig(gameDir.resolve("config/brandon3055/DraconicEvolution.cfg"));
            retireOldKubeJs(gameDir);
        } catch (IOException e) {
            LOG.error("Install step failed; the game still starts, but quests/config may be stale", e);
        }
    }

    private static void installFiles(Path gameDir) throws IOException {
        String index = new String(resource("evotweaks/install.index"), StandardCharsets.UTF_8);
        int written = 0;
        for (String rel : index.split("\n")) {
            if (rel.isBlank()) continue;
            byte[] want = resource("evotweaks/install/" + rel);
            Path target = gameDir.resolve(rel);
            if (Files.isRegularFile(target) && Arrays.equals(Files.readAllBytes(target), want)) continue;
            if (Files.isRegularFile(target)) {
                Path backup = gameDir.resolve("config/evotweaks/backup").resolve(rel);
                Files.createDirectories(backup.getParent());
                Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
            }
            write(target, want);
            written++;
            LOG.info("Installed {}", rel);
        }
        LOG.info("Managed files: {} up to date, {} written", index.split("\n").length - written, written);
    }

    private static void patchDraconicConfig(Path cfg) throws IOException {
        // Missing on the very first start: Draconic writes its default, applyDraconicRuntime() covers that session.
        if (!Files.isRegularFile(cfg)) return;
        String text = Files.readString(cfg, StandardCharsets.UTF_8);
        Matcher m = CHAOS_LINE.matcher(text);
        if (!m.find() || m.group(2).equals(String.valueOf(CHAOS_ISLAND_SEPARATION))) return;
        write(cfg, m.replaceFirst("$1" + CHAOS_ISLAND_SEPARATION).getBytes(StandardCharsets.UTF_8));
        LOG.info("DraconicEvolution.cfg: chaosIslandSeparation {} -> {}", m.group(2), CHAOS_ISLAND_SEPARATION);
    }

    private static void retireOldKubeJs(Path gameDir) throws IOException {
        for (String rel : OLD_KUBEJS) {
            Path f = gameDir.resolve(rel);
            if (!Files.isRegularFile(f) || !Files.readString(f, StandardCharsets.UTF_8).contains(OLD_KUBEJS_MARKER)) continue;
            Files.move(f, f.resolveSibling(f.getFileName() + ".disabled-by-evotweaks"), StandardCopyOption.REPLACE_EXISTING);
            LOG.info("Disabled old KubeJS script {} (this mod does its job now)", rel);
        }
    }

    /** Belt and braces for the config patch: sets Draconic's live value in case it read the file first. */
    static void applyDraconicRuntime() {
        try {
            Field f = Class.forName("com.brandon3055.draconicevolution.DEConfig").getField("chaosIslandSeparation");
            if (f.getInt(null) != CHAOS_ISLAND_SEPARATION) {
                LOG.info("Draconic chaosIslandSeparation {} -> {} (runtime)", f.getInt(null), CHAOS_ISLAND_SEPARATION);
                f.setInt(null, CHAOS_ISLAND_SEPARATION);
            }
        } catch (ClassNotFoundException e) {
            // Draconic Evolution not installed.
        } catch (ReflectiveOperationException e) {
            LOG.warn("Could not set Draconic chaosIslandSeparation", e);
        }
    }

    private static byte[] resource(String path) throws IOException {
        try (InputStream in = Installer.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IOException("missing in jar: " + path);
            return in.readAllBytes();
        }
    }

    private static void write(Path target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".evotweaks-tmp");
        Files.write(tmp, bytes);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
