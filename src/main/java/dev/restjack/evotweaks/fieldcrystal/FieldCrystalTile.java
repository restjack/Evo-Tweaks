package dev.restjack.evotweaks.fieldcrystal;

import com.brandon3055.brandonscore.api.TechLevel;
import com.brandon3055.brandonscore.api.power.IOPStorage;
import com.brandon3055.brandonscore.lib.Vec3D;
import com.brandon3055.brandonscore.utils.EnergyUtils;
import com.brandon3055.draconicevolution.api.energy.ICrystalLink;
import com.brandon3055.draconicevolution.blocks.energynet.EnergyCrystal;
import com.brandon3055.draconicevolution.blocks.energynet.tileentity.TileCrystalBase;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCore;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCoreStabilizer;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyPylon;
import com.brandon3055.draconicevolution.client.render.effect.CrystalFXBase;
import com.brandon3055.draconicevolution.lib.LoadedLookup;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A Draconic energy crystal that is a pure sink on the network (relays fill it, it never gives back) and pushes its
 * buffer into every machine inside a box. Linking, range, HUD, beams and the buffer come from TileCrystalBase.
 */
public class FieldCrystalTile extends TileCrystalBase {
    /** Most machines shown in the screen list (packet size); the powered count is capped separately per tier. */
    private static final int LIST_MAX = 160;
    /** Bound on stored per-position settings so a player cannot grow the save without limit. */
    private static final int STORED_MAX = 1024;

    // Settings (saved, synced to clients through the update tag)
    private final int[] radius = {2, 1, 2};
    private final int[] offset = {0, 0, 0};
    private int listMode = FieldLogic.MODE_ALL;
    private int defaultMax;
    private int redstoneMode = FieldLogic.RS_IGNORE;
    private boolean showArea = true;
    private boolean showArcs = true;
    private final Set<Long> ticked = new LinkedHashSet<>();
    private final Map<Long, Integer> caps = new LinkedHashMap<>();

    // Runtime (server), rebuilt every second
    private final List<Machine> machines = new ArrayList<>();
    private final List<Machine> powered = new ArrayList<>();
    private final Map<Long, Long> lastSecond = new HashMap<>();
    private int scanTimer;
    private boolean signal;

    /** Powered machine positions, synced so the client can draw arcs and the HUD can count them. */
    private long[] targets = new long[0];

    private static final class Machine {
        final BlockPos pos;
        final BlockEntity tile;
        final IOPStorage storage;
        int cap;
        long sent;

        Machine(BlockPos pos, BlockEntity tile, IOPStorage storage) {
            this.pos = pos;
            this.tile = tile;
            this.storage = storage;
        }
    }

    public FieldCrystalTile(BlockPos pos, BlockState state) {
        super(FieldCrystals.TILE.get(), state.getBlock() instanceof FieldCrystalBlock b ? b.techLevel : TechLevel.DRACONIUM, pos, state);
        // DE only sets the buffer on placement or load; set it here too so /setblock'd crystals work.
        long cap = FieldLogic.capacity(getTier());
        opStorage.setCapacity(cap).setMaxTransfer(cap);
        defaultMax = FieldLogic.perMachineMax(getTier());
        scanTimer = Math.floorMod(pos.hashCode(), 20);
    }

    // ------------------------------------------------------------------ Draconic network behaviour

    @Override
    public EnergyCrystal.CrystalType getCrystalType() {
        return EnergyCrystal.CrystalType.CRYSTAL_IO; // only used by DE for MAX_LINKS (overridden below) and a name key
    }

    @Override
    public int maxLinks() {
        return FieldLogic.links(getTier());
    }


    /** 0 = fill: relays push into us until full, and our balance step below never sends anything back. */
    @Override
    public int balanceMode() {
        return 0;
    }

    @Override
    public void balanceLinkedDevices() {
        if (level.isClientSide()) return;
        // Keep DE's dead-link cleanup, skip the balancing: a Field Crystal only takes.
        for (BlockPos linked : new ArrayList<>(getLinks())) {
            if (LoadedLookup.isLoaded(level, linked) && !(LoadedLookup.blockEntity(level, linked) instanceof ICrystalLink)) {
                breakLink(linked);
                return;
            }
        }
    }

    @Override
    public boolean hasStaticFX() {
        return false; // the renderer draws our own crystal and rings, not DE's relay ring particles
    }

