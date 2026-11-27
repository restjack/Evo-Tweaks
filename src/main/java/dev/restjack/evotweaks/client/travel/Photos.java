package dev.restjack.evotweaks.client.travel;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import dev.restjack.evotweaks.client.PortalSnapshots;
import dev.restjack.evotweaks.travel.SharePhotos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static dev.restjack.evotweaks.EvoTweaks.LOG;
import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Pictures of places, kept on this PC in evotweaks/home_photos/<server>/. A picture belongs to a position, not a home
 * name, so renaming keeps it, a moved home gets a new one, and a shared home or /back spot at the same place shows it.
 * Same capture method as PortalSnapshots: world only, HUD and hand hidden for one frame, no menu in the picture.
 * ponytail: pictures of deleted homes stay on disk (about 100 KB each); add a cleanup if the folder ever matters.
 */
public final class Photos {
    private Photos() {}

    private static final int HEIGHT = 216;
    private static final int SETTLE_TICKS = 40; // after arriving, wait for chunks to draw

    private static final Map<String, Optional<Identifier>> CACHE = new HashMap<>();
    private static String pendingKey;
    private static Runnable after;
    private static boolean grabbed, hideGuiBefore;
    private static int waiting;
    private static String waitingKey = "";
    private static Spot wanted; // asked to be photographed on arrival, even if there is a picture already
    private static long wantedUntil;
    private static int uploads;

    static void register(IEventBus bus) {
        bus.addListener(Photos::grab);
        bus.addListener(Photos::frame);
    }

    /** True while a frame is being taken (PortalSnapshots must not start then, or the HUD could stay hidden). */
    public static boolean busy() {
        return pendingKey != null;
    }

    static void reset() {
        Minecraft mc = Minecraft.getInstance();
        if (pendingKey != null) mc.options.hideGui = hideGuiBefore;
        pendingKey = null;
        after = null;
        wanted = null;
        CACHE.values().forEach(t -> t.ifPresent(id -> mc.getTextureManager().release(id)));
        CACHE.clear();
    }

    static String key(String dim, int x, int y, int z) {
        return dim.replace(':', '~').replace('/', '-') + "_" + x + "_" + y + "_" + z;
    }

    static String key(JsonObject place) {
        return key(place.get("d").getAsString(), place.get("x").getAsInt(), place.get("y").getAsInt(), place.get("z").getAsInt());
    }

    private static Path file(String key) {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("evotweaks/home_photos").resolve(TravelClient.serverName()).resolve(key + ".png");
    }

    /** The picture for a position, or null. */
    static Identifier get(String key) {
        return CACHE.computeIfAbsent(key, k -> {
            Path file = file(k);
            if (!Files.exists(file)) return Optional.empty();
            try (InputStream in = Files.newInputStream(file)) {
                return Optional.of(register(k, NativeImage.read(in)));
            } catch (Exception e) {
                LOG.warn("Could not load {}", file, e);
                return Optional.empty();
            }
        }).orElse(null);
    }

