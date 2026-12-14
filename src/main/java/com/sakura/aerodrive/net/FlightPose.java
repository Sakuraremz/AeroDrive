package com.sakura.aerodrive.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * Everything another client needs to draw and hear a flyer: orientation quaternion, velocity (blocks/tick),
 * throttle, tier and flags. ~38 bytes, sent once per tick while the engine is on.
 */
public record FlightPose(float qx, float qy, float qz, float qw, float vx, float vy, float vz,
                         float throttle, byte tier, byte flags) {
    public static final byte ACTIVE = 1, OVERDRIVE = 2, OVERDRIVE_PLUS = 4, METEOR = 8, CHARGING = 16;

    public static final FlightPose OFF = new FlightPose(0, 0, 0, 1, 0, 0, 0, 0, (byte) 0, (byte) 0);

    public boolean active() { return (flags & ACTIVE) != 0; }
    public boolean overdrive() { return (flags & OVERDRIVE) != 0; }
    public boolean overdrivePlus() { return (flags & OVERDRIVE_PLUS) != 0; }
    public boolean meteor() { return (flags & METEOR) != 0; }
    public boolean charging() { return (flags & CHARGING) != 0; }

    /** Clamp anything a modified client could send so receivers never see NaN or absurd values. */
    public FlightPose sanitized(int maxTier) {
        float len = (float) Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        boolean bad = !(len > 1e-3f) || !Float.isFinite(len);
        float ix = bad ? 0 : qx / len, iy = bad ? 0 : qy / len, iz = bad ? 0 : qz / len, iw = bad ? 1 : qw / len;
        return new FlightPose(ix, iy, iz, iw, clampV(vx), clampV(vy), clampV(vz),
                Float.isFinite(throttle) ? Math.max(0, Math.min(1, throttle)) : 0,
                (byte) Math.max(0, Math.min(maxTier, tier)), (byte) (flags & 31));
    }

    /** finite and below ~Mach 6000: OVERDRIVE++ has no fixed top speed, this only rejects garbage */
    private static float clampV(float v) {
        return Float.isFinite(v) ? Math.max(-1e5f, Math.min(1e5f, v)) : 0f;
    }

    public static final StreamCodec<ByteBuf, FlightPose> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeFloat(p.qx); buf.writeFloat(p.qy); buf.writeFloat(p.qz); buf.writeFloat(p.qw);
                buf.writeFloat(p.vx); buf.writeFloat(p.vy); buf.writeFloat(p.vz);
                buf.writeFloat(p.throttle); buf.writeByte(p.tier); buf.writeByte(p.flags);
            },
            buf -> new FlightPose(buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readByte(), buf.readByte()));
}
