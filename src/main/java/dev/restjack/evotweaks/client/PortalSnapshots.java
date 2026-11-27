package dev.restjack.evotweaks.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import org.joml.Matrix4f;

import static dev.restjack.evotweaks.EvoTweaks.LOG;
import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Nether portals show a still picture of the other side instead of the purple swirl. Client only.
 * - Going through a portal: once you have stepped out of the arrival portal, are looking away from it and the
 *   purple screen effect has faded, the world (no HUD, no overlays, no other portal pictures) is captured, cropped to the shape of the portal you came from, and saved.
 * - That portal then draws the picture on both faces. Every trip through it retakes the picture.
 * - Pictures are kept per server in .minecraft/evotweaks/portal_snapshots/<server>/, so they survive restarts.
 * A portal you have never been through stays purple.
 */
public final class PortalSnapshots {
    private PortalSnapshots() {}

    record Portal(String dim, Direction.Axis axis, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        String key() { return dim + "|" + minX + "|" + minY + "|" + minZ; }
        int width() { return axis == Direction.Axis.X ? maxX - minX + 1 : maxZ - minZ + 1; }
        int height() { return maxY - minY + 1; }
        boolean contains(BlockPos p) {
            return p.getX() >= minX && p.getX() <= maxX && p.getY() >= minY && p.getY() <= maxY && p.getZ() >= minZ && p.getZ() <= maxZ;
        }
    }

    private static final class Snap {
        final String dim;
        final BlockPos corner;
        final Identifier texture;
        boolean loaded;
        int misses; // checks in a row that found the portal gone
        Portal bounds; // null while the portal isn't there (unlit, unloaded)
        Snap(String dim, BlockPos corner, Identifier texture) { this.dim = dim; this.corner = corner; this.texture = texture; }
    }

    private static final int MAX_PORTAL = 23;          // vanilla max is 21x21 inside the frame
    private static final int SETTLE_TICKS = 30;        // let chunks around the arrival point draw first
    private static final int GIVE_UP_TICKS = 20 * 30;  // still in the purple effect after 30 s: skip this trip
    private static final double DRAW_DISTANCE = 128;
    private static final int TINT = 0xFFF2E8FF;        // a faint purple so it still reads as a portal

    private static final Map<String, Snap> SNAPS = new HashMap<>();
    private static String serverDir;
    private static String lastDim;
    private static long ticks;
    private static Portal standingIn;
    private static long standingTick;
    private static Portal leaving;      // the portal we left; the next capture belongs to it
    private static int arrivedTicks;
    private static Portal capturing;   // set for one frame while the HUD is hidden
    private static boolean hideGuiBefore;
    private static Portal arrivalPortal; // the portal we last stood in (on arrival: the one we came out of)
    private static int outOfPortalTicks;
    private static boolean grabbed;

