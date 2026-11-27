package dev.restjack.evotweaks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * Adds ore features to chunks generated before the feature existed (our world was pregenerated before
 * Draconic Evolution was installed). Java port of our old KubeJS retrogen (2026-11-25), same rules:
 * - Every loaded chunk is queued. Brand-new chunks already got natural worldgen, so they are only marked done.
 *   Older chunks get the job's veins at the mod's own rates, then are marked done. Once per chunk per job.
 * - Done-markers: one 1024-bit map per job/dimension/region, 256 hex chars, key "rg|job|dim|rx|rz".
 *   Same format as the KubeJS version, whose markers are imported once from kubejs_persistent_data.nbt,
 *   so chunks the KubeJS version already did are not done twice.
 * - A different ore later = a NEW job id. Don't edit an existing job: its chunks are already marked done.
 */
final class Retrogen {
    record Spec(String feature, double chance, int count, int minY, int maxY) {}
    record Job(String id, Map<String, List<Spec>> dims) {}

    // Rates copied from Draconic's placed_feature JSON (same in the 1.21.1 jar and the port).
    static final List<Job> JOBS = List.of(new Job("draconium_v2", Map.of(
            "minecraft:overworld", List.of(new Spec("draconicevolution:overworld_draconium_ore", 1 / 10.0, 1, -64, -48)),
            "minecraft:the_nether", List.of(new Spec("draconicevolution:nether_draconium_ore", 1 / 30.0, 1, 4, 16)),
            "minecraft:the_end", List.of(new Spec("draconicevolution:end_draconium_ore", 1, 3, 0, 70)))));

    private static final int CHUNKS_PER_TICK = 16;
    private static final int VEINS_PER_TICK = 24;

    private record Pending(ServerLevel level, String dim, int cx, int cz, boolean isNew, String key) {}

    // ChunkEvent.Load may fire off the server thread, so the queue is concurrent; all work happens in the tick.
    private static final ConcurrentLinkedDeque<Pending> QUEUE = new ConcurrentLinkedDeque<>();
    private static final Set<String> QUEUED = ConcurrentHashMap.newKeySet();
    private static long retro, fresh, veins, busyTicks, lastLogged;
    private static boolean logged;

    private Retrogen() {}

    static void register(IEventBus bus) {
        bus.addListener(Retrogen::onChunkLoad);
        bus.addListener(Retrogen::onTick);
        bus.addListener((ServerStartedEvent e) -> Data.get(e.getServer())); // imports KubeJS markers on first run
        bus.addListener((ServerStoppedEvent e) -> { QUEUE.clear(); QUEUED.clear(); }); // levels die with the server
    }

