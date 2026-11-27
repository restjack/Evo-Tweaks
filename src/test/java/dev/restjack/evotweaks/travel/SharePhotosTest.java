package dev.restjack.evotweaks.travel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharePhotosTest {
    /** Only the header matters to the checks; the rest is noise. */
    private static byte[] png(int width, int height, int size) {
        byte[] b = new byte[size];
        new Random(1).nextBytes(b);
        System.arraycopy(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'}, 0, b, 0, 16);
        ByteBuffer.wrap(b, 16, 8).putInt(width).putInt(height);
        return b;
    }

    private static String[] cut(byte[] bytes) {
        String data = Base64.getEncoder().encodeToString(bytes);
        String[] out = new String[(data.length() + SharePhotos.PIECE - 1) / SharePhotos.PIECE];
        for (int i = 0; i < out.length; i++) out[i] = data.substring(i * SharePhotos.PIECE, Math.min(data.length(), (i + 1) * SharePhotos.PIECE));
        return out;
    }

    @Test
    void acceptsOnlySmallRealPngs() {
        assertTrue(SharePhotos.acceptable(png(384, 216, 150_000)));
        assertFalse(SharePhotos.acceptable(png(20_000, 20_000, 1_000)), "huge picture in a tiny file");
        assertFalse(SharePhotos.acceptable(png(-1, 216, 1_000)));
        assertFalse(SharePhotos.acceptable(png(384, 216, SharePhotos.MAX_BYTES + 1)));
        assertFalse(SharePhotos.acceptable("not a picture at all, just text padding".getBytes()));
        assertFalse(SharePhotos.acceptable(new byte[10]));
        assertFalse(SharePhotos.acceptable(null));
    }

    @Test
    void joinsPiecesInOrder() {
        byte[] picture = png(384, 216, 100_000);
        String[] pieces = cut(picture);
        SharePhotos photos = new SharePhotos();
        for (int i = 0; i < pieces.length; i++) photos.piece("a", 1, i, pieces.length, pieces[i]);
        assertArrayEquals(picture, photos.take("a", 1));
        assertNull(photos.take("a", 1), "taken once");
    }

    @Test
    void dropsBrokenUploads() {
        String[] pieces = cut(png(384, 216, 100_000));
        SharePhotos photos = new SharePhotos();
        photos.piece("a", 1, 0, pieces.length, pieces[0]);
        assertNull(photos.take("a", 1), "unfinished");
        photos.piece("a", 2, 0, pieces.length, pieces[0]);
        photos.piece("a", 2, 2, pieces.length, pieces[2]); // skipped one
        photos.piece("a", 2, 1, pieces.length, pieces[1]);
        assertNull(photos.take("a", 2), "out of order");
        photos.piece("a", 3, 0, 100_000, pieces[0]);
        assertNull(photos.take("a", 3), "too many pieces claimed");
        photos.piece("a", 4, 0, 1, "x".repeat(SharePhotos.PIECE + 1));
        assertNull(photos.take("a", 4), "piece too long");
        photos.piece("a", 5, 0, 1, "!!!not base64!!!");
        assertNull(photos.take("a", 5));
        photos.piece("a", 6, 1, 2, pieces[0]);
        assertNull(photos.take("a", 6), "never started");
    }

    @Test
    void storesUnderItsOwnNamesAndPrunes(@TempDir Path folder) throws IOException {
        byte[] picture = png(384, 216, 5_000);
        String id = SharePhotos.store(folder, picture);
        assertArrayEquals(picture, SharePhotos.read(folder, id));
        assertNull(SharePhotos.read(folder, "../../level"), "only our own ids can be read");
        Path other = Files.writeString(folder.resolve("keep.txt"), "x");
        SharePhotos.prune(folder, Set.of(id));
        assertTrue(Files.exists(folder.resolve(id + ".png")));
        SharePhotos.prune(folder, Set.of());
        assertFalse(Files.exists(folder.resolve(id + ".png")));
        assertTrue(Files.exists(other), "leaves other files alone");
    }
}
