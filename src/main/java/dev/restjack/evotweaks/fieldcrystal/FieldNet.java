package dev.restjack.evotweaks.fieldcrystal;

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
 * Field Crystal screen traffic, one small JSON object each way (same pattern as TravelNet).
 * Up: {x,y,z,a,...} a screen action or "get". Down: the crystal's screen state.
 */
public final class FieldNet {
    private FieldNet() {}

    /** Max distance (squared, from the block centre) a player may be from a crystal to read or change it. */
    private static final double REACH_SQ = 16 * 16;

    public record Down(String json) implements CustomPacketPayload {
        public static final Type<Down> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MODID, "field_down"));
        static final StreamCodec<RegistryFriendlyByteBuf, Down> CODEC =
                ByteBufCodecs.stringUtf8(200_000).map(Down::new, Down::json).cast();
        @Override public Type<Down> type() { return TYPE; }
    }

    public record Up(String json) implements CustomPacketPayload {
        public static final Type<Up> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MODID, "field_up"));
        static final StreamCodec<RegistryFriendlyByteBuf, Up> CODEC =
                ByteBufCodecs.stringUtf8(2_000).map(Up::new, Up::json).cast();
        @Override public Type<Up> type() { return TYPE; }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(Down.TYPE, Down.CODEC); // client handler: FieldCrystalClient (RegisterClientPayloadHandlersEvent)
        registrar.playToServer(Up.TYPE, Up.CODEC, (payload, context) -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            try {
                JsonObject msg = JsonParser.parseString(payload.json()).getAsJsonObject();
                BlockPos pos = new BlockPos(msg.get("x").getAsInt(), msg.get("y").getAsInt(), msg.get("z").getAsInt());
                var level = player.level();
                if (!level.isLoaded(pos) || player.distanceToSqr(pos.getCenter()) > REACH_SQ) return;
                if (!(level.getBlockEntity(pos) instanceof FieldCrystalTile tile)) return;
                tile.action(player, msg);
                if (player.connection.hasChannel(Down.TYPE)) PacketDistributor.sendToPlayer(player, new Down(tile.screenState().toString()));
            } catch (Exception e) {
                dev.restjack.evotweaks.EvoTweaks.LOG.warn("Field Crystal action from {} failed: {}", player.getGameProfile().name(), payload.json(), e);
            }
        });
    }
}
