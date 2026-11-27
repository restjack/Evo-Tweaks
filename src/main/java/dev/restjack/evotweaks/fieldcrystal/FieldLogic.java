package dev.restjack.evotweaks.fieldcrystal;

/**
 * Field Crystal rules with no Minecraft or Draconic types, so the unit test can load them.
 * Tier index 0..3 = Basic, Wyvern, Draconic, Chaotic.
 */
public final class FieldLogic {
    private FieldLogic() {}

    public static final String[] TIER_NAMES = {"basic", "wyvern", "draconic", "chaotic"};
    private static final int[] RADIUS_MAX = {4, 6, 8, 12};
    private static final int[] OFFSET_MAX = {8, 12, 16, 24};
    private static final int[] LINKS = {1, 2, 2, 3};

    public static final int MODE_ALL = 0, MODE_ALLOW = 1, MODE_DENY = 2;
    public static final int RS_IGNORE = 0, RS_NEED_SIGNAL = 1, RS_NEED_NO_SIGNAL = 2;

    /** Max OP per tick into one machine: 8k, 32k, 128k, 512k. */
    public static int perMachineMax(int tier) {
        return 8_000 << (2 * tier);
    }

    /** Machines powered at once: 16, 32, 64, 128. */
    public static int machineMax(int tier) {
        return 16 << tier;
    }

    public static int radiusMax(int tier) {
        return RADIUS_MAX[tier];
    }

    public static int offsetMax(int tier) {
        return OFFSET_MAX[tier];
    }

    public static int links(int tier) {
        return LINKS[tier];
    }

    /** Draconic crystal buffer: 4M, 16M, 64M, 256M (same as DE's getCapacityForTier). */
    public static long capacity(int tier) {
        return 4_000_000L << (2 * tier);
    }

    public static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * Box relative to the crystal, inclusive: {minX, minY, minZ, maxX, maxY, maxZ}.
     * Radius r on an axis gives 2r+1 blocks, centred on the offset.
     */
    public static int[] box(int[] radius, int[] offset) {
        int[] b = new int[6];
        for (int i = 0; i < 3; i++) {
            b[i] = offset[i] - radius[i];
            b[i + 3] = offset[i] + radius[i];
        }
        return b;
    }

    public static boolean inBox(int[] box, int dx, int dy, int dz) {
        return dx >= box[0] && dx <= box[3] && dy >= box[1] && dy <= box[4] && dz >= box[2] && dz <= box[5];
    }

    /** Does a machine get power under this list mode? */
    public static boolean allowed(int mode, boolean ticked) {
        return switch (mode) {
            case MODE_ALLOW -> ticked;
            case MODE_DENY -> !ticked;
            default -> true;
        };
    }

    /** The cap for one machine: its own override if set (>= 0), else the default; never above the tier max. */
    public static int cap(int override, int defaultMax, int tier) {
        return clamp(override >= 0 ? override : defaultMax, 0, perMachineMax(tier));
    }

    public static boolean redstoneAllows(int rsMode, boolean signal) {
        return switch (rsMode) {
            case RS_NEED_SIGNAL -> signal;
            case RS_NEED_NO_SIGNAL -> !signal;
            default -> true;
        };
    }

    /** How full a machine is, 0..1; one that reports no capacity gives 2 so "emptiest first" puts it last. */
    public static double fill(long stored, long max) {
        return max <= 0 ? 2 : Math.min(1.0, Math.max(0, stored) / (double) max);
    }

    public static boolean full(long stored, long max) {
        return max > 0 && stored >= max;
    }

    /** "12.4M/16.0M", or "-" when the machine reports no capacity. */
    public static String storage(long stored, long max) {
        return max <= 0 ? "-" : shortNumber(Math.max(0, stored)) + "/" + shortNumber(max);
    }

    /** 1234 -> "1.2k", 12_345_678 -> "12.3M". */
    public static String shortNumber(long n) {
        if (n < 1000) return Long.toString(n);
        String[] units = {"k", "M", "G", "T"};
        double v = n;
        int u = -1;
        while (v >= 1000 && u < units.length - 1) {
            v /= 1000;
            u++;
        }
        return (v >= 100 ? String.format(java.util.Locale.ROOT, "%.0f", v) : String.format(java.util.Locale.ROOT, "%.1f", v)) + units[u];
    }
}
