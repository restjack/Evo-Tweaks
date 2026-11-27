package dev.restjack.evotweaks.client.travel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The Travel menu, painted in code like the Core Monitor settings window (same dark-theme colours). Everything is
 * redrawn each frame, and each clickable thing records its rectangle while drawing ({@link #hit}).
 */
final class TravelScreen extends Screen {
    private static final int PANEL = 0xFF2B2B33, OUTLINE = 0xFF1E1E1E, TEXT = 0xFFE0E0E0, HEAD = 0xFFEDE6FF, MUTED = 0xFF9A9AA8,
            FIELD = 0xFF55555F, BUTTON = 0xFF4A4A56, STRIP = 0xFF0B0710, ACCENT = 0xFF8800FF, GREEN = 0xFF55FF55,
            RED = 0xFFFF5555, GOLD = 0xFFFFD45E, GO = 0xFF33662F, BAD = 0xFF8A3A3A, NOW = 0xFF8A5A14;
    private static final String[] TABS = {"Homes", "Shared", "Players", "Back", "Waypoints", "Warps", "Waystones", "Options"};
    private static final String[] BOX = {"Your homes", "Shared with you", "Friends", "Places you left", "Your map waypoints", "Server warps", "Your waystones", "Limits and options"};
    private static final String[] HINT = {"Pictures are taken without the menu or HUD.", "Saving makes your own copy. Dismiss only removes it here.",
            "Go / Bring ask first (60 s). TP now is instant, no asking.", "The Back button takes the top entry.",
            "From your own maps. Edit them in the map.", "Shared by everyone on the server.",
            "Go uses Waystones' own teleport rules.", "Anyone can read these. Only ops can change them."};
    private static final int HOMES = 0, SHARED = 1, PLAYERS = 2, BACK = 3, POINTS = 4, WARPS = 5, STONES = 6, OPTIONS = 7;
    private static final int ROW = 32, PER_PAGE = 6;

    private static int tab = HOMES, sort = 0, mapFilter = 0; // remembered while the game runs
    private static boolean deathsOnly = false;

    private record Hit(int x, int y, int w, int h, Runnable press) {}

    /** A box over the menu: a question, an optional text field, optional choices, or a large picture. */
    private record Dialog(String title, boolean field, Consumer<String> ok, List<String> choices, Consumer<Integer> pick, Look photo) {}

    /** A picture opened large: where it was taken, and how to get there (null if the menu can't take you). */
    private record Look(Photos.Spot spot, Runnable travel) {}

    private String hoverTip;
    private boolean draggingBar;
    private int page, editRank = -1;
    private final java.util.Map<String, Integer> pending = new java.util.LinkedHashMap<>();

    private final List<Hit> hits = new ArrayList<>();
    private Dialog dialog;
    private EditBox search, entry;
    private int left, top, w, h, scroll, maxScroll, listTop, listBottom, mouseX, mouseY;
    private boolean clipping;
    private List<MapPoints.Point> points = List.of();
    private int pointAge = 100;

    TravelScreen() {
        super(Component.literal("Travel"));
    }

    @Override
    protected void init() {
        w = Math.min(440, width - 8);
        h = Math.min(290, height - 8);
        left = (width - w) / 2;
        top = (height - h) / 2;
        String old = search == null ? "" : search.getValue();
        search = new EditBox(font, left + 16, top + 68, 130, 14, Component.literal("Search"));
        search.setHint(Component.literal("Search"));
        search.setMaxLength(32);
        search.setValue(old);
        search.setResponder(s -> scroll = 0);
        entry = new EditBox(font, left + w / 2 - 90, top + h / 2 - 8, 180, 16, Component.literal("Name"));
        entry.setMaxLength(32);
        addWidget(search);
        addWidget(entry);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        if (tab == POINTS && ++pointAge >= 20) {
            pointAge = 0;
            points = MapPoints.list();
        }
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && dialog == null && maxScroll > 0 && event.x() >= left + w - 14 && event.x() < left + w - 6
                && event.y() >= listTop && event.y() < listBottom) {
            draggingBar = true;
            dragBar(event.y());
            return true;
        }
        if (event.button() == 0) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit hit = hits.get(i);
                if (event.x() >= hit.x && event.x() < hit.x + hit.w && event.y() >= hit.y && event.y() < hit.y + hit.h) {
                    minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1F));
                    hit.press.run();
                    return true;
                }
            }
        }
        EditBox box = dialog != null ? (dialog.field ? entry : null) : searchShown() ? search : null;
        if (box != null && box.mouseClicked(event, doubleClick)) {
            setFocused(box);
            return true;
        }
        setFocused(null);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingBar) {
            dragBar(event.y());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingBar = false;
        return super.mouseReleased(event);
    }

    private int thumbHeight() {
        int view = listBottom - listTop;
        return Math.max(14, view * view / Math.max(1, view + maxScroll));
    }

    private void dragBar(double y) {
        int free = Math.max(1, listBottom - listTop - thumbHeight());
        scroll = (int) Math.max(0, Math.min(maxScroll, (y - listTop - thumbHeight() / 2.0) / free * maxScroll));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (dialog != null) {
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
                closeDialog();
                return true;
            }
            if (dialog.field && (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)) {
                confirm();
                return true;
            }
        } else if (getFocused() != search && !TravelClient.REQUESTS.isEmpty()) {
            if (TravelClient.ACCEPT.matches(event)) {
                TravelClient.answer(TravelClient.REQUESTS.getFirst(), true);
                return true;
            }
            if (!TravelClient.DENY.isUnbound() && TravelClient.DENY.matches(event)) {
                TravelClient.answer(TravelClient.REQUESTS.getFirst(), false);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dialog == null) scroll = Math.max(0, Math.min(maxScroll, scroll - (int) (dy * 20)));
        return true;
    }

    private boolean searchShown() {
        return tab == HOMES || tab == POINTS;
    }

    // ---------------------------------------------------------------- dialogs

    private void ask(String title, String value, Consumer<String> ok) {
        page = 0;
        dialog = new Dialog(title, value != null, ok, null, null, null);
        if (value != null) {
            entry.setValue(value);
            setFocused(entry);
        }
    }

    private void closeDialog() {
        dialog = null;
        setFocused(null);
    }

    private void confirm() {
        Dialog d = dialog;
        String value = entry.getValue().strip();
        if (d == null || (d.field && value.isEmpty())) return;
        closeDialog();
        d.ok.accept(value);
    }

    // ---------------------------------------------------------------- travel helpers

    /** Teleports from the menu: photograph where we are if there is no picture yet (for the Back tab), close, then go. */
    private void go(Runnable travel) {
        onClose();
        BlockPos p = minecraft.player.blockPosition();
        String here = Photos.key(myDim(), p.getX(), p.getY(), p.getZ());
        if (Photos.get(here) == null && minecraft.player.isAlive()) Photos.capture(here, travel);
        else travel.run();
    }

    private void goCommand(String command) {
        go(() -> TravelClient.command(command));
    }

    private void goAction(JsonObject action) {
        go(() -> TravelClient.send(action));
    }

    private String myDim() {
        return minecraft.level.dimension().identifier().toString();
    }

    private void sync() {
        TravelClient.send(TravelClient.action("sync"));
    }

    private static JsonObject at(String name, String dim, int x, int y, int z) {
        JsonObject o = TravelClient.action(name);
        o.addProperty("d", dim);
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        return o;
    }

    private static JsonObject at(String name, JsonObject place) {
        return at(name, str(place, "d"), num(place, "x"), num(place, "y"), num(place, "z"));
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) ? o.get(key).getAsString() : "";
    }

    private static int num(JsonObject o, String key) {
        return o.has(key) ? o.get(key).getAsInt() : 0;
    }

    private static boolean flag(JsonObject o, String key) {
        return o.has(key) && o.get(key).getAsBoolean();
    }

    private static List<JsonObject> list(String key) {
        List<JsonObject> out = new ArrayList<>();
        JsonArray a = TravelClient.state.getAsJsonArray(key);
        if (a != null) a.forEach(e -> out.add(e.getAsJsonObject()));
        return out;
    }

    private static List<JsonObject> homes() {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : TravelClient.homes) out.add(e.getAsJsonObject());
        return out;
    }

    private static String dimName(String dim) {
        return switch (dim) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> dim.substring(dim.indexOf(':') + 1).replace('_', ' ');
        };
    }

    private static int dimColor(String dim) {
        return switch (dim) {
            case "minecraft:overworld" -> 0xFF3A7A3A;
            case "minecraft:the_nether" -> 0xFF8A3A3A;
            case "minecraft:the_end" -> 0xFF6A3A9A;
            default -> 0xFF3A6A8A;
        };
    }

    /** Bright versions of the row border colours, readable on the dark rows. */
    private static int dimText(String dim) {
        return switch (dim) {
            case "minecraft:overworld" -> 0xFF7BE07B;
            case "minecraft:the_nether" -> 0xFFFF8080;
            case "minecraft:the_end" -> 0xFFD9A6FF;
            default -> 0xFF7CC7FF;
        };
    }

    private double distance(String dim, int x, int y, int z) {
        if (!dim.equals(myDim())) return Double.MAX_VALUE;
        return Math.sqrt(minecraft.player.distanceToSqr(x + 0.5, y, z + 0.5));
    }

    private String distanceText(String dim, int x, int y, int z) {
        double d = distance(dim, x, y, z);
        return d == Double.MAX_VALUE ? "other dimension" : String.format(Locale.ROOT, "%,d m", Math.round(d));
    }

    private static String ago(long then) {
        long now = TravelClient.state.has("now") ? TravelClient.state.get("now").getAsLong() : System.currentTimeMillis();
        long minutes = Math.max(0, now - then) / 60000;
        return minutes < 1 ? "just now" : minutes < 60 ? minutes + " min ago" : minutes < 1440 ? minutes / 60 + " h ago" : minutes / 1440 + " d ago";
    }

    private boolean matches(String name) {
        return name.toLowerCase(Locale.ROOT).contains(search.getValue().toLowerCase(Locale.ROOT));
    }

    // ---------------------------------------------------------------- drawing helpers

    private String fit(String s, int width) {
        if (font.width(s) <= width) return s;
        return font.plainSubstrByWidth(s, Math.max(0, width - font.width("..."))) + "...";
    }

    private void text(GuiGraphicsExtractor g, String s, int x, int y, int color) {
        g.text(font, s, x, y, color, false);
    }

    private void hit(int x, int y, int width, int height, Runnable press) {
        if (clipping) {
            int y2 = Math.min(y + height, listBottom);
            y = Math.max(y, listTop);
            height = y2 - y;
            if (height <= 0) return;
        }
        hits.add(new Hit(x, y, width, height, press));
    }

    private boolean over(int x, int y, int width, int height) {
        return dialogDrawing == (dialog != null) && mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height
                && (!clipping || (mouseY >= listTop && mouseY < listBottom));
    }

    private boolean dialogDrawing;

    private void button(GuiGraphicsExtractor g, int x, int y, int width, String label, int color, Runnable press) {
        g.fill(x, y, x + width, y + 13, OUTLINE);
        g.fill(x + 1, y + 1, x + width - 1, y + 12, over(x, y, width, 13) ? lighten(color) : color);
        text(g, label, x + (width - font.width(label)) / 2, y + 3, 0xFFFFFFFF);
        if (press != null) hit(x, y, width, 13, press);
    }

    private static int lighten(int color) {
        int r = Math.min(255, ((color >> 16) & 255) + 22), gr = Math.min(255, ((color >> 8) & 255) + 22), b = Math.min(255, (color & 255) + 22);
        return 0xFF000000 | r << 16 | gr << 8 | b;
    }

    private int width(String label) {
        return font.width(label) + 8;
    }

    /** Square choices, like the Monitor's. Returns the x after the last one. */
    private int radios(GuiGraphicsExtractor g, int x, int y, String[] labels, int selected, Consumer<Integer> pick) {
        for (int i = 0; i < labels.length; i++) {
            int index = i, tw = font.width(labels[i]) + 11;
            g.fill(x, y, x + 8, y + 8, OUTLINE);
            if (selected == i) g.fill(x + 2, y + 2, x + 6, y + 6, ACCENT);
            text(g, labels[i], x + 11, y, TEXT);
            hit(x, y - 2, tw, 12, () -> {
                scroll = 0;
                pick.accept(index);
            });
            x += tw + 7;
        }
        return x;
    }

    private void frame(GuiGraphicsExtractor g, int x, int y, int width, int height, int fill, int border) {
        g.fill(x, y, x + width, y + height, border);
        g.fill(x + 1, y + 1, x + width - 1, y + height - 1, fill);
    }

    private void row(GuiGraphicsExtractor g, int y, int height, int border) {
        frame(g, left + 14, y, w - 28, height - 2, STRIP, border);
    }

    private void picture(GuiGraphicsExtractor g, int x, int y, JsonObject place, int reach, Runnable travel) {
        Identifier photo = Photos.get(Photos.key(place));
        if (photo != null) {
            g.blit(photo, x, y, x + 46, y + 26, 0F, 1F, 0F, 1F);
        } else {
            frame(g, x, y, 46, 26, 0xFF151517, 0xFF6A6A78);
            g.fill(x + 17, y + 7, x + 29, y + 19, dimColor(str(place, "d")));
        }
        Photos.Spot spot = new Photos.Spot(str(place, "d"), num(place, "x"), num(place, "y"), num(place, "z"), reach, 3, null, null);
        String name = place.has("n") ? str(place, "n") : "This spot";
        hit(x, y, 46, 26, () -> dialog = new Dialog(name, false, null, null, null, new Look(spot, travel)));
    }

    /** A name cut to fit; hovering a cut one shows all of it. */
    private int name(GuiGraphicsExtractor g, String full, int x, int y, int space, int color) {
        String cut = fit(full, space);
        text(g, cut, x, y, color);
        if (!cut.equals(full) && over(x, y - 1, space, 10)) hoverTip = full;
        return font.width(cut);
    }

    /** Name plus two detail lines, cut to the space left of the buttons. */
    private void describe(GuiGraphicsExtractor g, int x, int y, int space, String name, String extra, String dim, int px, int py, int pz) {
        int used = name(g, name, x, y + 3, space, 0xFFFFFFFF);
        if (!extra.isEmpty() && space - used > 30) text(g, fit(extra, space - used - 5), x + used + 5, y + 3, MUTED);
        text(g, fit(dimName(dim) + " · " + distanceText(dim, px, py, pz), space), x, y + 12, dimText(dim));
        text(g, fit(px + " " + py + " " + pz, space), x, y + 21, MUTED);
    }

    private void describe(GuiGraphicsExtractor g, int x, int y, int space, String name, String extra, JsonObject place) {
        describe(g, x, y, space, name, extra, str(place, "d"), num(place, "x"), num(place, "y"), num(place, "z"));
    }

    private void star(GuiGraphicsExtractor g, int x, int y, String key) {
        text(g, "★", x, y + 11, TravelClient.pinned(key) ? GOLD : 0xFF66666D);
        hit(x - 2, y + 6, 12, 18, () -> TravelClient.togglePin(key));
    }

    // ---------------------------------------------------------------- draw

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        mouseX = mx;
        mouseY = my;
        hits.clear();
        hoverTip = null;
        dialogDrawing = false;
        if (minecraft.player == null || minecraft.level == null) return;

        frame(g, left, top, w, h, PANEL, OUTLINE);
        text(g, "Travel", left + 10, top + 7, HEAD);
        button(g, left + w - 46, top + 4, 38, "Done", BUTTON, this::onClose);
        // Key bindings for this menu and the request answers are under "Evo Tweaks: Travel".
        button(g, left + w - 50 - width("Keys"), top + 4, width("Keys"), "Keys", BUTTON,
                () -> minecraft.setScreen(new KeyBindsScreen(this, minecraft.options)));

        frame(g, left + 8, top + 21, w - 16, 14, STRIP, ACCENT);
        BlockPos me = minecraft.player.blockPosition();
        int online = list("players").size();
        String friends = online + (online == 1 ? " friend online" : " friends online");
        text(g, fit("You: " + dimName(myDim()) + " at " + me.getX() + " " + me.getY() + " " + me.getZ(), w - 40 - font.width(friends)), left + 13, top + 24, GREEN);
        text(g, friends, left + w - 13 - font.width(friends), top + 24, 0xFFAAAAAA);

        int x = left + 8;
        g.fill(left + 8, top + 52, left + w - 8, top + 53, FIELD);
        String[] labels = TABS.clone();
        int waiting = list("shared").size();
        if (waiting > 0) labels[SHARED] = "Shared " + waiting;
        if (online > 0) labels[PLAYERS] = "Players " + online;
        int total = 0;
        for (String label : labels) total += font.width(label);
        if (total > w - 16 - 6 * labels.length) { // small window or wide font: shorter names so all eight fit
            labels[POINTS] = "Points";
            labels[STONES] = "Stones";
            total = 0;
            for (String label : labels) total += font.width(label);
        }
        int pad = Math.max(4, Math.min(12, (w - 16 - total - 2 * (labels.length - 1)) / labels.length));
        for (int i = 0; i < labels.length; i++) {
            int index = i, tw = font.width(labels[i]) + pad;
            boolean on = tab == i;
            frame(g, x, top + (on ? 39 : 40), tw, on ? 15 : 13, on ? PANEL : BUTTON, OUTLINE);
            if (on) g.fill(x + 1, top + 52, x + tw - 1, top + 54, PANEL);
            text(g, labels[i], x + pad / 2, top + 43, on ? HEAD : TEXT);
            hit(x, top + 39, tw, 15, () -> {
                tab = index;
                scroll = 0;
                pointAge = 100;
                setFocused(null);
            });
            x += tw + 2;
        }

        int boxTop = top + 60, boxBottom = top + h - 34;
        g.outline(left + 8, boxTop, w - 16, boxBottom - boxTop, FIELD);
        g.fill(left + 14, boxTop, left + 20 + font.width(BOX[tab]), boxTop + 1, PANEL);
        text(g, BOX[tab], left + 17, boxTop - 3, TEXT);

        listTop = boxTop + toolbar(g, boxTop + 8);
        listBottom = boxBottom - 7;
        clipping = true;
        g.enableScissor(left + 9, listTop, left + w - 9, listBottom);
        int end = switch (tab) {
            case HOMES -> homeRows(g, listTop - scroll);
            case SHARED -> sharedRows(g, listTop - scroll);
            case PLAYERS -> playerRows(g, listTop - scroll);
            case BACK -> backRows(g, listTop - scroll);
            case POINTS -> pointRows(g, listTop - scroll);
            case WARPS -> warpRows(g, listTop - scroll);
            case STONES -> stoneRows(g, listTop - scroll);
            default -> optionRows(g, listTop - scroll);
        };
        g.disableScissor();
        clipping = false;
        maxScroll = Math.max(0, end + scroll - listBottom);
        scroll = Math.min(scroll, maxScroll);
        if (maxScroll > 0) scrollBar(g, boxBottom);

        footer(g, boxBottom + 4);
        if (!TravelClient.REQUESTS.isEmpty()) requestPopup(g);
        if (dialog != null) drawDialog(g, mx, my, partialTick);
        if (hoverTip != null) tip(g, hoverTip);
    }

    private void scrollBar(GuiGraphicsExtractor g, int boxBottom) {
        int x = left + w - 13;
        frame(g, x, listTop, 5, listBottom - listTop, STRIP, FIELD);
        int thumb = thumbHeight(), at = listTop + (int) ((listBottom - listTop - thumb) * (scroll / (float) maxScroll));
        g.fill(x, at, x + 5, at + thumb, ACCENT);
        if (scroll >= maxScroll - 2) return;
        int rows = (maxScroll - scroll + ROW - 1) / ROW;
        String more = "\u25BC " + (tab == OPTIONS ? "more below" : rows + " more below");
        int mw = font.width(more), mx = left + (w - mw) / 2;
        g.fill(mx - 4, boxBottom - 5, mx + mw + 4, boxBottom + 3, PANEL);
        text(g, more, mx, boxBottom - 4, 0xFFD9A6FF);
    }

    private void tip(GuiGraphicsExtractor g, String full) {
        var lines = font.split(Component.literal(full), 200);
        int tw = lines.stream().mapToInt(font::width).max().orElse(0) + 8, th = lines.size() * 10 + 6;
        int x = Math.max(2, Math.min(mouseX + 8, width - tw - 2)), y = Math.max(2, Math.min(mouseY + 10, height - th - 2));
        g.nextStratum();
        frame(g, x, y, tw, th, 0xF0100016, 0xFF2D0A63);
        for (int i = 0; i < lines.size(); i++) g.text(font, lines.get(i), x + 4, y + 4 + i * 10, 0xFFFFFFFF, false);
    }

    /** Search box, choices and tab-wide buttons. Returns the height used inside the box. */
    private int toolbar(GuiGraphicsExtractor g, int y) {
        if (searchShown()) {
            search.setPosition(left + 15, y);
            search.extractRenderState(g, mouseX, mouseY, 0);
        }
        int x = left + 153;
        switch (tab) {
            case HOMES -> {
                radios(g, x, y + 3, new String[]{"Pinned", "Near", "A-Z"}, sort, i -> sort = i);
                button(g, left + w - 14 - width("+ Set home"), y, width("+ Set home"), "+ Set home", GO, () -> ask("Name for a new home here", "", name -> {
                    String n = name.toLowerCase(Locale.ROOT);
                    if (homes().stream().anyMatch(o -> str(o, "n").equals(n))) {
                        ask("\"" + n + "\" exists. Use Set here to move it.", null, v -> {});
                        return;
                    }
                    BlockPos p = minecraft.player.blockPosition();
                    String key = Photos.key(myDim(), p.getX(), p.getY(), p.getZ());
                    TravelClient.command("sethome " + n);
                    Photos.capture(key, null);
                    sync();
                }));
                int max = num(TravelClient.state, "maxHomes");
                text(g, homes().size() + (max >= 0 ? " / " + max : "") + " homes", left + 15, y + 17, MUTED);
                return 36;
            }
            case POINTS -> {
                radios(g, x, y + 3, new String[]{"Both", "JourneyMap", "FTB map"}, mapFilter, i -> mapFilter = i);
                return 27;
            }
            case BACK -> {
                text(g, list("backs").size() + " saved, newest first", left + 15, y + 2, MUTED);
                radios(g, left + w - 130, y + 2, new String[]{"All", "Deaths only"}, deathsOnly ? 1 : 0, i -> deathsOnly = i == 1);
                return 22;
            }
            case WARPS -> {
                if (!flag(TravelClient.state, "canSetWarp")) return 6;
                button(g, left + 15, y, width("+ New warp here"), "+ New warp here", GO, () -> ask("Name for a new server warp here", "", name -> {
                    TravelClient.command("setwarp " + name.toLowerCase(Locale.ROOT));
                    sync();
                }));
                return 26;
            }
            default -> {
                return 8;
            }
        }
    }

    private int empty(GuiGraphicsExtractor g, int y, String message) {
        text(g, fit(message, w - 36), left + 18, y + 4, MUTED);
        return y + 16;
    }

    private int homeRows(GuiGraphicsExtractor g, int y) {
        List<JsonObject> homes = homes();
        homes.removeIf(o -> !matches(str(o, "n")));
        Comparator<JsonObject> byName = Comparator.comparing(o -> str(o, "n"));
        homes.sort(sort == 1 ? Comparator.comparingDouble(o -> distance(str(o, "d"), num(o, "x"), num(o, "y"), num(o, "z")))
                : sort == 2 ? byName : Comparator.<JsonObject, Boolean>comparing(o -> !TravelClient.pinned("home|" + str(o, "n"))).thenComparing(byName));
        if (homes.isEmpty()) return empty(g, y, search.getValue().isEmpty() ? "No homes yet." : "No homes match.");
        for (JsonObject home : homes) {
            String name = str(home, "n");
            row(g, y, 32, dimColor(str(home, "d")));
            star(g, left + 19, y, "home|" + name);
            picture(g, left + 31, y + 2, home, 1, () -> goCommand("home " + name));
            int bx = left + w - 18;
            bx -= 13;
            button(g, bx, y + 9, 13, "x", BAD, () -> ask("Delete home \"" + name + "\"?", null, v -> {
                TravelClient.command("delhome " + name);
                sync();
            }));
            bx -= width("Set here") + 3;
            button(g, bx, y + 9, width("Set here"), "Set here", BUTTON, () -> ask("Move \"" + name + "\" to where you stand?", null, v -> {
                BlockPos p = minecraft.player.blockPosition();
                String key = Photos.key(myDim(), p.getX(), p.getY(), p.getZ());
                TravelClient.command("sethome " + name);
                Photos.capture(key, null);
                sync();
            }));
            bx -= width("Rename") + 3;
            button(g, bx, y + 9, width("Rename"), "Rename", BUTTON, () -> ask("Rename \"" + name + "\"", name, to -> {
                JsonObject a = TravelClient.action("rename");
                a.addProperty("home", name);
                a.addProperty("name", to);
                if (TravelClient.pinned("home|" + name)) TravelClient.togglePin("home|" + to.toLowerCase(Locale.ROOT));
                TravelClient.send(a);
            }));
            bx -= width("Share") + 3;
            button(g, bx, y + 9, width("Share"), "Share", BUTTON, () -> share(home));
            bx -= 27;
            button(g, bx, y + 9, 24, "Go", GO, () -> goCommand("home " + name));
            describe(g, left + 82, y, bx - left - 86, name, "", home);
            y += 32;
        }
        return y;
    }

    private void share(JsonObject home) {
        List<JsonObject> friends = new ArrayList<>(list("players"));
        int online = friends.size();
        friends.addAll(list("offline"));
        if (friends.isEmpty()) {
            ask("Nobody to share with yet.", null, v -> {});
            return;
        }
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < friends.size(); i++) labels.add(str(friends.get(i), "n") + (i < online ? "" : " (offline: waits for them)"));
        String picture = Photos.get(Photos.key(home)) != null ? ", with photo" : ", no photo yet";
        choose("Share \"" + str(home, "n") + "\"" + picture, labels, i -> sendShare(home, str(friends.get(i), "uuid")));
    }

    private void sendShare(JsonObject home, String friend) {
        JsonObject a = TravelClient.action("share");
        a.addProperty("home", str(home, "n"));
        a.addProperty("to", friend);
        int upload = Photos.upload(Photos.key(home)); // the pieces go first, then the share that names them
        if (upload >= 0) a.addProperty("up", upload);
        TravelClient.send(a);
    }

    private void choose(String title, List<String> choices, Consumer<Integer> pick) {
        page = 0;
        dialog = new Dialog(title, false, null, choices, pick, null);
    }

    private int sharedRows(GuiGraphicsExtractor g, int y) {
        List<JsonObject> shared = list("shared");
        if (shared.isEmpty()) return empty(g, y, "Nothing shared with you right now.");
        for (JsonObject o : shared.reversed()) {
            row(g, y, 32, dimColor(str(o, "d")));
            picture(g, left + 18, y + 2, o, 2, () -> goAction(shareAction("shareTp", o)));
            int bx = left + w - 18 - width("Dismiss");
            button(g, bx, y + 9, width("Dismiss"), "Dismiss", BUTTON, () -> TravelClient.send(shareAction("shareDrop", o)));
            bx -= width("Save") + 3;
            button(g, bx, y + 9, width("Save"), "Save", BUTTON, () -> ask("Save as home with what name?", str(o, "n"), name -> {
                JsonObject a = shareAction("shareSave", o);
                a.addProperty("name", name);
                TravelClient.send(a);
            }));
            bx -= 27;
            button(g, bx, y + 9, 24, "Go", GO, () -> goAction(shareAction("shareTp", o)));
            describe(g, left + 70, y, bx - left - 74, str(o, "n"), "from " + str(o, "from") + " · " + ago(o.get("time").getAsLong()) + (flag(o, "photo") ? " · photo" : ""), o);
            y += 32;
        }
        return y;
    }

    private static JsonObject shareAction(String name, JsonObject share) {
        JsonObject a = TravelClient.action(name);
        a.addProperty("id", num(share, "id"));
        return a;
    }

    private int playerRows(GuiGraphicsExtractor g, int y) {
        List<JsonObject> players = list("players");
        List<JsonObject> offline = list("offline");
        if (players.isEmpty() && offline.isEmpty()) return empty(g, y, "Nobody else has played here yet.");
        for (JsonObject o : players) {
            String name = str(o, "n");
            row(g, y, 32, dimColor(str(o, "d")));
            var info = minecraft.getConnection().getPlayerInfo(UUID.fromString(str(o, "uuid")));
            if (info != null) PlayerFaceExtractor.extractRenderState(g, info.getSkin(), left + 19, y + 5, 20);
            int bx = left + w - 18;
            if (flag(TravelClient.state, "canTp")) {
                bx -= width("TP now");
                button(g, bx, y + 9, width("TP now"), "TP now", NOW, () -> goCommand("tp " + name));
                bx -= 3;
            }
            bx -= width("Bring here");
            button(g, bx, y + 9, width("Bring here"), "Bring here", BUTTON, () -> TravelClient.command("tpahere " + name));
            bx -= width("Go to them") + 3;
            button(g, bx, y + 9, width("Go to them"), "Go to them", GO, () -> {
                onClose();
                TravelClient.command("tpa " + name);
            });
            int space = bx - left - 48;
            int px = num(o, "x"), py = num(o, "y"), pz = num(o, "z");
            String dim = str(o, "d");
            name(g, name, left + 44, y + 3, space, 0xFFFFFFFF);
            health(g, left + 44, y + 12, space, o.get("hp").getAsFloat(), o.get("max").getAsFloat(), o.get("abs").getAsFloat());
            text(g, fit(dimName(dim) + " · " + distanceText(dim, px, py, pz) + " · " + px + " " + py + " " + pz, space), left + 44, y + 21, MUTED);
            y += 32;
        }
        for (JsonObject o : offline) {
            String name = str(o, "n");
            row(g, y, ROW, FIELD);
            g.fill(left + 19, y + 5, left + 39, y + 25, 0xFF55555F);
            int bx = left + w - 18 - width("Share a home");
            button(g, bx, y + 9, width("Share a home"), "Share a home", BUTTON, () -> shareWith(o));
            long seen = o.get("seen").getAsLong();
            name(g, name, left + 44, y + 7, bx - left - 48, TEXT);
            text(g, fit("offline " + (seen > 0 ? "· last seen " + ago(seen) : ""), bx - left - 48), left + 44, y + 18, MUTED);
            y += ROW;
        }
        return y;
    }

    /** From an offline friend's row: pick which home to leave for them. */
    private void shareWith(JsonObject friend) {
        List<JsonObject> mine = homes();
        if (mine.isEmpty()) {
            ask("You have no homes to share.", null, v -> {});
            return;
        }
        mine.sort(Comparator.<JsonObject, Boolean>comparing(o -> !TravelClient.pinned("home|" + str(o, "n"))).thenComparing(o -> str(o, "n")));
        choose("Share a home with " + str(friend, "n"), mine.stream().map(o -> str(o, "n")).toList(),
                i -> sendShare(mine.get(i), str(friend, "uuid")));
    }

    /** Hearts up to 20 max health; more (modded) is a bar with numbers. */
    private void health(GuiGraphicsExtractor g, int x, int y, int space, float hp, float max, float absorption) {
        int hpUp = (int) Math.ceil(hp), maxUp = (int) Math.ceil(max);
        if (maxUp <= 20) {
            for (int i = 0; i < (maxUp + 1) / 2; i++) {
                text(g, "❤", x, y, 0xFF66666D);
                int filled = hpUp - i * 2;
                if (filled > 0) {
                    g.enableScissor(x, Math.max(y, listTop), x + (filled == 1 ? 4 : 8), Math.min(y + 9, listBottom));
                    text(g, "❤", x, y, 0xFFFF5C5C);
                    g.disableScissor();
                }
                x += 7;
            }
        } else {
            g.fill(x, y + 1, x + 60, y + 8, OUTLINE);
            g.fill(x + 1, y + 2, x + 1 + (int) (58 * Math.min(1, hp / max)), y + 7, 0xFFE04040);
            x += 63;
        }
        String numbers = " " + hpUp + " / " + maxUp;
        text(g, numbers, x, y, TEXT);
        x += font.width(numbers) + 5;
        if (absorption > 0) {
            String extra = "+" + (int) Math.ceil(absorption);
            text(g, extra, x, y, GOLD);
            x += font.width(extra) + 5;
        }
        if (hp <= 8 && hp < max) text(g, "low!", x, y, RED);
    }

    private int backRows(GuiGraphicsExtractor g, int y) {
        List<JsonObject> backs = list("backs");
        if (deathsOnly) backs.removeIf(o -> !flag(o, "death"));
        if (backs.isEmpty()) return empty(g, y, deathsOnly ? "No deaths in the list." : "No places yet. Teleport somewhere first.");
        for (JsonObject o : backs) {
            boolean death = flag(o, "death");
            String why = o.has("why") ? str(o, "why") : "Older spot";
            row(g, y, 32, death ? RED : dimColor(str(o, "d")));
            picture(g, left + 18, y + 2, o, 2, () -> goAction(at("backTp", o)));
            int bx = left + w - 18 - width("Go here");
            button(g, bx, y + 9, width("Go here"), "Go here", GO, () -> goAction(at("backTp", o)));
            describe(g, left + 70, y, bx - left - 74, why, o.has("time") ? ago(o.get("time").getAsLong()) : "time unknown", o);
            y += 32;
        }
        return y;
    }

    private int pointRows(GuiGraphicsExtractor g, int y) {
        List<MapPoints.Point> shown = new ArrayList<>(points);
        shown.removeIf(p -> (mapFilter == 1 && !p.journeyMap()) || (mapFilter == 2 && p.journeyMap()) || !matches(p.name()));
        shown.sort(Comparator.<MapPoints.Point, Boolean>comparing(p -> !TravelClient.pinned(pointPin(p))).thenComparing(p -> p.name().toLowerCase(Locale.ROOT)));
        if (shown.isEmpty()) return empty(g, y, "No waypoints to show.");
        boolean canTp = flag(TravelClient.state, "canTp");
        for (MapPoints.Point p : shown) {
            row(g, y, 32, dimColor(p.dim()));
            star(g, left + 19, y, pointPin(p));
            JsonObject place = at("point", p.dim(), p.x(), p.y(), p.z());
            place.addProperty("n", p.name());
            picture(g, left + 31, y + 2, place, 2, canTp ? () -> goAction(at("pointTp", p.dim(), p.x(), p.y(), p.z())) : null);
            g.fill(left + 32, y + 3, left + 39, y + 10, OUTLINE);
            g.fill(left + 33, y + 4, left + 38, y + 9, p.color()); // the waypoint's own colour, in the corner
            int bx = left + w - 18;
            if (canTp) {
                bx -= width("Save as home");
                button(g, bx, y + 9, width("Save as home"), "Save as home", BUTTON, () -> ask("Save as home with what name?",
                        p.name().length() > 32 ? p.name().substring(0, 32) : p.name(), name -> {
                            JsonObject a = at("pointHome", p.dim(), p.x(), p.y(), p.z());
                            a.addProperty("name", name);
                            TravelClient.send(a);
                        }));
                bx -= 27;
                button(g, bx, y + 9, 24, "Go", GO, () -> goAction(at("pointTp", p.dim(), p.x(), p.y(), p.z())));
            }
            describe(g, left + 82, y, bx - left - 86, p.name(), (p.journeyMap() ? "JourneyMap" : "FTB map") + (p.death() ? " · death" : ""),
                    p.dim(), p.x(), p.y(), p.z());
            y += 32;
        }
        return y;
    }

    private static String pointPin(MapPoints.Point p) {
        return "wp|" + p.dim() + "|" + p.x() + "|" + p.y() + "|" + p.z();
    }

    private int warpRows(GuiGraphicsExtractor g, int y) {
        List<JsonObject> warps = list("warps");
        if (warps.isEmpty()) return empty(g, y, "No warps yet.");
        for (JsonObject o : warps) {
            String name = str(o, "n");
            row(g, y, 32, dimColor(str(o, "d")));
            picture(g, left + 18, y + 2, o, 1, () -> goCommand("warp " + name));
            int bx = left + w - 18;
            if (flag(TravelClient.state, "canDelWarp")) {
                bx -= 13;
                button(g, bx, y + 9, 13, "x", BAD, () -> ask("Delete warp \"" + name + "\" for EVERYONE?", null, v -> {
                    TravelClient.command("delwarp " + name);
                    sync();
                }));
                bx -= 3;
            }
            bx -= width("Warp");
            button(g, bx, y + 9, width("Warp"), "Warp", GO, () -> goCommand("warp " + name));
            describe(g, left + 70, y, bx - left - 74, name, "", o);
            y += 32;
        }
        return y;
    }

    private int stoneRows(GuiGraphicsExtractor g, int y) {
        List<JsonObject> stones = list("waystones");
        if (stones.isEmpty()) return empty(g, y, "No activated waystones.");
        for (JsonObject o : stones) {
            row(g, y, 32, dimColor(str(o, "d")));
            Runnable travel = () -> {
                JsonObject a = TravelClient.action("stoneTp");
                a.addProperty("uid", str(o, "uid"));
                goAction(a);
            };
            picture(g, left + 18, y + 2, o, 3, travel);
            int bx = left + w - 18 - 24;
            button(g, bx, y + 9, 24, "Go", GO, travel);
            describe(g, left + 70, y, bx - left - 74, str(o, "n"), "", o);
            y += 32;
        }
        return y;
    }

    // ---------------------------------------------------------------- options: limits in force, ranks, keys

    private int optionRows(GuiGraphicsExtractor g, int y) {
        int x = left + 16;
        JsonObject options = TravelClient.state.getAsJsonObject("options");
        List<String> ranks = new ArrayList<>();
        if (options != null && options.has("ranks")) options.getAsJsonArray("ranks").forEach(e -> ranks.add(e.getAsString()));
        boolean allowed = flag(TravelClient.state, "canEditRanks"), edit = allowed && !ranks.isEmpty();
        if (editRank < 0 || editRank >= ranks.size()) editRank = Math.max(0, ranks.indexOf("member"));

        if (edit) {
            text(g, "Change for:", x, y + 3, MUTED);
            int rx = x + font.width("Change for:") + 8;
            for (int i = 0; i < ranks.size() && i < 4; i++) {
                int index = i;
                String label = fit(ranks.get(i), 52);
                int tw = font.width(label) + 11;
                g.fill(rx, y + 3, rx + 8, y + 11, OUTLINE);
                if (editRank == i) g.fill(rx + 2, y + 5, rx + 6, y + 9, ACCENT);
                text(g, label, rx + 11, y + 3, TEXT);
                hit(rx, y + 1, tw, 12, () -> editRank = index);
                rx += tw + 6;
            }
            if (!pending.isEmpty()) {
                String apply = "Apply " + pending.size();
                button(g, left + w - 18 - width(apply), y, width(apply), apply, GO, () -> applyChanges(ranks.get(editRank)));
                button(g, left + w - 21 - width(apply) - width("Undo"), y, width("Undo"), "Undo", BUTTON, pending::clear);
            }
        } else {
            text(g, allowed ? "FTB Ranks not found: values can't be changed here." : "Only ops can change these.", x, y + 3, MUTED);
        }
        y += 18;

        if (options == null || !options.has("limits")) {
            y = empty(g, y, "The server could not read the limits (see its log).");
        } else {
            text(g, "Limit", x, y, MUTED);
            text(g, "You use", left + 130, y, MUTED);
            text(g, "Allowed", left + 185, y, MUTED);
            text(g, "Set by", left + 280, y, MUTED);
            y += 11;
            for (var element : options.getAsJsonArray("limits")) {
                JsonObject o = element.getAsJsonObject();
                text(g, fit(str(o, "label"), 108), x, y + 3, TEXT);
                text(g, String.valueOf(num(o, "used")), left + 130, y + 3, TEXT);
                value(g, left + 185, y, str(o, "node"), num(o, "value"), edit);
                setBy(g, y, o, "rank", str(o, "node"), null, null, edit);
                y += 15;
            }
            y += 6;
            text(g, "Command", x, y, MUTED);
            text(g, "Cooldown s", left + 100, y, MUTED);
            text(g, "Delay s", left + 170, y, MUTED);
            text(g, "For you", left + 228, y, MUTED);
            text(g, "Set by", left + 280, y, MUTED);
            y += 11;
            for (var element : options.getAsJsonArray("commands")) {
                JsonObject o = element.getAsJsonObject();
                text(g, "/" + str(o, "n"), x, y + 3, TEXT);
                value(g, left + 100, y, str(o, "cooldownNode"), num(o, "cooldown"), edit);
                value(g, left + 170, y, str(o, "warmupNode"), num(o, "warmup"), edit);
                int wait = num(o, "wait");
                text(g, wait > 0 ? wait + " s" : "ready", left + 228, y + 3, wait > 0 ? GOLD : GREEN);
                setBy(g, y, o, "cooldownRank", str(o, "cooldownNode"), "warmupRank", str(o, "warmupNode"), edit);
                y += 15;
            }
        }

        y += 8;
        text(g, "Keys", x, y, MUTED);
        y += 11;
        y = keyLine(g, y, "Open Travel menu", TravelClient.OPEN);
        y = keyLine(g, y, "Accept request", TravelClient.ACCEPT);
        y = keyLine(g, y, "Deny request", TravelClient.DENY);
        button(g, x, y + 2, width("Change keys"), "Change keys", BUTTON, () -> minecraft.setScreen(new KeyBindsScreen(this, minecraft.options)));
        text(g, fit("Under \"Evo Tweaks: Travel\". N is used by JourneyMap.", w - 40 - width("Change keys")), x + width("Change keys") + 6, y + 5, MUTED);
        return y + 20;
    }

    private int keyLine(GuiGraphicsExtractor g, int y, String label, net.minecraft.client.KeyMapping key) {
        text(g, label, left + 16, y, TEXT);
        text(g, key.isUnbound() ? "not set" : key.getTranslatedKeyMessage().getString(), left + 130, y, key.isUnbound() ? MUTED : GREEN);
        return y + 11;
    }

    /** A number; ops click it to type a new one, which waits for Apply. */
    private void value(GuiGraphicsExtractor g, int x, int y, String node, int current, boolean edit) {
        Integer changed = pending.get(node);
        String shown = String.valueOf(changed != null ? changed : current);
        if (!edit) {
            text(g, shown, x, y + 3, TEXT);
            return;
        }
        frame(g, x, y, 46, 13, over(x, y, 46, 13) ? 0xFF1E1630 : STRIP, changed != null ? GOLD : FIELD);
        text(g, shown, x + 4, y + 3, changed != null ? GOLD : TEXT);
        hit(x, y, 46, 13, () -> ask("New value for " + node, shown, typed -> {
            try {
                int number = Integer.parseInt(typed);
                if (number < 0 || number > 604800) throw new NumberFormatException();
                if (number == current) pending.remove(node);
                else pending.put(node, number);
            } catch (NumberFormatException e) {
                ask("Type a whole number from 0 to 604800.", null, v -> {});
            }
        }));
    }

    private void setBy(GuiGraphicsExtractor g, int y, JsonObject o, String rankKey, String node, String otherKey, String otherNode, boolean edit) {
        String rank = str(o, rankKey), other = otherKey == null ? "" : str(o, otherKey);
        String shown = !rank.isEmpty() ? rank : other;
        if (shown.isEmpty()) {
            text(g, "config", left + 280, y + 3, MUTED);
            return;
        }
        int bx = left + w - 18 - width("Reset");
        name(g, "rank " + shown, left + 280, y + 3, (edit ? bx - 4 : left + w - 18) - left - 280, GOLD);
        if (!edit) return;
        List<String> commands = new ArrayList<>();
        if (!rank.isEmpty()) commands.add("ftbranks node remove " + rank + " " + node);
        if (!other.isEmpty()) commands.add("ftbranks node remove " + other + " " + otherNode);
        button(g, bx, y, width("Reset"), "Reset", BUTTON, () -> ask("Remove the rank setting for " + node + "?", null, v -> {
            commands.forEach(TravelClient::command);
            sync();
        }));
    }

    private void applyChanges(String rank) {
        String question = "Apply " + pending.size() + " change(s) to rank " + rank + "?";
        for (var entry : pending.entrySet()) {
            if (entry.getKey().endsWith("home.max") && entry.getValue() < homes().size()) {
                question = "Fewer than your " + homes().size() + " homes. Apply to " + rank + " anyway?";
            }
        }
        ask(question, null, v -> {
            // Run as you, so FTB Ranks itself decides whether you may.
            pending.forEach((node, number) -> TravelClient.command("ftbranks node add " + rank + " " + node + " " + number));
            pending.clear();
            sync();
        });
    }

    private void footer(GuiGraphicsExtractor g, int y) {
        int x = left + 8;
        button(g, x, y, width("Spawn"), "Spawn", BUTTON, () -> goCommand("spawn"));
        x += width("Spawn") + 4;
        button(g, x, y, width("Back"), "Back", BUTTON, () -> goCommand("back"));
        x += width("Back") + 4;
        button(g, x, y, width("Random"), "Random", BUTTON, () -> ask("Teleport to a random spot in the wild?", null, v -> goCommand("rtp")));
        x += width("Random") + 8;
        JsonObject death = TravelClient.state.getAsJsonObject("death");
        if (death != null) {
            int bx = left + w - 8 - width("Go to death");
            button(g, bx, y, width("Go to death"), "Go to death", BUTTON, () -> goAction(TravelClient.action("deathTp")));
            String where = "Died: " + dimName(str(death, "d")) + " " + num(death, "x") + " " + num(death, "y") + " " + num(death, "z")
                    + " · " + ago(death.get("time").getAsLong());
            String cut = fit(where, bx - x - 5);
            text(g, cut, bx - 5 - font.width(cut), y + 3, MUTED);
        }
        text(g, fit(HINT[tab], w - 20), left + 10, y + 18, MUTED);
    }

    private void requestPopup(GuiGraphicsExtractor g) {
        TravelClient.Request r = TravelClient.REQUESTS.getFirst();
        String line = r.text() + " (" + r.secondsLeft() + " s)";
        int pw = Math.max(font.width(line) + 14, 130);
        int x = width - pw - 4, y = 4;
        g.nextStratum();
        frame(g, x, y, pw, 34, PANEL, ACCENT);
        text(g, line, x + 7, y + 5, HEAD);
        button(g, x + 7, y + 17, 52, "Accept", GO, () -> TravelClient.answer(r, true));
        button(g, x + 63, y + 17, 40, "Deny", BAD, () -> TravelClient.answer(r, false));
    }

    private void drawDialog(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        Dialog d = dialog;
        hits.clear(); // nothing behind the box can be clicked
        dialogDrawing = true;
        g.nextStratum();
        g.fill(0, 0, width, height, 0xB0000000);
        int dw, dh;
        int pages = d.choices == null ? 1 : Math.max(1, (d.choices.size() + PER_PAGE - 1) / PER_PAGE);
        if (d.photo != null) {
            dw = Math.min(width - 20, 336);
            dh = (dw - 16) * 9 / 16 + 44;
        } else {
            dw = Math.max(220, Math.min(width - 20, font.width(d.title) + 24));
            dh = d.choices != null ? 44 + 16 * Math.min(PER_PAGE, d.choices.size()) : d.field ? 70 : 52;
        }
        int x = (width - dw) / 2, y = (height - dh) / 2;
        if (d.field) y = entry.getY() - 24;
        frame(g, x, y, dw, dh, PANEL, ACCENT);
        name(g, d.title, x + 10, y + 8, dw - 20, HEAD);
        if (d.photo != null) {
            Photos.Spot spot = d.photo.spot();
            String key = Photos.key(spot.dim(), spot.x(), spot.y(), spot.z());
            Identifier photo = Photos.get(key);
            int ih = (dw - 16) * 9 / 16;
            if (photo != null) g.blit(photo, x + 8, y + 20, x + dw - 8, y + 20 + ih, 0F, 1F, 0F, 1F);
            else {
                frame(g, x + 8, y + 20, dw - 16, ih, STRIP, FIELD);
                text(g, "No photo yet", x + (dw - font.width("No photo yet")) / 2, y + 16 + ih / 2, MUTED);
            }
            button(g, x + dw - 56, y + dh - 18, 48, "Close", BUTTON, this::closeDialog);
            if (spot.near(myDim(), minecraft.player.blockPosition())) {
                button(g, x + 8, y + dh - 18, width("Retake now"), "Retake now", GO, () -> {
                    closeDialog();
                    Photos.capture(key, null);
                });
            } else if (d.photo.travel() != null) {
                String label = photo != null ? "Go and retake" : "Go and take one";
                button(g, x + 8, y + dh - 18, width(label), label, GO, () -> {
                    closeDialog();
                    Photos.expect(spot); // taken about two seconds after arriving
                    d.photo.travel().run();
                });
            } else text(g, "Stand there to take it", x + 10, y + dh - 15, MUTED);
        } else if (d.choices != null) {
            int first = Math.min(page, pages - 1) * PER_PAGE;
            for (int i = first; i < Math.min(first + PER_PAGE, d.choices.size()); i++) {
                int index = i, by = y + 22 + 16 * (i - first);
                String label = fit(d.choices.get(i), dw - 28);
                button(g, x + 10, by, dw - 20, label, GO, () -> {
                    closeDialog();
                    d.pick.accept(index);
                });
                if (!label.equals(d.choices.get(i)) && over(x + 10, by, dw - 20, 13)) hoverTip = d.choices.get(i);
            }
            button(g, x + 10, y + dh - 18, 48, "Cancel", BUTTON, this::closeDialog);
            if (pages > 1) {
                String more = "More (" + (Math.min(page, pages - 1) + 1) + "/" + pages + ")";
                button(g, x + dw - 10 - width(more), y + dh - 18, width(more), more, BUTTON, () -> page = (page + 1) % pages);
            }
        } else {
            if (d.field) entry.extractRenderState(g, mx, my, partialTick);
            button(g, x + 10, y + dh - 18, 48, "OK", GO, this::confirm);
            button(g, x + 62, y + dh - 18, 48, "Cancel", BUTTON, this::closeDialog);
        }
    }
}
