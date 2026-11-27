package dev.restjack.evotweaks.catalyst;

import com.brandon3055.brandonscore.api.hud.IHudBlock;
import com.brandon3055.brandonscore.blocks.EntityBlockBCore;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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

/** Pedestal block (model JSON); the renderer adds the small crystal, light cone and turning network hologram. */
public class CatalystBlock extends EntityBlockBCore implements IHudBlock {
    private static final VoxelShape SHAPE = Shapes.or(Block.box(0, 0, 0, 16, 5, 16), Block.box(6, 5, 6, 10, 11, 10));

    public CatalystBlock(Properties properties) {
        super(properties);
        canProvidePower = true; // redstone modes (BlockBCore asks the tile through IRedstoneEmitter)
        setBlockEntity(() -> Catalyst.TILE.get(), true);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState state) {
        return true;
    }

    /** Comparator: total network charge (core + crystal buffers), 0 only when empty, 15 only when full. */
    @Override
    public int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction direction) {
        return level.getBlockEntity(pos) instanceof CatalystTile tile ? tile.comparatorLevel() : 0;
    }

    @Override
    public void appendHoverText(ItemStack stack, List<Component> tooltip) {
        tooltip.add(Component.translatable("tooltip.evotweaks.crystal_catalyst.what").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.evotweaks.crystal_catalyst.use").withStyle(ChatFormatting.DARK_GREEN));
        super.appendHoverText(stack, tooltip);
    }

    @Override
    public void generateHudText(Level level, BlockPos pos, Player player, List<Component> displayList) {
        if (!(level.getBlockEntity(pos) instanceof CatalystTile tile)) return;
        displayList.add(Component.translatable(asItem().getDescriptionId()).withStyle(ChatFormatting.ITALIC, ChatFormatting.GREEN));
        tile.addDisplayData(displayList);
    }
}
