package com.sakura.aerodrive.net;

import com.sakura.aerodrive.AeroDrive;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Client -> server: the flyer's own pose, every tick while flying. */
public record FlightPosePayload(FlightPose pose) implements CustomPacketPayload {
    public static final Type<FlightPosePayload> TYPE = new Type<>(AeroDrive.id("flight_pose"));
    public static final StreamCodec<ByteBuf, FlightPosePayload> CODEC = FlightPose.CODEC.map(FlightPosePayload::new, FlightPosePayload::pose);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
