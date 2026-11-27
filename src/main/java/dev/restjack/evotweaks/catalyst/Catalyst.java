package dev.restjack.evotweaks.catalyst;

import com.brandon3055.brandonscore.blocks.ItemBlockBCore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Consumer;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Crystal Catalyst registration. Only called when Draconic Evolution is loaded: every class in this package references
 * DE or Brandon's Core. One block, no tiers (restjack, 2026-11-27).
 */
public final class Catalyst {
    private Catalyst() {}

    public static final String NAME = "crystal_catalyst";
    /** Height of the small crystal (block space); beams end here. */
    public static final double CRYSTAL_Y = 0.48;

    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, MODID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, MODID);
    private static final DeferredRegister<BlockEntityType<?>> TILES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);

    public static final DeferredHolder<Block, CatalystBlock> BLOCK = BLOCKS.register(NAME, id -> new CatalystBlock(BlockBehaviour.Properties.of()
            .setId(ResourceKey.create(Registries.BLOCK, id)).mapColor(MapColor.COLOR_GREEN)
            .strength(5F, 16F).noOcclusion().lightLevel(s -> 7)));
    public static final DeferredHolder<Item, ItemBlockBCore> ITEM = ITEMS.register(NAME, id -> new ItemBlockBCore(BLOCK.get(),
            new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CatalystTile>> TILE = TILES.register(NAME,
            () -> new BlockEntityType<>(CatalystTile::new, BLOCK.get()));

    /** Set by the client code. Right-click: open the screen. No-op on a dedicated server. */
    public static Consumer<BlockPos> openScreen = pos -> {};
    /** Set by the client code. Sneak + right-click: world flow overlay on / off for this player. */
    public static Consumer<BlockPos> toggleOverlay = pos -> {};

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TILES.register(modBus);
        modBus.addListener(CatalystNet::register);
        modBus.addListener(Catalyst::creativeTab);
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) event.accept(ITEM.get());
    }
}