    public static void register(IEventBus bus) {
        bus.addListener(PortalSnapshots::tick);
        bus.addListener(PortalSnapshots::grab);
        bus.addListener(PortalSnapshots::frame);
        bus.addListener(PortalSnapshots::submit);
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> reset());
    }

    /** True while the HUD is hidden for a portal picture (the Travel menu's photos wait). */
    public static boolean busy() { return capturing != null; }

    private static void reset() {
        Minecraft mc = Minecraft.getInstance();
        if (capturing != null) mc.options.hideGui = hideGuiBefore;
        SNAPS.values().forEach(s -> { if (s.loaded) mc.getTextureManager().release(s.texture); });
        SNAPS.clear();
        serverDir = null;
        lastDim = null;
        standingIn = leaving = capturing = arrivalPortal = null;
    }

    // ---------------------------------------------------------------- tick: track portals, trigger capture

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (mc.level == null || player == null) return;
        if (serverDir == null) loadIndex(mc);
        ticks++;
        String dim = mc.level.dimension().identifier().toString();

        if (lastDim != null && !lastDim.equals(dim)) {
            // Changed dimension. If we were standing in a nether portal just now, this was a portal trip.
            leaving = standingIn != null && ticks - standingTick < 40 ? standingIn : null;
            arrivedTicks = 0;
            standingIn = null;
        }
        lastDim = dim;

        BlockPos feet = player.blockPosition();
        BlockPos inPortal = isPortal(mc.level.getBlockState(feet)) ? feet : isPortal(mc.level.getBlockState(feet.above())) ? feet.above() : null;
        if (inPortal != null) {
            if (standingIn == null || !standingIn.dim().equals(dim) || !standingIn.contains(inPortal)) standingIn = scan(mc.level, inPortal, dim);
            standingTick = ticks;
        }

        if (inPortal != null) { outOfPortalTicks = 0; arrivalPortal = standingIn; } else outOfPortalTicks++;

        if (leaving != null && capturing == null && !dev.restjack.evotweaks.client.travel.Photos.busy()) {
            arrivedTicks++;
            if (arrivedTicks > GIVE_UP_TICKS) leaving = null;
            // Out of the arrival portal (inside it the camera sees the purple swirl) and looking away from it.
            else if (arrivedTicks >= SETTLE_TICKS && outOfPortalTicks >= 10 && facingAway(player, arrivalPortal)
                    && mc.screen == null && player.portalEffectIntensity <= 0) {
                capturing = leaving;
                grabbed = false;
                leaving = null;
                hideGuiBefore = mc.options.hideGui;
                mc.options.hideGui = true; // the next frame draws without HUD or hand
            }
        }

        if (ticks % 40 == 0) revalidate(mc, dim, player.position());
    }

    private static boolean isPortal(BlockState s) { return s.is(Blocks.NETHER_PORTAL); }

    /** True when the camera points away from the portal (within ~60 degrees), so the picture shows the world, not the portal. */
    private static boolean facingAway(LocalPlayer player, Portal portal) {
        if (portal == null || !portal.dim().equals(player.level().dimension().identifier().toString())) return true;
        Vec3 center = new Vec3((portal.minX() + portal.maxX() + 1) / 2.0, player.getEyeY(), (portal.minZ() + portal.maxZ() + 1) / 2.0);
        Vec3 away = player.getEyePosition().subtract(center);
        Vec3 look = player.getLookAngle();
        away = new Vec3(away.x, 0, away.z);
        look = new Vec3(look.x, 0, look.z);
        if (away.lengthSqr() < 1e-4 || look.lengthSqr() < 1e-4) return false;
        return away.normalize().dot(look.normalize()) > 0.5;
    }

    /** Flood-fills the portal blocks connected to {@code start} in the portal's own plane. */
    private static Portal scan(Level level, BlockPos start, String dim) {
        BlockState first = level.getBlockState(start);
        Direction.Axis axis = first.getValue(NetherPortalBlock.AXIS);
        Direction side = axis == Direction.Axis.X ? Direction.EAST : Direction.SOUTH;
        int minX = start.getX(), minY = start.getY(), minZ = start.getZ(), maxX = minX, maxY = minY, maxZ = minZ;
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        todo.add(start);
        seen.add(start);
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            minX = Math.min(minX, p.getX()); minY = Math.min(minY, p.getY()); minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX()); maxY = Math.max(maxY, p.getY()); maxZ = Math.max(maxZ, p.getZ());
            for (BlockPos n : new BlockPos[]{p.above(), p.below(), p.relative(side), p.relative(side.getOpposite())}) {
                if (Math.abs(n.getX() - start.getX()) > MAX_PORTAL || Math.abs(n.getY() - start.getY()) > MAX_PORTAL
                        || Math.abs(n.getZ() - start.getZ()) > MAX_PORTAL || !seen.add(n)) continue;
                BlockState s = level.getBlockState(n);
                if (isPortal(s) && s.getValue(NetherPortalBlock.AXIS) == axis) todo.add(n);
            }
        }
        return new Portal(dim, axis, minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * Re-checks nearby saved portals: still lit, same shape? Loads their picture the first time.
     * Cleanup: the client only knows blocks in loaded chunks, so a portal can only be judged gone when its area is
     * loaded. Then a missing portal (broken, unlit, or rebuilt with a different corner) has its picture deleted.
     */
    private static void revalidate(Minecraft mc, String dim, Vec3 at) {
        for (var it = SNAPS.values().iterator(); it.hasNext(); ) {
            Snap s = it.next();
            if (!s.dim.equals(dim) || s.corner.distToCenterSqr(at) > DRAW_DISTANCE * DRAW_DISTANCE) continue;
            // hasChunkAt is always true on the client: a chunk the server hasn't sent yet is an empty placeholder
            // full of air. Judging that would delete pictures of portals that are fine (1.1.1-1.2.0 bug on rejoin).
            if (mc.level.getChunkSource().getChunk(s.corner.getX() >> 4, s.corner.getZ() >> 4, false) == null) { s.bounds = null; continue; }
            Portal p = isPortal(mc.level.getBlockState(s.corner)) ? scan(mc.level, s.corner, dim) : null;
            // The saved corner must still be the portal's corner, or it is a different portal now.
            s.bounds = p != null && p.minX() == s.corner.getX() && p.minY() == s.corner.getY() && p.minZ() == s.corner.getZ() ? p : null;
            if (s.bounds != null) {
                s.misses = 0;
                if (!s.loaded) load(mc, s);
            } else if (++s.misses >= 2) { // gone on two checks 2 s apart, not a one-off while chunks stream in
                delete(mc, s);
                it.remove();
            }
        }
    }

    private static void delete(Minecraft mc, Snap s) {
        if (s.loaded) mc.getTextureManager().release(s.texture);
        try {
            Files.deleteIfExists(dir(mc).resolve(fileName(s.dim, s.corner.getX(), s.corner.getY(), s.corner.getZ())));
            LOG.info("Portal snapshot removed: portal at {} {} is gone", s.dim, s.corner.toShortString());
        } catch (IOException e) {
            LOG.warn("Could not delete portal snapshot for {} {}", s.dim, s.corner.toShortString(), e);
        }
    }

    // ---------------------------------------------------------------- frame: grab the picture

    /** End of frame: put the HUD back. */
    private static void frame(RenderFrameEvent.Post event) {
        if (capturing == null) return;
        capturing = null;
        Minecraft.getInstance().options.hideGui = hideGuiBefore;
    }

    /**
     * Right after the world is drawn and before anything screen-space (HUD, other mods' titles and overlays),
     * so only the world ends up in the picture. Our own portal pictures are skipped this frame (see submit).
     */
    private static void grab(RenderLevelStageEvent.AfterLevel event) {
        if (capturing == null || grabbed) return;
        grabbed = true;
        Minecraft mc = Minecraft.getInstance();
        Portal portal = capturing;
        String dir = serverDir;
        try {
            Screenshot.takeScreenshot(mc.getMainRenderTarget(), shot -> {
                try (shot) {
                    if (dir == null || !dir.equals(serverDir)) return; // left the server meanwhile
                    store(mc, portal, cropTo(shot, portal.width(), portal.height(), 384));
                } catch (Exception e) {
                    LOG.warn("Portal snapshot failed", e);
                }
            });
        } catch (Exception e) {
            LOG.warn("Portal snapshot failed", e);
        }
    }

    /** Center crop of the screen to the given shape, scaled down to at most maxHeight px tall. */
    public static NativeImage cropTo(NativeImage shot, int portalW, int portalH, int maxHeight) {
        double aspect = (double) portalW / portalH;
        int sw = shot.getWidth(), sh = shot.getHeight();
        int cw = sw, ch = sh;
        if ((double) sw / sh > aspect) cw = (int) Math.round(sh * aspect); else ch = (int) Math.round(sw / aspect);
        int x0 = (sw - cw) / 2, y0 = (sh - ch) / 2;
        int oh = Math.min(ch, maxHeight), ow = Math.max(1, (int) Math.round(oh * aspect));
        NativeImage out = new NativeImage(ow, oh, false);
        for (int y = 0; y < oh; y++)
            for (int x = 0; x < ow; x++)
                out.setPixel(x, y, shot.getPixel(x0 + x * cw / ow, y0 + y * ch / oh));
        return out;
    }

    private static void store(Minecraft mc, Portal portal, NativeImage image) throws IOException {
        Path file = dir(mc).resolve(fileName(portal.dim(), portal.minX(), portal.minY(), portal.minZ()));
        Files.createDirectories(file.getParent());
        image.writeToFile(file.toFile());
        Snap s = SNAPS.computeIfAbsent(portal.key(), k -> new Snap(portal.dim(), new BlockPos(portal.minX(), portal.minY(), portal.minZ()), textureId(k)));
        mc.getTextureManager().register(s.texture, new DynamicTexture(() -> "evotweaks portal snapshot", image)); // replaces the old one
        s.loaded = true;
        s.bounds = portal;
        LOG.info("Portal snapshot saved for {} ({}x{})", portal.key(), portal.width(), portal.height());
    }

    // ---------------------------------------------------------------- files

    private static Path dir(Minecraft mc) { return mc.gameDirectory.toPath().resolve("evotweaks/portal_snapshots").resolve(serverDir); }

    private static String fileName(String dim, int x, int y, int z) { return dim.replace(':', '~') + "_" + x + "_" + y + "_" + z + ".png"; }

    private static Identifier textureId(String key) {
        return Identifier.fromNamespaceAndPath(MODID, "portal_snapshot/" + Integer.toHexString(key.hashCode()) + "_" + Math.abs(key.length()));
    }

    private static void loadIndex(Minecraft mc) {
        ServerData server = mc.getCurrentServer();
        String name = mc.getSingleplayerServer() != null ? "sp-" + mc.getSingleplayerServer().getWorldData().getLevelName()
                : server != null ? server.ip : "unknown";
        serverDir = name.replaceAll("[^A-Za-z0-9._-]", "_");
        Path dir = dir(mc);
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.list(dir)) {
            files.forEach(f -> {
                String n = f.getFileName().toString();
                if (!n.endsWith(".png")) return;
                String[] parts = n.substring(0, n.length() - 4).split("_");
                if (parts.length < 4) return;
                try {
                    int z = Integer.parseInt(parts[parts.length - 1]), y = Integer.parseInt(parts[parts.length - 2]), x = Integer.parseInt(parts[parts.length - 3]);
                    String dim = String.join("_", java.util.Arrays.copyOf(parts, parts.length - 3)).replace('~', ':');
                    String key = dim + "|" + x + "|" + y + "|" + z;
                    SNAPS.put(key, new Snap(dim, new BlockPos(x, y, z), textureId(key)));
                } catch (NumberFormatException ignored) {
                    // not one of ours
                }
            });
        } catch (IOException e) {
            LOG.warn("Could not list portal snapshots in {}", dir, e);
        }
    }

    private static void load(Minecraft mc, Snap s) {
        Path file = dir(mc).resolve(fileName(s.dim, s.corner.getX(), s.corner.getY(), s.corner.getZ()));
        try (InputStream in = Files.newInputStream(file)) {
            mc.getTextureManager().register(s.texture, new DynamicTexture(() -> "evotweaks portal snapshot", NativeImage.read(in)));
            s.loaded = true;
        } catch (IOException e) {
            LOG.warn("Could not load portal snapshot {}", file, e);
            s.bounds = null;
        }
    }

    // ---------------------------------------------------------------- draw

    private static void submit(SubmitCustomGeometryEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || SNAPS.isEmpty() || capturing != null) return; // never photograph our own pictures
        String dim = mc.level.dimension().identifier().toString();
        Vec3 cam = event.getLevelRenderState().cameraRenderState.pos;
        PoseStack poseStack = event.getPoseStack();
        for (Snap s : SNAPS.values()) {
            Portal p = s.bounds;
            if (p == null || !s.loaded || !s.dim.equals(dim) || s.corner.distToCenterSqr(cam) > DRAW_DISTANCE * DRAW_DISTANCE) continue;
            event.getSubmitNodeCollector().submitCustomGeometry(poseStack, RenderTypes.text(s.texture), (pose, buffer) -> drawPortal(pose.pose(), buffer, p, cam));
        }
    }

    /** Both faces of the portal, just outside the swirl (which sits 6/16..10/16 into the block). */
    private static void drawPortal(Matrix4f m, VertexConsumer b, Portal p, Vec3 cam) {
        float y0 = (float) (p.minY() - cam.y), y1 = (float) (p.maxY() + 1 - cam.y);
        if (p.axis() == Direction.Axis.X) {
            float x0 = (float) (p.minX() - cam.x), x1 = (float) (p.maxX() + 1 - cam.x);
            float zn = (float) (p.minZ() + 0.37 - cam.z), zs = (float) (p.minZ() + 0.63 - cam.z);
            // Seen from the north (looking south) east is on the left, so u runs from x1 to x0.
            face(m, b, x1, y1, zn, x0, y1, zn, x0, y0, zn, x1, y0, zn);
            face(m, b, x0, y1, zs, x1, y1, zs, x1, y0, zs, x0, y0, zs);
        } else {
            float z0 = (float) (p.minZ() - cam.z), z1 = (float) (p.maxZ() + 1 - cam.z);
            float xw = (float) (p.minX() + 0.37 - cam.x), xe = (float) (p.minX() + 0.63 - cam.x);
            face(m, b, xw, y1, z0, xw, y1, z1, xw, y0, z1, xw, y0, z0);
            face(m, b, xe, y1, z1, xe, y1, z0, xe, y0, z0, xe, y0, z1);
        }
    }

    /** Corners top-left, top-right, bottom-right, bottom-left as seen from the face's own side; drawn with both windings. */
    private static void face(Matrix4f m, VertexConsumer b, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz) {
        vertex(m, b, ax, ay, az, 0, 0); vertex(m, b, dx, dy, dz, 0, 1); vertex(m, b, cx, cy, cz, 1, 1); vertex(m, b, bx, by, bz, 1, 0);
        vertex(m, b, ax, ay, az, 0, 0); vertex(m, b, bx, by, bz, 1, 0); vertex(m, b, cx, cy, cz, 1, 1); vertex(m, b, dx, dy, dz, 0, 1);
    }

    private static void vertex(Matrix4f m, VertexConsumer b, float x, float y, float z, float u, float v) {
        b.addVertex(m, x, y, z).setColor(TINT).setUv(u, v).setLight(0xF000F0);
    }
}
