package dev.restjack.evotweaks.fieldcrystal.client;

import com.brandon3055.brandonscore.client.gui.modular.sprite.GuiTextures;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.restjack.evotweaks.fieldcrystal.FieldCrystals;
import dev.restjack.evotweaks.fieldcrystal.FieldNet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterSpecialModelRendererEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/** Client half of the Field Crystal: renderers, the item model type, the screen and its packets. */
public final class FieldCrystalClient {
    private FieldCrystalClient() {}

    /** Our GUI atlas: every png under assets/evotweaks/textures/gui/ (Field Crystal icons), via Brandon's Core. */
    public static final GuiTextures TEX = new GuiTextures(MODID);

    public static void register(IEventBus modBus) {
        modBus.addListener((EntityRenderersEvent.RegisterRenderers e) ->
                e.registerBlockEntityRenderer(FieldCrystals.TILE.get(), FieldCrystalRenderer::new));
        modBus.addListener((RegisterSpecialModelRendererEvent e) ->
                e.register(Identifier.fromNamespaceAndPath(MODID, "field_crystal"), FieldCrystalItemRenderer.Unbaked.MAP_CODEC));
        modBus.addListener((RegisterClientPayloadHandlersEvent e) -> e.register(FieldNet.Down.TYPE, (payload, context) -> {
            JsonObject msg = JsonParser.parseString(payload.json()).getAsJsonObject();
            if (Minecraft.getInstance().screen instanceof FieldCrystalScreen screen) screen.receive(msg);
        }));
        TEX.init(modBus);
        NeoForge.EVENT_BUS.addListener(FieldHighlight::render);
        FieldCrystals.openScreen = pos -> Minecraft.getInstance().setScreen(new FieldCrystalScreen(pos));
    }

    static void send(BlockPos pos, JsonObject msg) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || !connection.hasChannel(FieldNet.Up.TYPE)) return;
        msg.addProperty("x", pos.getX());
        msg.addProperty("y", pos.getY());
        msg.addProperty("z", pos.getZ());
        ClientPacketDistributor.sendToServer(new FieldNet.Up(msg.toString()));
    }
}
