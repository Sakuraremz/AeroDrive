package com.sakura.aerodrive.common;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Propulsion tiers. Speeds are in Mach; 1 block = 1 m, 1 Mach = 343 m/s = 17.15 blocks/tick. */
public enum FlightTier {
    // acceleration: about 6 s from rest to top speed on every tier (was 3.3-4.3 s); braking keeps the old, sharper values
    MK1(1, "MK-I", 0.5, 0.07, 0.10, 0x9FE8FF),
    MK2(2, "MK-II", 1.0, 0.14, 0.22, 0x6FCBFF),
    MK3(3, "MK-III", 2.0, 0.26, 0.40, 0x4F9CFF),
    MK4(4, "MK-IV", 3.0, 0.40, 0.65, 0x7F6BFF),
    MK5(5, "MK-V", 4.0, 0.55, 0.95, 0xC86BFF),
    MK6(6, "MK-VI", 5.0, 0.72, 1.30, 0x40D8FF);

    public static final double MACH = 343.0 / 20.0;
    public static final int OD_COLOR = 0xFFC340;

    public final int level;
    public final String label;
    public final double maxMach;
    /** acceleration in blocks/tick^2 */
    public final double accel;
    /** deceleration in blocks/tick^2 (the brake key slows at 1.5x this) */
    public final double brake;
    public final int color;

    FlightTier(int level, String label, double maxMach, double accel, double brake, int color) {
        this.level = level;
        this.label = label;
        this.maxMach = maxMach;
        this.accel = accel;
        this.brake = brake;
        this.color = color;
    }

    public static FlightTier of(int level) {
        return values()[Math.max(1, Math.min(6, level)) - 1];
    }

    /** Highest propulsion core tier anywhere in the player's inventory, 0 if none. */
    public static int bestTier(Player p) {
        int best = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.getItem() instanceof PropulsionCoreItem core) best = Math.max(best, core.tier);
        }
        return best;
    }
}
