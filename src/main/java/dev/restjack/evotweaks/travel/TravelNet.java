package dev.restjack.evotweaks.travel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.function.Consumer;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Two messages, each a small JSON object: server to client (lists, requests) and client to server (menu actions).
 * Optional, so a client or server without the mod can still connect.
 */
public final class TravelNet {
    private TravelNet() {}

    public record Down(String json) implements CustomPacketPayload {
        public static final Type<Down> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MODID, "travel_down"));
        static final StreamCodec<RegistryFriendlyByteBuf, Down> CODEC =
                ByteBufCodecs.stringUtf8(900_000).map(Down::new, Down::json).cast();
        @Override public Type<Down> type() { return TYPE; }
    }

    public record Up(String json) implements CustomPacketPayload {
        public static final Type<Up> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MODID, "travel_up"));
        static final StreamCodec<RegistryFriendlyByteBuf, Up> CODEC =
                ByteBufCodecs.stringUtf8(30_000).map(Up::new, Up::json).cast();
        @Override public Type<Up> type() { return TYPE; }
    }

    /** Set by the client code; stays a no-op on a dedicated server. */
    public static Consumer<JsonObject> clientHandler = msg -> {};

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("2").optional();
        registrar.playToClient(Down.TYPE, Down.CODEC);
        registrar.playToServer(Up.TYPE, Up.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && TravelServer.available()) {
                try {
                    TravelServer.action(player, JsonParser.parseString(payload.json()).getAsJsonObject());
                } catch (Exception e) {
                    dev.restjack.evotweaks.EvoTweaks.LOG.warn("Travel action from {} failed: {}", player.getGameProfile().name(), payload.json(), e);
                }
            }
        });
    }

    static boolean has(ServerPlayer player) {
        return player.connection.hasChannel(Down.TYPE);
    }

    static void send(ServerPlayer player, JsonObject msg) {
        if (has(player)) PacketDistributor.sendToPlayer(player, new Down(msg.toString()));
    }
}
