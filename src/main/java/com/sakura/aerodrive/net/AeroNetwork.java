package com.sakura.aerodrive.net;

import com.sakura.aerodrive.common.ServerFlightManager;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class AeroNetwork {
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("4").optional();
        r.playToServer(SetLimitsPayload.TYPE, SetLimitsPayload.CODEC, ServerFlightManager::onSetLimits);
        r.playToServer(FlightStatePayload.TYPE, FlightStatePayload.CODEC, ServerFlightManager::onFlightState);
        r.playToServer(FlightPosePayload.TYPE, FlightPosePayload.CODEC, ServerFlightManager::onFlightPose);
        r.playToClient(LimitsPayload.TYPE, LimitsPayload.CODEC, (p, ctx) -> ClientPayloadBridge.onLimits(p));
        r.playToClient(ServerStatusPayload.TYPE, ServerStatusPayload.CODEC, (p, ctx) -> ClientPayloadBridge.onStatus(p));
        r.playToClient(RemoteFlightPayload.TYPE, RemoteFlightPayload.CODEC, (p, ctx) -> ClientPayloadBridge.onRemote(p));
    }

    private AeroNetwork() {}
}
