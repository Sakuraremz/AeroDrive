package com.sakura.aerodrive.client;

import com.sakura.aerodrive.common.FlightTier;
import com.sakura.aerodrive.net.FlightPose;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;

/**
 * Render/audio view of one flyer: the local player (fed from {@link ClientFlightController}) or another player
 * (fed from relayed {@link FlightPose}s). Orientation and velocity are double-buffered per client tick so rendering
 * can interpolate between ticks.
 */
public final class FlightView {
    public record TrailPoint(Vec3 left, Vec3 right, Vec3 core, long tick, float load, float mach) {}

    public final int entityId;
    public final boolean local;

    public final Quaternionf prevQ = new Quaternionf(), q = new Quaternionf();
    public Vec3 prevVel = Vec3.ZERO, vel = Vec3.ZERO;
    public float throttle;
    public int tier;
    public boolean active, overdrive, overdrivePlus;
    /** OD++ meteor and its charge (the local flyer knows the exact charge; for others it is estimated from the flag) */
    public boolean meteor, charging;
    public float charge, prevCharge, meteorFade, prevMeteorFade;
    /** engine burst when OD / OD++ engages: when it fired, whether it was OD++, and a one-shot flag for the spawner */
    public long burstTick = -1000;
    public boolean burstPlus, burstPending;
    public long lastUpdate;
    public double prevMach;
    /** whole Mach number already celebrated with a shock effect, and when the last one happened */
    public int machLevel;
    public long vaporTick = -1000;
    public int vaporLevel = 1;
    /** 0 = upright hover pose, 1 = fully stretched flight pose; smoothed per tick */
    public float prevBlend, blend;
    // Integrate phase on the flight tick so throttle changes never jump the turbine angle.
    float rotorAngle, rotorStep;
    /** body-frame angular rates (rad/tick, smoothed): x = pitch, y = yaw, z = roll */
    public float pitchRate, yawRate, rollRate;
    /** control-surface deflections in degrees (previous tick + current, for interpolation) */
    public float prevAilL, ailL, prevAilR, ailR, prevFlap, flap, prevRudL, rudL, prevRudR, rudR;
    /** estimated load factor from turn rate x speed (for wingtip vortices on remote flyers too) */
    public float gEstimate = 1f;
    // latest network sample, adopted on the next client tick
    FlightPose pending;
    Vec3 pendingPos, prevPos, networkPos;
    private long sampled = -100;
    int bridgedTicks;
    long fullFrame = -1, lodFrame = -1;
    boolean distantPack;

    Vec3 effectPosition(net.minecraft.world.entity.Entity entity, float pt) {
        if (entity != null && (local || networkPos == null || entity.position().distanceToSqr(networkPos) < 64 * 64))
            return entity.getPosition(pt);
        return networkPos == null ? null : prevPos.lerp(networkPos, pt);
    }

    public final ArrayDeque<TrailPoint> trail = new ArrayDeque<>();

    // listener-side audio state (remote flyers only)
    boolean wasInsideCone = true;
    Vec3 previousRelative;
    long lastWave = -100;
    double prevDistance = Double.NaN;
    int flybyCooldown;
    final FlightAudio.RemoteLayers audio = new FlightAudio.RemoteLayers();

    FlightView(int entityId, boolean local) {
        this.entityId = entityId;
        this.local = local;
    }

    public double speed() { return vel.length(); }
    public double mach() { return vel.length() / FlightTier.MACH; }
    public int color() { return overdrive ? FlightTier.OD_COLOR : FlightTier.of(Math.max(1, tier)).color; }

    public Quaternionf orient(float pt) {
        if (local && ClientFlightController.INSTANCE.active) return new Quaternionf(ClientFlightController.INSTANCE.orient);
        return new Quaternionf(prevQ).slerp(q, Mth.clamp(pt, 0f, 1f));
    }

    public Vec3 velocity(float pt) { return prevVel.lerp(vel, pt); }

    /** 0..1 strength of the OD / OD++ engine burst: a two-tick flare, then an exponential fall-off. */
    public float burst(float pt) {
        float age = RemoteFlights.ticks() + pt - burstTick;
        if (age < 0 || age > 60) return 0;
        return Math.min(1f, age / 2f) * (float) Math.exp(-age / (burstPlus ? 14f : 10f));
    }

    public float blend(float pt) { return Mth.lerp(pt, prevBlend, blend); }

    public Vector3f forward(float pt) { return orient(pt).transform(new Vector3f(0, 0, 1)); }

