package com.sakura.aerodrive.client;

import com.sakura.aerodrive.AeroDrive;
import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.AeroSounds;
import com.sakura.aerodrive.common.FlightTier;
import com.sakura.aerodrive.common.FlightPath;
import com.sakura.aerodrive.net.FlightStatePayload;
import com.sakura.aerodrive.net.ServerStatusPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Client-authoritative propulsion flight model.
 * Orientation is a quaternion (no gimbal lock, full 360° rolls and loops); yaw/pitch/roll are only derived from it
 * for the camera and for the server-visible player rotation.
 */
public final class ClientFlightController {
    public static final ClientFlightController INSTANCE = new ClientFlightController();

    // ---- state ----
    public boolean active;
    public boolean overdrive;
    public int tier;
    public float throttle;
    public Vec3 velocity = Vec3.ZERO;
    public final Quaternionf orient = new Quaternionf();
    /** camera-only bank from mouse yaw rate */
    public float cosmeticBank;
    /** speed limiter engaged because the terrain ahead is not loaded */
    public boolean terrainSync;
    public double prevMach;
    private Vec3 prevVelocity = Vec3.ZERO;
    // server feedback
    public boolean serverSkipping;
    public int serverTickets;
    public float serverMspt;
    // effects
    public float flash;
    public int flashColor = 0xFFFFFF;
    /** camera shake 0..1 (sonic booms, impacts) */
    public float shake;
    /** g-load felt by the pilot, smoothed */
    public float gLoad = 1f;
    /** client tick at which the engine was switched on (HUD boot animation) */
    public long engineOnTick;
    public long clientTicks;
    /** last client tick we broke the sound barrier (HUD badge) */
    public long lastBoomTick = -1000;
    public int lastBoomLevel = 1;
    /** seconds until ground impact on the current descent, or -1 */
    public float timeToImpact = -1;
    /** blocks above the ground (water counts), -1 when the ground below isn't loaded */
    public double radarAlt = -1;
    /** current automatic speed cap in Mach (infinite when none applies) */
    public double speedCapMach = Double.POSITIVE_INFINITY;
    /** the low-altitude cap is holding the aircraft below what the throttle asks for */
    public boolean speedLimited;
    /** cruise: hold the current speed when no throttle key is pressed */
    public boolean cruise;
    private double cruiseTarget;
    /** below this speed (blocks/tick) the aircraft is in hover mode: A/D strafe, Space/Shift climb and sink */
    public static final double HOVER_SPEED = 1.5;
    public boolean hovering = true;
    /** highest whole Mach number reached on this acceleration (for the per-Mach effects) */
    public int machLevel;
    public long lastMachTick = -1000;
    /** nose-following part of the velocity (inertial) and the hover drift (strafe / climb / lift-off) */
    private Vec3 mainVel = Vec3.ZERO, drift = Vec3.ZERO;
    /** speed actually flown last tick while terrain pacing held us below the commanded speed, -1 when not paced */
    private double pacedSpeed = -1;
    /** smoothed speed terrain pacing has allowed lately, and how many more ticks the steady pacing cap stays on */
    private double paceRate;
    private int paceHold;
    private int liftoffTicks;
    float launchSwing, launchYaw;
    private Vec3 lastTravel = Vec3.ZERO;
    private long lastFrameNanos;
    // autopilot (testing / benchmarking)
    public final Autopilot autopilot = new Autopilot();

    private ClientFlightController() {}

    public double speed() { return velocity.length(); }
    public double mach() { return velocity.length() / FlightTier.MACH; }

    public double maxMach() {
        if (overdrivePlus) return odPlusCeiling;
        return overdrive ? AeroConfig.OD_MAX_MACH.get() : FlightTier.of(Math.max(1, tier)).maxMach;
    }

    /** OVERDRIVE++ is engaged, and its current speed ceiling in Mach (rises while thrust is held, no fixed top) */
    public boolean overdrivePlus;
    public double odPlusCeiling;

    /**
     * OD++ meteor: holding the overdrive key charges the core ({@link #meteorCharge} 0..1 over three seconds); letting go
     * adds up to {@link com.sakura.aerodrive.common.OverdrivePlus#METEOR_MAX_MACH} to the ceiling at once and the flyer
     * becomes a meteor until it slows down.
     */
    public boolean charging, meteor;
    /** client tick OD++ was engaged (the red screen-edge alarm shows for its first five seconds) */
    public long odPlusTick;
    public float meteorCharge;
    /** Mach all bursts of this OD++ run have added (the server bounds it), and the burst's catch-up ticks */
    public double meteorBonus;
    private int burstTicks;
    public long meteorTick;

