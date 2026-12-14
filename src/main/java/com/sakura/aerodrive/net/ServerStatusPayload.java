package com.sakura.aerodrive.net;

import com.sakura.aerodrive.AeroDrive;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Server -> client: chunk scheduler state for the HUD. */
public record ServerStatusPayload(boolean skipping, int lookaheadTickets, float mspt) implements CustomPacketPayload {
    public static final Type<ServerStatusPayload> TYPE = new Type<>(AeroDrive.id("server_status"));
    public static final StreamCodec<ByteBuf, ServerStatusPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, ServerStatusPayload::skipping,
            ByteBufCodecs.VAR_INT, ServerStatusPayload::lookaheadTickets,
            ByteBufCodecs.FLOAT, ServerStatusPayload::mspt,
            ServerStatusPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
