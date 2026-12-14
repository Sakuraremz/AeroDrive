package com.sakura.aerodrive.net;

import com.sakura.aerodrive.AeroDrive;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Client -> server: engine on/off, overdrive and OD++ flags, and the Mach the OD++ meteor bursts have added so far. */
public record FlightStatePayload(boolean active, boolean overdrive, boolean overdrivePlus, float meteorBonus) implements CustomPacketPayload {
    public static final Type<FlightStatePayload> TYPE = new Type<>(AeroDrive.id("flight_state"));
    public static final StreamCodec<ByteBuf, FlightStatePayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, FlightStatePayload::active,
            ByteBufCodecs.BOOL, FlightStatePayload::overdrive,
            ByteBufCodecs.BOOL, FlightStatePayload::overdrivePlus,
            ByteBufCodecs.FLOAT, FlightStatePayload::meteorBonus,
            FlightStatePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