    /** At the overdrive top speed: pressing the overdrive key again engages OVERDRIVE++. */
    public boolean odPlusReady() {
        return overdrive && !overdrivePlus && com.sakura.aerodrive.common.OverdrivePlus.enabled()
                && mach() >= AeroConfig.OD_MAX_MACH.get() - 0.15;
    }

    // ------------------------------------------------------------------ engine on/off

    public void toggle(LocalPlayer p) {
        if (active) { setActive(p, false); return; }
        int t = FlightTier.bestTier(p);
        if (t == 0) {
            p.displayClientMessage(Component.translatable("message.aerodrive.no_core"), true);
            return;
        }
        setActive(p, true);
    }

    public void setActive(LocalPlayer p, boolean on) {
        if (on == active) return;
        active = on;
        if (on) {
            tier = FlightTier.bestTier(p);
            orient.identity().rotationY((float) Math.toRadians(-p.getYRot())).rotateX((float) Math.toRadians(p.getXRot()));
            lastSetYaw = p.getYRot();
            lastSetPitch = p.getXRot();
            launchSwing = Mth.cos(p.walkAnimation.position() * .6662f) * Math.min(1f, p.walkAnimation.speed());
            launchYaw = p.yBodyRot;
            cosmeticBank = 0;
            p.bob = p.oBob = 0;
            velocity = p.getDeltaMovement();
            lastTravel = velocity;
            mainVel = velocity;
            drift = Vec3.ZERO;
            prevVelocity = velocity;
            gLoad = 1f;
            throttle = 0;
            cruise = false;
            machLevel = (int) Math.floor(mach());
            hovering = true;
            // lift off the ground before anything else happens; clear walking / sprinting / sneaking state
            liftoffTicks = p.onGround() ? 14 : 0;
            p.getAbilities().flying = false;
            p.stopFallFlying();
            p.setSprinting(false);
            p.setShiftKeyDown(false);
            p.setPose(net.minecraft.world.entity.Pose.STANDING);
            clearWalk(p);
            engineOnTick = clientTicks;
            FlightAudio.startCockpit();
            FlightAudio.ui(AeroSounds.ENGINE_START.get(), 0.9f, 1f);
            FlightAudio.ui(AeroSounds.HUD_BOOT.get(), 0.5f, 1f);
            p.displayClientMessage(Component.translatable("message.aerodrive.engine_on", FlightTier.of(tier).label), true);
        } else {
            overdrive = false;
            overdrivePlus = false;
            endMeteor(p, false);
            cruise = false;
            terrainSync = false;
            serverSkipping = false;
            liftoffTicks = 0;
            autopilot.stop(false);
            FlightAudio.stopCockpit();
            FlightAudio.ui(AeroSounds.ENGINE_STOP.get(), 0.8f, 1f);
            p.setDeltaMovement(velocity.scale(0.2));
            p.displayClientMessage(Component.translatable("message.aerodrive.engine_off"), true);
        }
        sync();
    }

    static void clearWalk(net.minecraft.client.player.AbstractClientPlayer p) {
        // Vanilla interpolates speedOld -> speed. Zero both without advancing the gait.
        p.walkAnimation.setSpeed(0);
        p.walkAnimation.update(0, 1);
    }

    public void toggleOverdrive(LocalPlayer p) {
        if (!active) return;
        if (overdrivePlus) {
            overdrivePlus = false;
            endMeteor(p, false);
            FlightAudio.ui(AeroSounds.HUD_BEEP.get(), 0.6f, 0.8f);
            p.displayClientMessage(Component.translatable("message.aerodrive.odplus_off"), true);
            sync();
            return;
        }
        if (odPlusReady()) {
            overdrivePlus = true;
            odPlusTick = clientTicks;
            odPlusCeiling = AeroConfig.OD_MAX_MACH.get();
            FlightAudio.ui(AeroSounds.OVERDRIVE_ENGAGE.get(), 1f, 1.25f);
            p.displayClientMessage(Component.translatable("message.aerodrive.odplus_on"), true);
            sync();
            return;
        }
        if (overdrive) { overdrive = false; sync(); return; }
        if (tier < 6) {
            p.displayClientMessage(Component.translatable("message.aerodrive.od_need_mk6"), true);
            return;
        }
        if (mach() < AeroConfig.OD_UNLOCK_MACH.get() - 0.01) {
            p.displayClientMessage(Component.translatable("message.aerodrive.od_need_speed",
                    String.format("%.2f", AeroConfig.OD_UNLOCK_MACH.get())), true);
            return;
        }
        overdrive = true;
        FlightEffects.onOverdrive(p);
        sync();
    }

