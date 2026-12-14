package com.sakura.aerodrive.common;

/**
 * OVERDRIVE++: past the Mach 10 overdrive ceiling the core keeps climbing - slowly, without an upper limit
 * (unless the server sets one). The ceiling rises by {@code odPlusRampMachPerSecond} for every second the pilot keeps
 * demanding thrust; the server uses the same ramp over wall-clock time as an upper bound when it validates movement.
 */
public final class OverdrivePlus {
    /** ceiling (Mach) after {@code seconds} of climbing */
    public static double ceiling(double seconds) {
        double c = AeroConfig.OD_MAX_MACH.get() + AeroConfig.ODPP_RAMP.get() * Math.max(0, seconds);
        double cap = AeroConfig.ODPP_MAX_MACH.get();
        return cap > 0 ? Math.min(c, cap) : c;
    }

    public static boolean enabled() { return AeroConfig.ODPP_ENABLED.get(); }

    /** OD++ meteor: a full charge (held for {@link #METEOR_CHARGE_TICKS}) adds this much to the ceiling at once */
    public static final double METEOR_MAX_MACH = 20;
    public static final int METEOR_CHARGE_TICKS = 60;

    private OverdrivePlus() {}
}
