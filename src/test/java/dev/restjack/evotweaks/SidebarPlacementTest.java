package dev.restjack.evotweaks;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SidebarPlacementTest {
    private static final String LAYOUT = """
            {
              sidebar: {
                /* a comment before the buttons */
                buttons: {
                  "ftbchunks:chunks": {
                    enabled: true,
                    x: 3,
                    y: 1,
                  },
                },
                enabled: true,
              },
            }
            """;

    private static int count(String s, String part) {
        return (s.length() - s.replace(part, "").length()) / part.length();
    }

    @Test
    void addsTheButtonWhenMissing() {
        String out = SidebarPlacement.place(LAYOUT);
        assertEquals(1, count(out, "evotweaks:travel"));
        assertTrue(out.contains(SidebarPlacement.ENTRY));
        assertTrue(out.contains("\"ftbchunks:chunks\""));
        assertEquals(count(out, "{"), count(out, "}"));
    }

    @Test
    void movesTheAutoPlacedButton() {
        String auto = LAYOUT.replace("      \"ftbchunks:chunks\"",
                "      \"evotweaks:travel\": {\n        enabled: true,\n        x: 3,\n        y: 2,\n      },\n      \"ftbchunks:chunks\"");
        String out = SidebarPlacement.place(auto);
        assertEquals(1, count(out, "evotweaks:travel"));
        assertTrue(out.contains(SidebarPlacement.ENTRY));
        assertEquals(count(auto, "{"), count(out, "{"));
        assertEquals(count(auto, "}"), count(out, "}"));
    }

    @Test
    void leavesAFileWithoutALayoutAlone() {
        assertNull(SidebarPlacement.place("{\n  tooltips: {},\n}\n"));
    }
}
