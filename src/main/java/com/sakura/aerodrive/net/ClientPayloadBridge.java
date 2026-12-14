package com.sakura.aerodrive.net;

import com.sakura.aerodrive.client.ClientFlightController;
import com.sakura.aerodrive.client.RemoteFlights;

/** Only ever invoked on the physical client. */
final class ClientPayloadBridge {
    static void onStatus(ServerStatusPayload p) {
        ClientFlightController.INSTANCE.onServerStatus(p);
    }

    static void onLimits(LimitsPayload p) {
        com.sakura.aerodrive.client.FlightSettings.server = p.limits();
    }

    static void onRemote(RemoteFlightPayload p) {
        RemoteFlights.onPose(p.entityId(), p.pose(), p.pos());
    }
}
