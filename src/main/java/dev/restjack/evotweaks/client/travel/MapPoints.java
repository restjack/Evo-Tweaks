package dev.restjack.evotweaks.client.travel;

import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/** Waypoints from the player's own maps, read on this PC. Each map is optional and fails on its own. */
final class MapPoints {
    private MapPoints() {}

    record Point(boolean journeyMap, String name, int color, String dim, int x, int y, int z, boolean death) {}

    private static boolean jmFailed, ftbFailed;

    static List<Point> list() {
        List<Point> out = new ArrayList<>();
        if (!jmFailed && ModList.get().isLoaded("journeymap")) {
            try {
                JourneyMapPoints.add(out);
            } catch (LinkageError | RuntimeException e) {
                jmFailed = true;
                LOG.warn("Could not read JourneyMap waypoints", e);
            }
        }
        if (!ftbFailed && ModList.get().isLoaded("ftbchunks")) {
            try {
                FtbPoints.add(out);
            } catch (LinkageError | RuntimeException e) {
                ftbFailed = true;
                LOG.warn("Could not read FTB Chunks waypoints", e);
            }
        }
        return out;
    }

    private static final class JourneyMapPoints {
        static void add(List<Point> out) {
            if (JourneyMapHook.api == null) return;
            for (var w : JourneyMapHook.api.getAllWaypoints()) {
                // Waystones' own markers: they have their own tab, and teleporting to them would skip the XP cost.
                if ("waystones".equals(w.getModId()) || !w.isEnabled() || w.getPrimaryDimension() == null) continue;
                String name = w.getName();
                out.add(new Point(true, name, 0xFF000000 | w.getColor(), w.getPrimaryDimension(), w.getX(), w.getY(), w.getZ(),
                        name.toLowerCase(java.util.Locale.ROOT).startsWith("death")));
            }
        }
    }

    private static final class FtbPoints {
        static void add(List<Point> out) {
            var connection = Minecraft.getInstance().getConnection();
            if (connection == null) return;
            var api = dev.ftb.mods.ftbchunks.api.FTBChunksAPI.clientApi();
            for (var dim : connection.levels()) {
                api.getWaypointManager(dim).ifPresent(manager -> {
                    for (var w : manager.getAllWaypoints()) {
                        if (w.isTransient() || w.isHidden()) continue;
                        var p = w.getPos();
                        out.add(new Point(false, w.getName(), 0xFF000000 | w.getColor(), dim.identifier().toString(),
                                p.getX(), p.getY(), p.getZ(), w.isDeathpoint()));
                    }
                });
            }
        }
    }
}
