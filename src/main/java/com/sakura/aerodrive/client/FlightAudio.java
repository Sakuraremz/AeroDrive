package com.sakura.aerodrive.client;

import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.AeroSounds;
import com.sakura.aerodrive.common.FlightTier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/**
 * Layered engine audio.
 * <p>
 * Cockpit (the local flyer): hum + turbine whine + supersonic roar + wind + overdrive plasma, mixed by throttle and Mach.
 * <p>
 * Other flyers are spatial: every layer is positioned on the flyer and we do the distance law ourselves
 * (OpenAL attenuation is fixed when a sound starts, ours follows speed). On top of that:
 * <ul>
 *   <li>Doppler shift from the source and listener velocities along the line of sight (1 Mach = 17.15 blocks/tick)</li>
 *   <li>Mach cone: a supersonic flyer is silent until its shock cone sweeps over you, which is the sonic boom</li>
 *   <li>fly-by: a real fly-by recording, timed so its peak lands on the predicted closest approach</li>
 *   <li>layers: a live twin fan at idle, with near and distant jet recordings under load</li>
 * </ul>
 */
public final class FlightAudio {
    static final double C = FlightTier.MACH;

    /** Looping layer whose position / volume / pitch are recomputed every tick by its owner. */
    static final class Loop extends AbstractTickableSoundInstance {
        private final Consumer<Loop> update;
        boolean kill;

        Loop(SoundEvent ev, boolean cockpit, Consumer<Loop> update) {
            super(ev, SoundSource.PLAYERS, RandomSource.create());
            this.update = update;
            this.looping = true;
            this.delay = 0;
            this.volume = 0.0001f;
            this.relative = cockpit;
            // we apply distance falloff ourselves; position is still used for 3D panning
            this.attenuation = SoundInstance.Attenuation.NONE;
        }

        @Override public boolean canStartSilent() { return true; }

        @Override
        public void tick() {
            if (kill) {
                volume *= .48f;
                if (volume < .001f) stop();
                return;
            }
            update.accept(this);
        }

        void set(Vec3 pos, float vol, float pitch) {
            if (pos != null) { this.x = pos.x; this.y = pos.y; this.z = pos.z; }
            // Smooth the cockpit's throttle/streaming fluctuations without blurring remote fly-bys.
            float attack = vol > volume ? .29f : .19f;
            this.volume = Mth.lerp(relative ? attack : .72f, this.volume, Math.max(0f, vol));
            this.pitch = Mth.lerp(relative ? .23f : .74f, this.pitch, Mth.clamp(pitch, .5f, 2f));
        }

        void end() { kill = true; }
    }

    private static Loop start(SoundEvent ev, boolean cockpit, Consumer<Loop> update) {
        Loop l = new Loop(ev, cockpit, update);
        Minecraft.getInstance().getSoundManager().play(l);
        return l;
    }

    // ------------------------------------------------------------------ cockpit

    private static Loop[] cockpit;

    public static void startCockpit() {
        stopCockpit();
        ClientFlightController c = ClientFlightController.INSTANCE;
        cockpit = new Loop[]{
                // electric drive: motor body + inverter whine, both winding up in pitch with speed (like an EV),
                // louder under load (W held)
                start(AeroSounds.ENGINE_HUM.get(), true, l -> {
                    if (!c.active) { l.end(); return; }
                    float f = speedFraction(c.mach(), c.maxMach());
                    float load = loadFraction(c.gLoad);
                    l.set(null, (0.105f + 0.135f * c.throttle) * (1f + .16f * load),
                            motorPitch(f, .78f, .54f) + .018f * load);
                }),
                start(AeroSounds.ENGINE_WHINE.get(), true, l -> {
                    if (!c.active) { l.end(); return; }
                    double m = c.mach();
                    float f = speedFraction(m, c.maxMach());
                    float load = loadFraction(c.gLoad);
                    float v = (.017f + .071f * c.throttle) * (float) (1 - 0.35 * FlightView.smoothstep(2, 5, m));
                    l.set(null, v * (1f + .12f * load), motorPitch(f, .72f, .58f) + .045f * c.throttle + .025f * load);
                }),
                start(AeroSounds.JET_ROAR.get(), true, l -> {
                    if (!c.active) { l.end(); return; }
                    double m = c.mach();
                    l.set(null, (.16f + .12f * c.throttle) * (float) FlightView.smoothstep(.55, 1.75, m), 0.8f + 0.05f * (float) Math.min(m, 8));
                }),
                start(AeroSounds.WIND.get(), true, l -> {
                    if (!c.active) { l.end(); return; }
                    double m = c.mach();
                    float load = loadFraction(c.gLoad);
                    l.set(null, 0.155f * (float) FlightView.smoothstep(.12, 1.9, m) * (1f + .22f * load),
                            .72f + .062f * (float) Math.min(m, 7) + .025f * load);
                }),
                start(AeroSounds.OVERDRIVE_LOOP.get(), true, l -> {
                    if (!c.active) { l.end(); return; }
                    l.set(null, c.overdrive ? 0.19f : 0f, 0.9f + 0.03f * (float) Math.min(c.mach(), 10));
                }),
                start(AeroSounds.METEOR_LOOP.get(), true, l -> {
                    if (!c.active) { l.end(); return; }
                    l.set(null, c.meteor ? 0.42f : 0f, 1f);
                }),
        };
    }