    private static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        String dim = level.dimension().identifier().toString();
        if (JOBS.stream().noneMatch(j -> j.dims().containsKey(dim))) return;
        int cx = event.getChunk().getPos().x(), cz = event.getChunk().getPos().z();
        String key = dim + "|" + cx + "|" + cz;
        if (QUEUED.add(key)) QUEUE.add(new Pending(level, dim, cx, cz, event.isNewChunk(), key));
    }

    private static void onTick(ServerTickEvent.Post event) {
        if (QUEUE.isEmpty()) return;
        Data data = Data.get(event.getServer());
        int placed = 0;
        for (int n = 0; n < CHUNKS_PER_TICK && placed < VEINS_PER_TICK && !QUEUE.isEmpty(); n++) {
            Pending c = QUEUE.poll();
            int r = process(data, c);
            if (r >= 0) placed += r;
            else if (QUEUED.add(c.key())) QUEUE.add(c); // neighbours not loaded yet: back of the queue
        }
        busyTicks++;
        // First work, then at most once a minute and only if something was processed since the last line.
        if ((!logged && retro + fresh > 0) || (busyTicks % 1200 == 0 && retro + fresh != lastLogged)) {
            logged = true;
            lastLogged = retro + fresh;
            LOG.info("[retrogen] retro chunks {}, new chunks skipped {}, veins placed {}, queued {}", retro, fresh, veins, QUEUE.size());
        }
    }

    /** Returns veins placed, or -1 to retry the chunk later. */
    private static int process(Data data, Pending c) {
        QUEUED.remove(c.key());
        // Unloaded again before its turn: leave it unmarked, it is queued again on its next load.
        if (!c.level().hasChunk(c.cx(), c.cz())) return 0;
        List<Job> jobs = JOBS.stream().filter(j -> j.dims().containsKey(c.dim()) && featuresPresent(c.level(), j.dims().get(c.dim()))
                && !data.isDone(j.id(), c.dim(), c.cx(), c.cz())).toList();
        // Nothing left to do: drop it before the neighbour check, or done edge chunks would cycle forever.
        if (jobs.isEmpty()) return 0;
        // A vein can reach into the neighbours, and placing into an unloaded chunk would force-load it.
        if (!c.isNew() && !neighboursLoaded(c.level(), c.cx(), c.cz())) return -1;
        int placed = 0;
        RandomSource rand = c.level().getRandom();
        for (Job job : jobs) {
            if (c.isNew()) fresh++;
            else {
                retro++;
                for (Spec s : job.dims().get(c.dim()))
                    for (int t = 0; t < s.count(); t++)
                        if (rand.nextDouble() < s.chance() && place(c, s, rand)) placed++;
            }
            data.markDone(job.id(), c.dim(), c.cx(), c.cz());
        }
        veins += placed;
        return placed;
    }

    private static boolean place(Pending c, Spec s, RandomSource rand) {
        // Stay 3 blocks inside the chunk so a vein stays close to home.
        BlockPos pos = new BlockPos(c.cx() * 16 + 3 + rand.nextInt(10), s.minY() + rand.nextInt(s.maxY() - s.minY() + 1), c.cz() * 16 + 3 + rand.nextInt(10));
        return feature(c.level(), s.feature()).map(h -> h.value().place(c.level(), c.level().getChunkSource().getGenerator(), rand, pos)).orElse(false);
    }

    private static Optional<Holder.Reference<ConfiguredFeature<?, ?>>> feature(ServerLevel level, String id) {
        return level.registryAccess().lookupOrThrow(Registries.CONFIGURED_FEATURE)
                .get(ResourceKey.create(Registries.CONFIGURED_FEATURE, Identifier.parse(id)));
    }

    /** Draconic not installed (or renamed its features): skip the job without marking anything done. */
    private static boolean featuresPresent(ServerLevel level, List<Spec> specs) {
        return specs.stream().allMatch(s -> feature(level, s.feature()).isPresent());
    }

    private static boolean neighboursLoaded(ServerLevel level, int cx, int cz) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (!level.hasChunk(cx + dx, cz + dz)) return false;
        return true;
    }

    /** Done-markers, saved in the overworld's data folder (data/evotweaks_retrogen.dat). */
    static final class Data extends SavedData {
        private static final SavedDataType<Data> TYPE = new SavedDataType<>(Identifier.withDefaultNamespace("evotweaks_retrogen"),
                Data::new, CompoundTag.CODEC.xmap(Data::new, d -> d.tag));
        private static final String IMPORTED = "imported_kubejs";
        private final CompoundTag tag;

        Data() { this(new CompoundTag()); }
        Data(CompoundTag tag) { this.tag = tag.copy(); }

        static Data get(MinecraftServer server) {
            Data data = server.getLevel(Level.OVERWORLD).getDataStorage().computeIfAbsent(TYPE);
            if (!data.tag.getBooleanOr(IMPORTED, false)) data.importKubeJs(server.getWorldPath(LevelResource.ROOT).resolve("kubejs_persistent_data.nbt"));
            return data;
        }

        private void importKubeJs(Path file) {
            int n = 0;
            try {
                if (Files.isRegularFile(file)) {
                    CompoundTag old = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                    for (String k : old.keySet()) {
                        if (!k.startsWith("rg|")) continue;
                        String hex = old.getStringOr(k, "");
                        if (hex.length() == 256) { tag.putString(k, Markers.or(tag.getStringOr(k, ""), hex)); n++; }
                    }
                }
            } catch (IOException e) {
                LOG.warn("[retrogen] could not read {}; old KubeJS markers not imported", file, e);
                return; // try again next start
            }
            tag.putBoolean(IMPORTED, true);
            setDirty();
            LOG.info("[retrogen] imported {} region maps from the old KubeJS retrogen", n);
        }

        private static String key(String job, String dim, int cx, int cz) { return "rg|" + job + "|" + dim + "|" + (cx >> 5) + "|" + (cz >> 5); }

        boolean isDone(String job, String dim, int cx, int cz) {
            return Markers.isSet(tag.getStringOr(key(job, dim, cx, cz), ""), cx, cz);
        }

        void markDone(String job, String dim, int cx, int cz) {
            String k = key(job, dim, cx, cz);
            tag.putString(k, Markers.set(tag.getStringOr(k, ""), cx, cz));
            setDirty();
        }
    }
}
