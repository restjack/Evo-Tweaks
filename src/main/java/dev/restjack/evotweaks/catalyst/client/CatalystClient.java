package dev.restjack.evotweaks.catalyst.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.restjack.evotweaks.catalyst.Catalyst;
import dev.restjack.evotweaks.catalyst.CatalystNet;
import dev.restjack.evotweaks.catalyst.CatalystTile;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterSpecialModelRendererEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Client half of the Crystal Catalyst: renderers, item model type, screen, and the world flow overlay. The overlay is
 * per player and per session (sneak + right-click the block, or the eye button on its screen): while it is on, this
 * client asks the server for the snapshot once a second and the block's renderer draws the flows.
 */
public final class CatalystClient {
    private CatalystClient() {}

    /** Catalysts whose world overlay this player switched on. */
    static final Set<BlockPos> OVERLAY = new HashSet<>();
    /** Latest snapshot per Catalyst (screen or overlay), with the client time it arrived. */
    static final Map<BlockPos, JsonObject> LATEST = new HashMap<>();
    private static int poll;

    public static void register(IEventBus modBus) {
        modBus.addListener((EntityRenderersEvent.RegisterRenderers e) ->
                e.registerBlockEntityRenderer(Catalyst.TILE.get(), CatalystRenderer::new));
        modBus.addListener((RegisterSpecialModelRendererEvent e) ->
                e.register(Identifier.fromNamespaceAndPath(MODID, Catalyst.NAME), CatalystItemRenderer.Unbaked.MAP_CODEC));
        modBus.addListener((RegisterClientPayloadHandlersEvent e) -> e.register(CatalystNet.Down.TYPE, (payload, context) -> {
            JsonObject msg = JsonParser.parseString(payload.json()).getAsJsonObject();
            BlockPos pos = new BlockPos(msg.get("x").getAsInt(), msg.get("y").getAsInt(), msg.get("z").getAsInt());
            LATEST.put(pos, msg);
            if (Minecraft.getInstance().screen instanceof CatalystScreen screen) screen.receive(pos, msg);
        }));
        NeoForge.EVENT_BUS.addListener(CatalystClient::tick);
        Catalyst.openScreen = pos -> Minecraft.getInstance().setScreen(new CatalystScreen(pos));
        Catalyst.toggleOverlay = pos -> {
            boolean on = toggleOverlay(pos);
            var player = Minecraft.getInstance().player;
            if (player != null) player.sendOverlayMessage(Component.translatable(
                    on ? "msg.evotweaks.crystal_catalyst.overlay_on" : "msg.evotweaks.crystal_catalyst.overlay_off"));
        };
    }

    /** @return the new state */
    static boolean toggleOverlay(BlockPos pos) {
        BlockPos key = pos.immutable();
        if (OVERLAY.remove(key)) return false;
        OVERLAY.add(key);
        send(key, "get");
        return true;
    }

    static boolean overlayOn(BlockPos pos) {
        return OVERLAY.contains(pos);
    }

    /** Overlay polling, once a second. Drops Catalysts that are gone, in another dimension, or out of view range. */
    private static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            OVERLAY.clear();
            LATEST.clear();
            return;
        }
        if (OVERLAY.isEmpty() || ++poll < 20) return;
        poll = 0;
        OVERLAY.removeIf(pos -> !mc.level.isLoaded(pos) || !(mc.level.getBlockEntity(pos) instanceof CatalystTile)
                || mc.player.distanceToSqr(pos.getCenter()) > 160 * 160);
        for (BlockPos pos : OVERLAY) send(pos, "get");
    }

    static void send(BlockPos pos, String action) {
        JsonObject msg = new JsonObject();
        msg.addProperty("a", action);
        send(pos, msg);
    }

    static void send(BlockPos pos, JsonObject msg) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || !connection.hasChannel(CatalystNet.Up.TYPE)) return;
        msg.addProperty("x", pos.getX());
        msg.addProperty("y", pos.getY());
        msg.addProperty("z", pos.getZ());
        ClientPacketDistributor.sendToServer(new CatalystNet.Up(msg.toString()));
    }
}
