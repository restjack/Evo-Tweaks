package dev.restjack.evotweaks.travel;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Pictures that travel with shared homes. A client-to-server message is limited to about 32 KB, so a picture comes up in
 * pieces. Everything from a client is checked: size, order and that it really is a small PNG. File names are ours (a
 * hash of the bytes), never anything a client sent.
 */
public final class SharePhotos {
    /** Base64 characters per piece, in both directions of the client's upload. */
    public static final int PIECE = 24_000;
    static final int MAX_BYTES = 450_000;
    private static final int MAX_PIECES = MAX_BYTES * 4 / 3 / PIECE + 2;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    private static final class Upload {
        int id, next, pieces;
        final StringBuilder data = new StringBuilder();
    }

    private final Map<String, Upload> uploads = new HashMap<>();

    /** One piece of a player's upload. Pieces must arrive in order; anything odd drops the upload. */
    void piece(String player, int id, int index, int pieces, String data) {
        if (index == 0) {
            Upload u = new Upload();
            u.id = id;
            u.pieces = pieces;
            uploads.put(player, u);
        }
        Upload u = uploads.get(player);
        if (u == null || u.id != id || u.next != index || pieces != u.pieces || pieces < 1 || pieces > MAX_PIECES
                || data.length() > PIECE) {
            uploads.remove(player);
            return;
        }
        u.data.append(data);
        u.next++;
    }

    /** The finished picture for this upload, or null if it is incomplete or not an acceptable PNG. */
    byte[] take(String player, int id) {
        Upload u = uploads.remove(player);
        if (u == null || u.id != id || u.next != u.pieces) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(u.data.toString());
            return acceptable(bytes) ? bytes : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    void forget(String player) {
        uploads.remove(player);
    }

    /** A PNG of at most {@link #MAX_BYTES} and 640x400. The size check stops a tiny file that unpacks to a huge image. */
    public static boolean acceptable(byte[] b) {
        if (b == null || b.length < 33 || b.length > MAX_BYTES || !Arrays.equals(Arrays.copyOf(b, 8), PNG)) return false;
        if (b[12] != 'I' || b[13] != 'H' || b[14] != 'D' || b[15] != 'R') return false;
        ByteBuffer header = ByteBuffer.wrap(b, 16, 8);
        int width = header.getInt(), height = header.getInt();
        return width > 0 && width <= 640 && height > 0 && height <= 400;
    }

    /** Saves the picture and returns its id. */
    static String store(Path folder, byte[] png) throws IOException {
        try {
            String id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(png));
            Files.createDirectories(folder);
            Files.write(folder.resolve(id + ".png"), png);
            return id;
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static byte[] read(Path folder, String id) throws IOException {
        if (id == null || !id.matches("[0-9a-f]{40}")) return null;
        Path file = folder.resolve(id + ".png");
        return Files.exists(file) && Files.size(file) <= MAX_BYTES ? Files.readAllBytes(file) : null;
    }

    /** Deletes pictures no waiting share points at. */
    static void prune(Path folder, Set<String> used) throws IOException {
        if (!Files.isDirectory(folder)) return;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path f : files.toList()) {
                String name = f.getFileName().toString();
                if (name.matches("[0-9a-f]{40}\\.png") && !used.contains(name.substring(0, 40))) Files.delete(f);
            }
        }
    }
}
