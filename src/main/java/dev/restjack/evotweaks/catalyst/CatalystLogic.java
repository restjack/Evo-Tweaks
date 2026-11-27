package dev.restjack.evotweaks.catalyst;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Crystal Catalyst rules that read a network snapshot (the JSON {@link CatalystWalk} builds). No Minecraft or Draconic
 * types, so the server (redstone), the screen and the unit test all share one copy.
 * <p>
 * Snapshot shape: {@code n} = nodes ({@code k} kind, {@code p} [x,y,z], {@code tier}, {@code e} stored, {@code m} capacity,
 * {@code ext} OP/t this node takes in from outside the crystal links, + = into the network), {@code l} = links
 * [a, b, OP/t a to b] (negative = b to a), {@code fl} = block-face links [io, core], {@code mach} = machines
 * ({@code via} node, {@code f} OP/t, {@code s} status).
 */
public final class CatalystLogic {
    private CatalystLogic() {}

    public static final String CAT = "cat", RELAY = "relay", IO = "io", WIRELESS = "wireless", FIELD = "field", CORE = "core",
            UNLOADED = "unl", OTHER = "other";
    /** Machine states. */
    public static final int OK = 0, CAPPED = 1, UNPOWERED = 2, IDLE = 3, FULL = 4, UNLOADED_M = 5;
    /** Alert severities. */
    public static final int INFO = 0, WARN = 1, BAD = 2;
    /** Redstone modes: no signal, signal while total charge is under {@link #LOW_PERCENT}, signal while any warning. */
    public static final int RS_OFF = 0, RS_LOW = 1, RS_ALERT = 2, RS_MODES = 3;
    public static final int LOW_PERCENT = 20;
    /** A crystal at or under this fill counts as empty. */
    static final double EMPTY = 0.05;

    public record Alert(int severity, int node, String key, Object... args) {}

    public record Totals(long stored, long capacity, long in, long out) {
        public long net() {
            return in - out;
        }

        public double fill() {
            return capacity <= 0 ? 0 : (double) stored / capacity;
        }

        /** Seconds until full (net > 0) or empty (net < 0); -1 when nothing changes. */
        public long secondsLeft() {
            long n = net();
            if (n == 0) return -1;
            long left = n > 0 ? capacity - stored : stored;
            return Math.max(0, left / (Math.abs(n) * 20));
        }
    }

    // -------------------------------------------------------------------------------------- reading helpers

    public static JsonArray nodes(JsonObject s) {
        return s.has("n") ? s.getAsJsonArray("n") : new JsonArray();
    }

    public static JsonObject node(JsonObject s, int i) {
        return nodes(s).get(i).getAsJsonObject();
    }

    public static String kind(JsonObject node) {
        return node.get("k").getAsString();
    }

    private static long num(JsonObject o, String key) {
        return o.has(key) ? o.get(key).getAsLong() : 0;
    }

    /** True for nodes that hold a buffer worth counting (crystals and the core, not the Catalyst or unloaded ones). */
    public static boolean counts(JsonObject node) {
        String k = kind(node);
        return !k.equals(CAT) && !k.equals(UNLOADED) && !k.equals(OTHER) && num(node, "m") > 0;
    }

    public static double fill(JsonObject node) {
        long m = num(node, "m");
        return m <= 0 ? 0 : (double) num(node, "e") / m;
    }

    // -------------------------------------------------------------------------------------- numbers

    /**
     * Stored and capacity: every crystal buffer plus the core. In: what I/O crystals pull into the network. Out: what
     * machines take through Field and wireless crystals plus what output I/O crystals push into their block.
     */
    public static Totals totals(JsonObject s) {
        long stored = 0, cap = 0, in = 0, out = 0;
        for (JsonElement e : nodes(s)) {
            JsonObject n = e.getAsJsonObject();
            if (counts(n)) {
                stored += num(n, "e");
                cap += num(n, "m");
            }
            if (kind(n).equals(IO)) {
                long ext = num(n, "ext");
                if (ext > 0) in += ext;
                else out -= ext;
            }
        }
        for (JsonElement e : machines(s)) out += num(e.getAsJsonObject(), "f");
        return new Totals(stored, cap, in, out);
    }

