package com.sakura.aerodrive.client;

import com.sakura.aerodrive.common.AeroSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Navigation target (from Xaero's World Map right-click menu, or "/aerodrive nav"). The HUD shows it inside the
 * crosshair circle; the nav key (N) hands it to the autopilot, which climbs, cruises, brakes and descends onto it.
 */
public final class Navigator {
    private static String name;
    private static double x, y = Double.NaN, z;
    private static ResourceKey<Level> dim;

    public static boolean has() { return dim != null; }
    public static String name() { return name; }

    /** Set a target. y may be NaN (unknown: the ground there is used once that chunk is loaded). */
    public static void set(String label, double tx, double ty, double tz, ResourceKey<Level> dimension) {
        name = label;
        x = tx; y = ty; z = tz;
        dim = dimension;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) {
            FlightAudio.ui(AeroSounds.HUD_BEEP.get(), 0.6f, 1.4f);
            p.displayClientMessage(Component.translatable("message.aerodrive.nav_set", label,
                    String.format("%.0f", tx), String.format("%.0f", tz), String.format("%.1f", horizontalDistance(p.position()) / 1000)), false);
        }
        ClientFlightController.log(String.format("NAV SET '%s' (%.0f, %s, %.0f) in %s", label, tx,
                Double.isNaN(ty) ? "?" : String.format("%.0f", ty), tz, dimension.location()));
    }

    public static void clear() {
        if (!has()) return;
        dim = null;
        ClientFlightController c = ClientFlightController.INSTANCE;
        if (c.autopilot.navigating()) c.autopilot.stop(false);
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) p.displayClientMessage(Component.translatable("message.aerodrive.nav_cleared"), true);
    }

    /** Arrived: forget the target quietly. */
    static void arrived() { dim = null; }

    public static boolean inDimension(Level level) { return has() && level.dimension() == dim; }

    public static double horizontalDistance(Vec3 pos) { return Math.hypot(x - pos.x, z - pos.z); }

    /** Height of the target: the given y, else the ground there if that chunk is loaded, else NaN. */
    public static double targetY(Level level) {
        if (!Double.isNaN(y)) return y;
        int bx = Mth.floor(x), bz = Mth.floor(z);
        if (!level.getChunkSource().hasChunk(bx >> 4, bz >> 4)) return Double.NaN;
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
    }

    /** Point to show / fly to: on the target, or at our own height when the target's height isn't known yet. */
    public static Vec3 point(Level level, double fallbackY) {
        double ty = targetY(level);
        return new Vec3(x, Double.isNaN(ty) ? fallbackY : ty + 1.5, z);
    }

    /** Nav key: start the cruise to the target, or stop it. */
    public static void onKey(LocalPlayer p) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        if (c.autopilot.navigating()) {
            c.autopilot.stop(false);
            p.displayClientMessage(Component.translatable("message.aerodrive.nav_manual"), true);
            return;
        }
        startCruise(p);
    }

    public static void startCruise(LocalPlayer p) {
        if (!has()) {
            p.displayClientMessage(Component.translatable("message.aerodrive.nav_none"), true);
            return;
        }
        if (!inDimension(p.level())) {
            p.displayClientMessage(Component.translatable("message.aerodrive.nav_other_dim", dim.location().toString()), true);
            return;
        }
        ClientFlightController.INSTANCE.autopilot.startNav(p);
    }

    /** Taking the controls (any movement key) ends the automatic cruise; the target stays on the HUD. */
    static void tick(Minecraft mc) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        if (!c.autopilot.navigating() || mc.screen != null || mc.player == null) return;
        var o = mc.options;
        if (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown() || o.keyJump.isDown() || o.keyShift.isDown()) {
            c.autopilot.stop(false);
            mc.player.displayClientMessage(Component.translatable("message.aerodrive.nav_manual"), true);
        }
    }

    private Navigator() {}
}
