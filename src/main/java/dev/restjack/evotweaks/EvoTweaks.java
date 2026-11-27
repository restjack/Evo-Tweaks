package dev.restjack.evotweaks;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModList;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Personal tweaks for our FTB Evolution 2 server. What lives where:
 * - Installer: copies the JEI group files into config/.
 * - resources/chisel_old_vents: built-in, always-on resource pack (old Chisel vent floor look).
 * - client.PortalSnapshots: nether portals show a still picture of the other side (client only).
 * - travel + client.travel: the Travel menu (homes, shared homes, players, /back, map waypoints, warps, waystones).
 * - mixin.OpenGuideHotkeyMixin: GuideME "Hold [G]" tooltip line no longer flickers (client only).
 * Everything Draconic (quests, retrogen, recipe fix, Chaos Island spacing, Field Crystal, Catalyst) moved to the
 * Draconic Ascension add-on on 2026-11-27 (Evo Tweaks 1.6.0).
 */
@Mod(EvoTweaks.MODID)
public final class EvoTweaks {
    public static final String MODID = "evotweaks";
    public static final Logger LOG = LoggerFactory.getLogger("EvoTweaks");

    public EvoTweaks(IEventBus modBus) {
        Installer.run(FMLPaths.GAMEDIR.get());
        modBus.addListener(EvoTweaks::addPacks);
        // Travel menu. The server half needs FTB Essentials; without it the menu simply stays off.
        modBus.addListener(dev.restjack.evotweaks.travel.TravelNet::register);
        if (ModList.get().isLoaded("ftbessentials")) dev.restjack.evotweaks.travel.TravelServer.register(NeoForge.EVENT_BUS);
        if (FMLEnvironment.getDist() == Dist.CLIENT) {
            SidebarPlacement.run(FMLPaths.GAMEDIR.get()); // before FTB Library reads its layout
            dev.restjack.evotweaks.client.PortalSnapshots.register(NeoForge.EVENT_BUS);
            dev.restjack.evotweaks.client.travel.TravelClient.register(modBus, NeoForge.EVENT_BUS);
        }
    }

    private static void addPacks(AddPackFindersEvent event) {
        event.addPackFinders(Identifier.fromNamespaceAndPath(MODID, "chisel_old_vents"), PackType.CLIENT_RESOURCES,
                Component.literal("Evo Tweaks: Chisel old vent floor"), PackSource.BUILT_IN, true, Pack.Position.TOP);
    }
}
