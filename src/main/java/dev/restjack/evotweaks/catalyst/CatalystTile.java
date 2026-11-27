package dev.restjack.evotweaks.catalyst;

import com.brandon3055.brandonscore.api.TechLevel;
import com.brandon3055.brandonscore.lib.IRedstoneEmitter;
import com.brandon3055.brandonscore.lib.Vec3D;
import com.brandon3055.draconicevolution.api.energy.ICrystalLink;
import com.brandon3055.draconicevolution.blocks.energynet.EnergyCrystal;
import com.brandon3055.draconicevolution.blocks.energynet.tileentity.TileCrystalBase;
import com.brandon3055.draconicevolution.client.render.effect.CrystalFXBase;
import com.brandon3055.draconicevolution.lib.LoadedLookup;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Crystal Catalyst: joins the Draconic crystal network through one Crystal Binder link and reports what flows through
 * it. It moves no power: balanceMode() 2 makes DE's balance loop send it nothing ("diff <= 0 || balanceMode() == 2"
 * sends 0), and our balanceLinkedDevices() never sends. Its buffer is 1 OP only so nothing divides by zero.
 * <p>
 * The network walk ({@link CatalystWalk}) runs at most once a second, and only while someone is looking (screen or
 * world overlay asked within the last 2 s) or a redstone output needs it (then every 2 s; the comparator always reads
 * the last result). Nothing ever loads a chunk.
 */
public class CatalystTile extends TileCrystalBase implements IRedstoneEmitter {
    private static final int FRESH = 20, WATCH_TIMEOUT = 40, IDLE_RATE = 40;

    private int redstoneMode = CatalystLogic.RS_OFF;

    // runtime (server only)
    private JsonObject snapshot;
    private long walkedAt = Long.MIN_VALUE / 2, askedAt = Long.MIN_VALUE / 2;
    private final Map<Long, Long> prevStored = new HashMap<>();
    private int comparator;
    private boolean signal;

    public CatalystTile(BlockPos pos, BlockState state) {
        super(Catalyst.TILE.get(), TechLevel.WYVERN, pos, state);
        opStorage.setCapacity(1).setMaxTransfer(0);
    }

    // ------------------------------------------------------------------ Draconic network behaviour

    @Override
    public EnergyCrystal.CrystalType getCrystalType() {
        return EnergyCrystal.CrystalType.RELAY; // only a name key and MAX_LINKS for DE; maxLinks() is ours
    }

    @Override
    public int maxLinks() {
        return 1;
    }

    /** 2 = DE's balance loop sends nothing to us. */
    @Override
    public int balanceMode() {
        return 2;
    }

    @Override
    public void balanceLinkedDevices() {
        if (level.isClientSide()) return;
        // Keep DE's dead-link cleanup, skip the balancing: the Catalyst never sends power.
        for (BlockPos linked : new ArrayList<>(getLinks())) {
            if (LoadedLookup.isLoaded(level, linked) && !(LoadedLookup.blockEntity(level, linked) instanceof ICrystalLink)) {
                breakLink(linked);
                return;
            }
        }
    }

    @Override
    public boolean hasStaticFX() {
        return false; // our renderer draws the crystal and hologram
    }

    @Override
    public CrystalFXBase createStaticFX() {
        return null;
    }

    @Override
    public Vec3D getBeamLinkPos(BlockPos linkTo) {
        return new Vec3D(worldPosition.getX() + 0.5, worldPosition.getY() + Catalyst.CRYSTAL_Y, worldPosition.getZ() + 0.5);
    }

    @Override
    public boolean renderBeamTermination() {
        return true;
    }

    // ------------------------------------------------------------------ ticking + walk