    /** One tick of the overdrive key held down in OD++: charge the meteor. */
    public void chargeMeteor(LocalPlayer p) {
        if (!active || !overdrivePlus) { cancelCharge(); return; }
        if (!charging) {
            charging = true;
            meteorCharge = 0;
            FlightAudio.startMeteorCharge();
        }
        meteorCharge = Math.min(1f, meteorCharge + 1f / com.sakura.aerodrive.common.OverdrivePlus.METEOR_CHARGE_TICKS);
        shake = Math.max(shake, 0.12f * meteorCharge);
    }

    private void cancelCharge() {
        if (charging) FlightAudio.stopMeteorCharge();
        charging = false;
        meteorCharge = 0;
    }

    /** The overdrive key is let go after charging: burst. */
    public void releaseMeteor(LocalPlayer p) {
        float charge = meteorCharge;
        boolean was = charging;
        cancelCharge();
        if (!was || !active || !overdrivePlus || charge < 0.15f) return;
        double add = Math.round(com.sakura.aerodrive.common.OverdrivePlus.METEOR_MAX_MACH * charge * 10) / 10.0;
        double cap = AeroConfig.ODPP_MAX_MACH.get();
        odPlusCeiling += add;
        if (cap > 0) odPlusCeiling = Math.min(odPlusCeiling, cap);
        meteorBonus += add;
        if (cruise) cruiseTarget = odPlusCeiling * FlightTier.MACH;
        meteor = true;
        burstTicks = 12; // reach the new ceiling in about half a second
        meteorTick = clientTicks;
        FlightAudio.ui(AeroSounds.METEOR_RELEASE.get(), 1f, 1f);
        FlightEffects.onMeteor(p, this);
        p.displayClientMessage(Component.translatable("message.aerodrive.meteor_on", String.format("%.0f", add)), true);
        sync();
    }

    private void endMeteor(LocalPlayer p, boolean announce) {
        cancelCharge();
        burstTicks = 0;
        if (!meteor) return;
        meteor = false;
        if (announce) p.displayClientMessage(Component.translatable("message.aerodrive.meteor_off"), true);
        sync();
    }

    public void toggleCruise(LocalPlayer p) {
        if (!active) return;
        cruise = !cruise;
        cruiseTarget = cruise ? mainVel.length() : 0;
        FlightAudio.ui(AeroSounds.HUD_BEEP.get(), 0.5f, cruise ? 1.3f : 0.9f);
        p.displayClientMessage(Component.translatable(cruise ? "message.aerodrive.cruise_on" : "message.aerodrive.cruise_off"), true);
    }

    private void sync() {
        if (Minecraft.getInstance().getConnection() != null)
            PacketDistributor.sendToServer(new FlightStatePayload(active, overdrive, overdrivePlus, overdrivePlus ? (float) meteorBonus : 0f));
    }

    public void onServerStatus(ServerStatusPayload p) {
        serverSkipping = p.skipping();
        serverTickets = p.lookaheadTickets();
        serverMspt = p.mspt();
    }

    public void reset() {
        FlightAudio.stopCockpit();
        active = false; overdrive = false; overdrivePlus = false; velocity = Vec3.ZERO; mainVel = Vec3.ZERO; drift = Vec3.ZERO; pacedSpeed = -1; paceHold = 0; throttle = 0; cruise = false;
        serverSkipping = false; terrainSync = false; autopilot.stop(false);
    }

    // ------------------------------------------------------------------ input

    /** Mouse look. Returns true when consumed. */
    public boolean onMouseTurn(LocalPlayer p, double dx, double dy) {
        if (!active) return false;
        if (autopilot.running || PlayerMarkers.focus(1) != null) return true;
        adoptExternalRotation(p);
        float yawDeg = (float) (dx * 0.15), pitchDeg = (float) (dy * 0.15);
        orient.rotateY((float) Math.toRadians(-yawDeg)).rotateX((float) Math.toRadians(pitchDeg)).normalize();
        cosmeticBank = Mth.clamp(cosmeticBank + yawDeg * 0.5f, -25f, 25f);
        applyRotationToPlayer(p);
        return true;
    }