    public static JsonArray machines(JsonObject s) {
        return s.has("mach") ? s.getAsJsonArray("mach") : new JsonArray();
    }

    /** OP/t flowing out of node i (positive) over its crystal links, minus what flows in. */
    public static long linkNet(JsonObject s, int i) {
        long net = 0;
        for (JsonElement e : s.getAsJsonArray("l")) {
            JsonArray l = e.getAsJsonArray();
            if (l.get(0).getAsInt() == i) net += l.get(2).getAsLong();
            else if (l.get(1).getAsInt() == i) net -= l.get(2).getAsLong();
        }
        return net;
    }

    /** OP/t flowing into node i over its crystal links (only the incoming side). */
    public static long linkIn(JsonObject s, int i) {
        long in = 0;
        for (JsonElement e : s.getAsJsonArray("l")) {
            JsonArray l = e.getAsJsonArray();
            long f = l.get(2).getAsLong();
            if (l.get(1).getAsInt() == i && f > 0) in += f;
            else if (l.get(0).getAsInt() == i && f < 0) in -= f;
        }
        return in;
    }

    /** OP/t flowing out of node i over its crystal links (only the outgoing side). */
    public static long linkOut(JsonObject s, int i) {
        long out = 0;
        for (JsonElement e : s.getAsJsonArray("l")) {
            JsonArray l = e.getAsJsonArray();
            long f = l.get(2).getAsLong();
            if (l.get(0).getAsInt() == i && f > 0) out += f;
            else if (l.get(1).getAsInt() == i && f < 0) out -= f;
        }
        return out;
    }

    /** Signed flow a to b, built from what each end says it sent (DE only sends downhill, so one side is usually 0). */
    public static long netFlow(long sentAB, long sentBA) {
        return sentAB - sentBA;
    }

    /** Vanilla-style comparator level: 0 only when empty, 15 only when full. */
    public static int comparator(long stored, long capacity) {
        if (capacity <= 0 || stored <= 0) return 0;
        if (stored >= capacity) return 15;
        return 1 + (int) (14 * (double) stored / capacity); // 1..14 while partly full
    }

    // -------------------------------------------------------------------------------------- alerts

    /** Everything worth a line in the Alerts tab, worst first. Keys live under screen.evotweaks.crystal_catalyst.alert. */
    public static List<Alert> alerts(JsonObject s) {
        List<Alert> out = new ArrayList<>();
        if (s.has("trunc") && s.get("trunc").getAsBoolean()) out.add(new Alert(WARN, -1, "trunc", s.get("cap").getAsInt()));
        JsonArray nodes = nodes(s);
        int[] capped = new int[nodes.size()], listed = new int[nodes.size()];
        for (JsonElement e : machines(s)) {
            JsonObject m = e.getAsJsonObject();
            int via = m.get("via").getAsInt();
            if (via < 0 || via >= nodes.size()) continue;
            listed[via]++;
            if (m.get("s").getAsInt() == CAPPED) capped[via]++;
        }
        for (int i = 0; i < nodes.size(); i++) {
            JsonObject n = nodes.get(i).getAsJsonObject();
            String k = kind(n);
            if (k.equals(UNLOADED)) {
                out.add(new Alert(INFO, i, "unloaded", pos(n)));
                continue;
            }
            if (k.equals(FIELD) && num(n, "found") > num(n, "limit")) {
                out.add(new Alert(BAD, i, "over_limit", num(n, "found"), num(n, "limit"), num(n, "found") - num(n, "limit")));
            }
            if (capped[i] > 0) out.add(new Alert(WARN, i, "capped", capped[i], listed[i]));
            if (counts(n) && !k.equals(CORE) && fill(n) <= EMPTY && linkIn(s, i) + Math.max(0, num(n, "ext")) == 0 && hasOutgoingUse(s, i, n)) {
                out.add(new Alert(BAD, i, "empty"));
            } else if (counts(n) && !k.equals(CORE) && fill(n) <= EMPTY) {
                out.add(new Alert(WARN, i, "low", (int) Math.round(fill(n) * 100)));
            }
            if (k.equals(IO) && n.has("out") && n.get("out").getAsBoolean() && fill(n) >= 0.995 && num(n, "ext") == 0) {
                out.add(new Alert(INFO, i, "io_full", n.has("on") ? n.get("on").getAsString() : ""));
            }
            if (k.equals(CORE) && fill(n) <= EMPTY) out.add(new Alert(BAD, i, "core_low", (int) Math.round(fill(n) * 100)));
        }
        out.sort((a, b) -> Integer.compare(b.severity(), a.severity()));
        return out;
    }