    @Override
    public void tick() {
        super.tick();
        if (level.isClientSide()) return;
        long now = level.getGameTime();
        boolean watched = now - askedAt < WATCH_TIMEOUT;
        if (watched || (redstoneMode != CatalystLogic.RS_OFF && now - walkedAt >= IDLE_RATE)) {
            if (now - walkedAt >= FRESH) walk(now);
        } else if (now - walkedAt >= IDLE_RATE * 5 && (now + worldPosition.hashCode()) % 20 == 0) {
            walk(now); // keep the comparator roughly current at low cost (every 10 s)
        }
    }

    private void walk(long now) {
        snapshot = CatalystWalk.walk(level, this, prevStored, now - walkedAt);
        walkedAt = now;
        snapshot.addProperty("x", worldPosition.getX());
        snapshot.addProperty("y", worldPosition.getY());
        snapshot.addProperty("z", worldPosition.getZ());
        CatalystLogic.Totals t = CatalystLogic.totals(snapshot);
        int newComp = CatalystLogic.comparator(t.stored(), t.capacity());
        boolean newSignal = CatalystLogic.signal(redstoneMode, snapshot);
        if (newComp != comparator || newSignal != signal) {
            comparator = newComp;
            signal = newSignal;
            level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
        }
    }

    /** The latest snapshot for a screen or overlay, walking first if it is older than a second. */
    JsonObject screenState() {
        long now = level.getGameTime();
        askedAt = now;
        if (snapshot == null || now - walkedAt >= FRESH) walk(now);
        JsonObject o = snapshot.deepCopy();
        o.addProperty("rs", redstoneMode);
        o.addProperty("sig", signal);
        o.addProperty("cmp", comparator);
        o.addProperty("age", now - walkedAt);
        return o;
    }

    void cycleRedstone(int steps) {
        redstoneMode = Math.floorMod(redstoneMode + steps, CatalystLogic.RS_MODES);
        signal = CatalystLogic.signal(redstoneMode, snapshot);
        level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
        setChanged();
    }

    int comparatorLevel() {
        return comparator;
    }

    @Override
    public int getWeakPower(BlockState blockState, Direction side) {
        return signal ? 15 : 0;
    }

    @Override
    public int getStrongPower(BlockState blockState, Direction side) {
        return 0;
    }

    // ------------------------------------------------------------------ interaction

    @Override
    public InteractionResult onBlockUse(BlockState state, Player player, InteractionHand hand, BlockHitResult hit) {
        // Crystal Binder clicks never get here: DE handles them in its right-click event and cancels it.
        if (level.isClientSide() && hand == InteractionHand.MAIN_HAND) {
            if (player.isShiftKeyDown()) Catalyst.toggleOverlay.accept(worldPosition);
            else Catalyst.openScreen.accept(worldPosition);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void addDisplayData(List<Component> displayList) {
        displayList.add(Component.translatable("hud.evotweaks.crystal_catalyst.links", getLinks().size()).withStyle(ChatFormatting.GREEN));
        displayList.add(Component.translatable("hud.evotweaks.crystal_catalyst.hint").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public void onTilePlaced(net.minecraft.world.item.context.BlockPlaceContext context, BlockState state) {
        opStorage.setCapacity(1).setMaxTransfer(0); // DE sets the tier's buffer on placement; we hold none
    }

    // ------------------------------------------------------------------ save

    /** Break = plain item from the loot table, so Catalysts always stack. */
    @Override
    public boolean saveToItem() {
        return false;
    }

    @Override
    public void writeToItemStack(CompoundTag nbt, boolean willHarvest) {}

    @Override
    public void writeExtraNBT(CompoundTag tag) {
        super.writeExtraNBT(tag);
        tag.putInt("cc_red", redstoneMode);
    }

    @Override
    public void readExtraNBT(CompoundTag tag) {
        super.readExtraNBT(tag);
        opStorage.setCapacity(1).setMaxTransfer(0); // DE resets it to the tier's buffer here
        redstoneMode = Math.floorMod(tag.getIntOr("cc_red", redstoneMode), CatalystLogic.RS_MODES);
    }
}