    /** Per-frame: roll keys, auto-level, cosmetic bank decay. */
    public void onFrame(Minecraft mc) {
        long now = System.nanoTime();
        float dt = lastFrameNanos == 0 ? 0 : Math.min(0.1f, (now - lastFrameNanos) / 1e9f);
        lastFrameNanos = now;
        flash = Math.max(0, flash - dt * 2.5f);
        shake = Math.max(0, shake - dt * 1.5f);
        LocalPlayer p = mc.player;
        if (!active || p == null || mc.isPaused()) return;
        cosmeticBank *= (float) Math.exp(-dt * 4);
        adoptExternalRotation(p);
        if (autopilot.running || mc.screen != null || PlayerMarkers.focus(1) != null) return;

        boolean left = mc.options.keyLeft.isDown(), right = mc.options.keyRight.isDown();
        float rollRate = (float) Math.toRadians(160) * dt;
        // At the poles there is no horizon to level to. Let manual roll remain fully responsive.
        Vector3f nose = forward();
        float levelWeight = (float) FlightView.smoothstep(.025, .22, Math.hypot(nose.x, nose.z));
        if (hovering) {
            // hover: A/D strafe (see travel); the wings always come back level
            float roll = rollDegrees();
            orient.rotateZ((float) Math.toRadians(-roll) * levelWeight * Math.min(1, dt * 6f));
        } else if (left && !right) orient.rotateZ(-rollRate);
        else if (right && !left) orient.rotateZ(rollRate);
        else if (AeroClientConfig.AUTO_LEVEL.get()) {
            float roll = rollDegrees();
            if (Math.abs(roll) < 70) orient.rotateZ((float) Math.toRadians(-roll) * levelWeight * Math.min(1, dt * 1.5f));
        }
        orient.normalize();
        applyRotationToPlayer(p);
    }

    // ------------------------------------------------------------------ orientation helpers

    public Vector3f forward() { return orient.transform(new Vector3f(0, 0, 1)); }

    public float yawDegrees() {
        Vector3f f = forward();
        if (f.x * f.x + f.z * f.z < 1e-8f && Float.isFinite(lastSetYaw)) return lastSetYaw;
        return (float) Math.toDegrees(Math.atan2(-f.x, f.z));
    }

    public float pitchDegrees() {
        Vector3f f = forward();
        return (float) Math.toDegrees(Math.atan2(-f.y, Math.hypot(f.x, f.z)));
    }

    /** Roll of the quaternion relative to the un-rolled frame with the same forward vector; positive = right wing down. */
    public float rollDegrees() {
        Vector3f f = forward();
        // At vertical pitch keep the last yaw as a reference instead of snapping the bank to zero.
        float yaw = f.x * f.x + f.z * f.z < 1e-8f && Float.isFinite(lastSetYaw)
                ? (float) Math.toRadians(lastSetYaw) : (float) Math.atan2(-f.x, f.z);
        float pitch = (float) Math.atan2(-f.y, Math.hypot(f.x, f.z));
        Quaternionf q0 = new Quaternionf().rotationY(-yaw).rotateX(pitch);
        Vector3f u = orient.transform(new Vector3f(0, 1, 0));
        Vector3f u0 = q0.transform(new Vector3f(0, 1, 0));
        Vector3f r0 = q0.transform(new Vector3f(1, 0, 0));
        return (float) Math.toDegrees(Math.atan2(-u.dot(r0), u.dot(u0)));
    }

    private float lastSetYaw = Float.NaN, lastSetPitch = Float.NaN;

    private void applyRotationToPlayer(LocalPlayer p) {
        float yaw = yawDegrees();
        float newYaw = p.getYRot() + Mth.wrapDegrees(yaw - p.getYRot());
        float pitch = Mth.clamp(pitchDegrees(), -90f, 90f);
        // move the previous-tick angles by the same delta (like Entity#turn): render interpolation then never lags
        // behind the live orientation, which is what made the camera and body judder against each other
        float dYaw = newYaw - p.getYRot(), dPitch = pitch - p.getXRot();
        p.yRotO += dYaw;
        p.xRotO += dPitch;
        p.yHeadRotO += newYaw - p.getYHeadRot();
        p.yBodyRotO += newYaw - p.yBodyRot;
        p.setYRot(newYaw);
        p.setXRot(pitch);
        p.setYHeadRot(newYaw);
        p.yBodyRot = newYaw;
        lastSetYaw = newYaw;
        lastSetPitch = pitch;
    }

    public void resyncRotation(LocalPlayer p) { applyRotationToPlayer(p); }

