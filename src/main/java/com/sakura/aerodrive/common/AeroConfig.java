package com.sakura.aerodrive.common;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class AeroConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.DoubleValue OD_MAX_MACH;
    public static final ModConfigSpec.DoubleValue OD_UNLOCK_MACH;
    public static final ModConfigSpec.DoubleValue COAST_BALLISTIC;
    public static final ModConfigSpec.BooleanValue ODPP_ENABLED;
    public static final ModConfigSpec.DoubleValue ODPP_RAMP;
    public static final ModConfigSpec.DoubleValue ODPP_MAX_MACH;
    public static final ModConfigSpec.BooleanValue LOW_ALT_LIMIT;
    public static final ModConfigSpec.DoubleValue LOW_ALT_MAX_MACH;
    public static final ModConfigSpec.DoubleValue LOW_ALT_MIN_MACH;
    public static final ModConfigSpec.IntValue LOW_ALT_FULL_HEIGHT;
    public static final ModConfigSpec.BooleanValue SKIP_ENABLED;
    public static final ModConfigSpec.DoubleValue SKIP_MIN_MACH;
    public static final ModConfigSpec.IntValue SKIP_ALTITUDE_MARGIN;
    public static final ModConfigSpec.BooleanValue LOOKAHEAD_ENABLED;
    public static final ModConfigSpec.DoubleValue LOOKAHEAD_SECONDS;
    public static final ModConfigSpec.IntValue LOOKAHEAD_MAX_BLOCKS;
    public static final ModConfigSpec.IntValue TICKET_BUDGET;
    public static final ModConfigSpec.DoubleValue MSPT_SOFT;
    public static final ModConfigSpec.DoubleValue MSPT_HARD;
    public static final ModConfigSpec.BooleanValue DEBUG_LOG;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("flight");
        OD_MAX_MACH = b.comment("Top speed of Overdrive mode, in Mach").defineInRange("odMaxMach", 10.0, 5.0, 20.0);
        OD_UNLOCK_MACH = b.comment("Speed needed before Overdrive can be engaged (MK-VI only)").defineInRange("odUnlockMach", 4.75, 1.0, 20.0);
        ODPP_ENABLED = b.comment("OVERDRIVE++: press the overdrive key again at the overdrive top speed to keep accelerating past it")
                .define("overdrivePlusEnabled", true);
        ODPP_RAMP = b.comment("OVERDRIVE++ speed ceiling growth while thrust is held, in Mach per second")
                .defineInRange("overdrivePlusRampMachPerSecond", 1.2, 0.01, 50.0);
        ODPP_MAX_MACH = b.comment("OVERDRIVE++ hard ceiling in Mach (0 = no limit)")
                .defineInRange("overdrivePlusMaxMach", 0.0, 0.0, 100000.0);
        COAST_BALLISTIC = b.comment("Ballistic coefficient m/(Cd*A) in kg/m^2 used for coasting drag when no throttle key is held.",
                        "Higher = coasts further. ~12000 is a jet coasting at idle; a skydiver would be ~100.")
                .defineInRange("coastBallisticCoefficient", 12000.0, 50.0, 200000.0);
        LOW_ALT_LIMIT = b.comment("Automatic speed limit below the world build limit, where there is terrain to hit and chunks to generate")
                .define("lowAltitudeLimit", true);
        LOW_ALT_MAX_MACH = b.comment("Speed cap below the build limit when well clear of the ground, in Mach")
                .defineInRange("lowAltitudeMaxMach", 1.5, 0.2, 20.0);
        LOW_ALT_MIN_MACH = b.comment("Speed cap when skimming the ground (radar altitude <= 16), in Mach")
                .defineInRange("lowAltitudeMinMach", 0.6, 0.1, 20.0);
        LOW_ALT_FULL_HEIGHT = b.comment("Radar altitude (blocks above the ground) at which the cap reaches lowAltitudeMaxMach")
                .defineInRange("lowAltitudeFullHeight", 128, 17, 1024);
        b.pop();
        b.push("chunks");
        SKIP_ENABLED = b.comment("Chunk skipping: above the build limit at high speed the server stops loading/generating chunks around the flyer")
                .define("skipEnabled", true);
        SKIP_MIN_MACH = b.comment("Minimum speed (Mach) to enter chunk-skip mode").defineInRange("skipMinMach", 1.5, 0.1, 20.0);
        SKIP_ALTITUDE_MARGIN = b.comment("Blocks above the world build limit at which chunk skipping may start")
                .defineInRange("skipAltitudeMargin", 0, -256, 1024);
        LOOKAHEAD_ENABLED = b.comment("Predictive loading: put temporary chunk tickets along the flight path")
                .define("lookaheadEnabled", true);
        LOOKAHEAD_SECONDS = b.defineInRange("lookaheadSeconds", 3.0, 0.5, 15.0);
        LOOKAHEAD_MAX_BLOCKS = b.defineInRange("lookaheadMaxBlocks", 640, 64, 4096);
        TICKET_BUDGET = b.comment("Max new look-ahead tickets per server tick (scaled down when MSPT rises)")
                .defineInRange("ticketBudgetPerTick", 3, 0, 32);
        MSPT_SOFT = b.comment("Server MSPT where the look-ahead budget starts shrinking").defineInRange("msptSoft", 30.0, 5.0, 200.0);
        MSPT_HARD = b.comment("Server MSPT where look-ahead loading stops").defineInRange("msptHard", 45.0, 5.0, 200.0);
        b.pop();
        DEBUG_LOG = b.comment("Log server-side flight / chunk scheduler state every 2 seconds").define("debugLog", false);
        SPEC = b.build();
    }

    public static AltitudeLimits altitudeLimits() {
        double mid = LOW_ALT_MAX_MACH.get();
        return new AltitudeLimits(LOW_ALT_LIMIT.get(), Math.min(mid, LOW_ALT_MIN_MACH.get()), mid, LOW_ALT_FULL_HEIGHT.get());
    }

    private AeroConfig() {}
}
