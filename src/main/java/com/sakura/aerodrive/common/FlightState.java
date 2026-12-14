package com.sakura.aerodrive.common;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.function.Predicate;

/** Side-neutral "is this player flying with the propulsion engine?" check, usable from common mixins. */
public final class FlightState {
    /** set by the client entry point: true for the local player while its engine is on */
    public static volatile Predicate<Player> clientCheck = p -> false;

    public static boolean isFlying(Player p) {
        if (p instanceof ServerPlayer sp) return ServerFlightManager.isFlying(sp);
        return p.level().isClientSide && clientCheck.test(p);
    }

    private FlightState() {}
}
