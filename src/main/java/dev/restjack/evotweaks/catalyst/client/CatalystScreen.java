package dev.restjack.evotweaks.catalyst.client;

import com.brandon3055.brandonscore.BCConfig;
import com.brandon3055.brandonscore.client.BCGuiTextures;
import com.brandon3055.brandonscore.client.gui.GuiToolkit;
import com.brandon3055.brandonscore.client.gui.GuiToolkit.Palette;
import com.brandon3055.brandonscore.client.gui.modular.ModularGui;
import com.brandon3055.brandonscore.client.gui.modular.ModularGuiScreen;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiButton;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiElement;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiList;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiManipulable;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiRectangle;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiText;
import com.brandon3055.brandonscore.client.gui.modular.elements.GuiTexture;
import com.brandon3055.brandonscore.client.gui.modular.lib.BackgroundRender;
import com.brandon3055.brandonscore.client.gui.modular.lib.Constraints;
import com.brandon3055.brandonscore.client.gui.modular.lib.GuiProvider;
import com.brandon3055.brandonscore.client.gui.modular.lib.GuiRender;
import com.brandon3055.brandonscore.client.gui.modular.lib.geometry.Align;
import com.brandon3055.brandonscore.client.gui.modular.lib.geometry.Axis;
import com.brandon3055.brandonscore.client.gui.modular.lib.geometry.Direction;
import com.brandon3055.brandonscore.client.gui.modular.lib.geometry.GuiParent;
import com.brandon3055.brandonscore.client.gui.modular.sprite.Material;
import com.brandon3055.brandonscore.client.gui.modulargui.templates.ButtonRow;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.restjack.evotweaks.catalyst.CatalystLogic;
import dev.restjack.evotweaks.catalyst.CatalystTile;
import dev.restjack.evotweaks.fieldcrystal.FieldLogic;
import dev.restjack.evotweaks.fieldcrystal.client.FieldCrystalClient;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static com.brandon3055.brandonscore.client.gui.modular.lib.geometry.Constraint.*;
import static com.brandon3055.brandonscore.client.gui.modular.lib.geometry.GeoParam.*;

/**
 * Crystal Catalyst screen, Brandon's Core modular GUI like the Field Crystal and Fusion Conductor: theme + info top
 * right, DE energy bar (whole network), four view buttons (Graph, Crystals, Machines, Alerts), a toggle column
 * (world overlay, units, only problems, redstone mode), a totals box and a status box that shows the selected crystal.
 * State is the snapshot JSON from CatalystNet, asked for once a second while open. 312 x 236 like the Field Crystal.
 */
final class CatalystScreen extends ModularGuiScreen {
    private final View view;
    private int poll;

    CatalystScreen(BlockPos pos) {
        this(new View(pos));
    }

    private CatalystScreen(View view) {
        super(view);
        this.view = view;
        getModularGui().setGuiTitle(Component.translatable("block.evotweaks.crystal_catalyst"));
    }

