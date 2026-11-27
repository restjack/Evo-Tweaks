package dev.restjack.evotweaks.catalyst;

import com.brandon3055.draconicevolution.blocks.energynet.EnergyCrystal;
import com.brandon3055.draconicevolution.blocks.energynet.tileentity.TileCrystalBase;
import com.brandon3055.draconicevolution.blocks.energynet.tileentity.TileCrystalDirectIO;
import com.brandon3055.draconicevolution.blocks.energynet.tileentity.TileCrystalWirelessIO;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCore;
import com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyPylon;
import com.brandon3055.draconicevolution.lib.LoadedLookup;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.restjack.evotweaks.fieldcrystal.FieldCrystalTile;
import dev.restjack.evotweaks.fieldcrystal.FieldLogic;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dev.restjack.evotweaks.catalyst.CatalystLogic.*;

/**
 * One breadth-first walk of the Draconic crystal network from a Catalyst, read-only, into the snapshot JSON that
 * {@link CatalystLogic} describes. Only {@link LoadedLookup} is used, so the walk never loads or holds a chunk; a link
 * into an unloaded chunk becomes an "unl" node. Not DE's getLinkData(): that uses level.getBlockEntity (tickets chunks).
 * Flows come from each crystal's own 20-tick send history (getLinkFlow), the same numbers DE's beams are drawn from.
 */
final class CatalystWalk {
    private CatalystWalk() {}

    /** Most crystals one walk visits (server safety, same for everyone). Unloaded neighbours count too. */
    static final int NODE_CAP = 256;
    /** Most machine rows sent (packet size). */
    static final int MACHINE_CAP = 512;

