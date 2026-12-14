package com.sakura.aerodrive.client;

import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.AltitudeLimits;
import net.minecraft.client.Minecraft;

public final class FlightSettings {
    public static AltitudeLimits server;

    static boolean canEdit() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && server != null && mc.getConnection() != null
                && mc.getConnection().hasChannel(com.sakura.aerodrive.net.SetLimitsPayload.TYPE)
                && (mc.hasSingleplayerServer() || mc.player.hasPermissions(2));
    }

    static AltitudeLimits policy() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || server == null) return null;
        // A private world can use a higher personal preference. LAN hosts and guests share the cap.
        var local = mc.getSingleplayerServer();
        return local != null && !local.isPublished() ? null : server;
    }

    static AltitudeLimits preferred(double low, double mid) {
        AltitudeLimits shared = policy();
        AltitudeLimits base = shared == null ? AeroConfig.altitudeLimits() : shared;
        return new AltitudeLimits(low > 0 || mid > 0 || base.enabled(),
                low > 0 ? Math.max(.1, low) : base.low(), mid > 0 ? Math.max(.1, mid) : base.mid(), base.fullHeight());
    }

    static double cap(double radar) {
        var choice = preferred(AeroClientConfig.LOW.get(), AeroClientConfig.MID.get());
        var policy = policy();
        return Math.min(choice.at(radar), policy == null ? Double.POSITIVE_INFINITY : policy.at(radar));
    }
    private FlightSettings() {}
}