    /** If something else rotated the player (teleport, command, another mod), rebuild the quaternion from it. */
    private void adoptExternalRotation(LocalPlayer p) {
        if (Float.isNaN(lastSetYaw)) { lastSetYaw = p.getYRot(); lastSetPitch = p.getXRot(); return; }
        if (Math.abs(p.getYRot() - lastSetYaw) > 0.01f || Math.abs(p.getXRot() - lastSetPitch) > 0.01f) {
            orient.identity().rotationY((float) Math.toRadians(-p.getYRot())).rotateX((float) Math.toRadians(p.getXRot()));
            lastSetYaw = p.getYRot();
            lastSetPitch = p.getXRot();
        }
    }

    // ------------------------------------------------------------------ physics (called from Player#travel)

    public boolean travel(LocalPlayer p) {
        if (!active) return false;
        if (p.isPassenger() || p.isSpectator() || !p.isAlive()) { setActive(p, false); return false; }
        Minecraft mc = Minecraft.getInstance();
        tier = FlightTier.bestTier(p);
        if (tier == 0) { setActive(p, false); return false; }
        if (overdrive && tier < 6) { overdrive = false; overdrivePlus = false; sync(); }
        adoptExternalRotation(p);

        lastTravel = velocity;
        // ---- input ----
        boolean fwd = false, back = false, left = false, right = false, up = false, down = false;
        double pursuit = PlayerMarkers.pursue(this, p);
        double apTarget = -1;
        if (pursuit >= 0) {
            apTarget = pursuit / FlightTier.MACH;
        } else if (autopilot.running) {
            autopilot.tick(this, p);
            apTarget = !autopilot.running || autopilot.braking ? 0 : autopilot.goal();
        } else if (mc.screen == null) {
            fwd = mc.options.keyUp.isDown();
            back = mc.options.keyDown.isDown();
            left = mc.options.keyLeft.isDown();
            right = mc.options.keyRight.isDown();
            up = mc.options.keyJump.isDown();
            down = mc.options.keyShift.isDown();
        }
        if (overdrive && speed() < AeroConfig.OD_UNLOCK_MACH.get() * 0.7 * FlightTier.MACH) { overdrive = false; overdrivePlus = false; sync(); }
        // OVERDRIVE++ ends once the flyer has coasted back below Mach 9
        if (overdrivePlus && speed() < (AeroConfig.OD_MAX_MACH.get() - 1) * FlightTier.MACH) { overdrivePlus = false; endMeteor(p, false); sync(); }
        if (!overdrivePlus) { meteorBonus = 0; if (charging || meteor) endMeteor(p, false); }

        // ---- speed: linear. W accelerates while held, S brakes, nothing = coast down (or hold, in cruise) ----
        updateRadarAltitude(p);
        speedCapMach = lowAltitudeCap(p);
        double topSpeed = maxMach() * FlightTier.MACH;
        double allowed = Math.min(maxMach(), speedCapMach) * FlightTier.MACH;
        double accel = overdrive ? 2.6 : FlightTier.of(tier).accel;
        double brake = overdrive ? 2.6 : FlightTier.of(tier).brake;
        double speed = mainVel.length();
        // meteor burst: catch up with the raised ceiling in about half a second
        if (burstTicks > 0) { accel = Math.max(accel, (allowed - speed) / burstTicks); burstTicks--; }
        float thrTarget;
        if (apTarget >= 0) {
            double t = Math.min(apTarget * FlightTier.MACH, allowed);
            if (speed < t) { speed = Math.min(t, speed + accel); thrTarget = 1f; }
            else { speed = Math.max(t, speed - brake); thrTarget = (float) (t / topSpeed); }
        } else if (fwd && !back) {
            if (speed < allowed) speed = Math.min(allowed, speed + accel);
            thrTarget = 1f;
        } else if (back && !fwd) {
            speed = Math.max(0, speed - brake * 1.5);
            thrTarget = 0f;
            if (speed < HOVER_SPEED) cruise = false;
        } else if (cruise) {
            // Terrain pacing is temporary. Return to the requested cruise speed under normal acceleration.
            double goal = Math.min(cruiseTarget, allowed);
            if (speed < goal) speed = Math.min(goal, speed + accel);
            thrTarget = (float) (speed / topSpeed);
        } else {
            speed = Math.max(0, speed - coastDecel(p, speed));
            thrTarget = speed > HOVER_SPEED ? 0.08f : 0.04f;
        }
        if (speed > allowed) speed = Math.max(allowed, speed - Math.max(brake, speed * 0.09)); // air brakes
        if (cruise && (fwd != back)) {
            if (back) cruiseTarget = speed;
            else cruiseTarget = Math.max(speed, Math.min(allowed, cruiseTarget + accel));
        }
        // OVERDRIVE++: while the pilot keeps demanding thrust and is actually at the ceiling, the ceiling creeps up
        if (overdrivePlus && (fwd || cruise || apTarget > odPlusCeiling) && speed >= odPlusCeiling * FlightTier.MACH * 0.98
                && speedCapMach == Double.POSITIVE_INFINITY) {
            double cap = AeroConfig.ODPP_MAX_MACH.get();
            odPlusCeiling += AeroConfig.ODPP_RAMP.get() / 20.0;
            if (cap > 0) odPlusCeiling = Math.min(odPlusCeiling, cap);
            if (cruise) cruiseTarget = odPlusCeiling * FlightTier.MACH;
        }
        // the meteor lasts as long as the flyer keeps its speed; easing off (or being held back) ends it
        if (meteor && burstTicks == 0 && speed < odPlusCeiling * FlightTier.MACH * 0.92) endMeteor(p, true);
        speedLimited = speedCapMach < maxMach() && speed >= speedCapMach * FlightTier.MACH * 0.97;
        throttle = Mth.clamp(throttle + (thrTarget - throttle) * 0.2f, 0f, 1f);
        hovering = speed < HOVER_SPEED && liftoffTicks == 0;

        // inertia: velocity direction chases the nose; grip falls with speed
        Vector3f f = forward();
        Vec3 nose = new Vec3(f.x, f.y, f.z);
        Vec3 dir = mainVel.lengthSqr() > 1e-6 ? mainVel.normalize() : nose;
        double steering = grip(speed);
        if (pursuit >= 0) steering = Math.max(steering, .75);
        dir = dir.lerp(nose, steering);
        if (dir.lengthSqr() < 1e-6) dir = nose;
        mainVel = dir.normalize().scale(speed);

        // hover drift: lift-off after engine start, A/D strafe and Space/Shift climb/sink while hovering
        Vec3 driftTarget = Vec3.ZERO;
        if (liftoffTicks > 0) {
            liftoffTicks--;
            driftTarget = new Vec3(0, 0.3, 0);
        } else if (hovering) {
            double yawRad = Math.toRadians(yawDegrees());
            Vec3 rightV = new Vec3(-Math.cos(yawRad), 0, -Math.sin(yawRad));
            double sx = (right ? 1 : 0) - (left ? 1 : 0), sy = (up ? 1 : 0) - (down ? 1 : 0);
            driftTarget = rightV.scale(sx * 0.45).add(0, sy * 0.4, 0);
        }
        drift = drift.add(driftTarget.subtract(drift).scale(liftoffTicks > 0 ? 0.5 : 0.25));
        velocity = mainVel.add(drift);

        Vec3 commanded = velocity;
        velocity = governor(p, velocity);
        // Terrain pacing caps how far we move this tick, but the commanded speed is kept (it used to be cut to the paced
        // speed, so every missing chunk dropped the flyer to a standstill and it had to accelerate all over again).
        // When the terrain arrives, catch up with the commanded speed in about half a second rather than in one jump.
        // While terrain is arriving slowly, hold a steady speed: the average of what the terrain ahead has allowed over
        // the last ~1.5 s (bursts and stalls alike), +10 %. Racing to the end of the loaded terrain and stopping there
        // was stop-and-go; flying at the arrival rate keeps a reserve of loaded terrain ahead.
        double allowedNow = velocity.length();
        if (terrainSync) paceHold = 60; else if (paceHold > 0) paceHold--;
        paceRate = paceHold > 0 ? paceRate + (allowedNow - paceRate) / 30.0 : allowedNow;
        if (paceHold > 0) {
            double l = velocity.length(), cap = Math.max(paceRate * 1.1, 2.0);
            if (l > cap) velocity = velocity.scale(cap / l);
        }
        if (pacedSpeed >= 0) {
            double l = velocity.length(), lim = pacedSpeed + Math.max(brake * 3, 2.0);
            if (l > lim) velocity = velocity.scale(lim / l);
        }
        boolean paced = velocity.lengthSqr() < commanded.lengthSqr() - 1e-6;
        pacedSpeed = paced ? velocity.length() : -1;
        // g-load = load factor: the acceleration the airframe has to produce besides thrust along the path
        // (turning + holding up against gravity), in g. 1 block = 1 m, 20 ticks/s.
        Vec3 acc = velocity.subtract(prevVelocity).scale(400.0).add(0, 9.81, 0);
        if (velocity.lengthSqr() > 0.25) {
            Vec3 vdir = velocity.normalize();
            acc = acc.subtract(vdir.scale(acc.dot(vdir)));
        }
        float load = (float) Math.min(acc.length() / 9.81, 40);
        gLoad += (load - gLoad) * 0.15f;
        prevVelocity = velocity;

        // move in short sub-steps so collision stays exact at any speed
        Vec3 v = velocity;
        double len = v.length();
        int steps = Math.max(1, (int) Math.ceil(len / 6.0));
        Vec3 step = v.scale(1.0 / steps);
        boolean hitX = false, hitY = false, hitZ = false;
        for (int i = 0; i < steps; i++) {
            Vec3 before = p.position();
            p.move(MoverType.SELF, step);
            Vec3 moved = p.position().subtract(before);
            hitX |= Math.abs(moved.x - step.x) > 1e-4;
            hitY |= Math.abs(moved.y - step.y) > 1e-4;
            hitZ |= Math.abs(moved.z - step.z) > 1e-4;
            if (hitX || hitY || hitZ) {
                step = new Vec3(hitX ? 0 : step.x, hitY ? 0 : step.y, hitZ ? 0 : step.z);
                if (step.lengthSqr() < 1e-8) break;
            }
        }
        if (hitX || hitY || hitZ) {
            if (len > FlightTier.MACH * 0.5) FlightEffects.onImpact(p, len);
            velocity = new Vec3(hitX ? 0 : velocity.x, hitY ? 0 : velocity.y, hitZ ? 0 : velocity.z).scale(hitX || hitZ ? 0.5 : 1);
            if (cruise) cruiseTarget = Math.min(cruiseTarget, velocity.length());
            drift = new Vec3(hitX ? 0 : drift.x, hitY ? 0 : drift.y, hitZ ? 0 : drift.z);
        }
        if (hitX || hitY || hitZ || !paced) mainVel = velocity.subtract(drift);
        p.setDeltaMovement(velocity);
        p.resetFallDistance();
        clearWalk(p);

        // touching the ground switches the engine off (after the lift-off grace period)
        if (p.onGround() && liftoffTicks == 0 && clientTicks - engineOnTick > 10 && !autopilot.running) {
            setActive(p, false);
            p.displayClientMessage(Component.translatable("message.aerodrive.landed"), true);
            return true;
        }

        // every whole Mach number crossed on the way up gets its own shock effect
        double mach = mach();
        int level = (int) Math.floor(mach);
        if (level > machLevel && level >= 1) {
            for (int l = machLevel + 1; l <= Math.min(level, 20); l++) FlightEffects.onMachLevel(p, l);
            lastMachTick = clientTicks;
        }
        // re-arm a level once we have dropped clearly below it
        if (mach < machLevel - 0.1) machLevel = Math.max(0, (int) Math.floor(mach + 0.1));
        else machLevel = Math.max(machLevel, level);
        prevMach = mach;
        return true;
    }