    /**
     * @param prev stored energy per node position at the previous walk, for the I/O "from / to block" estimate;
     *             updated in place
     * @param dt   ticks since that walk
     */
    static JsonObject walk(Level level, CatalystTile start, Map<Long, Long> prev, long dt) {
        Map<Long, Integer> index = new LinkedHashMap<>();
        List<BlockPos> order = new ArrayList<>();
        List<BlockEntity> tiles = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        boolean truncated = false;

        index.put(start.getBlockPos().asLong(), 0);
        order.add(start.getBlockPos());
        tiles.add(start);
        queue.add(0);
        // Links, each pair once: key "lo|hi" -> [sentLoToHi, sentHiToLo]
        Map<Long, Map<Long, long[]>> sent = new HashMap<>();

        while (!queue.isEmpty()) {
            int i = queue.poll();
            if (!(tiles.get(i) instanceof TileCrystalBase crystal)) continue;
            List<BlockPos> links = crystal.getLinks();
            for (int li = 0; li < links.size(); li++) {
                BlockPos to = links.get(li);
                long key = to.asLong();
                Integer j = index.get(key);
                if (j == null) {
                    if (order.size() >= NODE_CAP) {
                        truncated = true;
                        continue;
                    }
                    BlockEntity be = LoadedLookup.isLoaded(level, to) ? LoadedLookup.blockEntity(level, to) : null;
                    j = order.size();
                    index.put(key, j);
                    order.add(to.immutable());
                    tiles.add(be);
                    if (be instanceof TileCrystalBase) queue.add(j);
                }
                long a = order.get(i).asLong(), b = key;
                long lo = Math.min(a, b), hi = Math.max(a, b);
                long[] pair = sent.computeIfAbsent(lo, x -> new HashMap<>()).computeIfAbsent(hi, x -> new long[2]);
                pair[a == lo ? 0 : 1] = crystal.getLinkFlow(li);
            }
        }

        JsonObject s = new JsonObject();
        s.addProperty("cap", NODE_CAP);
        s.addProperty("trunc", truncated);
        JsonArray nodes = new JsonArray(), lines = new JsonArray(), faces = new JsonArray(), machines = new JsonArray();
        Map<Long, Integer> cores = new HashMap<>();

        for (int i = 0; i < order.size(); i++) nodes.add(node(order.get(i), tiles.get(i)));
        for (var e : sent.entrySet()) {
            for (var f : e.getValue().entrySet()) {
                JsonArray l = new JsonArray();
                l.add(index.get(e.getKey()));
                l.add(index.get(f.getKey()));
                l.add(netFlow(f.getValue()[0], f.getValue()[1]));
                lines.add(l);
            }
        }
        s.add("n", nodes);
        s.add("l", lines);

        Map<Long, Long> now = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            BlockEntity be = tiles.get(i);
            JsonObject n = nodes.get(i).getAsJsonObject();
            if (be instanceof TileCrystalBase c && !(be instanceof CatalystTile)) {
                long key = order.get(i).asLong();
                now.put(key, c.getEnergyStored());
                if (be instanceof TileCrystalDirectIO io) {
                    // Not tracked by DE: what went in over links, minus what stayed in the buffer, left through the face.
                    long delta = prev.containsKey(key) && dt > 0 ? (c.getEnergyStored() - prev.get(key)) / dt : 0;
                    // stored change = in - out over links + ext, so ext = delta + (out - in). ext > 0: pulled in from the block.
                    n.addProperty("ext", delta + linkNet(s, i));
                    ioFace(level, io, n, nodes, faces, cores, i);
                }
                if (be instanceof TileCrystalWirelessIO w) wireless(level, w, i, machines);
                if (be instanceof FieldCrystalTile f) field(f, n, i, machines);
            }
        }
        prev.clear();
        prev.putAll(now);
        s.add("fl", faces);
        s.add("mach", machines);
        return s;
    }

    private static JsonObject node(BlockPos pos, BlockEntity be) {
        JsonObject n = new JsonObject();
        JsonArray p = new JsonArray();
        p.add(pos.getX());
        p.add(pos.getY());
        p.add(pos.getZ());
        n.add("p", p);
        String kind;
        if (be == null) kind = UNLOADED;
        else if (be instanceof CatalystTile) kind = CAT;
        else if (be instanceof FieldCrystalTile) kind = FIELD;
        else if (be instanceof TileCrystalBase c) kind = switch (c.getCrystalType()) {
            case RELAY -> RELAY;
            case WIRELESS -> WIRELESS;
            case CRYSTAL_IO -> IO;
            default -> OTHER;
        };
        else kind = OTHER;
        n.addProperty("k", kind);
        if (be instanceof TileCrystalBase c) {
            n.addProperty("tier", c.getTier());
            n.addProperty("e", c.getEnergyStored());
            n.addProperty("m", c.getMaxEnergyStored());
            n.addProperty("links", c.getLinks().size());
            n.addProperty("max", c.maxLinks());
            n.addProperty("range", c.maxLinkRange());
        }
        if (be != null) n.addProperty("name", be.getBlockState().getBlock().getDescriptionId());
        return n;
    }

    /** The block an I/O crystal faces; if it is an energy pylon, the core behind it becomes a node too. */
    private static void ioFace(Level level, TileCrystalDirectIO io, JsonObject n, JsonArray nodes, JsonArray faces, Map<Long, Integer> cores, int i) {
        n.addProperty("out", io.outputMode.get());
        BlockPos face = io.getBlockPos().relative(io.facing.get());
        BlockEntity be = LoadedLookup.isLoaded(level, face) ? LoadedLookup.blockEntity(level, face) : null;
        if (be == null) return;
        n.addProperty("on", be.getBlockState().getBlock().getDescriptionId());
        if (be instanceof TileEnergyPylon pylon) {
            TileEnergyCore core = pylon.getCore(); // DE's own lookup: loaded chunks only
            if (core == null) return;
            long key = core.getBlockPos().asLong();
            Integer ci = cores.get(key);
            if (ci == null) {
                ci = nodes.size();
                cores.put(key, ci);
                JsonObject c = node(core.getBlockPos(), null);
                c.addProperty("k", CORE);
                c.addProperty("tier", core.tier.get());
                c.addProperty("unlimited", core.energy.isUnlimited());
                c.addProperty("e", core.energy.getOPStored());
                c.addProperty("m", core.energy.getMaxOPStored());
                nodes.add(c);
            }
            n.addProperty("core", ci);
            JsonArray f = new JsonArray();
            f.add(i);
            f.add(ci);
            faces.add(f);
        }
    }

    private static void wireless(Level level, TileCrystalWirelessIO w, int via, JsonArray machines) {
        List<BlockPos> receivers = w.getReceivers();
        long cap = w.getMaxWirelessTransfer();
        for (int r = 0; r < receivers.size() && machines.size() < MACHINE_CAP; r++) {
            BlockPos p = receivers.get(r);
            JsonObject m = new JsonObject();
            m.addProperty("via", via);
            m.add("p", xyz(p));
            m.addProperty("cap", cap);
            if (!LoadedLookup.isLoaded(level, p)) {
                m.addProperty("f", 0);
                m.addProperty("s", UNLOADED_M);
                machines.add(m);
                continue;
            }
            BlockEntity be = LoadedLookup.blockEntity(level, p);
            if (be != null) m.addProperty("k", be.getBlockState().getBlock().getDescriptionId());
            long f = r < w.receiverTransferRates.size() ? w.receiverTransfer(r) : 0;
            m.addProperty("f", f);
            m.addProperty("s", f >= cap * 0.98 ? CAPPED : f == 0 ? IDLE : OK);
            machines.add(m);
        }
    }

    /** Field Crystal machines, from the same state its own screen shows (last second per machine). */
    private static void field(FieldCrystalTile f, JsonObject n, int via, JsonArray machines) {
        JsonObject st = f.screenState();
        int tier = f.getTier();
        long def = st.get("def").getAsLong();
        n.addProperty("found", st.get("found").getAsInt());
        n.addProperty("powered", st.get("powered").getAsInt());
        n.addProperty("limit", FieldLogic.machineMax(tier));
        n.addProperty("per", FieldLogic.perMachineMax(tier));
        for (JsonElement e : st.getAsJsonArray("list")) {
            if (machines.size() >= MACHINE_CAP) break;
            JsonObject r = e.getAsJsonObject();
            JsonObject m = new JsonObject();
            m.addProperty("via", via);
            m.add("p", r.get("p"));
            m.addProperty("k", r.get("k").getAsString());
            long perTick = r.get("s").getAsLong() / 20;
            long cap = r.get("c").getAsInt() >= 0 ? r.get("c").getAsInt() : def;
            boolean on = r.get("on").getAsBoolean(), full = FieldLogic.full(r.get("st").getAsLong(), r.get("sm").getAsLong());
            m.addProperty("f", perTick);
            m.addProperty("cap", cap);
            m.addProperty("s", !on ? UNPOWERED : full ? FULL : perTick == 0 ? IDLE : perTick >= cap * 0.98 ? CAPPED : OK);
            machines.add(m);
        }
    }

    private static JsonArray xyz(BlockPos p) {
        JsonArray a = new JsonArray();
        a.add(p.getX());
        a.add(p.getY());
        a.add(p.getZ());
        return a;
    }
}
