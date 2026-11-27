package dev.restjack.evotweaks.fieldcrystal;

import com.brandon3055.brandonscore.api.TechLevel;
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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static dev.restjack.evotweaks.EvoTweaks.MODID;

/**
 * Field Crystal registration. Only called when Draconic Evolution is loaded: every class in this package
 * references DE or Brandon's Core, so nothing here may be touched from EvoTweaks without that check.
 */
public final class FieldCrystals {
    private FieldCrystals() {}

    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, MODID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, MODID);
    private static final DeferredRegister<BlockEntityType<?>> TILES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);

    public static final List<DeferredHolder<Block, FieldCrystalBlock>> BLOCK_LIST = new ArrayList<>();
    public static final List<DeferredHolder<Item, ItemBlockBCore>> ITEM_LIST = new ArrayList<>();

    static {
        // Strength and hardness follow DE's own crystal tiers (CRYSTAL_B/W/D/C in DEContent).
        float[][] strength = {{3F, 8F}, {5F, 16F}, {8F, 32F}, {12F, 64F}};
        for (int tier = 0; tier < 4; tier++) {
            int t = tier;
            String name = FieldLogic.TIER_NAMES[tier] + "_field_crystal";
            var block = BLOCKS.register(name, id -> new FieldCrystalBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK, id)).mapColor(MapColor.COLOR_CYAN)
                    .strength(strength[t][0], strength[t][1]).noOcclusion().lightLevel(s -> 7), TechLevel.byIndex(t)));
            BLOCK_LIST.add(block);
            ITEM_LIST.add(ITEMS.register(name, id -> new ItemBlockBCore(block.get(),
                    new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix())));
        }
    }

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FieldCrystalTile>> TILE = TILES.register("field_crystal",
            () -> new BlockEntityType<>(FieldCrystalTile::new, BLOCK_LIST.stream().map(DeferredHolder::get).toArray(Block[]::new)));

    /** Set by the client code: opens the screen for the crystal at this position. No-op on a dedicated server. */
    public static Consumer<BlockPos> openScreen = pos -> {};

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TILES.register(modBus);
        modBus.addListener(FieldNet::register);
        modBus.addListener(FieldCrystals::creativeTab);
    }

    private static void creativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) ITEM_LIST.forEach(item -> event.accept(item.get()));
    }
}