    /** 0..1: how far up its speed range the drive is. */
    static float speedFraction(double mach, double maxMach) {
        return (float) Mth.clamp(mach / Math.max(0.5, maxMach), 0, 1);
    }

    /** Motor pitch: rises with speed, a little faster at the bottom of the range (sqrt-ish), like a motor winding up. */
    static float motorPitch(float f, float base, float span) {
        return base + span * (float) Math.pow(f, 0.7);
    }

    /** Aerodynamic load above one g, limited so a hard turn cannot flatten the mix. */
    static float loadFraction(double g) {
        return (float) Mth.clamp((g - 1.0) / 5.0, 0.0, 1.0);
    }

    /** Minecraft can stop our loops behind our back (sound reload, device change): bring them back while flying. */
    public static void keepCockpitAlive() {
        if (!ClientFlightController.INSTANCE.active || cockpit == null) return;
        for (Loop l : cockpit) if (l.isStopped()) { startCockpit(); return; }
    }

    public static void stopCockpit() {
        if (cockpit != null) for (Loop l : cockpit) l.end();
        cockpit = null;
    }

    private static SimpleSoundInstance meteorCharge;

    /** The OD++ meteor charge-up (3.45 s, matching the 3 s charge); stopped as soon as the key is let go. */
    static void startMeteorCharge() {
        stopMeteorCharge();
        meteorCharge = SimpleSoundInstance.forUI(AeroSounds.METEOR_CHARGE.get(), 1f, 0.8f);
        Minecraft.getInstance().getSoundManager().play(meteorCharge);
    }

    static void stopMeteorCharge() {
        if (meteorCharge != null) Minecraft.getInstance().getSoundManager().stop(meteorCharge);
        meteorCharge = null;
    }

