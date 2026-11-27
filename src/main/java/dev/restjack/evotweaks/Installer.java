package dev.restjack.evotweaks;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * Runs once per game start, from the mod constructor.
 * Managed files are overwritten whenever they differ from the copy inside this jar, so edit them here, not in game.
 * The previous version of each replaced file is kept in config/evotweaks/backup/.
 */
final class Installer {
    private Installer() {}

    static void run(Path gameDir) {
        try {
            installFiles(gameDir);
        } catch (IOException e) {
            LOG.error("Install step failed; the game still starts, but JEI group files may be stale", e);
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