    /** Called once per client tick before anything reads the view. */
    void tick() {
        boolean starting = !active;
        boolean wasOd = overdrive, wasPlus = overdrivePlus;
        prevQ.set(q);
        prevVel = vel;
        if (local) {
            ClientFlightController c = ClientFlightController.INSTANCE;
            active = c.active;
            if (active) {
                q.set(c.orient);
                vel = c.velocity;
                throttle = c.throttle;
                tier = c.tier;
                overdrive = c.overdrive;
                overdrivePlus = c.overdrivePlus;
                meteor = c.meteor;
                charging = c.charging;
            }
        } else {
            prevPos = networkPos;
            bridgedTicks = 0;
            if (pendingPos != null) {
                networkPos = pendingPos;
                if (pending.active() && prevPos != null) {
                    Vec3 step = networkPos.subtract(prevPos);
                    Vec3 incoming = new Vec3(pending.vx(), pending.vy(), pending.vz());
                    long gap = RemoteFlights.ticks() - sampled;
                    // Only join short outages, following the observed course. Never connect unrelated teleports.
                    if (gap <= 65 && step.length() > 32 && step.normalize().dot(incoming.normalize()) > .965
                            && step.length() <= incoming.length() * 65) {
                        bridgedTicks = Math.clamp((int) Math.round(step.length() / incoming.length()), 1, 65);
                    } else if (!active || step.length() > Math.max(128, vel.length() * 6)) {
                        prevPos = networkPos;
                        previousRelative = null;
                        trail.clear();
                    }
                }
                if (prevPos == null) prevPos = networkPos;
                sampled = pending.active() ? RemoteFlights.ticks() : -100;
                pendingPos = null;
            }
        }
        if (!local && pending != null) {
            FlightPose p = pending;
            pending = null;
            boolean wasActive = active;
            active = p.active();
            if (active) {
                q.set(p.qx(), p.qy(), p.qz(), p.qw());
                if (!wasActive) prevQ.set(q);
                vel = new Vec3(p.vx(), p.vy(), p.vz());
                throttle = p.throttle();
                tier = p.tier();
                overdrive = p.overdrive();
                overdrivePlus = p.overdrivePlus();
                meteor = p.meteor();
                charging = p.charging();
            }
        }
        if (!active) { vel = vel.scale(0.8); overdrive = false; overdrivePlus = false; meteor = false; charging = false; }
        if (active && !starting && ((overdrive && !wasOd) || (overdrivePlus && !wasPlus))) {
            burstTick = RemoteFlights.ticks();
            burstPlus = overdrivePlus;
            burstPending = true;
        }
        prevCharge = charge;
        charge = local ? ClientFlightController.INSTANCE.meteorCharge
                : charging ? Math.min(1f, charge + 1f / com.sakura.aerodrive.common.OverdrivePlus.METEOR_CHARGE_TICKS) : 0f;
        prevMeteorFade = meteorFade;
        meteorFade = meteor ? Math.min(1f, meteorFade + 0.25f) : Math.max(0f, meteorFade - 0.06f);
        if (starting && active) {
            prevQ.set(q);
            prevVel = vel;
            pitchRate = yawRate = rollRate = 0;
            gEstimate = 1;
        }
        float target = active ? (float) smoothstep(0.25, 3.5, speed()) : 0f;
        rotorAngle = (rotorAngle + rotorStep) % 360f;
        float rpmStep = active ? 2.5f + throttle * 10f + (overdrive ? 5f : 0f) : 0;
        rotorStep += (rpmStep - rotorStep) * .14f;
        updateControlSurfaces();
        prevBlend = blend;
        blend += (target - blend) * (active ? 0.18f : 0.3f);
        if (blend < 0.002f && !active) blend = 0;
    }

    /** Angular velocity from the orientation change, then the deflections a pilot (or autopilot) would be using. */
    private void updateControlSurfaces() {
        Quaternionf dq = new Quaternionf(prevQ).conjugate().mul(q);
        if (dq.w < 0) dq.set(-dq.x, -dq.y, -dq.z, -dq.w);
        // small-angle: body-frame rotation vector ~ 2 * (x, y, z)
        float px = 2 * dq.x, py = 2 * dq.y, pz = 2 * dq.z;
        if (!active) { px = py = pz = 0; }
        pitchRate += (px - pitchRate) * 0.35f;
        yawRate += (py - yawRate) * 0.35f;
        rollRate += (pz - rollRate) * 0.35f;
        double sp = speed(), prevSp = prevVel.length();
        float turn = (float) Math.sqrt(pitchRate * pitchRate + yawRate * yawRate);
        gEstimate += ((float) (1 + turn * sp * 400 / 9.81) - gEstimate) * 0.25f;

        prevAilL = ailL; prevAilR = ailR; prevFlap = flap; prevRudL = rudL; prevRudR = rudR;
        float k = Mth.clamp(blend, 0, 1);
        double m = mach();
        float roll = Mth.clamp((float) Math.toDegrees(rollRate) * 4f, -28, 28);
        float pitch = Mth.clamp((float) Math.toDegrees(pitchRate) * 5f, -25, 25);
        float yaw = Mth.clamp((float) Math.toDegrees(yawRate) * 5f, -20, 20);
        // landing flaps at low flying speed, air brakes (flaps up) when slowing hard
        float flapT = (float) (25 * k * (1 - smoothstep(0.25, 0.8, m)));
        if (active && prevSp - sp > 0.25) flapT = -35 * k;
        // a little flutter at high speed, more in overdrive
        float flutter = (float) (Math.min(m, 6) * 0.25 + (overdrive ? 1.2 : 0)) * Mth.sin((RemoteFlights.ticks() + entityId) * 1.7f);
        ailL += (k * (roll + flutter) - ailL) * 0.3f;
        ailR += (k * (-roll + flutter) - ailR) * 0.3f;
        flap += (flapT - flap) * 0.15f;
        rudL += (k * (pitch + yaw) - rudL) * 0.3f;
        rudR += (k * (pitch - yaw) - rudR) * 0.3f;
    }

    static double smoothstep(double a, double b, double x) {
        double t = Mth.clamp((x - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
