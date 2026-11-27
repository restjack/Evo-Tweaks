package dev.restjack.evotweaks.travel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.blay09.mods.waystones.api.Waystone;
import net.blay09.mods.waystones.api.WaystonesAPI;
import net.minecraft.server.level.ServerPlayer;

/** The player's activated waystones. Only loaded when Waystones is installed. */
final class WaystonesCompat {
    private WaystonesCompat() {}

    /**
     * Teleports through Waystones itself, so its own rules decide cost and whether it is allowed. Only waystones the
     * player has activated. Returns null on success, else why not.
     */
    static String teleport(ServerPlayer player, java.util.UUID uid) {
        Waystone target = WaystonesAPI.getActivatedWaystones(player).stream()
                .filter(w -> w.getWaystoneUid().equals(uid)).findFirst().orElse(null);
        if (target == null) return "You have not activated that waystone.";
        return WaystonesAPI.createDefaultTeleportContext(player, target, context -> {}).map(context ->
                        WaystonesAPI.tryTeleport(context).map(moved -> (String) null, error -> error.getComponent().getString()),
                error -> error.getComponent().getString());
    }

    static JsonArray list(ServerPlayer player) {
        JsonArray list = new JsonArray();
        for (Waystone w : WaystonesAPI.getActivatedWaystones(player)) {
            JsonObject o = new JsonObject();
            o.addProperty("n", w.getEffectiveName().getString());
            o.addProperty("uid", w.getWaystoneUid().toString());
            o.addProperty("d", w.getDimension().identifier().toString());
            o.addProperty("x", w.getPos().getX());
            o.addProperty("y", w.getPos().getY());
            o.addProperty("z", w.getPos().getZ());
            list.add(o);
        }
        return list;
    }
}