    @Override
    public CrystalFXBase createStaticFX() {
        return null;
    }

    @Override
    public Vec3D getBeamLinkPos(BlockPos linkTo) {
        return new Vec3D(worldPosition.getX() + 0.5, worldPosition.getY() + 0.62, worldPosition.getZ() + 0.5);
    }

    @Override
    public boolean renderBeamTermination() {
        return true;
    }

    // ------------------------------------------------------------------ ticking

    @Override
    public void tick() {
        super.tick();
        if (level.isClientSide()) return;
        if (++scanTimer >= 20) {
            scanTimer = 0;
            rescan(true);
        }
        signal = level.hasNeighborSignal(worldPosition);
        if (!FieldLogic.redstoneAllows(redstoneMode, signal)) return;
        for (Machine m : powered) {
            long stored = opStorage.getEnergyStored();
            if (stored <= 0) break;
            if (m.cap <= 0 || m.tile.isRemoved() || !m.storage.canReceive()) continue;
            long sent = m.storage.receiveOP(Math.min(m.cap, stored), false);
            if (sent > 0) {
                opStorage.modifyEnergyStored(-sent);
                m.sent += sent;
            }
        }
    }

    private int[] box() {
        return FieldLogic.box(radius, offset);
    }

    private static boolean skip(BlockEntity be) {
        return be instanceof ICrystalLink || be instanceof TileEnergyCore || be instanceof TileEnergyCoreStabilizer || be instanceof TileEnergyPylon;
    }