    /**
     * How much of the way from the current flight path to the nose the velocity turns per tick. Falls with speed
     * (inertia), but never below 0.16 so the flight path catches up with the stick within ~0.3 s even at Mach 30.
     */
    static double grip(double speed) {
        return Mth.clamp(0.6 / (1.0 + speed / 30.0), 0.16, 0.6);
    }

    /** Interpolate actual travel. A nose prediction snaps back every tick while terrain limits a dive. */
    public Vec3 displayVelocity(float pt) {
        return lastTravel.lerp(velocity, Mth.clamp(pt, 0f, 1f));
    }

    /**
     * Engine idle, no keys: the only thing slowing us is aerodynamic drag, a = rho * v^2 * Cd(M) / (2 * beta),
     * with beta = m / (Cd0 * A) the ballistic coefficient (config, default 12000 kg/m^2 ~ a jet coasting with
     * the throttle at idle). Cd rises through the transonic drag hump and eases off again at high Mach. Air density
     * falls with altitude (1 block = 1 m, scale height 8.5 km). Near hover speed a small station-keeping brake
     * brings the flyer to a stop, which pure v^2 drag never would.
     * Returns the speed lost this tick, in blocks/tick.
     */
    private double coastDecel(LocalPlayer p, double speed) {
        double v = speed * 20; // m/s
        double mach = v / 343.0;
        double cd = mach < 0.8 ? 1.0
                : mach < 1.1 ? 1.0 + (mach - 0.8) / 0.3            // transonic drag rise: x2 at Mach 1.1
                : Math.max(1.2, 2.0 - (mach - 1.1) * 0.4);          // wave drag eases off, never below 1.2
        double rho = 1.225 * Math.exp(-Math.max(0, p.getY() - 63) / 8500.0);
        double a = rho * v * v * cd / (2 * AeroConfig.COAST_BALLISTIC.get()); // m/s^2
        double perTick = a / 400.0; // (m/s^2) * (1/20 s) -> m/s per tick -> /20 -> blocks/tick per tick
        if (speed < HOVER_SPEED * 2) perTick += 0.025;
        return perTick;
    }

