package com.sakura.aerodrive.net;

import com.sakura.aerodrive.AeroDrive;
import com.sakura.aerodrive.common.AltitudeLimits;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LimitsPayload(AltitudeLimits limits) implements CustomPacketPayload {
    public static final Type<LimitsPayload> TYPE = new Type<>(AeroDrive.id("altitude_limits"));
    public static final StreamCodec<ByteBuf, LimitsPayload> CODEC = StreamCodec.of(
            (b, p) -> b.writeBoolean(p.limits.enabled()).writeDouble(p.limits.low())
                    .writeDouble(p.limits.mid()).writeInt(p.limits.fullHeight()),
            b -> new LimitsPayload(new AltitudeLimits(b.readBoolean(), b.readDouble(), b.readDouble(), b.readInt())));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
