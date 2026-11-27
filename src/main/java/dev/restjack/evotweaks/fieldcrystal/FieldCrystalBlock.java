package dev.restjack.evotweaks.fieldcrystal;

import com.brandon3055.brandonscore.api.TechLevel;
import com.brandon3055.brandonscore.api.hud.IHudBlock;
import com.brandon3055.brandonscore.blocks.EntityBlockBCore;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/** Slab block; the block model is the slab, the renderer adds the socket crystal and steel ring. */
public class FieldCrystalBlock extends EntityBlockBCore implements IHudBlock {
    private static final VoxelShape SHAPE = Shapes.or(Block.box(0, 0, 0, 16, 5, 16), Block.box(5, 5, 5, 11, 13, 11));
    public final TechLevel techLevel;

    public FieldCrystalBlock(Properties properties, TechLevel techLevel) {
        super(properties);
        this.techLevel = techLevel;
        setBlockEntity(() -> FieldCrystals.TILE.get(), true);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public void appendHoverText(ItemStack stack, List<Component> tooltip) {
        int t = techLevel.index;
        tooltip.add(Component.translatable("tooltip.evotweaks.field_crystal.what").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.evotweaks.field_crystal.stats",
                String.format(java.util.Locale.ROOT, "%,d", FieldLogic.perMachineMax(t)), FieldLogic.machineMax(t),
                2 * FieldLogic.radiusMax(t) + 1, FieldLogic.links(t)).withStyle(ChatFormatting.DARK_AQUA));
        super.appendHoverText(stack, tooltip);
    }

    @Override
    public void generateHudText(Level level, BlockPos pos, Player player, List<Component> displayList) {
        if (!(level.getBlockEntity(pos) instanceof FieldCrystalTile tile)) return;
        displayList.add(Component.translatable(asItem().getDescriptionId()).withStyle(ChatFormatting.ITALIC, ChatFormatting.GOLD));
        tile.addDisplayData(displayList);
    }
}