    private static Identifier register(String key, NativeImage image) {
        Identifier id = Identifier.fromNamespaceAndPath(MODID, "travel_photo/" + key.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9._-]", "_"));
        Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "evotweaks travel photo", image));
        return id;
    }

    /** "Go and retake": photograph this place once we have arrived, within the next 30 seconds. */
    static void expect(Spot spot) {
        wanted = spot;
        wantedUntil = System.currentTimeMillis() + 30_000;
        waiting = 0;
    }

    /**
     * Sends our picture of a place to the server in pieces, to go with a share. Returns the upload number to name in the
     * share, or -1 when there is no picture to send.
     */
    static int upload(String key) {
        try {
            Path file = file(key);
            if (!Files.exists(file)) return -1;
            byte[] png = Files.readAllBytes(file);
            if (!SharePhotos.acceptable(png)) return -1;
            String data = java.util.Base64.getEncoder().encodeToString(png);
            int id = ++uploads, pieces = (data.length() + SharePhotos.PIECE - 1) / SharePhotos.PIECE;
            for (int i = 0; i < pieces; i++) {
                JsonObject a = TravelClient.action("photoPiece");
                a.addProperty("up", id);
                a.addProperty("i", i);
                a.addProperty("of", pieces);
                a.addProperty("data", data.substring(i * SharePhotos.PIECE, Math.min(data.length(), (i + 1) * SharePhotos.PIECE)));
                TravelClient.send(a);
            }
            return id;
        } catch (java.io.IOException e) {
            LOG.warn("Could not send the picture for {}", key, e);
            return -1;
        }
    }

    /** Keeps a picture a friend sent, unless we already have our own of that place. */
    static void receive(String key, byte[] png) {
        if (get(key) != null || !SharePhotos.acceptable(png)) return;
        try {
            Path file = file(key);
            Files.createDirectories(file.getParent());
            Files.write(file, png);
            CACHE.remove(key);
        } catch (java.io.IOException e) {
            LOG.warn("Could not save the picture for {}", key, e);
        }
    }

    /** Takes a picture of what the camera sees on the next frame, then runs {@code then}. */
    static void capture(String key, Runnable then) {
        Minecraft mc = Minecraft.getInstance();
        if (pendingKey != null || PortalSnapshots.busy()) {
            if (then != null) then.run();
            return;
        }
        pendingKey = key;
        after = then;
        grabbed = false;
        hideGuiBefore = mc.options.hideGui;
        mc.options.hideGui = true;
    }

    private static void grab(RenderLevelStageEvent.AfterLevel event) {
        if (pendingKey == null || grabbed) return;
        grabbed = true;
        String key = pendingKey;
        Path file = file(key);
        try {
            Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget(), shot -> {
                try (shot) {
                    NativeImage picture = PortalSnapshots.cropTo(shot, 16, 9, HEIGHT);
                    Files.createDirectories(file.getParent());
                    picture.writeToFile(file.toFile());
                    CACHE.put(key, Optional.of(register(key, picture)));
                } catch (Exception e) {
                    LOG.warn("Travel photo failed", e);
                }
            });
        } catch (Exception e) {
            LOG.warn("Travel photo failed", e);
        }
    }

    private static void frame(RenderFrameEvent.Post event) {
        if (pendingKey == null || !grabbed) return;
        pendingKey = null;
        Minecraft.getInstance().options.hideGui = hideGuiBefore;
        Runnable then = after;
        after = null;
        if (then != null) then.run();
    }

    /** A place worth a picture: how close you must be, and (for homes and warps) which way you should face. */
    record Spot(String dim, int x, int y, int z, int reach, int height, Float yaw, Float pitch) {
        static Spot of(JsonObject o, int reach, int height) {
            return new Spot(o.get("d").getAsString(), o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt(),
                    reach, height, o.has("yaw") ? o.get("yaw").getAsFloat() : null, o.has("pitch") ? o.get("pitch").getAsFloat() : null);
        }

        boolean near(String inDim, BlockPos at) {
            return dim.equals(inDim) && Math.abs(x - at.getX()) <= reach && Math.abs(y - at.getY()) <= height
                    && Math.abs(z - at.getZ()) <= reach;
        }
    }

    /**
     * Takes the missing picture of a place you are standing at (home, warp, waystone, map waypoint). This covers teleports
     * and /sethome typed in chat, and older places: FTB teleports you in with the saved look direction.
     */
    static void tick(Minecraft mc, List<Spot> spots) {
        LocalPlayer player = mc.player;
        if (mc.level == null || player == null || mc.screen != null || pendingKey != null || mc.options.hideGui
                || !player.isAlive() || player.portalEffectIntensity > 0) {
            waiting = 0;
            return;
        }
        String dim = mc.level.dimension().identifier().toString();
        BlockPos at = player.blockPosition();
        if (wanted != null && System.currentTimeMillis() > wantedUntil) wanted = null;
        if (wanted != null && wanted.near(dim, at)) {
            if (settled(key(wanted.dim, wanted.x, wanted.y, wanted.z))) {
                wanted = null;
                capture(waitingKey, null);
            }
            return;
        }
        for (Spot s : spots) {
            if (!s.near(dim, at)) continue;
            if (s.yaw != null && s.pitch != null && (Math.abs(Mth.wrapDegrees(player.getYRot() - s.yaw)) > 35
                    || Math.abs(player.getXRot() - s.pitch) > 30)) continue;
            String key = key(s.dim, s.x, s.y, s.z);
            if (get(key) != null) continue;
            if (settled(key)) capture(key, null);
            return;
        }
        waiting = 0;
    }

    /** True once we have been at this place long enough. */
    private static boolean settled(String key) {
        waiting = key.equals(waitingKey) ? waiting + 1 : 1;
        waitingKey = key;
        if (waiting < SETTLE_TICKS) return false;
        waiting = 0;
        return true;
    }
}
