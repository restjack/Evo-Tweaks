package dev.restjack.evotweaks.travel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.ftb.mods.ftbessentials.api.TeleportResult;
import dev.ftb.mods.ftbessentials.config.FTBEStartupConfig;
import dev.ftb.mods.ftbessentials.config.PermissionBasedIntValue;
import dev.ftb.mods.ftbessentials.config.TimedCommandConfig;
import dev.ftb.mods.ftbessentials.util.FTBEPlayerData;
import dev.ftb.mods.ftbessentials.util.WarmupCooldownTeleporter;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Field;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * The limits in force for one player, for the Options tab: read from FTB's own values (config and ranks together).
 * Reading only. The menu changes them by running FTB Ranks commands as the player, so FTB checks permission.
 */
final class TravelLimits {
    private TravelLimits() {}

    private static boolean failed, ranksFailed;

    static JsonObject read(ServerPlayer player, FTBEPlayerData data) {
        JsonObject out = new JsonObject();
        if (failed) return out;
        try {
            JsonArray limits = new JsonArray();
            limits.add(limit(player, "Most homes", FTBEStartupConfig.MAX_HOMES,
                    (int) data.homeManager().destinations().count()));
            limits.add(limit(player, "Back spots kept", FTBEStartupConfig.MAX_BACK, data.teleportHistory.size()));
            out.add("limits", limits);

            JsonArray commands = new JsonArray();
            commands.add(command(player, "home", FTBEStartupConfig.HOME, data.homeTeleporter));
            commands.add(command(player, "back", FTBEStartupConfig.BACK, data.backTeleporter));
            commands.add(command(player, "tpa", FTBEStartupConfig.TPA, data.tpaTeleporter));
            commands.add(command(player, "warp", FTBEStartupConfig.WARP, data.warpTeleporter));
            commands.add(command(player, "spawn", FTBEStartupConfig.SPAWN, data.spawnTeleporter));
            commands.add(command(player, "rtp", FTBEStartupConfig.RTP, data.rtpTeleporter));
            out.add("commands", commands);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            LOG.warn("Travel: could not read FTB Essentials limits", e);
            return new JsonObject();
        }
        JsonArray ranks = new JsonArray();
        if (ranksUsable()) {
            try {
                Ranks.ids().forEach(ranks::add);
            } catch (LinkageError | RuntimeException e) {
                ranksBroke(e);
            }
        }
        out.add("ranks", ranks);
        return out;
    }

    private static JsonObject limit(ServerPlayer player, String label, PermissionBasedIntValue value, int used) {
        JsonObject o = new JsonObject();
        o.addProperty("label", label);
        o.addProperty("node", value.permission);
        o.addProperty("value", value.get(player));
        o.addProperty("used", used);
        setBy(player, value.permission, o, "rank");
        return o;
    }

    private static JsonObject command(ServerPlayer player, String name, TimedCommandConfig config, WarmupCooldownTeleporter teleporter)
            throws ReflectiveOperationException {
        PermissionBasedIntValue cooldown = field(config, "cooldown"), warmup = field(config, "warmup");
        JsonObject o = new JsonObject();
        o.addProperty("n", name);
        o.addProperty("cooldownNode", cooldown.permission);
        o.addProperty("cooldown", config.getCooldown(player));
        o.addProperty("warmupNode", warmup.permission);
        o.addProperty("warmup", config.getWarmup(player));
        TeleportResult check = teleporter.checkCooldown(player); // only looks, changes nothing
        long wait = check instanceof TeleportResult.OnCooldown c ? (c.getCooldown() + 999) / 1000 : 0;
        o.addProperty("wait", wait);
        setBy(player, cooldown.permission, o, "cooldownRank");
        setBy(player, warmup.permission, o, "warmupRank");
        return o;
    }

    /** FTB keeps these private; their permission names are what the rank commands need, so we read them from FTB. */
    private static PermissionBasedIntValue field(TimedCommandConfig config, String name) throws ReflectiveOperationException {
        Field f = TimedCommandConfig.class.getDeclaredField(name);
        f.setAccessible(true);
        return (PermissionBasedIntValue) f.get(config);
    }

    private static boolean ranksUsable() {
        return !ranksFailed && ModList.get().isLoaded("ftbranks");
    }

    private static void ranksBroke(Throwable e) {
        ranksFailed = true;
        LOG.warn("Travel: could not read FTB Ranks", e);
    }

    private static void setBy(ServerPlayer player, String node, JsonObject into, String key) {
        if (!ranksUsable()) return;
        try {
            String rank = Ranks.settingRank(player, node);
            if (rank != null) into.addProperty(key, rank);
        } catch (LinkageError | RuntimeException e) {
            ranksBroke(e);
        }
    }

    /** Only loaded when FTB Ranks is installed. */
    private static final class Ranks {
        static java.util.List<String> ids() {
            return dev.ftb.mods.ftbranks.api.FTBRanksAPI.manager().getAllRanks().stream()
                    .sorted((a, b) -> Integer.compare(a.getPower(), b.getPower())).map(r -> r.getId()).toList();
        }

        /** The strongest of the player's ranks that sets this value, or null when the config decides. */
        static String settingRank(ServerPlayer player, String node) {
            return dev.ftb.mods.ftbranks.api.FTBRanksAPI.manager().getAllRanks().stream()
                    .filter(r -> r.isActive(player) && !r.getPermission(node).isEmpty())
                    .max((a, b) -> Integer.compare(a.getPower(), b.getPower())).map(r -> r.getId()).orElse(null);
        }
    }
}