    private void updateRadarAltitude(LocalPlayer p) {
        int bx = Mth.floor(p.getX()), bz = Mth.floor(p.getZ());
        if (!p.level().getChunkSource().hasChunk(bx >> 4, bz >> 4)) { radarAlt = -1; return; }
        int ground = p.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz);
        radarAlt = Math.max(0, p.getY() - ground);
    }

    /**
     * Low-altitude speed limit (Mach). Below the build limit there is terrain to hit and the server has to stream
     * or generate every chunk we cross, so speed is capped, more tightly the closer we are to the ground.
     * When diving, the limit looks one second ahead so the air brakes come on before we cross the build limit.
     */
    private double lowAltitudeCap(LocalPlayer p) {
        double ceiling = p.level().getMaxBuildHeight();
        double yAhead = p.getY() + Math.min(0, velocity.y * 20);
        if (yAhead >= ceiling) return Double.POSITIVE_INFINITY;
        double radar = radarAlt < 0 ? -1 : Math.max(0, radarAlt + Math.min(0, velocity.y * 10));
        return FlightSettings.cap(radar);
    }

    /**
     * Terrain-sync governor: below the build limit we never fly into a chunk the client doesn't have,
     * because collision there would silently pass. Above the build limit nothing can be hit, so flight is free
     * (this is what makes server-side chunk skipping safe). Descending into unloaded terrain is clamped at the ceiling.
     */
    private Vec3 governor(LocalPlayer p, Vec3 v) {
        terrainSync = false;
        double len = v.length();
        if (len < 1e-3) return v;
        Level level = p.level();
        double ceiling = level.getMaxBuildHeight() + 2;
        Vec3 pos = p.position();
        Vec3 dir = v.scale(1.0 / len);
        if (pos.y >= ceiling && dir.y >= 0) return v;
        // Start the sweep where the flight path actually enters terrain altitude. Never
        // require chunks at orbital height or ignore a hole on a diagonal corner.
        double start = pos.y >= ceiling ? (pos.y - ceiling) / -dir.y : 0;
        var cache = level.getChunkSource();
        int view = Math.max(2, Minecraft.getInstance().options.getEffectiveRenderDistance());
        // Sparse terrain arrives in bursts. Reserve up to a second of known flight path
        // instead of racing across the entire batch and stopping at its last block.
        double fill = Math.min(1, cache.getLoadedChunksCount() / (double) (view * view));
        double bufferTicks = 21 - 5 * fill;
        double lookahead = Math.max(len, Math.min(len * bufferTicks + 1, 13.0 * view));
        if (pos.y >= ceiling) {
            // Begin checking the projected entry before a fast dive reaches the ceiling.
            if (start > len * 9) return v;
            lookahead = Math.max(lookahead, start + Math.min(96, len * 4));
        }
        if (dir.y > 0) lookahead = Math.min(lookahead, (ceiling - pos.y) / dir.y);
        double radius = p.getBbWidth() * 0.5 + 0.01;
        double first = FlightPath.walk(pos.x + dir.x * start, pos.z + dir.z * start,
                dir.x, dir.z, radius, lookahead - start, (x, z, distance) -> cache.hasChunk(x, z));
        if (!Double.isFinite(first)) return v;
        if (pos.y >= ceiling) {
            if (start + first > len * 7) return v;
            terrainSync = true;
            var glide = FlightPath.glide(pos.y - ceiling, -v.y, len, prevVelocity.length());
            double horizontal = v.horizontalDistance();
            double yaw = Math.toRadians(p.getYRot());
            double dx = horizontal > .001 ? v.x / horizontal : -Math.sin(yaw);
            double dz = horizontal > .001 ? v.z / horizontal : Math.cos(yaw);
            return new Vec3(dx * glide.horizontal(), -glide.down(), dz * glide.horizontal());
        }
        double allowed = FlightPath.safeSpeed(first, len, bufferTicks);
        terrainSync = allowed < len;
        return terrainSync ? dir.scale(allowed) : v;
    }

    public static void log(String msg) {
        AeroDrive.LOG.info("[AeroDrive] {}", msg);
    }
}
