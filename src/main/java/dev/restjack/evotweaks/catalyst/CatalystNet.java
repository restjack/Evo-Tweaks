package dev.restjack.evotweaks.catalyst;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Catalyst traffic, one JSON object each way (same pattern as FieldNet). Up: {x,y,z,a}: "get" (screen poll or world
 * overlay, about once a second) or "red" with "d" (+1 / -1). Down: the network snapshot plus the Catalyst's settings.
 */
public final class CatalystNet {
    private CatalystNet() {}

    /** Screen actions: the player must be near, like a container. */
    private static final double REACH_SQ = 16 * 16;
    /** Overlay reads: the overlay is drawn by the block's renderer, which is visible this far. */
    static final double VIEW_SQ = 160 * 160;

    public record Down(String json) implements CustomPacketPayload {
        public static final Type<Down> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MODID, "catalyst_down"));
        static final StreamCodec<RegistryFriendlyByteBuf, Down> CODEC =
                ByteBufCodecs.stringUtf8(1_000_000).map(Down::new, Down::json).cast();
        @Override public Type<Down> type() { return TYPE; }
    }

    public record Up(String json) implements CustomPacketPayload {
        public static final Type<Up> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MODID, "catalyst_up"));
        static final StreamCodec<RegistryFriendlyByteBuf, Up> CODEC =
                ByteBufCodecs.stringUtf8(2_000).map(Up::new, Up::json).cast();
        @Override public Type<Up> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(Down.TYPE, Down.CODEC); // client handler: CatalystClient
        registrar.playToServer(Up.TYPE, Up.CODEC, (payload, context) -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            try {
                JsonObject msg = JsonParser.parseString(payload.json()).getAsJsonObject();
                BlockPos pos = new BlockPos(msg.get("x").getAsInt(), msg.get("y").getAsInt(), msg.get("z").getAsInt());
                var level = player.level();
                String a = msg.get("a").getAsString();
                double dist = player.distanceToSqr(pos.getCenter());
                if (!level.isLoaded(pos) || dist > (a.equals("get") ? VIEW_SQ : REACH_SQ)) return;
                if (!(level.getBlockEntity(pos) instanceof CatalystTile tile)) return;
                if (a.equals("red")) tile.cycleRedstone(msg.has("d") ? Integer.signum(msg.get("d").getAsInt()) : 1);
                else if (!a.equals("get")) return;
                if (player.connection.hasChannel(Down.TYPE)) PacketDistributor.sendToPlayer(player, new Down(tile.screenState().toString()));
            } catch (Exception e) {
                dev.restjack.evotweaks.EvoTweaks.LOG.warn("Crystal Catalyst request from {} failed: {}", player.getGameProfile().name(), payload.json(), e);
            }
        });
    }
}