    /** A crystal that feeds something: Field and wireless crystals with machines, or a relay with outgoing links. */
    private static boolean hasOutgoingUse(JsonObject s, int i, JsonObject n) {
        String k = kind(n);
        if (k.equals(FIELD) || k.equals(WIRELESS)) {
            for (JsonElement e : machines(s)) if (e.getAsJsonObject().get("via").getAsInt() == i) return true;
            return false;
        }
        return linkOut(s, i) > 0 || k.equals(RELAY);
    }

    public static String pos(JsonObject node) {
        JsonArray p = node.getAsJsonArray("p");
        return p.get(0).getAsInt() + " " + p.get(1).getAsInt() + " " + p.get(2).getAsInt();
    }

    /** Should the block send a redstone signal (direct, strength 15) in this mode? */
    public static boolean signal(int mode, JsonObject s) {
        if (s == null) return false;
        return switch (mode) {
            case RS_LOW -> totals(s).fill() * 100 < LOW_PERCENT;
            case RS_ALERT -> alerts(s).stream().anyMatch(a -> a.severity() >= WARN);
            default -> false;
        };
    }

    // -------------------------------------------------------------------------------------- graph layout

    /**
     * Column for each node in the graph view: the core at 0, crystals by link distance from where power comes in (I/O
     * crystals that pull from a block, or the core's I/O), so power reads left to right. Nodes no source reaches keep
     * their distance from the Catalyst instead, placed after the others.
     */
    public static int[] columns(JsonObject s) {
        JsonArray nodes = nodes(s);
        int n = nodes.size();
        List<List<Integer>> adj = new ArrayList<>();
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());
        for (JsonElement e : s.getAsJsonArray("l")) {
            JsonArray l = e.getAsJsonArray();
            int a = l.get(0).getAsInt(), b = l.get(1).getAsInt();
            adj.get(a).add(b);
            adj.get(b).add(a);
        }
        int[] col = new int[n];
        java.util.Arrays.fill(col, -1);
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        boolean hasCore = false;
        for (int i = 0; i < n; i++) {
            JsonObject node = nodes.get(i).getAsJsonObject();
            if (kind(node).equals(CORE)) {
                col[i] = 0;
                hasCore = true;
            }
        }
        int first = hasCore ? 1 : 0;
        for (int i = 0; i < n; i++) {
            JsonObject node = nodes.get(i).getAsJsonObject();
            if (kind(node).equals(IO) && (num(node, "ext") > 0 || node.has("core"))) {
                col[i] = first;
                queue.add(i);
            }
        }
        if (queue.isEmpty()) {
            col[0] = first;
            queue.add(0);
        }
        bfs(adj, col, queue);
        int max = 0;
        for (int c : col) max = Math.max(max, c);
        for (int i = 0; i < n; i++) {
            if (col[i] >= 0) continue;
            col[i] = max + 1;
            queue.add(i);
            bfs(adj, col, queue);
        }
        return col;
    }

    private static void bfs(List<List<Integer>> adj, int[] col, java.util.ArrayDeque<Integer> queue) {
        while (!queue.isEmpty()) {
            int i = queue.poll();
            for (int j : adj.get(i)) {
                if (col[j] >= 0) continue;
                col[j] = col[i] + 1;
                queue.add(j);
            }
        }
    }
}
