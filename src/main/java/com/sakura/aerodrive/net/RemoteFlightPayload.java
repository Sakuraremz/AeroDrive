package com.sakura.aerodrive.net;

import com.sakura.aerodrive.AeroDrive;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Server position plus pose, independent of vanilla entity tracking. */
public record RemoteFlightPayload(int entityId, net.minecraft.world.phys.Vec3 pos, FlightPose pose) implements CustomPacketPayload {
    public static final Type<RemoteFlightPayload> TYPE = new Type<>(AeroDrive.id("remote_flight"));
    public static final StreamCodec<ByteBuf, RemoteFlightPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, RemoteFlightPayload::entityId,
            StreamCodec.of((b, v) -> b.writeDouble(v.x).writeDouble(v.y).writeDouble(v.z),
                    b -> new net.minecraft.world.phys.Vec3(b.readDouble(), b.readDouble(), b.readDouble())), RemoteFlightPayload::pos,
            FlightPose.CODEC, RemoteFlightPayload::pose,
            RemoteFlightPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