    @Override
    public void tick() {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !(mc.level.getBlockEntity(view.pos) instanceof CatalystTile)
                || mc.player.distanceToSqr(view.pos.getCenter()) > 15 * 15) {
            onClose();
            return;
        }
        super.tick();
        if (++poll >= 20) {
            poll = 0;
            CatalystClient.send(view.pos, "get");
        }
    }

    void receive(BlockPos pos, JsonObject msg) {
        if (pos.equals(view.pos)) view.receive(msg);
    }

    // ====================================================================================================== the GUI

    private static final class View implements GuiProvider {
        private static final GuiToolkit TOOLKIT = new GuiToolkit("screen.evotweaks.crystal_catalyst");
        private static final int W = 312, H = 236, ROW = 11;
        private static final String[] TABS = {"graph", "nodes", "machines", "alerts"};
        private static final int LIST_BG = 0xFF1A1A1A, LIST_EDGE = 0xFF555555, TEXT = 0xFFD0D0D0, DIM = 0xFF8A8A8A,
                GOOD = 0xFF5FD38A, LOW = 0xFFE3B341, BAD = 0xFFE0585A, GREY = 0xFF777777, LINK = 0xFF2F9E4F, DASH = 0xFFC8FFD2;
        private static final int[] TIER = {0xFF3A7DFF, 0xFF9B4DFF, 0xFFFF8A2A, 0xFFD0202A};
        /** Remembered for the session. */
        private static int tab;
        private static boolean perSecond, problemsOnly;

        private final BlockPos pos;
        private JsonObject s;
        private boolean loaded;
        private int selected = -1;
        private List<CatalystLogic.Alert> alerts = List.of();
        private Set<Integer> problemNodes = Set.of();
        private CatalystLogic.Totals totals = new CatalystLogic.Totals(0, 0, 0, 0);
        private int[] columns = new int[0];
        private GuiList<Integer> list;
        private Component flash;
        private long flashUntil;

        View(BlockPos pos) {
            this.pos = pos;
            JsonObject cached = CatalystClient.LATEST.get(pos);
            s = cached != null ? cached : empty();
            if (cached != null) digest();
        }

        private static JsonObject empty() {
            JsonObject o = new JsonObject();
            o.add("n", new JsonArray());
            o.add("l", new JsonArray());
            o.add("mach", new JsonArray());
            o.addProperty("rs", 0);
            return o;
        }

        // -------------------------------------------------------------------------------------- build

        @Override
        public GuiElement<?> createRootElement(ModularGui gui) {
            GuiManipulable root = new GuiManipulable(gui).addMoveHandle(3).enableCursors(true);
            GuiTexture bg = new GuiTexture(root.getContentElement(), BCGuiTextures.themedGetter("background_dynamic")).dynamicTexture();
            Constraints.bind(bg, root.getContentElement());
            return root;
        }

        @Override
        public void buildGui(ModularGui gui) {
            gui.initStandardGui(W, H);
            GuiElement<?> root = gui.getRoot();
            TOOLKIT.createHeading(root, gui.getGuiTitle(), true);

            ButtonRow buttons = ButtonRow.topRightInside(root, Direction.DOWN, 3, 3).setSpacing(1);
            buttons.addButton(TOOLKIT::createThemeButton);
            buttons.addButton(e -> TOOLKIT.createIconButton(e, 12, BCGuiTextures.getter("info_panel")).setTooltip(this::infoTip));

            // Energy bar: the whole network (core + every crystal buffer)
            var bar = TOOLKIT.createEnergyBar(root, null);
            bar.bar().setEnergy(() -> totals.stored()).setCapacity(() -> Math.max(1L, totals.capacity()));
            place(bar.container(), root, 5, 16, 14, 148);

            // View buttons
            for (int i = 0; i < TABS.length; i++) {
                int t = i;
                GuiButton b = toggle(root, TABS[t], () -> setTab(t), () -> tab == t);
                b.setTooltip(() -> List.of(TOOLKIT.translate("tab." + TABS[t]), TOOLKIT.translate("tab." + TABS[t] + ".info").withStyle(ChatFormatting.GRAY)));
                place(b, root, 24 + i * 18, 16, 16, 16);
            }
            place(new GuiText(root, this::tabLine).setTextColour(Palette.BG::text).setShadow(false).setAlignment(Align.LEFT).setTrim(true),
                    root, 98, 20, 180, 9);

            // Toggle column
            int tx = W - 21;
            place(toggle(root, "overlay", this::toggleOverlay, () -> CatalystClient.overlayOn(pos))
                    .setTooltip(() -> tip("overlay", CatalystClient.overlayOn(pos))), root, tx, 36, 16, 16);
            GuiButton unit = TOOLKIT.createFlat3DButton(root, null).onPress(this::toggleUnits)
                    .setTooltip(() -> List.of(TOOLKIT.translate("toggle.unit"), Component.literal(perSecond ? "OP/s" : "OP/t").withStyle(ChatFormatting.GOLD),
                            TOOLKIT.translate("toggle.unit.info").withStyle(ChatFormatting.GRAY)));
            Constraints.bind(new GuiTexture(unit, icon(() -> perSecond ? "unit_s" : "unit_t")), unit);
            place(unit, root, tx, 54, 16, 16);
            place(toggle(root, "problems", this::toggleProblems, () -> problemsOnly)
                    .setTooltip(() -> tip("problems", problemsOnly)), root, tx, 72, 16, 16);
            GuiButton red = TOOLKIT.createFlat3DButton(root, null).setTooltip(this::redTip)
                    .onPress(() -> cycleRedstone(1), GuiButton.LEFT_CLICK).onPress(() -> cycleRedstone(-1), GuiButton.RIGHT_CLICK);
            Constraints.bind(new GuiTexture(red, icon(() -> "red_" + red())), red);
            place(red, root, tx, 90, 16, 16);

            // Main panel: graph or list
            GuiRectangle frame = new GuiRectangle(root).rectangle(LIST_BG, LIST_EDGE);
            place(frame, root, 24, 36, W - 24 - 24 - 13, 128);
            Graph graph = new Graph(frame);
            Constraints.bind(graph, frame, 1);
            graph.setEnabled(() -> tab == 0);
            list = new GuiList<Integer>(frame).setDisplayBuilder((parent, key) -> new Row(parent, key)).setItemSpacing(0);
            Constraints.bind(list, frame, 1);
            list.setEnabled(() -> tab != 0);
            new GuiText(frame, this::emptyLine).setTextColour(DIM).setShadow(false)
                    .setEnabled(() -> tab != 0 && list.getList().isEmpty())
                    .constrain(LEFT, match(frame.get(LEFT))).constrain(RIGHT, match(frame.get(RIGHT)))
                    .constrain(TOP, relative(frame.get(TOP), 6)).constrain(HEIGHT, literal(9));
            var scroll = TOOLKIT.vanillaScrollBar(root, Axis.Y);
            scroll.container().constrain(TOP, match(frame.get(TOP))).constrain(BOTTOM, match(frame.get(BOTTOM)))
                    .constrain(LEFT, relative(frame.get(RIGHT), 1)).constrain(WIDTH, literal(10));
            scroll.container().setEnabled(() -> tab != 0);
            scroll.slider().setSliderState(list.scrollState()).setScrollableElement(list);

            // Totals
            GuiRectangle tot = TOOLKIT.shadedBorder(root).fill(Palette.Slot::fill);
            place(tot, root, 24, 167, W - 29, 23);
            place(new GuiText(tot, this::totalsLine1).setTextColour(Palette.Slot::text).setShadow(false).setAlignment(Align.LEFT).setTrim(true),
                    tot, 3, 3, W - 35, 9);
            place(new GuiText(tot, this::totalsLine2).setTextColour(Palette.Slot::text).setShadow(false).setAlignment(Align.LEFT).setTrim(true),
                    tot, 3, 12, W - 35, 9);

            // Status box: flash, or the selected crystal, or the summary
            GuiRectangle status = new GuiRectangle(root).shadedRect(Palette.SubItem::accentLight, Palette.SubItem::accentDark, Palette.SubItem::fill);
            place(status, root, 5, 193, W - 10, 38);
            for (int i = 0; i < 3; i++) {
                int line = i;
                place(new GuiText(status, () -> statusLine(line)).setTextColour(Palette.SubItem::text).setShadow(false)
                        .setAlignment(Align.LEFT).setTrim(true), status, 3, 3 + i * 11, W - 16, 9);
            }

            CatalystClient.send(pos, "get");
            refreshList();
        }

        private static <E extends GuiElement<?>> E place(E e, GuiElement<?> parent, double x, double y, double w, double h) {
            e.constrain(LEFT, relative(parent.get(LEFT), x)).constrain(TOP, relative(parent.get(TOP), y))
                    .constrain(WIDTH, literal(w)).constrain(HEIGHT, literal(h));
            return e;
        }

        /** 16 px toggle like the Conductor's: green with the icon when on; dimmed icon plus a red corner when off. */
        private GuiButton toggle(GuiElement<?> parent, String icon, Runnable press, Supplier<Boolean> state) {
            GuiButton button = TOOLKIT.createFlat3DButton(parent, null).onPress(press).setToggleMode(state);
            new GuiRectangle(button).fill(0xB040C040).setEnabled(state)
                    .constrain(LEFT, relative(button.get(LEFT), 1)).constrain(TOP, relative(button.get(TOP), 1))
                    .constrain(RIGHT, relative(button.get(RIGHT), -1)).constrain(BOTTOM, relative(button.get(BOTTOM), -1));
            Constraints.bind(new GuiTexture(button, icon(() -> icon)), button);
            new GuiRectangle(button).fill(0x90202020).setEnabled(() -> !state.get())
                    .constrain(LEFT, relative(button.get(LEFT), 1)).constrain(TOP, relative(button.get(TOP), 1))
                    .constrain(RIGHT, relative(button.get(RIGHT), -1)).constrain(BOTTOM, relative(button.get(BOTTOM), -1));
            new GuiRectangle(button).fill(0xFFD03030).setEnabled(() -> !state.get())
                    .constrain(RIGHT, relative(button.get(RIGHT), -1)).constrain(BOTTOM, relative(button.get(BOTTOM), -1))
                    .constrain(WIDTH, literal(4)).constrain(HEIGHT, literal(4));
            return button;
        }

        private static Supplier<Material> icon(Supplier<String> name) {
            return () -> FieldCrystalClient.TEX.get("catalyst/" + name.get());
        }

        // -------------------------------------------------------------------------------------- state

        void receive(JsonObject msg) {
            s = msg;
            loaded = true;
            digest();
            if (selected >= CatalystLogic.nodes(s).size()) selected = -1;
            refreshList();
        }

        private void digest() {
            alerts = CatalystLogic.alerts(s);
            totals = CatalystLogic.totals(s);
            columns = CatalystLogic.columns(s);
            Set<Integer> p = new HashSet<>();
            for (var a : alerts) if (a.severity() >= CatalystLogic.WARN || a.key().equals("unloaded")) p.add(a.node());
            problemNodes = p;
        }

        private void refreshList() {
            if (list == null) return;
            List<Integer> keys = new ArrayList<>();
            if (tab == 1) {
                JsonArray nodes = CatalystLogic.nodes(s);
                for (int i = 0; i < nodes.size(); i++) {
                    String k = CatalystLogic.kind(nodes.get(i).getAsJsonObject());
                    if (k.equals(CatalystLogic.OTHER)) continue;
                    if (problemsOnly && !problemNodes.contains(i)) continue;
                    keys.add(i);
                }
            } else if (tab == 2) {
                JsonArray m = CatalystLogic.machines(s);
                for (int i = 0; i < m.size(); i++) {
                    if (problemsOnly && m.get(i).getAsJsonObject().get("s").getAsInt() == CatalystLogic.OK) continue;
                    keys.add(i);
                }
            } else if (tab == 3) {
                for (int i = 0; i < alerts.size(); i++) keys.add(i);
            }
            if (!keys.equals(list.getList())) {
                list.getList().clear();
                list.getList().addAll(keys);
                list.markDirty();
            }
        }

        private void say(String key, Object... args) {
            flash = TOOLKIT.translate("msg." + key, args);
            flashUntil = System.currentTimeMillis() + 2000;
        }

        private void click() {
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1F));
        }

        private void setTab(int t) {
            tab = t;
            say("tab", TOOLKIT.translate("tab." + TABS[t]));
            refreshList();
        }

        private void toggleOverlay() {
            boolean on = CatalystClient.toggleOverlay(pos);
            say(on ? "overlay_on" : "overlay_off");
        }

        private void toggleUnits() {
            perSecond = !perSecond;
            say("unit", perSecond ? "OP/s" : "OP/t");
        }

        private void toggleProblems() {
            problemsOnly = !problemsOnly;
            say(problemsOnly ? "problems_on" : "problems_off");
            refreshList();
        }

        private int red() {
            return s.has("rs") ? Math.floorMod(s.get("rs").getAsInt(), CatalystLogic.RS_MODES) : 0;
        }

        private void cycleRedstone(int d) {
            int v = Math.floorMod(red() + d, CatalystLogic.RS_MODES);
            s.addProperty("rs", v);
            say("red_" + v, CatalystLogic.LOW_PERCENT);
            JsonObject m = new JsonObject();
            m.addProperty("a", "red");
            m.addProperty("d", d);
            CatalystClient.send(pos, m);
        }

        private void select(int node) {
            selected = node;
        }

        // -------------------------------------------------------------------------------------- text

        private static ChatFormatting good(boolean on) {
            return on ? (BCConfig.darkMode ? ChatFormatting.GREEN : ChatFormatting.DARK_GREEN)
                    : (BCConfig.darkMode ? ChatFormatting.RED : ChatFormatting.DARK_RED);
        }

        private List<Component> tip(String key, boolean on) {
            return List.of(TOOLKIT.translate("toggle." + key),
                    TOOLKIT.translate(on ? "on" : "off").withStyle(good(on)),
                    TOOLKIT.translate("toggle." + key + ".info").withStyle(ChatFormatting.GRAY));
        }

        private List<Component> redTip() {
            return List.of(TOOLKIT.translate("toggle.red"),
                    TOOLKIT.translate("toggle.red." + red(), CatalystLogic.LOW_PERCENT).withStyle(ChatFormatting.GOLD),
                    TOOLKIT.translate("toggle.red.info").withStyle(ChatFormatting.GRAY));
        }

        private List<Component> infoTip() {
            return List.of(Component.translatable("block.evotweaks.crystal_catalyst"),
                    Component.translatable("tooltip.evotweaks.crystal_catalyst.what").withStyle(ChatFormatting.GRAY),
                    Component.translatable("tooltip.evotweaks.crystal_catalyst.use").withStyle(ChatFormatting.GRAY),
                    TOOLKIT.translate("info.flow").withStyle(ChatFormatting.GRAY),
                    TOOLKIT.translate("info.comparator").withStyle(ChatFormatting.GRAY));
        }

        private Component tabLine() {
            int n = (int) CatalystLogic.nodes(s).asList().stream().filter(e -> !CatalystLogic.kind(e.getAsJsonObject()).equals(CatalystLogic.CAT)).count();
            return TOOLKIT.translate("tab." + TABS[tab]).append(Component.literal("  ")).append(
                    TOOLKIT.translate("tab.count", n, CatalystLogic.machines(s).size()).withStyle(ChatFormatting.GRAY));
        }

        private Component emptyLine() {
            if (!loaded) return TOOLKIT.translate("loading");
            return TOOLKIT.translate(tab == 3 ? "empty.alerts" : problemsOnly ? "empty.problems" : "empty.list");
        }

        private String flow(long opt) {
            String sign = opt < 0 ? "-" : "";
            long v = Math.abs(opt) * (perSecond ? 20 : 1);
            return sign + FieldLogic.shortNumber(v) + (perSecond ? " OP/s" : " OP/t");
        }

        private static String amount(long op) {
            return FieldLogic.shortNumber(Math.max(0, op));
        }

        private static String duration(long seconds) {
            if (seconds < 0) return "-";
            long h = seconds / 3600, m = seconds % 3600 / 60;
            if (h > 99) return (h / 24) + " d";
            return h > 0 ? h + " h " + m + " min" : m + " min";
        }

        private Component totalsLine1() {
            if (!loaded) return TOOLKIT.translate("loading");
            return TOOLKIT.translate("tot.1", amount(totals.stored()), amount(totals.capacity()), (int) Math.round(totals.fill() * 100), flow(totals.in()));
        }

        private Component totalsLine2() {
            if (!loaded) return Component.empty();
            long net = totals.net();
            MutableComponent n = Component.literal((net > 0 ? "+" : "") + flow(net)).withStyle(good(net >= 0));
            String when = net == 0 ? "-" : duration(totals.secondsLeft());
            return TOOLKIT.translate("tot.2", flow(totals.out()), n, TOOLKIT.translate(net >= 0 ? "tot.full" : "tot.empty"), when);
        }

        private Component statusLine(int line) {
            if (flash != null && System.currentTimeMillis() < flashUntil) return line == 0 ? flash : Component.empty();
            if (!loaded) return line == 0 ? TOOLKIT.translate("loading") : Component.empty();
            JsonArray nodes = CatalystLogic.nodes(s);
            if (selected < 0 || selected >= nodes.size()) return summary(line);
            return nodeLine(selected, line);
        }

        private Component summary(int line) {
            JsonArray nodes = CatalystLogic.nodes(s);
            long warn = alerts.stream().filter(a -> a.severity() >= CatalystLogic.WARN).count();
            int linkCount = nodes.isEmpty() ? 0 : nodes.get(0).getAsJsonObject().has("links") ? nodes.get(0).getAsJsonObject().get("links").getAsInt() : 0;
            return switch (line) {
                case 0 -> linkCount == 0 ? TOOLKIT.translate("sum.no_link").withStyle(good(false))
                        : TOOLKIT.translate("sum.head", nodes.size() - 1, CatalystLogic.machines(s).size(), warn).withStyle(good(warn == 0));
                case 1 -> s.has("trunc") && s.get("trunc").getAsBoolean() ? TOOLKIT.translate("sum.trunc", s.get("cap").getAsInt())
                        : TOOLKIT.translate("sum.hint");
                default -> TOOLKIT.translate("sum.red", TOOLKIT.translate("toggle.red." + red(), CatalystLogic.LOW_PERCENT),
                        s.has("cmp") ? s.get("cmp").getAsInt() : 0);
            };
        }

        private Component nodeLine(int i, int line) {
            JsonObject n = CatalystLogic.node(s, i);
            String k = CatalystLogic.kind(n);
            switch (line) {
                case 0: {
                    MutableComponent c = Component.literal(name(n)).withStyle(ChatFormatting.WHITE);
                    c.append(Component.literal("  " + CatalystLogic.pos(n)).withStyle(ChatFormatting.GRAY));
                    return c;
                }
                case 1: {
                    if (k.equals(CatalystLogic.UNLOADED)) return TOOLKIT.translate("node.unloaded");
                    if (k.equals(CatalystLogic.CAT)) return TOOLKIT.translate("node.cat");
                    MutableComponent c = TOOLKIT.translate("node.charge", (int) Math.round(CatalystLogic.fill(n) * 100),
                            amount(n.get("e").getAsLong()), amount(n.get("m").getAsLong()));
                    if (n.has("links")) c.append("  ").append(TOOLKIT.translate("node.links", n.get("links").getAsInt(), n.get("max").getAsInt(), n.get("range").getAsInt()));
                    return c;
                }
                default: {
                    if (k.equals(CatalystLogic.UNLOADED) || k.equals(CatalystLogic.CAT)) return Component.empty();
                    if (k.equals(CatalystLogic.CORE)) return TOOLKIT.translate("node.core", n.get("tier").getAsInt());
                    MutableComponent c = TOOLKIT.translate("node.flow", flow(CatalystLogic.linkIn(s, i)), flow(CatalystLogic.linkOut(s, i)));
                    if (k.equals(CatalystLogic.IO) && n.has("ext")) {
                        long ext = n.get("ext").getAsLong();
                        String on = n.has("on") ? I18n.get(n.get("on").getAsString()) : "?";
                        c.append("  ").append(TOOLKIT.translate(ext >= 0 ? "node.from_block" : "node.to_block", flow(Math.abs(ext)), on));
                    }
                    if (k.equals(CatalystLogic.FIELD)) c.append("  ").append(TOOLKIT.translate("node.field",
                            n.get("powered").getAsInt(), n.get("found").getAsInt(), n.get("limit").getAsInt(), flow(n.get("per").getAsLong())));
                    if (k.equals(CatalystLogic.WIRELESS)) {
                        long count = CatalystLogic.machines(s).asList().stream().filter(e -> e.getAsJsonObject().get("via").getAsInt() == i).count();
                        c.append("  ").append(TOOLKIT.translate("node.wireless", count));
                    }
                    return c;
                }
            }
        }

        private static String name(JsonObject n) {
            String k = CatalystLogic.kind(n);
            if (k.equals(CatalystLogic.UNLOADED)) return I18n.get("screen.evotweaks.crystal_catalyst.kind.unl");
            if (k.equals(CatalystLogic.CORE)) return I18n.get("screen.evotweaks.crystal_catalyst.kind.core");
            return n.has("name") ? I18n.get(n.get("name").getAsString()) : k;
        }

        private static String machineName(JsonObject m) {
            return m.has("k") ? I18n.get(m.get("k").getAsString()) : I18n.get("screen.evotweaks.crystal_catalyst.kind.unl");
        }

        private static int fillColour(double f) {
            return f < 0.2 ? BAD : f < 0.5 ? LOW : GOOD;
        }

        private static int nodeColour(JsonObject n) {
            String k = CatalystLogic.kind(n);
            if (k.equals(CatalystLogic.UNLOADED)) return GREY;
            if (k.equals(CatalystLogic.CORE)) return 0xFFFF8A2A;
            if (k.equals(CatalystLogic.CAT)) return GOOD;
            if (k.equals(CatalystLogic.FIELD)) return 0xFF2FD6C8;
            int t = n.has("tier") ? n.get("tier").getAsInt() : 0;
            return TIER[Math.max(0, Math.min(3, t))];
        }

        private static String fit(Font font, String text, int width) {
            if (font.width(text) <= width) return text;
            return font.plainSubstrByWidth(text, Math.max(0, width - font.width("..."))) + "...";
        }

        // -------------------------------------------------------------------------------------- graph view

        /**
         * Every crystal the walk reached, in columns by link distance from where power comes in. Line thickness = OP/t
         * on that link; a bright dot runs the way it flows. Small bar under each node = charge. Click to select.
         */
        private final class Graph extends GuiElement<Graph> implements BackgroundRender {
            private int hover = -1;

            Graph(@NotNull GuiParent<?> parent) {
                super(parent);
                setTooltip(this::tip);
                setTooltipDelay(5);
            }

            private double[][] layout() {
                JsonArray nodes = CatalystLogic.nodes(s);
                int n = nodes.size(), maxCol = 0;
                for (int c : columns) maxCol = Math.max(maxCol, c);
                int[] perCol = new int[maxCol + 1], seen = new int[maxCol + 1];
                for (int i = 0; i < n && i < columns.length; i++) perCol[columns[i]]++;
                double[][] xy = new double[n][];
                double padX = 14, padY = 10, w = xSize() - 2 * padX, h = ySize() - 2 * padY - 8;
                for (int i = 0; i < n && i < columns.length; i++) {
                    int c = columns[i];
                    double x = xMin() + padX + (maxCol == 0 ? w / 2 : w * c / maxCol);
                    double y = yMin() + padY + (perCol[c] == 1 ? h / 2 : h * seen[c] / (perCol[c] - 1));
                    seen[c]++;
                    xy[i] = new double[]{x, y};
                }
                return xy;
            }

            @Override
            public void renderBackground(GuiRender render, double mouseX, double mouseY, float partialTicks) {
                if (!loaded) return;
                JsonArray nodes = CatalystLogic.nodes(s);
                if (nodes.size() != columns.length) return;
                double[][] xy = layout();
                long max = 1;
                for (JsonElement e : s.getAsJsonArray("l")) max = Math.max(max, Math.abs(e.getAsJsonArray().get(2).getAsLong()));
                double time = (System.currentTimeMillis() % 100000) / 1000.0;

                if (s.has("fl")) for (JsonElement e : s.getAsJsonArray("fl")) {
                    JsonArray f = e.getAsJsonArray();
                    double[] a = xy[f.get(0).getAsInt()], b = xy[f.get(1).getAsInt()];
                    dashed(render, a[0], a[1], b[0], b[1], 0xFF8A8F96);
                }
                for (JsonElement e : s.getAsJsonArray("l")) {
                    JsonArray l = e.getAsJsonArray();
                    int a = l.get(0).getAsInt(), b = l.get(1).getAsInt();
                    long f = l.get(2).getAsLong();
                    double[] p = f >= 0 ? xy[a] : xy[b], q = f >= 0 ? xy[b] : xy[a];
                    boolean dim = problemsOnly && !problemNodes.contains(a) && !problemNodes.contains(b);
                    boolean unl = CatalystLogic.kind(nodes.get(a).getAsJsonObject()).equals(CatalystLogic.UNLOADED)
                            || CatalystLogic.kind(nodes.get(b).getAsJsonObject()).equals(CatalystLogic.UNLOADED);
                    double share = Math.sqrt(Math.abs(f) / (double) max);
                    int col = unl ? GREY : f == 0 ? 0xFF2A4A33 : LINK;
                    if (dim) col = (col & 0xFFFFFF) | 0x50000000;
                    if (unl) dashed(render, p[0], p[1], q[0], q[1], col);
                    else line(render, p[0], p[1], q[0], q[1], f == 0 ? 1 : 1 + 3 * share, col);
                    if (f != 0 && !unl && !dim) {
                        double u = (time * (0.3 + 1.2 * share)) % 1.0;
                        double x = p[0] + (q[0] - p[0]) * u, y = p[1] + (q[1] - p[1]) * u;
                        render.rect(x - 1.5, y - 1.5, 3, 3, DASH);
                    }
                }
                hover = -1;
                Font font = render.font();
                for (int i = 0; i < nodes.size(); i++) {
                    JsonObject n = nodes.get(i).getAsJsonObject();
                    String k = CatalystLogic.kind(n);
                    double x = xy[i][0], y = xy[i][1];
                    boolean dim = problemsOnly && !problemNodes.contains(i);
                    int size = k.equals(CatalystLogic.CORE) ? 9 : 7;
                    if (isMouseOver() && Math.abs(mouseX - x) <= 6 && Math.abs(mouseY - y) <= 6) hover = i;
                    int edge = nodeColour(n), fillC = k.equals(CatalystLogic.IO) ? (n.has("out") && n.get("out").getAsBoolean() ? 0xFFFFB347 : 0xFF4FA3FF) : 0xFF15171A;
                    if (dim) {
                        edge = (edge & 0xFFFFFF) | 0x60000000;
                        fillC = (fillC & 0xFFFFFF) | 0x60000000;
                    }
                    if (i == selected || i == hover) render.rect(x - size / 2.0 - 2, y - size / 2.0 - 2, size + 4, size + 4, 0xFFFFFFFF);
                    render.borderRect(x - size / 2.0, y - size / 2.0, size, size, 1.5, fillC, edge);
                    if (k.equals(CatalystLogic.WIRELESS)) render.rect(x - 1, y - 1, 2, 2, edge);
                    if (CatalystLogic.counts(n) && !dim) {
                        double f = CatalystLogic.fill(n);
                        render.rect(x - 6, y + size / 2.0 + 1.5, 12, 1.5, 0xFF333333);
                        render.rect(x - 6, y + size / 2.0 + 1.5, 12 * f, 1.5, fillColour(f));
                    }
                    int worst = -1;
                    for (var a : alerts) if (a.node() == i) worst = Math.max(worst, a.severity());
                    if (worst >= CatalystLogic.WARN && !dim) render.rect(x + size / 2.0, y - size / 2.0 - 2, 2.5, 2.5, worst == CatalystLogic.BAD ? BAD : LOW);
                }
                // names only when there is room (small networks); the tooltip and status box always have them
                if (nodes.size() <= 14) {
                    for (int i = 0; i < nodes.size(); i++) {
                        String label = fit(font, name(nodes.get(i).getAsJsonObject()), 56);
                        double x = xy[i][0] - font.width(label) / 2.0 * 0.75, y = xy[i][1] + 7;
                        render.pose().pushPose();
                        render.pose().translate(x, y, 0);
                        render.pose().scale(0.75F, 0.75F, 1F);
                        render.drawString(label, 0, 0, problemsOnly && !problemNodes.contains(i) ? 0x60D0D0D0 : TEXT, false);
                        render.pose().popPose();
                    }
                }
            }

            private List<Component> tip() {
                if (hover < 0 || !loaded) return List.of();
                List<Component> t = new ArrayList<>();
                for (int line = 0; line < 3; line++) {
                    Component c = nodeLine(hover, line);
                    if (!c.getString().isEmpty()) t.add(line == 0 ? c : c.copy().withStyle(ChatFormatting.GRAY));
                }
                for (var a : alerts) if (a.node() == hover) t.add(alertText(a));
                return t;
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                if (!isMouseOver() || button != 0 || !loaded) return false;
                select(hover);
                if (hover >= 0) say("selected", name(CatalystLogic.node(s, hover)));
                click();
                return true;
            }
        }

        /** A line drawn as small squares (BC's GuiRender has no line call). */
        private static void line(GuiRender render, double x1, double y1, double x2, double y2, double w, int col) {
            double dx = x2 - x1, dy = y2 - y1, len = Math.sqrt(dx * dx + dy * dy);
            int steps = (int) Math.max(1, len);
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                render.rect(x1 + dx * t - w / 2, y1 + dy * t - w / 2, w, w, col);
            }
        }

        private static void dashed(GuiRender render, double x1, double y1, double x2, double y2, int col) {
            double dx = x2 - x1, dy = y2 - y1, len = Math.sqrt(dx * dx + dy * dy);
            int steps = (int) Math.max(1, len);
            for (int i = 0; i <= steps; i++) {
                if ((i / 3) % 2 == 1) continue;
                double t = i / (double) steps;
                render.rect(x1 + dx * t - 0.5, y1 + dy * t - 0.5, 1, 1, col);
            }
        }

        private Component alertText(CatalystLogic.Alert a) {
            Object[] args = a.args().clone();
            for (int i = 0; i < args.length; i++) if (args[i] instanceof String str && str.contains(".")) args[i] = I18n.get(str);
            ChatFormatting f = a.severity() == CatalystLogic.BAD ? ChatFormatting.RED : a.severity() == CatalystLogic.WARN ? ChatFormatting.GOLD : ChatFormatting.GRAY;
            MutableComponent where = a.node() >= 0 ? Component.literal(name(CatalystLogic.node(s, a.node())) + ": ") : Component.empty();
            return where.append(TOOLKIT.translate("alert." + a.key(), args)).withStyle(f);
        }

        // -------------------------------------------------------------------------------------- list rows

        /** One row of the Crystals, Machines or Alerts view, drawn by hand. Click selects the crystal it belongs to. */
        private final class Row extends GuiElement<Row> implements BackgroundRender {
            private final int key;

            Row(@NotNull GuiParent<?> parent, int key) {
                super(parent);
                this.key = key;
                constrain(HEIGHT, literal(ROW));
                setTooltip(this::tip);
                setTooltipDelay(5);
            }

            private int node() {
                if (tab == 1) return key;
                if (tab == 2) {
                    JsonArray m = CatalystLogic.machines(s);
                    return key < m.size() ? m.get(key).getAsJsonObject().get("via").getAsInt() : -1;
                }
                return key < alerts.size() ? alerts.get(key).node() : -1;
            }

            private List<Component> tip() {
                if (!loaded) return List.of();
                if (tab == 3 && key < alerts.size()) return List.of(alertText(alerts.get(key)));
                if (tab == 2) {
                    JsonArray ms = CatalystLogic.machines(s);
                    if (key >= ms.size()) return List.of();
                    JsonObject m = ms.get(key).getAsJsonObject();
                    JsonArray p = m.getAsJsonArray("p");
                    return List.of(Component.literal(machineName(m)).withStyle(ChatFormatting.AQUA),
                            TOOLKIT.translate("tip.at", p.get(0).getAsInt() + " " + p.get(1).getAsInt() + " " + p.get(2).getAsInt()).withStyle(ChatFormatting.GRAY),
                            TOOLKIT.translate("tip.machine", flow(m.get("f").getAsLong()), flow(m.get("cap").getAsLong())).withStyle(ChatFormatting.GRAY),
                            TOOLKIT.translate("state." + m.get("s").getAsInt()).withStyle(ChatFormatting.GOLD));
                }
                int n = node();
                if (n < 0) return List.of();
                List<Component> t = new ArrayList<>();
                for (int line = 0; line < 3; line++) {
                    Component c = nodeLine(n, line);
                    if (!c.getString().isEmpty()) t.add(line == 0 ? c : c.copy().withStyle(ChatFormatting.GRAY));
                }
                return t;
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                if (!isMouseOver() || button != 0 || !loaded) return false;
                int n = node();
                select(n);
                if (n >= 0) say("selected", name(CatalystLogic.node(s, n)));
                click();
                return true;
            }

            @Override
            public void renderBackground(GuiRender render, double mouseX, double mouseY, float partialTicks) {
                if (!loaded) return;
                Font font = render.font();
                double x = xMin(), y = yMin(), w = xSize();
                if (isMouseOver()) render.rect(x, y, w, ySize(), 0x30FFFFFF);
                if (node() == selected && selected >= 0) render.rect(x, y, w, ySize(), 0x2040FF60);
                if (tab == 1) crystalRow(render, font, x, y, w);
                else if (tab == 2) machineRow(render, font, x, y, w);
                else alertRow(render, font, x, y, w);
            }

            private void crystalRow(GuiRender render, Font font, double x, double y, double w) {
                JsonArray nodes = CatalystLogic.nodes(s);
                if (key >= nodes.size()) return;
                JsonObject n = nodes.get(key).getAsJsonObject();
                render.rect(x + 2, y + 2, 6, 6, nodeColour(n));
                double outX = x + w - 3, inX = outX - 44, barX = inX - 44 - 40;
                render.drawString(fit(font, name(n), (int) (barX - x - 14)), x + 11, y + 2, TEXT, false);
                String k = CatalystLogic.kind(n);
                if (k.equals(CatalystLogic.UNLOADED) || k.equals(CatalystLogic.CAT)) {
                    String t = I18n.get("screen.evotweaks.crystal_catalyst." + (k.equals(CatalystLogic.CAT) ? "row.cat" : "row.unl"));
                    render.drawString(t, barX, y + 2, DIM, false);
                    return;
                }
                double f = CatalystLogic.fill(n);
                render.rect(barX, y + 4, 26, 3, 0xFF333333);
                render.rect(barX, y + 4, 26 * f, 3, fillColour(f));
                render.drawString((int) Math.round(f * 100) + "%", barX + 28, y + 2, TEXT, false);
                String in = shortFlow(CatalystLogic.linkIn(s, key)), out = shortFlow(CatalystLogic.linkOut(s, key));
                render.drawString(in, inX - font.width(in), y + 2, 0xFF7FE8DE, false);
                render.drawString(out, outX - font.width(out), y + 2, 0xFF7FE8DE, false);
            }

            private void machineRow(GuiRender render, Font font, double x, double y, double w) {
                JsonArray ms = CatalystLogic.machines(s);
                if (key >= ms.size()) return;
                JsonObject m = ms.get(key).getAsJsonObject();
                int st = m.get("s").getAsInt();
                String state = I18n.get("screen.evotweaks.crystal_catalyst.state." + st);
                int stCol = st == CatalystLogic.OK || st == CatalystLogic.FULL ? GOOD : st == CatalystLogic.CAPPED ? LOW : st == CatalystLogic.UNPOWERED ? BAD : DIM;
                double stX = x + w - 3 - 46, getsX = stX - 6, viaX = getsX - 44 - 66;
                render.drawString(fit(font, machineName(m), (int) (viaX - x - 6)), x + 3, y + 2, TEXT, false);
                render.drawString(fit(font, name(CatalystLogic.node(s, m.get("via").getAsInt())), 62), viaX, y + 2, DIM, false);
                String gets = shortFlow(m.get("f").getAsLong());
                render.drawString(gets, getsX - font.width(gets), y + 2, 0xFF7FE8DE, false);
                render.drawString(fit(font, state, 46), stX, y + 2, stCol, false);
            }

            private void alertRow(GuiRender render, Font font, double x, double y, double w) {
                if (key >= alerts.size()) return;
                CatalystLogic.Alert a = alerts.get(key);
                int col = a.severity() == CatalystLogic.BAD ? BAD : a.severity() == CatalystLogic.WARN ? LOW : GREY;
                render.rect(x + 2, y + 2, 6, 6, col);
                render.drawString(fit(font, alertText(a).getString(), (int) (w - 14)), x + 11, y + 2, TEXT, false);
            }

            private String shortFlow(long v) {
                return FieldLogic.shortNumber(Math.abs(v) * (perSecond ? 20 : 1));
            }
        }
    }
}
