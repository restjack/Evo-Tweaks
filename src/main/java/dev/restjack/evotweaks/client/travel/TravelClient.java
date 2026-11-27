package dev.restjack.evotweaks.client.travel;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import dev.restjack.evotweaks.travel.TravelNet;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static dev.restjack.evotweaks.EvoTweaks.LOG;
import static dev.restjack.evotweaks.EvoTweaks.MODID;

/** Client half of the Travel menu: what the server last told us, the request popup and its keys, and pins. */
public final class TravelClient {
    private TravelClient() {}

    /** A teleport request waiting for an answer. */
    record Request(String id, String name, boolean here, long expires) {
        long secondsLeft() { return Math.max(0, (expires - System.currentTimeMillis() + 999) / 1000); }
        String text() { return name + (here ? " wants you to come to them" : " wants to come to you"); }
    }

    static JsonObject state = new JsonObject();
    static JsonArray homes = new JsonArray();
    /** Warps and waystones as last sent by the server; with homes and map waypoints, the places worth a picture. */
    private static JsonArray warps = new JsonArray(), waystones = new JsonArray();
    private static List<MapPoints.Point> mapPoints = List.of();
    static final List<Request> REQUESTS = new ArrayList<>();
    private static Set<String> pins;
    private static int ticks;
    private static final Set<Integer> askedPhotos = new HashSet<>();

    private static final KeyMapping.Category CATEGORY = new KeyMapping.Category(Identifier.fromNamespaceAndPath(MODID, "travel"));
    static final KeyMapping OPEN = new KeyMapping("key.evotweaks.travel", InputConstants.UNKNOWN.getValue(), CATEGORY);
    static final KeyMapping ACCEPT = new KeyMapping("key.evotweaks.tp_accept", InputConstants.KEY_Y, CATEGORY);
    static final KeyMapping DENY = new KeyMapping("key.evotweaks.tp_deny", InputConstants.UNKNOWN.getValue(), CATEGORY);