    /** Find every energy receiver in the box (loaded chunks only), nearest first, and pick the ones to power. */
    private void rescan(boolean timed) {
        // A settings change rescans mid-second: keep showing the last full second, and carry this second's count over
        // so the next snapshot is a whole second, not just the ticks since the click.
        Map<Long, Long> carry = new HashMap<>();
        if (timed) {
            lastSecond.clear();
            for (Machine m : machines) if (m.sent > 0) lastSecond.put(m.pos.asLong(), m.sent);
        } else {
            for (Machine m : machines) if (m.sent > 0) carry.put(m.pos.asLong(), m.sent);
        }
        machines.clear();
        powered.clear();

        int[] b = box();
        BlockPos min = worldPosition.offset(b[0], b[1], b[2]), max = worldPosition.offset(b[3], b[4], b[5]);
        for (int cx = min.getX() >> 4; cx <= max.getX() >> 4; cx++) {
            for (int cz = min.getZ() >> 4; cz <= max.getZ() >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) continue; // never load chunks for this
                LevelChunk chunk = level.getChunk(cx, cz);
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos p = be.getBlockPos();
                    if (be.isRemoved() || be == this || skip(be)) continue;
                    if (!FieldLogic.inBox(b, p.getX() - worldPosition.getX(), p.getY() - worldPosition.getY(), p.getZ() - worldPosition.getZ())) continue;
                    IOPStorage storage = receiver(be);
                    if (storage != null) machines.add(new Machine(p.immutable(), be, storage));
                }
            }
        }
        machines.sort(Comparator.comparingDouble(m -> m.pos.distSqr(worldPosition)));

        int limit = FieldLogic.machineMax(getTier());
        for (Machine m : machines) {
            long key = m.pos.asLong();
            m.cap = FieldLogic.cap(caps.getOrDefault(key, -1), defaultMax, getTier());
            m.sent = carry.getOrDefault(key, 0L);
            if (powered.size() < limit && m.cap > 0 && FieldLogic.allowed(listMode, ticked.contains(key))) powered.add(m);
        }

        long[] now = powered.stream().mapToLong(m -> m.pos.asLong()).toArray();
        if (!Arrays.equals(now, targets)) {
            targets = now;
            updateBlock();
        }
        setChanged();
    }

    /**
     * The side to push into: the first one (null side last) that takes a simulated 1 OP, else the first that has a
     * receiving storage at all (a full machine; re-picked next second). canReceive() alone is not enough on NeoForge 26:
     * for FE machines it is NeoForge's "capacity > 0" guess, so an output-only side (down is tried first) passed it and
     * every push then went into a side that refuses input: "Last s 0" while the machine was counted as powered.
     */
    private static IOPStorage receiver(BlockEntity be) {
        IOPStorage fallback = null;
        for (int i = 0; i <= 6; i++) {
            Direction d = i < 6 ? Direction.values()[i] : null;
            IOPStorage s = EnergyUtils.getStorage(be, d);
            if (s == null || !s.canReceive()) continue;
            if (s.receiveOP(1, true) > 0) return s;
            if (fallback == null) fallback = s;
        }
        return fallback;
    }

    // ------------------------------------------------------------------ interaction + screen

    @Override
    public InteractionResult onBlockUse(BlockState state, Player player, InteractionHand hand, BlockHitResult hit) {
        // Crystal Binder clicks never get here: DE handles them in its right-click event and cancels it.
        if (level.isClientSide() && hand == InteractionHand.MAIN_HAND) FieldCrystals.openScreen.accept(worldPosition);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void addDisplayData(List<Component> displayList) {
        super.addDisplayData(displayList);
        displayList.add(Component.translatable("hud.evotweaks.field_crystal.powering", targets.length).withStyle(ChatFormatting.DARK_AQUA));
    }

    public JsonObject screenState() {
        JsonObject o = new JsonObject();
        o.addProperty("x", worldPosition.getX());
        o.addProperty("y", worldPosition.getY());
        o.addProperty("z", worldPosition.getZ());
        o.addProperty("t", getTier());
        o.addProperty("e", getEnergyStored());
        o.addProperty("m", getMaxEnergyStored());
        o.add("rad", ints(radius));
        o.add("off", ints(offset));
        o.addProperty("mode", listMode);
        o.addProperty("def", defaultMax);
        o.addProperty("red", redstoneMode);
        o.addProperty("sig", signal);
        o.addProperty("area", showArea);
        o.addProperty("arcs", showArcs);
        o.addProperty("links", getLinks().size());
        o.addProperty("found", machines.size());
        o.addProperty("powered", powered.size());
        JsonArray list = new JsonArray();
        for (int i = 0; i < Math.min(LIST_MAX, machines.size()); i++) {
            Machine m = machines.get(i);
            long key = m.pos.asLong();
            JsonObject r = new JsonObject();
            var block = m.tile.getBlockState().getBlock();
            r.addProperty("k", block.getDescriptionId());
            r.addProperty("b", BuiltInRegistries.BLOCK.getKey(block).toString());
            r.add("p", ints(new int[]{m.pos.getX(), m.pos.getY(), m.pos.getZ()}));
            r.addProperty("on", powered.contains(m));
            r.addProperty("s", lastSecond.getOrDefault(key, 0L));
            r.addProperty("tk", ticked.contains(key));
            r.addProperty("c", caps.getOrDefault(key, -1));
            // the machine's own buffer, read from the same handle we push into (OP, or FE 1:1)
            r.addProperty("st", m.storage.getOPStored());
            r.addProperty("sm", m.storage.getMaxOPStored());
            list.add(r);
        }
        o.add("list", list);
        return o;
    }

    private static JsonArray ints(int[] values) {
        JsonArray a = new JsonArray();
        for (int v : values) a.add(v);
        return a;
    }

    /** A change from the screen. Values are validated here; the client is never trusted. */
    public void action(ServerPlayer player, JsonObject msg) {
        String a = msg.get("a").getAsString();
        int tier = getTier();
        switch (a) {
            case "get" -> {
                return;
            }
            case "rad", "off" -> {
                int axis = FieldLogic.clamp(msg.get("i").getAsInt(), 0, 2);
                int[] arr = a.equals("rad") ? radius : offset;
                int lim = a.equals("rad") ? FieldLogic.radiusMax(tier) : FieldLogic.offsetMax(tier);
                arr[axis] = FieldLogic.clamp(arr[axis] + msg.get("d").getAsInt(), a.equals("rad") ? 0 : -lim, lim);
            }
            case "mode" -> listMode = FieldLogic.clamp(msg.get("v").getAsInt(), 0, 2);
            case "def" -> defaultMax = FieldLogic.clamp(msg.get("v").getAsInt(), 0, FieldLogic.perMachineMax(tier));
            case "red" -> redstoneMode = (redstoneMode + 1) % 3;
            case "area" -> showArea = !showArea;
            case "arcs" -> showArcs = !showArcs;
            case "tick" -> {
                boolean on = msg.get("v").getAsBoolean();
                List<Long> keys = new ArrayList<>();
                BlockPos clicked = BlockPos.of(msg.get("p").getAsLong());
                if (msg.has("same")) {
                    String id = msg.get("same").getAsString();
                    for (Machine m : machines) if (BuiltInRegistries.BLOCK.getKey(m.tile.getBlockState().getBlock()).toString().equals(id)) keys.add(m.pos.asLong());
                } else if (machines.stream().anyMatch(m -> m.pos.equals(clicked))) {
                    keys.add(clicked.asLong());
                }
                for (long k : keys) {
                    if (!on) ticked.remove(k);
                    else if (ticked.size() < STORED_MAX) ticked.add(k);
                }
            }
            case "cap" -> {
                long key = msg.get("p").getAsLong();
                if (machines.stream().noneMatch(m -> m.pos.asLong() == key)) return;
                int v = msg.get("v").getAsInt();
                if (v < 0) caps.remove(key);
                else if (caps.size() < STORED_MAX || caps.containsKey(key)) caps.put(key, FieldLogic.clamp(v, 0, FieldLogic.perMachineMax(tier)));
            }
            default -> {
                return;
            }
        }
        rescan(false);
        updateBlock();
        setChanged();
    }

    // ------------------------------------------------------------------ client render data

    public int[] radius() { return radius; }
    public int[] offset() { return offset; }
    public boolean showArea() { return showArea; }
    public boolean showArcs() { return showArcs; }
    public long[] targets() { return targets; }

    // ------------------------------------------------------------------ save / sync

    /** Break = plain item from the loot table (buffer lost), so crystals always stack. */
    @Override
    public boolean saveToItem() {
        return false;
    }

    @Override
    public void writeToItemStack(CompoundTag nbt, boolean willHarvest) {} // pick-block gives a clean item too

    @Override
    public void writeExtraNBT(CompoundTag tag) {
        super.writeExtraNBT(tag);
        tag.putIntArray("fc_rad", radius.clone());
        tag.putIntArray("fc_off", offset.clone());
        tag.putInt("fc_mode", listMode);
        tag.putInt("fc_def", defaultMax);
        tag.putInt("fc_red", redstoneMode);
        tag.putBoolean("fc_area", showArea);
        tag.putBoolean("fc_arcs", showArcs);
        tag.putLongArray("fc_ticked", ticked.stream().mapToLong(Long::longValue).toArray());
        tag.putLongArray("fc_cap_pos", caps.keySet().stream().mapToLong(Long::longValue).toArray());
        tag.putIntArray("fc_cap_val", caps.values().stream().mapToInt(Integer::intValue).toArray());
        tag.putLongArray("fc_targets", targets);
    }

    @Override
    public void readExtraNBT(CompoundTag tag) {
        super.readExtraNBT(tag);
        int tier = getTier();
        int[] r = tag.getIntArray("fc_rad").orElse(null), o = tag.getIntArray("fc_off").orElse(null);
        for (int i = 0; i < 3; i++) {
            if (r != null && r.length == 3) radius[i] = FieldLogic.clamp(r[i], 0, FieldLogic.radiusMax(tier));
            if (o != null && o.length == 3) offset[i] = FieldLogic.clamp(o[i], -FieldLogic.offsetMax(tier), FieldLogic.offsetMax(tier));
        }
        listMode = FieldLogic.clamp(tag.getIntOr("fc_mode", listMode), 0, 2);
        defaultMax = FieldLogic.clamp(tag.getIntOr("fc_def", defaultMax), 0, FieldLogic.perMachineMax(tier));
        redstoneMode = FieldLogic.clamp(tag.getIntOr("fc_red", redstoneMode), 0, 2);
        showArea = tag.getBooleanOr("fc_area", showArea);
        showArcs = tag.getBooleanOr("fc_arcs", showArcs);
        if (tag.contains("fc_ticked")) {
            ticked.clear();
            for (long k : tag.getLongArray("fc_ticked").orElse(new long[0])) ticked.add(k);
        }
        if (tag.contains("fc_cap_pos")) {
            caps.clear();
            long[] keys = tag.getLongArray("fc_cap_pos").orElse(new long[0]);
            int[] vals = tag.getIntArray("fc_cap_val").orElse(new int[0]);
            for (int i = 0; i < Math.min(keys.length, vals.length); i++) caps.put(keys[i], vals[i]);
        }
        targets = tag.getLongArray("fc_targets").orElse(targets);
    }
}
