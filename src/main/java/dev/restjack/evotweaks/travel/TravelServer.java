package dev.restjack.evotweaks.travel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.ftb.mods.ftbessentials.api.records.TPARequest;
import dev.ftb.mods.ftbessentials.commands.impl.teleporting.TPACommand;
import dev.ftb.mods.ftbessentials.util.FTBEPlayerData;
import dev.ftb.mods.ftbessentials.util.FTBEWorldData;
import dev.ftb.mods.ftbessentials.util.SavedTeleportManager;
import dev.ftb.mods.ftbessentials.util.TeleportPos;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * Server half of the Travel menu. FTB Essentials does the real work: the client runs /home, /sethome, /tpa and so on
 * itself. This class only sends the lists, and does the few things FTB has no command for (rename, share, jump to an
 * older /back spot, teleport to a map waypoint).
 * <p>
 * It reads FTB Essentials internals, not its API. After a pack update, check the log for "Travel" warnings.
 */
public final class TravelServer {
    private TravelServer() {}

    private static final int WATCH_EVERY = 10; // ticks
    private static final Set<String> TELEPORT_COMMANDS = Set.of("home", "warp", "spawn", "playerspawn", "rtp", "tpa", "tpahere",
            "tp", "teleport", "tpx", "tpl", "jump", "teleport_last");
    private static TravelStore store;
    private static boolean broken; // set when an FTB class no longer matches; stops log spam

    /** What we last saw for one player, to spot changes. */
    private static final class Watch {
        final Map<TeleportPos, Boolean> seen = new IdentityHashMap<>();
        boolean primed;
        String homes = "", requests = "", lastCommand = "";
        long lastCommandTick = -1000;
        TravelStore.Spot diedAt;
    }

    private static final Map<UUID, Watch> WATCH = new HashMap<>();
    private static final SharePhotos PHOTOS = new SharePhotos();

    public static boolean available() {
        return !broken && ModList.get().isLoaded("ftbessentials");
    }

    /** Only called when FTB Essentials is installed. */
    public static void register(IEventBus bus) {
        bus.addListener(TravelServer::commands);
        bus.addListener(TravelServer::tick);
        bus.addListener(TravelServer::command);
        bus.addListener(EventPriority.LOWEST, TravelServer::death);
        bus.addListener(TravelServer::loggedIn);
        bus.addListener(TravelServer::loggedOut);
        // Stopped, not Stopping: players log out in between, and a store reopened then would follow into the next world.
        bus.addListener((ServerStoppedEvent e) -> {
            if (store != null) store.save();
            store = null;
            WATCH.clear();
        });
    }

    private static TravelStore store(MinecraftServer server) {
        if (store == null) store = new TravelStore(server.getWorldPath(LevelResource.ROOT).resolve("evotweaks_travel.json"));
        return store;
    }

