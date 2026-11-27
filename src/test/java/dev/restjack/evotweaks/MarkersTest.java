package dev.restjack.evotweaks;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MarkersTest {
    @Test
    void setIsSetAndMerge() {
        String m = Markers.set("", -1, -33);
        assertTrue(Markers.isSet(m, -1, -33));
        assertTrue(Markers.isSet(m, 31, 31));      // same bit in the region: -1&31=31, -33&31=31
        assertFalse(Markers.isSet(m, 0, -33));
        assertFalse(Markers.isSet("", -1, -33));
        // KubeJS layout: chunk (1,0) is bit 1 of byte 0 -> "02".
        assertEquals("02" + "0".repeat(254), Markers.set("", 1, 0));
        assertEquals("03" + "0".repeat(254), Markers.or("01" + "0".repeat(254), Markers.set("", 1, 0)));
        assertEquals(Markers.set("", 5, 5), Markers.or("", Markers.set("", 5, 5)));
    }
}
