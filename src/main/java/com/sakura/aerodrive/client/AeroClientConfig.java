package com.sakura.aerodrive.client;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class AeroClientConfig {
    public enum Marker { BOX, FACE, OFF }
    public static final ModConfigSpec.DoubleValue LOW, MID;
    public static final ModConfigSpec.EnumValue<Marker> MARKER;
    public static final ModConfigSpec.IntValue RANGE;
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue HUD;
    public static final ModConfigSpec.BooleanValue DYNAMIC_FOV;
    public static final ModConfigSpec.DoubleValue FOV_STRENGTH;
    public static final ModConfigSpec.BooleanValue SPEED_LINES;
    public static final ModConfigSpec.BooleanValue CAMERA_ROLL;
    public static final ModConfigSpec.BooleanValue AUTO_LEVEL;
    public static final ModConfigSpec.BooleanValue TRAILS;
    public static final ModConfigSpec.IntValue TRAIL_SECONDS;
    public static final ModConfigSpec.DoubleValue SHAKE;
    public static final ModConfigSpec.ConfigValue<String> HUD_FONT;
    public static final ModConfigSpec.BooleanValue SPEED_WARP;
    public static final ModConfigSpec.BooleanValue NAV_XAERO;
    public static final ModConfigSpec.BooleanValue DH_THREAD_LINK, HDR_EFFECTS;
    public static final ModConfigSpec.IntValue DH_THREADS_LOW, DH_THREADS_HIGH;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        HUD = b.define("hud", true);
        DYNAMIC_FOV = b.define("dynamicFov", true);
        FOV_STRENGTH = b.comment("FOV widening per Mach (fraction)").defineInRange("fovStrength", 0.05, 0.0, 0.3);
        SPEED_LINES = b.define("speedLines", true);
        CAMERA_ROLL = b.comment("Roll the camera with the aircraft (turn off if it makes you motion-sick)").define("cameraRoll", true);
        AUTO_LEVEL = b.comment("Gently level the wings when no roll key is held and bank < 70°").define("autoLevel", true);
        TRAILS = b.define("trails", true);
        TRAIL_SECONDS = b.comment("How long contrails stay in the sky").defineInRange("trailSeconds", 12, 1, 120);
        SHAKE = b.comment("Strength of the speed-dependent camera buffet while flying (0 = off)").defineInRange("flightShake", 1.0, 0.0, 3.0);
        HUD_FONT = b.comment("Font file for the HUD (.ttf / .otf). Empty = config/aerodrive/hud_font.ttf if present, else the bundled Orbitron.",
                "Restart the game after changing it.").define("hudFont", "");
        SPEED_WARP = b.comment("Bend and shimmer the edges of the view above Mach 20 (post-processing shader)").define("speedWarp", true);
        NAV_XAERO = b.comment("Add 'AeroDrive: navigate here' to Xaero's World Map right-click menus (when Xaero's World Map is installed)")
                .define("xaeroNavigation", true);
        HDR_EFFECTS = b.comment("Draw the glowing effects (exhaust plume, OD++ meteor, sparks) in HDR with bloom and tone mapping.",
                "Turned off automatically while a shader pack is active.").define("hdrEffects", true);
        DH_THREAD_LINK = b.comment("With Distant Horizons installed: while the engine is on, use few DH generator threads near the ground",
                "(real chunks load faster) and more above the build limit (far terrain fills in faster). Off = leave DH alone.")
                .define("dhThreadLink", true);
        DH_THREADS_LOW = b.comment("DH threads while flying below the build limit").defineInRange("dhThreadsNearTerrain", 2, 1, 64);
        DH_THREADS_HIGH = b.comment("DH threads while flying above the build limit").defineInRange("dhThreadsHigh", 6, 1, 64);
        b.push("flight");
        LOW = b.comment("Mach at 16 blocks or lower. Zero follows the common configuration.").defineInRange("lowMach", 0.0, 0.0, 20.0);
        MID = b.comment("Mach at full radar height below the build limit. Zero follows the common configuration.").defineInRange("midMach", 0.0, 0.0, 20.0);
        MARKER = b.defineEnum("marker", Marker.BOX);
        RANGE = b.comment("Marker and lock range in blocks. Remote flight poses are relayed up to 1536 blocks.")
                .defineInRange("playerRange", 512, 16, 1536);
        b.pop();
        SPEC = b.build();
    }

    private AeroClientConfig() {}
}