    private static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        TravelStore s = store(player.level().getServer());
        s.seen(player.getStringUUID(), player.getGameProfile().name(), System.currentTimeMillis());
        long waiting = s.shares(player.getStringUUID()).stream().filter(share -> !share.told).count();
        if (waiting == 0) return;
        s.shares(player.getStringUUID()).forEach(share -> share.told = true);
        player.sendSystemMessage(Component.literal("[Travel] " + waiting + (waiting == 1 ? " home was" : " homes were")
                + " shared with you while you were away. Open Travel > Shared."));
    }

    private static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            store(player.level().getServer()).seen(player.getStringUUID(), player.getGameProfile().name(), System.currentTimeMillis());
            PHOTOS.forget(player.getStringUUID());
        }
        WATCH.remove(event.getEntity().getUUID());
    }

    private static java.nio.file.Path photoFolder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("evotweaks_travel_photos");
    }

    private static void prunePhotos(MinecraftServer server) {
        try {
            SharePhotos.prune(photoFolder(server), store(server).photosInUse());
        } catch (java.io.IOException e) {
            LOG.warn("Travel: could not clean up shared pictures", e);
        }
    }

    /** Sends the picture that came with one of this player's shares. */
    private static void sendPhoto(ServerPlayer player, TravelStore.Share share) {
        try {
            byte[] png = SharePhotos.read(photoFolder(player.level().getServer()), share.photo);
            if (png == null) return;
            JsonObject msg = place(null, share.spot);
            msg.addProperty("t", "photo");
            msg.addProperty("data", java.util.Base64.getEncoder().encodeToString(png));
            TravelNet.send(player, msg);
        } catch (java.io.IOException e) {
            LOG.warn("Travel: could not read a shared picture", e);
        }
    }

    private static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("evotweaks").then(Commands.literal("travel").executes(c -> {
            ServerPlayer player = c.getSource().getPlayerOrException();
            if (!TravelNet.has(player)) {
                c.getSource().sendFailure(Component.literal("The Travel menu needs Evo Tweaks installed on your PC too."));
                return 0;
            }
            sendState(player, true);
            return 1;
        })));
    }

    // ---------------------------------------------------------------- watching

    private static void command(CommandEvent event) {
        CommandSourceStack source = event.getParseResults().getContext().getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) return;
        String text = event.getParseResults().getReader().getString();
        if (text.startsWith("/")) text = text.substring(1);
        if (!TELEPORT_COMMANDS.contains(text.split(" ", 2)[0])) return;
        Watch w = watch(player);
        w.lastCommand = text;
        w.lastCommandTick = player.level().getServer().getTickCount();
    }

    private static void death(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.isCanceled()) return;
        TravelStore.Spot spot = spot(player);
        watch(player).diedAt = spot;
        TravelStore.Note note = new TravelStore.Note();
        note.spot = spot;
        note.why = "You died";
        note.time = System.currentTimeMillis();
        note.death = true;
        TravelStore s = store(player.level().getServer());
        s.data.deaths.put(player.getStringUUID(), note);
        s.changed();
    }

    private static Watch watch(ServerPlayer player) {
        return WATCH.computeIfAbsent(player.getUUID(), k -> new Watch());
    }

    private static void tick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        int now = server.getTickCount();
        if (broken || now % WATCH_EVERY != 0) return;
        try {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                FTBEPlayerData data = FTBEPlayerData.getOrCreate(player).orElse(null);
                if (data == null) continue;
                Watch w = watch(player);
                watchBack(server, player, data, w);
                if (!TravelNet.has(player)) continue;
                if (now % 20 == 0) {
                    // Sent when it changes, so the client can photograph homes made with /sethome too.
                    JsonObject msg = message("homes");
                    msg.add("homes", places(data.homeManager().destinations().toList()));
                    msg.add("warps", places(FTBEWorldData.getInstance().warpManager().destinations().toList()));
                    msg.add("waystones", waystones(player));
                    String text = msg.toString();
                    if (!text.equals(w.homes)) {
                        w.homes = text;
                        TravelNet.send(player, msg);
                    }
                }
                sendRequests(player, w);
            }
            if (now % 200 == 0 && store != null) store.save();
        } catch (LinkageError | RuntimeException e) {
            broken = true;
            LOG.error("Travel menu switched off: FTB Essentials did not behave as expected", e);
        }
    }

    /** FTB adds a /back spot on teleports and deaths. When a new one shows up, write down why and when. */
    private static void watchBack(MinecraftServer server, ServerPlayer player, FTBEPlayerData data, Watch w) {
        List<TeleportPos> history = data.teleportHistory;
        if (!w.primed) {
            history.forEach(p -> w.seen.put(p, true));
            w.primed = true;
            return;
        }
        for (TeleportPos pos : history) {
            if (w.seen.put(pos, true) != null) continue;
            TravelStore.Note note = new TravelStore.Note();
            note.spot = spot(pos);
            note.time = System.currentTimeMillis();
            if (w.diedAt != null && near(w.diedAt, note.spot)) {
                note.death = true;
                note.why = "You died";
                w.diedAt = null;
            } else if (server.getTickCount() - w.lastCommandTick <= 20 * 70) { // 70 s covers an accepted /tpa
                note.why = "Before /" + w.lastCommand;
                w.lastCommandTick = -10000;
            } else {
                note.why = "Before a teleport";
            }
            store(server).addNote(player.getStringUUID(), note);
        }
        if (w.seen.size() > history.size() * 2 + 20) {
            w.seen.clear();
            history.forEach(p -> w.seen.put(p, true));
        }
    }

    private static boolean near(TravelStore.Spot a, TravelStore.Spot b) {
        return a.dim.equals(b.dim) && Math.abs(a.x - b.x) <= 1 && Math.abs(a.y - b.y) <= 2 && Math.abs(a.z - b.z) <= 1;
    }

    private static void sendRequests(ServerPlayer player, Watch w) {
        JsonArray list = new JsonArray();
        StringBuilder ids = new StringBuilder();
        long now = System.currentTimeMillis();
        for (TPARequest request : new ArrayList<>(TPACommand.requests().values())) {
            if (!request.target().getUuid().equals(player.getUUID())) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", request.id().toString());
            o.addProperty("name", request.source().getName());
            o.addProperty("here", request.here());
            o.addProperty("left", Math.max(0, 60 - (now - request.created()) / 1000));
            list.add(o);
            ids.append(request.id());
        }
        if (ids.toString().equals(w.requests)) return;
        w.requests = ids.toString();
        JsonObject msg = message("requests");
        msg.add("requests", list);
        TravelNet.send(player, msg);
    }

    // ---------------------------------------------------------------- state

    private static JsonObject message(String type) {
        JsonObject o = new JsonObject();
        o.addProperty("t", type);
        return o;
    }

    private static JsonObject place(String name, TravelStore.Spot s) {
        JsonObject o = new JsonObject();
        if (name != null) o.addProperty("n", name);
        o.addProperty("d", s.dim);
        o.addProperty("x", s.x);
        o.addProperty("y", s.y);
        o.addProperty("z", s.z);
        if (s.yaw != null) o.addProperty("yaw", s.yaw);
        if (s.pitch != null) o.addProperty("pitch", s.pitch);
        return o;
    }

    private static JsonArray places(List<SavedTeleportManager.DestinationEntry> entries) {
        JsonArray list = new JsonArray();
        entries.stream().sorted((a, b) -> a.name().compareTo(b.name()))
                .forEach(e -> list.add(place(e.name(), spot(e.destination()))));
        return list;
    }

    private static TravelStore.Spot spot(TeleportPos pos) {
        BlockPos p = pos.getPos();
        TravelStore.Spot s = new TravelStore.Spot(pos.getDimensionId().identifier().toString(), p.getX(), p.getY(), p.getZ());
        s.yaw = pos.yRot.orElse(null);
        s.pitch = pos.xRot.orElse(null);
        return s;
    }

    private static TravelStore.Spot spot(ServerPlayer player) {
        BlockPos p = player.blockPosition();
        return new TravelStore.Spot(player.level().dimension().identifier().toString(), p.getX(), p.getY(), p.getZ());
    }

    private static ResourceKey<Level> dimension(String id) {
        return ResourceKey.create(Registries.DIMENSION, Identifier.parse(id));
    }

    private static TeleportPos teleportPos(TravelStore.Spot s) {
        return s.yaw != null && s.pitch != null
                ? new TeleportPos(dimension(s.dim), new BlockPos(s.x, s.y, s.z), s.yaw, s.pitch)
                : new TeleportPos(dimension(s.dim), new BlockPos(s.x, s.y, s.z));
    }

    /** Whether this player may run a command, so the menu never gives more than chat already would (FTB Ranks included). */
    private static boolean may(ServerPlayer player, String command) {
        var node = player.level().getServer().getCommands().getDispatcher().getRoot().getChild(command);
        return node != null && node.canUse(player.createCommandSourceStack());
    }

    /** FTB's home limit for this player. The method is protected, so reflection. */
    private static int maxHomes(FTBEPlayerData data, ServerPlayer player) {
        try {
            Method m = data.homeManager().getClass().getDeclaredMethod("getMaxSize", ServerPlayer.class);
            m.setAccessible(true);
            return (int) m.invoke(data.homeManager(), player);
        } catch (ReflectiveOperationException e) {
            LOG.warn("Travel: could not read the home limit", e);
            return -1;
        }
    }

    private static void sendState(ServerPlayer player, boolean open) {
        MinecraftServer server = player.level().getServer();
        FTBEPlayerData data = FTBEPlayerData.getOrCreate(player).orElse(null);
        if (data == null) return;
        TravelStore s = store(server);
        String id = player.getStringUUID();
        JsonObject state = message("state");
        state.addProperty("open", open);
        state.addProperty("now", System.currentTimeMillis());
        state.add("homes", places(data.homeManager().destinations().toList()));
        state.addProperty("maxHomes", maxHomes(data, player));
        state.add("warps", places(FTBEWorldData.getInstance().warpManager().destinations().toList()));
        state.addProperty("canSetWarp", may(player, "setwarp"));
        state.addProperty("canDelWarp", may(player, "delwarp"));
        state.addProperty("canTp", may(player, "tp"));

        JsonArray players = new JsonArray();
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other == player) continue;
            JsonObject o = place(other.getGameProfile().name(), spot(other));
            o.addProperty("uuid", other.getStringUUID());
            o.addProperty("hp", other.getHealth());
            o.addProperty("max", other.getMaxHealth());
            o.addProperty("abs", other.getAbsorptionAmount());
            players.add(o);
        }
        state.add("players", players);

        // Everyone else who has played here. FTB knows some we have not seen log in since this was added.
        FTBEPlayerData.forEachPlayer(other -> {
            String key = other.getUuid().toString();
            if (!s.data.friends.containsKey(key) && other.getName() != null && !other.getName().isEmpty()) s.seen(key, other.getName(), 0);
        });
        JsonArray offline = new JsonArray();
        s.data.friends.entrySet().stream()
                .filter(e -> !e.getKey().equals(id) && server.getPlayerList().getPlayer(UUID.fromString(e.getKey())) == null)
                .sorted((a, b) -> Long.compare(b.getValue().lastSeen, a.getValue().lastSeen))
                .limit(20)
                .forEach(e -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("n", e.getValue().name);
                    o.addProperty("uuid", e.getKey());
                    o.addProperty("seen", e.getValue().lastSeen);
                    offline.add(o);
                });
        state.add("offline", offline);
        state.add("options", TravelLimits.read(player, data));
        state.addProperty("canEditRanks", may(player, "ftbranks"));

        // /back spots, newest first. Each note is matched to at most one spot, newest to newest.
        JsonArray backs = new JsonArray();
        List<TravelStore.Note> unused = new ArrayList<>(s.notes(id));
        List<TeleportPos> history = new ArrayList<>(data.teleportHistory);
        Collections.reverse(history);
        for (TeleportPos pos : history) {
            TravelStore.Spot at = spot(pos);
            JsonObject o = place(null, at);
            for (int i = unused.size() - 1; i >= 0; i--) {
                if (!unused.get(i).spot.samePlace(at)) continue;
                TravelStore.Note note = unused.remove(i);
                o.addProperty("why", note.why);
                o.addProperty("time", note.time);
                o.addProperty("death", note.death);
                break;
            }
            backs.add(o);
        }
        state.add("backs", backs);

        TravelStore.Note died = s.data.deaths.get(id);
        if (died != null) {
            JsonObject o = place(null, died.spot);
            o.addProperty("time", died.time);
            state.add("death", o);
        }

        JsonArray shared = new JsonArray();
        for (TravelStore.Share share : s.shares(id)) {
            JsonObject o = place(share.name, share.spot);
            o.addProperty("id", share.id);
            o.addProperty("from", share.from);
            o.addProperty("time", share.time);
            o.addProperty("photo", share.photo != null);
            shared.add(o);
        }
        state.add("shared", shared);
        state.add("waystones", waystones(player));
        TravelNet.send(player, state);
    }

    private static boolean waystonesFailed;

    /** The player's activated waystones, or an empty list without Waystones. */
    private static JsonArray waystones(ServerPlayer player) {
        if (!waystonesFailed && ModList.get().isLoaded("waystones")) {
            try {
                return WaystonesCompat.list(player);
            } catch (LinkageError | RuntimeException e) {
                waystonesFailed = true;
                LOG.warn("Travel: could not list waystones", e);
            }
        }
        return new JsonArray();
    }

    // ---------------------------------------------------------------- actions

    private static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal("[Travel] " + text), true);
    }

    /** FTB stores home names in lower case. */
    private static String cleanName(JsonObject a) {
        String name = a.has("name") ? a.get("name").getAsString().strip() : "";
        return name.isEmpty() || name.length() > 32 ? null : name.toLowerCase(java.util.Locale.ROOT);
    }

    static void action(ServerPlayer player, JsonObject a) {
        FTBEPlayerData data = FTBEPlayerData.getOrCreate(player).orElse(null);
        if (data == null) return;
        TravelStore s = store(player.level().getServer());
        String id = player.getStringUUID();
        var homes = data.homeManager();
        switch (a.get("a").getAsString()) {
            case "sync" -> { /* state is sent below */ }
            case "rename" -> rename(player, data, a);
            case "share" -> {
                var home = find(data, a.get("home").getAsString());
                UUID toId = UUID.fromString(a.get("to").getAsString());
                ServerPlayer to = player.level().getServer().getPlayerList().getPlayer(toId);
                TravelStore.Friend away = to == null ? s.data.friends.get(toId.toString()) : null;
                if (home == null || (to == null && away == null) || toId.equals(player.getUUID())) {
                    say(player, "Could not share: home or friend not found.");
                    break;
                }
                TravelStore.Share share = new TravelStore.Share();
                share.from = player.getGameProfile().name();
                share.name = home.name();
                share.spot = spot(home.destination());
                share.time = System.currentTimeMillis();
                share.id = s.data.nextId++;
                if (a.has("up")) {
                    byte[] png = PHOTOS.take(id, a.get("up").getAsInt());
                    if (png != null) {
                        try {
                            share.photo = SharePhotos.store(photoFolder(player.level().getServer()), png);
                        } catch (java.io.IOException e) {
                            LOG.warn("Travel: could not save a shared picture", e);
                        }
                    }
                }
                share.told = to != null;
                var list = s.shares(toId.toString());
                list.removeIf(o -> o.from.equals(share.from) && o.name.equals(share.name)); // sharing again replaces
                list.add(share);
                while (list.size() > TravelStore.MAX_SHARES) list.removeFirst();
                s.changed();
                prunePhotos(player.level().getServer());
                if (to != null) {
                    say(player, "Shared \"" + share.name + "\" with " + to.getGameProfile().name() + ".");
                    to.sendSystemMessage(Component.literal("[Travel] " + share.from + " shared the home \"" + share.name
                            + "\" with you. Open Travel > Shared."));
                } else {
                    say(player, "\"" + share.name + "\" is waiting for " + away.name + " until they join.");
                }
            }
            case "photoPiece" -> {
                PHOTOS.piece(id, a.get("up").getAsInt(), a.get("i").getAsInt(), a.get("of").getAsInt(), a.get("data").getAsString());
                return;
            }
            case "getPhoto" -> {
                int shareId = a.get("id").getAsInt();
                s.shares(id).stream().filter(o -> o.id == shareId).findFirst().ifPresent(o -> sendPhoto(player, o));
                return;
            }
            case "shareTp", "shareSave", "shareDrop" -> {
                int shareId = a.get("id").getAsInt();
                TravelStore.Share share = s.shares(id).stream().filter(o -> o.id == shareId).findFirst().orElse(null);
                if (share == null) break;
                String what = a.get("a").getAsString();
                if (what.equals("shareTp")) {
                    teleport(player, teleportPos(share.spot), false);
                    return;
                }
                if (what.equals("shareSave") && !addHome(player, data, cleanName(a), teleportPos(share.spot))) break;
                s.shares(id).remove(share);
                s.changed();
                prunePhotos(player.level().getServer());
            }
            case "backTp" -> {
                // Only spots in the player's own history.
                TravelStore.Spot want = readSpot(a);
                for (TeleportPos pos : data.teleportHistory) {
                    if (spot(pos).samePlace(want)) {
                        teleport(player, pos, false);
                        return;
                    }
                }
                say(player, "That spot is no longer in your history.");
            }
            case "deathTp" -> {
                TravelStore.Note died = s.data.deaths.get(id);
                if (died == null) say(player, "No death recorded yet.");
                else teleport(player, teleportPos(died.spot), false);
                return;
            }
            case "stoneTp" -> {
                if (!ModList.get().isLoaded("waystones")) break;
                // Remember where we were first, so /back works like after any other teleport.
                TeleportPos from = new TeleportPos(player);
                watch(player).lastCommand = "travel menu";
                watch(player).lastCommandTick = player.level().getServer().getTickCount();
                String problem = WaystonesCompat.teleport(player, UUID.fromString(a.get("uid").getAsString()));
                if (problem == null) data.addTeleportHistory(player, from);
                else say(player, problem);
                return;
            }
            // Arbitrary coordinates (map waypoints): only for players who could /tp there anyway.
            case "pointTp" -> {
                if (!may(player, "tp")) say(player, "You are not allowed to teleport to coordinates.");
                else teleport(player, teleportPos(readSpot(a)), true);
                return;
            }
            case "pointHome" -> {
                if (!may(player, "tp") || !may(player, "sethome")) say(player, "You are not allowed to do that.");
                else addHome(player, data, cleanName(a), teleportPos(readSpot(a)));
            }
            default -> LOG.warn("Unknown travel action {}", a);
        }
        sendState(player, false);
    }

    private static TravelStore.Spot readSpot(JsonObject a) {
        return new TravelStore.Spot(a.get("d").getAsString(), a.get("x").getAsInt(), a.get("y").getAsInt(), a.get("z").getAsInt());
    }

    private static SavedTeleportManager.DestinationEntry find(FTBEPlayerData data, String name) {
        return data.homeManager().destinations().filter(e -> e.name().equals(name)).findFirst().orElse(null);
    }

    private static boolean addHome(ServerPlayer player, FTBEPlayerData data, String name, TeleportPos pos) {
        if (name == null) {
            say(player, "Names are 1 to 32 characters.");
            return false;
        }
        if (find(data, name) != null) {
            say(player, "You already have a home called \"" + name + "\".");
            return false;
        }
        try {
            data.homeManager().addDestination(name, pos, player);
        } catch (SavedTeleportManager.TooManyDestinationsException e) {
            say(player, "Home limit reached.");
            return false;
        }
        say(player, "Saved home \"" + name + "\".");
        return true;
    }

    /** FTB has no rename: add the same spot under the new name and remove the old one. */
    private static void rename(ServerPlayer player, FTBEPlayerData data, JsonObject a) {
        var old = find(data, a.get("home").getAsString());
        String name = cleanName(a);
        if (old == null || name == null || name.equals(old.name())) return;
        if (find(data, name) != null) {
            say(player, "You already have a home called \"" + name + "\".");
            return;
        }
        int max = maxHomes(data, player);
        long count = data.homeManager().destinations().count();
        // At the limit there is no room to add first. Over the limit (it was lowered), FTB would refuse the re-add.
        if (count > max) {
            say(player, "You are over the home limit, so renaming is off.");
            return;
        }
        if (count < max) {
            data.homeManager().addDestination(name, old.destination(), player);
            data.homeManager().deleteDestination(old.name());
        } else {
            data.homeManager().deleteDestination(old.name());
            data.homeManager().addDestination(name, old.destination(), player);
        }
        say(player, "Renamed to \"" + name + "\".");
    }

    /** Teleports the way FTB does: dimension rules apply and the old spot goes into /back. */
    private static void teleport(ServerPlayer player, TeleportPos pos, boolean findSafeSpot) {
        var allowed = pos.checkDimensionBlacklist(player);
        if (!allowed.isSuccess()) {
            allowed.runCommand(player);
            return;
        }
        if (player.level().getServer().getLevel(pos.getDimensionId()) == null) {
            say(player, "That dimension does not exist.");
            return;
        }
        Watch w = watch(player);
        w.lastCommand = "travel menu";
        w.lastCommandTick = player.level().getServer().getTickCount();
        TeleportPos target = findSafeSpot ? pos.safeForPlayer(player) : pos;
        FTBEPlayerData.addTeleportHistory(player);
        target.teleport(player).runCommand(player);
    }
}