    public static void register(IEventBus modBus, IEventBus gameBus) {
        modBus.addListener((RegisterClientPayloadHandlersEvent e) ->
                e.register(TravelNet.Down.TYPE, (payload, context) -> TravelNet.clientHandler.accept(
                        com.google.gson.JsonParser.parseString(payload.json()).getAsJsonObject())));
        TravelNet.clientHandler = TravelClient::receive;
        modBus.addListener((RegisterKeyMappingsEvent e) -> {
            e.registerCategory(CATEGORY);
            e.register(OPEN);
            e.register(ACCEPT);
            e.register(DENY);
        });
        modBus.addListener((RegisterGuiLayersEvent e) ->
                e.registerAboveAll(Identifier.fromNamespaceAndPath(MODID, "tp_request"), (g, delta) -> hud(g)));
        gameBus.addListener(TravelClient::tick);
        gameBus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            state = new JsonObject();
            homes = new JsonArray();
            warps = new JsonArray();
            waystones = new JsonArray();
            mapPoints = List.of();
            askedPhotos.clear();
            REQUESTS.clear();
            Photos.reset();
        });
        Photos.register(gameBus);
    }

    private static void receive(JsonObject msg) {
        Minecraft mc = Minecraft.getInstance();
        switch (msg.get("t").getAsString()) {
            case "homes" -> {
                homes = msg.getAsJsonArray("homes");
                warps = msg.getAsJsonArray("warps");
                waystones = msg.getAsJsonArray("waystones");
            }
            case "requests" -> {
                REQUESTS.clear();
                for (JsonElement e : msg.getAsJsonArray("requests")) {
                    JsonObject o = e.getAsJsonObject();
                    REQUESTS.add(new Request(o.get("id").getAsString(), o.get("name").getAsString(), o.get("here").getAsBoolean(),
                            System.currentTimeMillis() + o.get("left").getAsLong() * 1000));
                }
            }
            case "state" -> {
                state = msg;
                homes = msg.getAsJsonArray("homes");
                fetchSharedPhotos(msg);
                if (msg.get("open").getAsBoolean() && !(mc.screen instanceof TravelScreen) && mc.player != null) {
                    // The sidebar button also sits on chests and machines: close those properly first.
                    if (mc.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) mc.player.closeContainer();
                    mc.setScreen(new TravelScreen());
                }
            }
            case "photo" -> {
                try {
                    Photos.receive(Photos.key(msg), java.util.Base64.getDecoder().decode(msg.get("data").getAsString()));
                } catch (IllegalArgumentException e) {
                    LOG.warn("Bad shared picture", e);
                }
            }
            default -> LOG.warn("Unknown travel message {}", msg);
        }
    }

    /** Asks once for each shared home that came with a picture we don't have. */
    private static void fetchSharedPhotos(JsonObject msg) {
        for (JsonElement e : msg.getAsJsonArray("shared")) {
            JsonObject share = e.getAsJsonObject();
            int id = share.get("id").getAsInt();
            if (share.get("photo").getAsBoolean() && Photos.get(Photos.key(share)) == null && askedPhotos.add(id)) {
                JsonObject a = action("getPhoto");
                a.addProperty("id", id);
                send(a);
            }
        }
    }

    static boolean connected() {
        var connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(TravelNet.Up.TYPE);
    }

    static void send(JsonObject action) {
        if (connected()) ClientPacketDistributor.sendToServer(new TravelNet.Up(action.toString()));
    }

    static JsonObject action(String name) {
        JsonObject o = new JsonObject();
        o.addProperty("a", name);
        return o;
    }

    static void command(String command) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.connection.sendCommand(command);
    }

    static void answer(Request request, boolean accept) {
        command((accept ? "tpaccept " : "tpdeny ") + request.id());
        REQUESTS.remove(request);
    }

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ticks++;
        REQUESTS.removeIf(r -> r.secondsLeft() <= 0);
        while (OPEN.consumeClick()) command("evotweaks travel");
        // Drain the clicks even with nothing to answer, so an old press can't answer a later request.
        boolean accept = false, deny = false;
        while (ACCEPT.consumeClick()) accept = true;
        while (DENY.consumeClick()) deny = true;
        if (!REQUESTS.isEmpty() && (accept || deny)) answer(REQUESTS.getFirst(), accept && !deny);
        if (mc.screen instanceof TravelScreen && ticks % 20 == 0) send(action("sync"));
        if (ticks % 100 == 0 && connected()) mapPoints = MapPoints.list();
        Photos.tick(mc, photoSpots());
    }

    private static List<Photos.Spot> photoSpots() {
        List<Photos.Spot> spots = new ArrayList<>();
        // Homes and warps put you exactly on the spot, facing the saved way.
        for (JsonArray list : List.of(homes, warps)) {
            for (var e : list) spots.add(Photos.Spot.of(e.getAsJsonObject(), 1, 1));
        }
        // A waystone is a block you land next to; a waypoint may be a block or two off.
        for (var e : waystones) spots.add(Photos.Spot.of(e.getAsJsonObject(), 3, 2));
        for (MapPoints.Point p : mapPoints) spots.add(new Photos.Spot(p.dim(), p.x(), p.y(), p.z(), 2, 3, null, null));
        return spots;
    }

    private static void hud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (REQUESTS.isEmpty() || mc.screen instanceof TravelScreen || mc.options.hideGui) return;
        Request r = REQUESTS.getFirst();
        String keys = (ACCEPT.isUnbound() ? "Accept: in chat" : "[" + ACCEPT.getTranslatedKeyMessage().getString() + "] Accept") + "   "
                + (DENY.isUnbound() ? "Deny: in chat or Travel" : "[" + DENY.getTranslatedKeyMessage().getString() + "] Deny")
                + "   " + r.secondsLeft() + " s";
        int w = Math.max(mc.font.width(r.text()), mc.font.width(keys)) + 14;
        int x = g.guiWidth() - w - 6, y = 50;
        g.fill(x, y, x + w, y + 32, 0xFF8800FF);
        g.fill(x + 1, y + 1, x + w - 1, y + 31, 0xF02B2B33);
        g.text(mc.font, r.text(), x + 7, y + 6, 0xFFEDE6FF);
        g.text(mc.font, keys, x + 7, y + 19, 0xFF9A9AA8);
        g.fill(x + 1, y + 29, x + 1 + (int) ((w - 2) * Math.min(60, r.secondsLeft()) / 60), y + 31, 0xFF8800FF);
    }

    /** Folder name for things saved per server. */
    static String serverName() {
        Minecraft mc = Minecraft.getInstance();
        ServerData server = mc.getCurrentServer();
        String name = mc.getSingleplayerServer() != null ? "sp-" + mc.getSingleplayerServer().getWorldData().getLevelName()
                : server != null ? server.ip : "unknown";
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    // ---------------------------------------------------------------- pins (this PC only)

    private static Path pinFile() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("evotweaks/travel_pins.json");
    }

    private static Set<String> pins() {
        if (pins == null) {
            pins = new HashSet<>();
            try {
                if (Files.exists(pinFile())) {
                    String[] saved = new Gson().fromJson(Files.readString(pinFile()), String[].class);
                    if (saved != null) pins.addAll(List.of(saved));
                }
            } catch (Exception e) {
                LOG.warn("Could not read travel pins", e);
            }
        }
        return pins;
    }

    static boolean pinned(String key) {
        return pins().contains(serverName() + "|" + key);
    }

    static void togglePin(String key) {
        String full = serverName() + "|" + key;
        if (!pins().remove(full)) pins().add(full);
        try {
            Files.createDirectories(pinFile().getParent());
            Files.writeString(pinFile(), new Gson().toJson(pins()));
        } catch (IOException e) {
            LOG.warn("Could not save travel pins", e);
        }
    }
}
