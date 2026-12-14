package com.sakura.aerodrive.net;

import com.sakura.aerodrive.AeroDrive;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Requests must be checked on the server even when a client hides the edit button. */
public record SetLimitsPayload(boolean enabled, double low, double mid) implements CustomPacketPayload {
    public static final Type<SetLimitsPayload> TYPE = new Type<>(AeroDrive.id("set_altitude_limits"));
    public static final StreamCodec<ByteBuf, SetLimitsPayload> CODEC = StreamCodec.of(
            (b, p) -> b.writeBoolean(p.enabled).writeDouble(p.low).writeDouble(p.mid),
            b -> new SetLimitsPayload(b.readBoolean(), b.readDouble(), b.readDouble()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
