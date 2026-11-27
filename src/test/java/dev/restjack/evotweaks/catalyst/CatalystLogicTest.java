package dev.restjack.evotweaks.catalyst;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CatalystLogicTest {
    /**
     * Core -> I/O (input, pulls 1000/t from the pylon) -> relay -> Field Crystal (machines) and wireless (one capped
     * receiver), plus the Catalyst on the relay and one link into an unloaded chunk.
     *   0 cat, 1 relay, 2 io, 3 field, 4 wireless, 5 unl, 6 core
     */
    private static JsonObject sample() {
        return JsonParser.parseString("""
                {"cap":256,"trunc":false,
                 "n":[
                  {"k":"cat","p":[0,0,0],"tier":1,"e":0,"m":1},
                  {"k":"relay","p":[1,0,0],"tier":2,"e":32000000,"m":64000000},
                  {"k":"io","p":[2,0,0],"tier":1,"e":16000000,"m":16000000,"ext":1000,"out":false,"core":6},
                  {"k":"field","p":[3,0,0],"tier":1,"e":100000,"m":16000000,"found":40,"limit":32,"powered":32},
                  {"k":"wireless","p":[4,0,0],"tier":0,"e":2000000,"m":4000000},
                  {"k":"unl","p":[5,0,0]},
                  {"k":"core","p":[-5,0,0],"tier":5,"e":1000000000,"m":4000000000}],
                 "l":[[0,1,0],[1,2,-1000],[1,3,700],[1,4,300],[1,5,0]],
                 "fl":[[2,6]],
                 "mach":[{"via":3,"f":600,"cap":32000,"s":0},{"via":3,"f":0,"cap":32000,"s":2},
                         {"via":4,"f":32000,"cap":32000,"s":1}]}""").getAsJsonObject();
    }

    @Test
    void linkFlows() {
        JsonObject s = sample();
        assertEquals(1000, CatalystLogic.linkIn(s, 1));    // from the I/O (stored as b->a, negative)
        assertEquals(1000, CatalystLogic.linkOut(s, 1));   // to field + wireless
        assertEquals(0, CatalystLogic.linkNet(s, 1));
        assertEquals(1000, CatalystLogic.linkOut(s, 2));
        assertEquals(700, CatalystLogic.linkIn(s, 3));
        assertEquals(5, CatalystLogic.netFlow(7, 2));
        assertEquals(-5, CatalystLogic.netFlow(2, 7));
    }

    @Test
    void totalsSkipCatalystAndUnloaded() {
        CatalystLogic.Totals t = CatalystLogic.totals(sample());
        assertEquals(32_000_000L + 16_000_000 + 100_000 + 2_000_000 + 1_000_000_000L, t.stored());
        assertEquals(64_000_000L + 16_000_000 + 16_000_000 + 4_000_000 + 4_000_000_000L, t.capacity());
        assertEquals(1000, t.in());
        assertEquals(600 + 32000, t.out());
        assertTrue(t.net() < 0);
        assertEquals(t.stored() / (Math.abs(t.net()) * 20), t.secondsLeft());
    }

    @Test
    void alertsFindTheProblems() {
        List<CatalystLogic.Alert> a = CatalystLogic.alerts(sample());
        assertEquals(CatalystLogic.BAD, a.get(0).severity()); // worst first
        assertTrue(a.stream().anyMatch(x -> x.key().equals("over_limit") && x.node() == 3));
        assertTrue(a.stream().anyMatch(x -> x.key().equals("capped") && x.node() == 4));
        assertTrue(a.stream().anyMatch(x -> x.key().equals("unloaded") && x.node() == 5));
        assertTrue(a.stream().anyMatch(x -> x.key().equals("low") && x.node() == 3)); // 0.6 %, but it is being fed
        assertFalse(a.stream().anyMatch(x -> x.node() == 0)); // the Catalyst itself is never a problem
        assertFalse(a.stream().anyMatch(x -> x.key().equals("io_full"))); // input I/O, not output
    }

    @Test
    void redstoneAndComparator() {
        assertEquals(0, CatalystLogic.comparator(0, 100));
        assertEquals(1, CatalystLogic.comparator(1, 100));
        assertEquals(14, CatalystLogic.comparator(99, 100));
        assertEquals(15, CatalystLogic.comparator(100, 100));
        assertEquals(0, CatalystLogic.comparator(5, 0));
        JsonObject s = sample(); // about 26 % full
        assertFalse(CatalystLogic.signal(CatalystLogic.RS_OFF, s));
        assertFalse(CatalystLogic.signal(CatalystLogic.RS_LOW, s));
        assertTrue(CatalystLogic.signal(CatalystLogic.RS_ALERT, s));
        assertFalse(CatalystLogic.signal(CatalystLogic.RS_ALERT, null));
    }

    @Test
    void columnsReadLeftToRight() {
        int[] c = CatalystLogic.columns(sample());
        assertEquals(0, c[6]); // core
        assertEquals(1, c[2]); // the I/O on its pylon
        assertEquals(2, c[1]); // relay
        assertEquals(3, c[3]);
        assertEquals(3, c[0]); // the Catalyst hangs off the relay
        assertEquals(3, c[5]);
    }
}