    public static void ui(SoundEvent ev, float volume, float pitch) {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(ev, pitch, volume));
    }

    public static void playAt(Vec3 pos, SoundEvent ev, float volume, float pitch) {
        var level = Minecraft.getInstance().level;
        if (level != null) level.playLocalSound(pos.x, pos.y, pos.z, ev, SoundSource.PLAYERS, volume, pitch, false);
    }

    // ------------------------------------------------------------------ other flyers

    // Client-local sound, driven by the same pose stream as the player's wings.
    private static final SoundEvent DRIVE = SoundEvent.createVariableRangeEvent(
            com.sakura.aerodrive.AeroDrive.id("remote_drive"));

    static final class RemoteLayers {
        Loop drive, jet, farJet, od;
        Vec3 pos = Vec3.ZERO;
        float doppler = 1f, cone, motor, near, far, spool, motion, exhaust, load, occlusion = 1f, occlusionTarget = 1f;
        long nextOcclusionCheck;
        boolean live;
        long nextCheck;

        private static boolean missing(Loop l) {
            return l == null || l.isStopped() || !Minecraft.getInstance().getSoundManager().isActive(l);
        }

        private Loop play(SoundEvent ev, Consumer<Loop> update) {
            Loop l = new Loop(ev, false, update);
            // Set position and pitch before handing the first buffer to OpenAL.
            update.accept(l);
            Minecraft.getInstance().getSoundManager().play(l);
            return l;
        }

        void ensure(FlightView v) {
            var options = Minecraft.getInstance().options;
            if (options.getSoundSourceVolume(SoundSource.PLAYERS) <= 0 ||
                    options.getSoundSourceVolume(SoundSource.MASTER) <= 0) {
                stop();
                return;
            }
            long tick = RemoteFlights.ticks();
            boolean check = tick >= nextCheck;
            if (check) nextCheck = tick + 20;
            if (!live) {
                live = true;
                debug("remote start id=%d drive at %.1f %.1f %.1f", v.entityId, pos.x, pos.y, pos.z);
            }
            if (drive == null || check && missing(drive)) {
                if (drive != null) drive.end();
                drive = play(DRIVE, l -> l.set(pos, motor * cone * occlusion * (.43f + .19f * spool + .08f * load),
                        (.88f + .31f * spool + .23f * motion + .045f * load) * doppler));
            }
            if (jet == null || check && missing(jet)) {
                if (jet != null) jet.end();
                jet = play(AeroSounds.REMOTE_JET.get(), l ->
                        l.set(pos, near * cone * exhaust * occlusion * (1f + .14f * load),
                                (.76f + .20f * spool + .09f * motion + .035f * load) * doppler));
            }
            if (farJet == null || check && missing(farJet)) {
                if (farJet != null) farJet.end();
                farJet = play(AeroSounds.REMOTE_JET_FAR.get(), l ->
                        l.set(pos, far * cone * exhaust * occlusion, (.79f + .13f * spool + .08f * motion) * doppler));
            }
            if (v.overdrive && (od == null || check && missing(od))) {
                if (od != null) od.end();
                od = play(AeroSounds.OVERDRIVE_LOOP.get(), l -> l.set(pos, near * cone * occlusion * .32f, doppler));
            } else if (!v.overdrive && od != null) {
                od.end();
                od = null;
            }
        }

        void stop() {
            if (!live) return;
            if (drive != null) drive.end();
            if (jet != null) jet.end();
            if (farJet != null) farJet.end();
            if (od != null) od.end();
            drive = jet = farJet = od = null;
            live = false;
            spool = cone = 0;
            occlusion = occlusionTarget = 1f;
            nextOcclusionCheck = 0;
            nextCheck = 0;
            debug("remote stop, fading engine layers");
        }
    }

    /**
     * One-shot that keeps panning toward a moving flyer: it sits a few blocks from the listener in the flyer's
     * direction (so OpenAL distance never fades it, we set the volume) and follows the flyer every tick.
     */
    static final class Follow extends AbstractTickableSoundInstance {
        private final int entityId;
        private Vec3 dir;

        Follow(SoundEvent ev, int entityId, Vec3 dir, float vol, float pitch) {
            super(ev, SoundSource.PLAYERS, RandomSource.create());
            this.entityId = entityId;
            this.dir = dir;
            this.volume = vol;
            this.pitch = Mth.clamp(pitch, 0.5f, 2f);
            this.attenuation = SoundInstance.Attenuation.NONE;
            place();
        }

        private void place() {
            Minecraft mc = Minecraft.getInstance();
            Vec3 listener = mc.gameRenderer.getMainCamera().getPosition();
            Entity e = mc.level == null ? null : mc.level.getEntity(entityId);
            Vec3 source = RemoteFlights.source(entityId, e);
            if (source != null) {
                Vec3 d = source.add(0, 0.9, 0).subtract(listener);
                if (d.lengthSqr() > 1e-4) dir = d.normalize();
            }
            Vec3 at = listener.add(dir.scale(4));
            x = at.x; y = at.y; z = at.z;
        }

        @Override public void tick() { place(); }
    }

    // fly-by samples: the tick of the closest-approach peak inside each (tools/import_freesound.py prints them)
    static final float FLYBY_SLOW_PEAK = 2.15f * 20, FLYBY_FAST_PEAK = 2.6f * 20;

    static double maxMachOf(FlightView v) {
        if (v.overdrivePlus) return Math.max(com.sakura.aerodrive.common.AeroConfig.OD_MAX_MACH.get(), v.mach());
        return v.overdrive ? com.sakura.aerodrive.common.AeroConfig.OD_MAX_MACH.get()
                : com.sakura.aerodrive.common.FlightTier.of(Math.max(1, v.tier)).maxMach;
    }

    static float falloff(double d, double r0) {
        return (float) (1.0 / (1.0 + (d / r0) * (d / r0)));
    }

    // A shock wave already in flight survives the emitter leaving the relay radius.
    private record Wave(long due, FlightView flyer, Vec3 crossing, double miss, double mach) {}
    private static final java.util.List<Wave> waves = new java.util.ArrayList<>();

    static void clearWaves() { waves.clear(); }

    static void tickWaves(Minecraft mc) {
        if (mc.level == null || mc.player == null) { clearWaves(); return; }
        waves.removeIf(w -> {
            if (w.due > RemoteFlights.ticks()) return false;
            onBoomReachesListener(w.flyer, w.crossing, w.miss, w.mach);
            return true;
        });
    }

    static void tickRemote(Minecraft mc, FlightView v, Vec3 position) {
        RemoteLayers a = v.audio;
        Vec3 listener = mc.gameRenderer.getMainCamera().getPosition();
        Vec3 src = position.add(0, 0.9, 0);
        double d = listener.distanceTo(src);
        if (!v.active || d > 1500) {
            a.stop();
            v.wasInsideCone = true;
            v.prevDistance = Double.NaN;
            v.previousRelative = null;
            return;
        }
        a.pos = src;

        // Terrain and solid structures muffle the continuous engine layers. Keep a small residual so a nearby
        // passage does not become unnaturally silent behind one block, then smooth the result over a few ticks.
        if (RemoteFlights.ticks() >= a.nextOcclusionCheck) {
            a.nextOcclusionCheck = RemoteFlights.ticks() + 4;
            float wantedOcclusion = 1f;
            if (d > 8 && d < 512) {
                var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(
                        listener, src, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
                if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) wantedOcclusion = .28f;
            }
            a.occlusionTarget = wantedOcclusion;
        }
        a.occlusion += (a.occlusionTarget - a.occlusion) * (a.occlusionTarget < a.occlusion ? .28f : .16f);

        Vec3 u = d > 1e-3 ? listener.subtract(src).scale(1 / d) : new Vec3(0, 1, 0); // source -> listener
        Vec3 vs = v.vel;
        ClientFlightController c = ClientFlightController.INSTANCE;
        Vec3 vl = c.active ? c.velocity : (mc.player != null ? mc.player.getDeltaMovement() : Vec3.ZERO);

        // Mach cone: supersonic source is only audible once its shock cone has passed the listener
        double m = vs.length() / C;
        boolean inside = true;
        if (m > 1.0 && vs.lengthSqr() > 1e-6) {
            double cosMu = Math.sqrt(1 - 1 / (m * m)); // cos of the cone half-angle, sin(mu) = 1/M
            inside = u.dot(vs.normalize().scale(-1)) >= cosMu;
        }
        Vec3 relative = src.subtract(listener);
        long now = RemoteFlights.ticks();
        if (v.bridgedTicks > 2) {
            v.previousRelative = relative.subtract(v.vel.scale(v.bridgedTicks));
            debug("restored pass id=%d span=%d ticks", v.entityId, v.bridgedTicks);
        }
        if (m > 1 && v.previousRelative != null && now - v.lastWave > 25) {
            // Closest approach between actual samples (also works at multiple chunks per tick).
            Vec3 step = relative.subtract(v.previousRelative);
            if (step.lengthSqr() > 1 && step.dot(vs) > 0 && v.previousRelative.dot(step) < 0 && relative.dot(step) >= 0
                    && step.length() <= (6 + v.bridgedTicks) * vs.length()) {
                double t = -v.previousRelative.dot(step) / step.lengthSqr();
                Vec3 closest = v.previousRelative.add(step.scale(t));
                double miss = closest.length();
                if (miss <= 1200) {
                    // At the Mach cone, longitudinal distance is miss * sqrt(M²-1).
                    long delay = Math.round(miss * Math.sqrt(1 - 1 / (m * m)) / C - Math.max(1, v.bridgedTicks) * (1 - t));
                    v.lastWave = now + Math.max(0, delay);
                    if (delay <= 0) onBoomReachesListener(v, src, miss, m);
                    else waves.add(new Wave(now + delay, v, listener.add(closest), miss, m));
                }
            } else if (inside && !v.wasInsideCone) {
                v.lastWave = now;
                onBoomReachesListener(v, src, d, m);
            }
        }
        v.previousRelative = relative;
        v.wasInsideCone = inside;
        float coneTarget = inside ? 1f : 0f;
        a.cone += (coneTarget - a.cone) * (inside ? 0.6f : 0.35f);

        // Doppler: f' = f (c - vl.u) / (c - vs.u); outside the cone the denominator would go negative, but we're silent there
        double num = C - vl.dot(u), den = Math.max(C * 0.25, C - vs.dot(u));
        a.doppler = (float) Mth.clamp(num / den, 0.5, 2.0);

        // An idling pack still holds the pilot up. Crossfade the continuous rotor into
        // hot exhaust as airspeed rises. No pass trigger or minimum speed is required.
        a.motion = (float) FlightView.smoothstep(.01, .46, m);
        a.load = loadFraction(v.gEstimate);
        a.spool += (v.throttle - a.spool) * (v.throttle > a.spool ? .34f : .17f);
        float fastMix = (float) FlightView.smoothstep(.20, .85, m);
        a.motor = falloff(d, 32) * (1 - .89f * fastMix) * (float) (1 - FlightView.smoothstep(76, 122, d));
        a.near = falloff(d, 44);
        a.far = (.32f + .53f * fastMix) * falloff(d, 70 + 190 * fastMix) * (1 - .82f * a.near);
        float behind = (float) Mth.clamp(-u.dot(new Vec3(v.forward(1f))), 0, 1);
        a.exhaust = Mth.lerp(fastMix, .095f + .22f * a.spool + .11f * a.motion,
                .30f + .70f * a.spool) * (.92f + .16f * behind);
        a.ensure(v);

        // subsonic fly-by: a real fly-by recording, started early so its peak lands on the predicted closest approach
        if (v.flybyCooldown > 0) v.flybyCooldown--;
        Vec3 r = src.subtract(listener), w = vs.subtract(vl);
        double w2 = w.lengthSqr();
        if (v.flybyCooldown == 0 && m < 1.0 && w2 > 0.25 * 0.25 * C * C) {
            double tca = -r.dot(w) / w2;                         // ticks to closest approach
            double dca = r.add(w.scale(Math.max(0, tca))).length(); // miss distance
            double mr = Math.sqrt(w2) / C;                       // closing speed in Mach
            boolean fast = mr >= 0.45;
            float pitch = (float) (fast ? Mth.clamp(0.92 + (mr - 0.5) * 0.4, 0.85, 1.15) : Mth.clamp(0.9 + (mr - 0.2) * 0.6, 0.85, 1.12));
            float lead = (fast ? FLYBY_FAST_PEAK : FLYBY_SLOW_PEAK) / pitch;
            if (tca > 0 && tca <= lead && dca < 1000) {
                float vol = (float) Mth.clamp((0.55 + 0.45 * Math.min(mr, 1)) * Math.max(falloff(dca, 32), .44 * falloff(dca, 340)) * (0.6 + 0.4 * v.throttle), 0, 1);
                mc.getSoundManager().play(new Follow(fast ? AeroSounds.FLYBY_FAST.get() : AeroSounds.FLYBY.get(), v.entityId,
                        r.normalize(), vol, pitch));
                v.flybyCooldown = (int) (lead + 60);
                debug("flyby id=%d in=%.1ft miss=%.1f closing=M%.2f %s vol=%.2f", v.entityId, tca, dca, mr, fast ? "fast" : "slow", vol);
            }
        }
        v.prevDistance = d;

        if (AeroConfig.DEBUG_LOG.get() && RemoteFlights.ticks() % 10 == 0 && a.drive != null)
            debug("remote id=%d d=%.1f mach=%.3f cone=%.2f doppler=%.2f drive=%.3f pitch=%.2f jet=%.3f playing=%s",
                    v.entityId, d, m, a.cone, a.doppler, a.drive.getVolume(), a.drive.getPitch(),
                    a.jet.getVolume(), mc.getSoundManager().isActive(a.drive));
    }

    private static void onBoomReachesListener(FlightView flyer, Vec3 src, double d, double mach) {
        Minecraft mc = Minecraft.getInstance();
        float vol = (float) Mth.clamp(3.0 * falloff(d, 260), 0.15, 1.0);
        Vec3 listener = mc.gameRenderer.getMainCamera().getPosition();
        // play from a point a few blocks toward the source so it pans correctly but never fades with OpenAL distance
        Vec3 at = listener.add(src.subtract(listener).normalize().scale(4));
        var ev = d < 220 ? AeroSounds.SONIC_BOOM.get() : AeroSounds.SONIC_BOOM_FAR.get();
        mc.getSoundManager().play(new SimpleSoundInstance(ev.getLocation(), SoundSource.PLAYERS, vol, 0.9f + mc.level.random.nextFloat() * 0.15f,
                RandomSource.create(), false, 0, SoundInstance.Attenuation.NONE, at.x, at.y, at.z, false));
        ClientFlightController.INSTANCE.shake = Math.max(ClientFlightController.INSTANCE.shake, vol);
        if (d < 1200 && flyer != null) {
            // right behind the shock comes the roar of the jets, tearing away from us
            float roar = (float) Mth.clamp(Math.max(1.1 * falloff(d, 70), .5 * falloff(d, 360)), .045, 1.0);
            mc.getSoundManager().play(new Follow(AeroSounds.FLYBY_SUPERSONIC.get(), flyer.entityId, src.subtract(listener).normalize(),
                    roar, (float) Mth.clamp(1.05 - 0.03 * mach, 0.8, 1.05)));
        }
        debug("boom reaches listener: dist=%.0f mach=%.2f vol=%.2f", d, mach, vol);
    }

    static void debug(String fmt, Object... args) {
        if (AeroConfig.DEBUG_LOG.get()) ClientFlightController.log(String.format("[audio] " + fmt, args));
    }

    private FlightAudio() {}
}
