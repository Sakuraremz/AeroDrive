package com.sakura.aerodrive.client;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import static org.lwjgl.opengl.GL11.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sakura.aerodrive.AeroDrive;
import net.minecraft.resources.ResourceLocation;
import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.AeroSounds;
import com.sakura.aerodrive.common.FlightTier;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * World-space effects for every flyer (local and remote): engine plume with shock diamonds, vapour cone, expanding
 * shock rings at every whole Mach number, long contrail ribbons, and our own particle system (exhaust sparks,
 * condensation puffs, overdrive plasma arcs, impact debris). No vanilla particles anywhere: everything is drawn from
 * the textures in assets/aerodrive/textures/fx, built from Kenney's CC0 Particle Pack by tools/import_kenney.py,
 * batched per texture so the whole frame costs about nine draw calls however long the trails are.
 */
public final class FlightEffects {
    private record Ring(Vec3 pos, Vec3 normal, int color, long tick, float scale) {}

    private static final List<Ring> RINGS = new ArrayList<>();

    // ---- particles ----
    private static final byte GLOW = 0, STREAK = 1, PUFF = 2, ARC = 3;
    private static final int MAX_SPARKS = 2000;

    private static final class Spark {
        double x, y, z, px, py, pz, vx, vy, vz;
        float size, grow, drag, alpha;
        int color, age, life, variant;
        float rot;
        byte kind;
    }

    private static final ArrayList<Spark> SPARKS = new ArrayList<>();
    private static final java.util.Random RND = new java.util.Random();
    private static long lastGroundWake = -1000;

    private static void spark(byte kind, Vec3 pos, Vec3 vel, float size, float grow, float drag, int life, int color, float alpha) {
        if (SPARKS.size() >= MAX_SPARKS) return;
        Spark s = new Spark();
        s.kind = kind;
        s.x = s.px = pos.x; s.y = s.py = pos.y; s.z = s.pz = pos.z;
        s.vx = vel.x; s.vy = vel.y; s.vz = vel.z;
        s.size = size; s.grow = grow; s.drag = drag; s.life = life; s.color = color; s.alpha = alpha;
        s.rot = RND.nextFloat() * (float) (Math.PI * 2);
        s.variant = RND.nextInt(4);
        SPARKS.add(s);
    }

    private static Vec3 rndVec(double r) {
        return new Vec3(RND.nextGaussian() * r, RND.nextGaussian() * r, RND.nextGaussian() * r);
    }

    private static int mix(int a, int b, float t) {
        int r = (int) Mth.lerp(t, (a >> 16) & 255, (b >> 16) & 255), g = (int) Mth.lerp(t, (a >> 8) & 255, (b >> 8) & 255),
                bl = (int) Mth.lerp(t, a & 255, b & 255);
        return (r << 16) | (g << 8) | bl;
    }

    /** Condensation burst the moment a flyer breaks Mach 1: a ring of puffs blown outward and left behind. */
    public static void machBurst(Vec3 center, Vec3 vel, Vector3f fwd, int level) {
        Vec3[] b = basis(new Vec3(fwd.x, fwd.y, fwd.z));
        int tint = machColor(level);
        for (int i = 0; i < 40; i++) {
            double t = i * Math.PI * 2 / 40 + RND.nextDouble() * 0.2;
            Vec3 radial = b[1].scale(Math.cos(t)).add(b[2].scale(Math.sin(t)));
            Vec3 pos = center.add(radial.scale(1.3 + RND.nextDouble() * 0.4)).subtract(b[0].scale(0.8));
            spark(PUFF, pos, vel.scale(0.45).add(radial.scale(0.25 + RND.nextDouble() * 0.2)), 0.5f, 0.22f, 0.9f,
                    14 + RND.nextInt(8), i % 3 == 0 ? tint : 0x8cbadb, 0.3f);
        }
        for (int i = 0; i < 16 + 6 * Math.min(level, 8); i++)
            spark(STREAK, center, vel.scale(0.6).add(rndVec(0.9)), 0.05f, 0, 0.8f, 6 + RND.nextInt(5), RND.nextBoolean() ? tint : 0xE8FBFF, 0.9f);
    }

    /** Overdrive ignition: a sphere of golden sparks. */
    public static void overdriveBurst(Vec3 center, Vec3 vel) {
        for (int i = 0; i < 70; i++)
            spark(STREAK, center, vel.scale(0.7).add(rndVec(1.4)), 0.06f, 0, 0.82f, 8 + RND.nextInt(8),
                    RND.nextInt(3) == 0 ? 0xFFFFFF : FlightTier.OD_COLOR, 1f);
        for (int i = 0; i < 18; i++)
            spark(GLOW, center.add(rndVec(0.6)), vel.scale(0.5).add(rndVec(0.3)), 0.5f, 0.1f, 0.85f, 12, 0xFF9A40, 0.5f);
    }
    private static int warnCooldown;
    private static boolean odReadyShown, limitShown;

    // ------------------------------------------------------------------ local events

    /** Colour of the shock effects for each Mach level: blue, ice, cyan, violet, pink, then gold. */
    public static int machColor(int level) {
        return switch (level) {
            case 1 -> 0x91ceff;
            case 2 -> 0xC8F6FF;
            case 3 -> 0x7FF7FF;
            case 4 -> 0x9F8BFF;
            case 5 -> 0xFF8FC8;
            default -> FlightTier.OD_COLOR;
        };
    }

    /**
     * The local flyer just passed a whole Mach number. Like in the real world the pilot neither sees a ring nor hears
     * their own boom (it trails behind them on the Mach cone, only people on the ground / other flyers hear it):
     * what you feel is transonic buffeting, and the HUD calls out the Mach number.
     */
    public static void onMachLevel(LocalPlayer p, int level) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        c.shake = Math.max(c.shake, level == 1 ? 0.7f : 0.3f);
        c.lastBoomTick = c.clientTicks;
        c.lastBoomLevel = level;
        FlightView v = RemoteFlights.view(p);
        if (v != null) machLevelEffects(v, p.position(), c.forward(), c.velocity, level);
    }

    /** Breaking Mach 1: the transonic vapour sheds off the body as a puff of condensation (local and remote flyers). */
    static void machLevelEffects(FlightView v, Vec3 pos, Vector3f f, Vec3 vel, int level) {
        if (level == 1) machBurst(pos.add(0, 0.9, 0), vel, f, level);
    }

    public static void onOverdrive(LocalPlayer p) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        c.flash = 0.55f; c.flashColor = FlightTier.OD_COLOR; // light enough to see the nozzles fire behind it
        c.shake = 0.8f;
        FlightAudio.ui(AeroSounds.OVERDRIVE_ENGAGE.get(), 1f, 1f);
        shockRing(p.position().add(0, 0.9, 0), c.forward(), FlightTier.OD_COLOR, 1.6f);
        overdriveBurst(p.position().add(0, 0.9, 0), c.velocity);
    }

    /** OD++ meteor burst of the local flyer: flash, shake and the burst itself. */
    public static void onMeteor(LocalPlayer p, ClientFlightController c) {
        c.flash = 1f; c.flashColor = 0x9fe4ff;
        c.shake = 1f;
        meteorBurst(p.position().add(0, 0.9, 0), c.velocity);
    }

    /** A meteor ignites: a wide shock ring and a sphere of streaks thrown outwards. */
    public static void meteorBurst(Vec3 center, Vec3 vel) {
        Vec3 dir = vel.lengthSqr() > 1e-4 ? vel.normalize() : new Vec3(0, 0, 1);
        shockRing(center, new Vector3f((float) dir.x, (float) dir.y, (float) dir.z), 0x8fdcff, 2.6f);
        shockRing(center.add(dir.scale(-3)), new Vector3f((float) dir.x, (float) dir.y, (float) dir.z), 0xffffff, 1.4f);
        for (int i = 0; i < 90; i++)
            spark(STREAK, center, vel.scale(0.92).add(rndVec(2.2)), 0.07f, 0, 0.82f, 8 + RND.nextInt(8),
                    RND.nextInt(3) == 0 ? 0xffffff : 0x8fdcff, 0.9f);
        for (int i = 0; i < 24; i++)
            spark(GLOW, center, vel.scale(0.95).add(rndVec(0.8)), 0.6f, 0.05f, 0.85f, 10 + RND.nextInt(8), 0xbfeaff, 0.7f);
    }

    /**
     * OD / OD++ ignition at the two nozzles (the plume itself surges in {@link #exhaust}): a hot spear of streaks and a
     * fireball blown out of each nozzle, a smoke collar thrown out sideways, and two small Mach-disk rings left behind.
     * OD burns gold, OD++ white-blue with a violet rim.
     */
    static void nozzleBurst(FlightView v, Vec3 pos) {
        boolean plus = v.burstPlus;
        Vec3[] nz = nozzle(v, pos, 1f);
        Vec3 d = nz[1];
        Vec3[] b = basis(d);
        Vector3f df = new Vector3f((float) d.x, (float) d.y, (float) d.z);
        int hot = plus ? 0xCFF2FF : 0xFFE7B0, mid = plus ? 0x7FA8FF : FlightTier.OD_COLOR, rim = plus ? 0xA98CFF : 0xFF7A2A;
        for (int jet = 2; jet <= 3; jet++) {
            Vec3 o = nz[jet];
            shockRing(o.add(d.scale(0.3)), df, hot, plus ? 0.09f : 0.06f);
            shockRing(o.add(d.scale(1.1)), df, mid, plus ? 0.15f : 0.1f);
            int n = plus ? 46 : 30;
            for (int i = 0; i < n; i++) {
                double sp = 0.7 + RND.nextDouble() * (plus ? 1.7 : 1.1);
                spark(STREAK, o, v.vel.add(d.scale(sp)).add(rndVec(0.16 * sp)), plus ? 0.05f : 0.04f, 0, 0.8f,
                        6 + RND.nextInt(7), i % 3 == 0 ? 0xFFFFFF : i % 3 == 1 ? hot : mid, 1f);
            }
            for (int i = 0; i < 8; i++)
                spark(GLOW, o.add(d.scale(0.15 + 0.22 * i)), v.vel.add(d.scale(0.25 + 0.07 * i)).add(rndVec(0.04)),
                        0.3f + 0.05f * i, 0.05f, 0.8f, 8 + i, i < 3 ? hot : i < 6 ? mid : rim, 0.85f);
            for (int i = 0; i < 14; i++) {
                double t = i * Math.PI * 2 / 14 + RND.nextDouble() * 0.3;
                Vec3 radial = b[1].scale(Math.cos(t)).add(b[2].scale(Math.sin(t)));
                spark(PUFF, o.add(d.scale(0.45)).add(radial.scale(0.12)),
                        v.vel.scale(0.92).add(radial.scale(0.16 + RND.nextDouble() * 0.08)).add(d.scale(0.2)),
                        0.22f, 0.08f, 0.87f, 16 + RND.nextInt(8), i % 2 == 0 ? rim : 0x8a8fa0, 0.2f);
            }
        }
    }

    public static void onImpact(LocalPlayer p, double speed) {
        ClientFlightController.INSTANCE.shake = 1f;
        p.level().playLocalSound(p.getX(), p.getY(), p.getZ(), AeroSounds.IMPACT.get(), SoundSource.PLAYERS,
                (float) Math.min(2.0, speed / FlightTier.MACH), 1f, false);
        Vec3 at = p.position().add(0, 1, 0);
        for (int i = 0; i < 40; i++)
            spark(STREAK, at, rndVec(0.5).add(0, 0.25, 0), 0.05f, 0, 0.85f, 8 + RND.nextInt(10),
                    RND.nextBoolean() ? 0xFFB050 : 0xFF6A30, 1f);
        for (int i = 0; i < 14; i++)
            spark(PUFF, at.add(rndVec(0.5)), rndVec(0.12).add(0, 0.05, 0), 0.6f, 0.12f, 0.9f, 20 + RND.nextInt(10), 0xFFD0A0, 0.25f);
    }

    public static void shockRing(Vec3 pos, Vector3f normal, int color, float scale) {
        RINGS.add(new Ring(pos, new Vec3(normal.x, normal.y, normal.z), color, RemoteFlights.ticks(), scale));
    }

    // ------------------------------------------------------------------ per tick

    /** Called every client tick after physics and after {@link RemoteFlights#tick}. */
    public static void tick(Minecraft mc) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        long now = RemoteFlights.ticks();
        RINGS.removeIf(r -> now - r.tick() > 30);
        LocalPlayer p = mc.player;
        if (p == null) return;

        for (FlightView v : RemoteFlights.all()) {
            if (!v.active) continue;
            Entity e = v.local ? p : mc.level.getEntity(v.entityId);
            boolean burst = v.burstPending;
            v.burstPending = false;
            if (e == null || e.distanceToSqr(p) > 160 * 160) continue;
            // our own exhaust stays out of the first-person view entirely
            if (e.isInvisible() || (v.local && mc.options.getCameraType().isFirstPerson())) continue;
            if (burst) nozzleBurst(v, new Vec3(e.xo, e.yo, e.zo));
            // spawn from where the body was at the start of this tick: the sparks are advanced once right below, so they
            // then interpolate in step with the body instead of appearing a whole tick ahead of it
            exhaustSparks(v, new Vec3(e.xo, e.yo, e.zo));
        }
        FlightView local = RemoteFlights.view(p);
        if (local != null && c.active && c.radarAlt > 0.3 && c.radarAlt < 14 && c.speed() > 3.0
                && !c.hovering && now - lastGroundWake >= 3) {
            groundWake(local, p, c);
            lastGroundWake = now;
        }
        tickSparks();

        FlightAudio.keepCockpitAlive();
        if (!c.active) { odReadyShown = limitShown = false; warnCooldown = 0; c.timeToImpact = -1; return; }
        // ground proximity: time to impact on the current descent (only where the terrain is actually loaded)
        c.timeToImpact = -1;
        int bx = Mth.floor(p.getX()), bz = Mth.floor(p.getZ());
        if (c.velocity.y < -0.5 && p.level().getChunkSource().hasChunk(bx >> 4, bz >> 4)) {
            int ground = p.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz);
            double above = p.getY() - ground;
            if (above > 0) c.timeToImpact = (float) (above / (-c.velocity.y * 20));
        }
        // cockpit cues
        if (warnCooldown > 0) warnCooldown--;
        boolean pullUp = c.timeToImpact > 0 && c.timeToImpact < 4;
        if (((c.terrainSync && c.speed() < .05) || pullUp) && warnCooldown == 0) {
            FlightAudio.ui(AeroSounds.WARNING.get(), 0.35f, 1f);
            warnCooldown = pullUp ? 14 : 60;
        }
        // low-altitude speed limit kicking in: a two-tone cue once (the HUD shows the warning while it lasts)
        if (c.speedLimited && !limitShown) {
            FlightAudio.ui(AeroSounds.HUD_BEEP.get(), 0.6f, 0.75f);
            FlightAudio.ui(AeroSounds.WARNING.get(), 0.3f, 0.8f);
        }
        limitShown = c.speedLimited;
        boolean odReady = c.tier >= 6 && !c.overdrive && c.mach() >= AeroConfig.OD_UNLOCK_MACH.get() - 0.01;
        if (odReady && !odReadyShown) FlightAudio.ui(AeroSounds.HUD_BEEP.get(), 0.6f, 1.2f);
        odReadyShown = odReady;
    }

    /** Embers shed by the plume: dots at low speed, streaks once they are left behind faster than a block per tick. */
    private static void exhaustSparks(FlightView v, Vec3 pos) {
        float thr = Math.max(v.throttle, 0.1f);
        Vec3[] nz = nozzle(v, pos, 1f);
        Vec3 d = nz[1];
        for (int jet = 2; jet <= 3; jet++) {
            if (RND.nextFloat() > .42f + thr * .39f) continue;
            Vec3 plumeEnd = nz[jet].add(d.scale(.58 + thr * .90));
            spark(PUFF, plumeEnd.add(rndVec(.04)),
                    v.vel.scale(.97).add(d.scale(.11 + thr * .13)).add(rndVec(.025)).add(0,.013,0),
                    .075f, .025f, .91f, 14 + RND.nextInt(7), 0x617fa6, .11f + thr * .105f);
        }
        // Keep sparse hot flecks at the nozzle. Long world-space streaks can cross the chase camera.
        if (thr > .55f && RND.nextFloat() < .28f)
            spark(GLOW, nz[2 + RND.nextInt(2)].add(rndVec(.048)),
                    v.vel.scale(.99).add(d.scale(.32)).add(rndVec(.055)), .023f, -.002f, .91f,
                    6, 0xffc586, .58f);
        if (v.overdrive && RND.nextInt(2) == 0) // crackling plasma arcs around the body
            spark(ARC, pos.add(0, 0.9, 0).add(rndVec(0.5)), v.vel.scale(0.97), 0.45f + RND.nextFloat() * 0.3f, 0, 1f, 3,
                    RND.nextBoolean() ? 0xffaf3d : FlightTier.OD_COLOR, 0.9f);
    }

    private static void tickSparks() {
        Iterator<Spark> it = SPARKS.iterator();
        while (it.hasNext()) {
            Spark s = it.next();
            s.px = s.x; s.py = s.y; s.pz = s.z;
            s.x += s.vx; s.y += s.vy; s.z += s.vz;
            s.vx *= s.drag; s.vy *= s.drag; s.vz *= s.drag;
            s.size = Math.max(0.01f, s.size + s.grow);
            if (++s.age >= s.life) it.remove();
        }
    }

    /** A low-altitude fast pass lifts a thin pair of dust wakes from the ground below the wing tips. */
    private static void groundWake(FlightView v, LocalPlayer p, ClientFlightController c) {
        FlightView.TrailPoint sample = sample(v, p.position(), RemoteFlights.ticks(), 1);
        double groundY = p.getY() - c.radarAlt + 0.08;
        float speed = (float) Mth.clamp(c.speed() / (FlightTier.MACH * 0.75), 0, 1);
        float load = Mth.clamp((v.gEstimate - 1f) / 4f, 0, 1);
        float wet = p.level().isRainingAt(p.blockPosition()) ? 0.42f : 1f;
        Vec3 along = c.velocity.scale(.11);
        for (Vec3 wing : new Vec3[]{sample.left(), sample.right()}) {
            Vec3 at = new Vec3(wing.x, groundY, wing.z).add(rndVec(.08));
            spark(PUFF, at, along.add(0, .045 + .04 * load, 0).add(rndVec(.035)),
                    .16f + .10f * speed, .035f, .96f, 18 + RND.nextInt(10),
                    load > .45f ? 0xa18d77 : 0x8d8174, (.08f + .08f * speed + .04f * load) * wet);
        }
    }

    /**
     * Engine nozzle position and exhaust direction for a flyer at entity position {@code pos}:
     * at the feet pointing down when hovering, behind the body pointing aft in the flight pose.
     */
    static Vec3[] nozzle(FlightView v, Vec3 pos, float pt) {
        // the two nozzles of the propulsion pack, in player-model space (see PropulsionPackLayer)
        org.joml.Matrix4f m = FlightRender.modelToWorld(v, pt);
        org.joml.Vector3f l = m.transformPosition(new org.joml.Vector3f(PropulsionPackLayer.NOZZLE_X, PropulsionPackLayer.NOZZLE_Y, PropulsionPackLayer.NOZZLE_Z));
        org.joml.Vector3f r = m.transformPosition(new org.joml.Vector3f(-PropulsionPackLayer.NOZZLE_X, PropulsionPackLayer.NOZZLE_Y, PropulsionPackLayer.NOZZLE_Z));
        org.joml.Vector3f d = m.transformDirection(new org.joml.Vector3f(0, 1, 0)).normalize(); // exhaust leaves along the body's "down"
        Vec3 left = pos.add(l.x, l.y, l.z), right = pos.add(r.x, r.y, r.z);
        return new Vec3[]{left.add(right).scale(0.5), new Vec3(d.x, d.y, d.z), left, right};
    }

    /** Record contrail points for a flyer (pos == null once the entity is gone: just age the trail out). */
    static void recordTrail(FlightView v, Vec3 pos, long tick) {
        long maxAge = AeroClientConfig.TRAIL_SECONDS.get() * 20L;
        while (!v.trail.isEmpty() && tick - v.trail.peekFirst().tick() > maxAge) v.trail.pollFirst();
        if (pos == null || !v.active || !AeroClientConfig.TRAILS.get() || v.speed() < 0.6) return;
        v.trail.addLast(sample(v, pos, tick, 1));
    }

    private static FlightView.TrailPoint sample(FlightView v, Vec3 pos, long tick, float pt) {
        Matrix4f body = FlightRender.modelToWorld(v, pt);
        Vec3 left = pos.add(new Vec3(PropulsionPackLayer.tip(body, 1, v, pt)));
        Vec3 right = pos.add(new Vec3(PropulsionPackLayer.tip(body, -1, v, pt)));
        Vec3 core = pos.add(new Vec3(body.transformPosition(new Vector3f(0, PropulsionPackLayer.NOZZLE_Y,
                PropulsionPackLayer.NOZZLE_Z))));
        // Wingtip vortices appear once the lift rises above roughly one g, then saturate on a hard turn.
        float load = Mth.clamp((v.gEstimate - 1.1f) / 3.0f, 0f, 1f);
        return new FlightView.TrailPoint(left, right, core, tick, load, (float) v.mach());
    }

    public static void clear() {
        RINGS.clear();
        SPARKS.clear();
        lastGroundWake = -1000;
        for (FlightView v : RemoteFlights.all()) v.trail.clear();
    }

    // ------------------------------------------------------------------ rendering

    // ------------------------------------------------------------------ texture batches

    /** One growing vertex buffer per effect texture; drawn once per frame. */
    private static net.minecraft.client.renderer.ShaderInstance softParticles;

    static void registerShader(net.neoforged.neoforge.client.event.RegisterShadersEvent event) {
        try {
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                    AeroDrive.id("soft_particles"), DefaultVertexFormat.POSITION_TEX_COLOR), shader -> softParticles = shader);
        } catch (java.io.IOException ex) {
            softParticles = null;
            AeroDrive.LOG.warn("Using fallback particle shader", ex);
        }
    }

    static void registerHdrShader(net.neoforged.neoforge.client.event.RegisterShadersEvent event) {
        try {
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                    AeroDrive.id("hdr_particles"), DefaultVertexFormat.POSITION_TEX_COLOR), shader -> hdrParticles = shader);
        } catch (java.io.IOException ex) {
            hdrParticles = null;
            AeroDrive.LOG.warn("HDR particle shader unavailable", ex);
        }
    }

    private static net.minecraft.client.renderer.ShaderInstance hdrParticles;

    /** Meteor look, adjustable at run time with "/aerodrive fx <name> <value>" (see {@link #tune}). */
    static float meteorHalo = 0.05f, meteorCone = 1f, meteorEnvelope = 1f, meteorLines = 1f;

    /** Run-time tuning of the effect brightness; returns false for an unknown name. */
    static boolean tune(String name, float value) {
        switch (name) {
            case "exposure" -> HdrFx.exposure = value;
            case "bloom" -> HdrFx.bloom = value;
            case "halo" -> meteorHalo = value;
            case "cone" -> meteorCone = value;
            case "envelope" -> meteorEnvelope = value;
            case "lines" -> meteorLines = value;
            case "star" -> STAR.intensity = value;
            case "mglow" -> MGLOW.intensity = value;
            case "mline" -> MLINE.intensity = value;
            case "mstreak" -> MSTREAK.intensity = value;
            case "flame" -> FLAME.intensity = value;
            case "glows" -> GLOWS.intensity = value;
            default -> { return false; }
        }
        return true;
    }

    static String tuning() {
        return String.format("exposure %.2f bloom %.3f halo %.2f cone %.2f envelope %.2f lines %.2f star %.2f mglow %.2f mline %.2f mstreak %.2f flame %.1f glows %.1f",
                HdrFx.exposure, HdrFx.bloom, meteorHalo, meteorCone, meteorEnvelope, meteorLines, STAR.intensity, MGLOW.intensity,
                MLINE.intensity, MSTREAK.intensity, FLAME.intensity, GLOWS.intensity);
    }
    /** this frame's emissive batches go to the HDR buffer (plume brightness then follows T⁴ unclipped) */
    private static boolean hdrFrame;

    private static final class Batch {
        final ResourceLocation texture;
        final boolean additive;
        /** light-emitting: drawn into the HDR buffer (additive, scaled by intensity) when HDR is on */
        boolean emissive;
        float intensity = 1;

        Batch hdr(float intensity) {
            this.emissive = true;
            this.intensity = intensity;
            return this;
        }
        final ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 16);
        BufferBuilder buf;

        Batch(String name, boolean additive) {
            this.texture = AeroDrive.id("textures/fx/" + name + ".png");
            this.additive = additive;
        }

        BufferBuilder buf() {
            if (buf == null) buf = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            return buf;
        }

        void draw(boolean indexed) {
            if (buf == null) return;
            MeshData mesh = buf.build();
            buf = null;
            if (mesh == null) return;
            RenderSystem.setShaderTexture(0, texture);
            if (softParticles != null) {
                int mask = this == FLAME || this == GLOWS ? 1 : this == SMOKE ? 2 : this == TRAIL ? 3 : 0;
                softParticles.safeGetUniform("MaskType").set(mask);
            }
            int src = softParticles == null ? GL_SRC_ALPHA : GL_ONE;
            int dst = additive ? GL_ONE : GL_ONE_MINUS_SRC_ALPHA;
            // Shader packs can leave indexed blending different from Minecraft's cached global state.
            if (indexed) GL40.glBlendFuncSeparatei(0, src, dst, GL_ZERO, GL_ONE);
            else RenderSystem.blendFuncSeparate(src, dst, GL_ZERO, GL_ONE);
            BufferUploader.drawWithShader(mesh);
        }

        /** Into the bound HDR buffer: additive radiance, occluded against the scene depth in the shader. */
        void drawHdr() {
            if (buf == null) return;
            MeshData mesh = buf.build();
            buf = null;
            if (mesh == null) return;
            RenderSystem.setShaderTexture(0, texture);
            int mask = this == FLAME || this == GLOWS ? 1 : 0;
            hdrParticles.safeGetUniform("MaskType").set(mask);
            hdrParticles.safeGetUniform("Intensity").set(intensity);
            HdrFx.blend(true, GL_ONE, GL_ONE);
            BufferUploader.drawWithShader(mesh);
        }
    }

    // intensities: HDR radiance scale per batch (tone mapping is 1 - e^-L, so ~3 reads as nearly saturated)
    private static final Batch DISTANT = new Batch("glow", false);
    private static final Batch TRAIL = new Batch("trail", false), VAPOR = new Batch("vapor", false),
            SMOKE = new Batch("smoke", false), FLAME = new Batch("glow", false).hdr(26f), GLOWS = new Batch("glow", false).hdr(22f),
            SPARK = new Batch("spark", true).hdr(3f), RING = new Batch("ring", true).hdr(2.5f),
            PLASMA = new Batch("plasma", false).hdr(4f),
            // OD++ meteor: additive light (a star flare for the head, solid glow for the light cones and streaks)
            STAR = new Batch("star", true).hdr(1.2f), MGLOW = new Batch("glow", true).hdr(1.5f), MSTREAK = new Batch("spark", true).hdr(1.6f),
            MLINE = new Batch("trail", true).hdr(0.7f);
    /** Composite the colored jet layers with bounded alpha. Additive stacking bleaches the plume on bright skies. */
    private static final Batch[] ORDER = {DISTANT, VAPOR, SMOKE, TRAIL, FLAME, RING, GLOWS, SPARK, PLASMA, MGLOW, MLINE, MSTREAK, STAR};

    // ------------------------------------------------------------------ rendering

    public static void render(Matrix4f modelView, Camera camera, net.minecraft.client.renderer.culling.Frustum frustum, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        Vec3 cam = camera.getPosition();
        Vector3f camLeft = new Vector3f(camera.getLeftVector()), camUp = new Vector3f(camera.getUpVector());
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        float now = RemoteFlights.ticks() + partialTick;
        hdrFrame = hdrParticles != null && HdrFx.available();

        for (FlightView v : RemoteFlights.all()) {
            boolean localFp = v.local && firstPerson;
            Entity e = v.local ? mc.player : mc.level.getEntity(v.entityId);
            if (e != null && e.isInvisible()) continue;
            Vec3 pos = v.effectPosition(e, partialTick);
            if (!localFp && AeroClientConfig.TRAILS.get() && v.trail.size() >= 2) {
                if (v.local && !mc.options.getCameraType().isMirrored()) {
                    if (v.active && pos != null) chaseWake(v, pos, cam, partialTick);
                } else trails(v, cam, now, pos, partialTick);
            }
            if (!v.active && v.blend <= 0) continue;
            if (pos == null) continue;
            double distance = pos.distanceTo(cam);
            if (distance > 1536) continue;
            if (!v.local && v.active && v.meteorFade < .6f) {
                float size = DistantPack.scale(distance);
                double radius = 2.5 * size;
                if (frustum != null && !frustum.isVisible(new net.minecraft.world.phys.AABB(
                        pos.x-radius, pos.y-radius, pos.z-radius, pos.x+radius, pos.y+radius, pos.z+radius))) continue;
                boolean distant = e == null || v.fullFrame != DistantPack.frame;
                if (distant) {
                    DistantPack.draw(DISTANT.buf(), v, pos, cam, partialTick, size);
                    v.lodFrame = DistantPack.frame;
                }
                if (distance >= 160) {
                    if (!distant) size = 1;
                    Vec3 direction = new Vec3(FlightRender.bodyQuat(v, partialTick).transform(new Vector3f(0,1,0)));
                    Vec3 outlet = pos.add(0,.9,0).subtract(direction.scale(.33 * size));
                    Vec3 behind = outlet.subtract(direction.scale((1.5 + v.throttle) * size));
                    float power = .48f + .38f * v.throttle;
                    sprite(GLOWS, outlet, cam, camLeft, camUp, size * .44f, 0, 0, 0, 1, 1, 0xff9b55, power);
                    beam(TRAIL, outlet, behind, cam, size * .26f, size * .08f, 0, 1, 0x95deff, power, .04f);
                }
            }
            if (distance > 512) continue;
            if (!localFp && v.active && v.meteorFade < 0.6f && pos.distanceToSqr(cam) < 160 * 160)
                exhaust(v, pos, cam, partialTick, now, camLeft, camUp);
            if (!localFp) vaporCone(v, pos, cam, partialTick, now);
            // the meteor is something others (and the chase camera) see; from inside, in first person, there is none
            if (!localFp && v.active && (v.meteorFade > 0 || v.prevMeteorFade > 0 || v.charge > 0))
                meteor(v, pos, cam, partialTick, now, camLeft, camUp, false);
        }
        for (Ring r : RINGS) ring(r, cam, now);
        sparks(cam, camLeft, camUp, partialTick);

        boolean pending = false;
        for (Batch b : ORDER) pending |= b.buf != null;
        if (!pending) return;
        Matrix4fStack mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        mv.mul(modelView);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setShader(() -> softParticles != null ? softParticles :
                net.minecraft.client.renderer.GameRenderer.getPositionTexColorShader());
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.enableDepthTest();
        boolean indexed = GL.getCapabilities().OpenGL40;
        BlendState previous = indexed ? new BlendState() : null;
        try {
            if (indexed) {
                GL30.glEnablei(GL_BLEND, 0);
                GL40.glBlendEquationi(0, GL14.GL_FUNC_ADD);
            } else {
                RenderSystem.enableBlend();
                RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            }
            boolean hdrPending = false;
            for (Batch b : ORDER) {
                if (b == DISTANT && b.buf != null) {
                    RenderSystem.depthMask(true);
                    b.draw(indexed);
                    RenderSystem.depthMask(false);
                } else if (hdrFrame && b.emissive) hdrPending |= b.buf != null;
                else b.draw(indexed);
            }
            if (hdrPending) {
                if (HdrFx.begin()) {
                    RenderSystem.setShader(() -> hdrParticles);
                    RenderSystem.setShaderTexture(1, HdrFx.sceneDepth());
                    RenderSystem.disableDepthTest(); // occlusion is tested in the shader against the scene depth
                    for (Batch b : ORDER) if (b.emissive) b.drawHdr();
                    HdrFx.end();
                } else for (Batch b : ORDER) if (b.emissive) b.draw(indexed);
            }
        } finally {
            if (previous != null) previous.restore();
            else {
                RenderSystem.defaultBlendFunc();
                RenderSystem.disableBlend();
            }
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.setShaderColor(1, 1, 1, 1);
            mv.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }

    /** Only color attachment zero belongs to the completed world. Leave other Iris targets alone. */
    private static final class BlendState {
        final boolean enabled = GL30.glIsEnabledi(GL_BLEND, 0);
        final int src = GL30.glGetIntegeri(GL14.GL_BLEND_SRC_RGB, 0);
        final int dst = GL30.glGetIntegeri(GL14.GL_BLEND_DST_RGB, 0);
        final int srcAlpha = GL30.glGetIntegeri(GL14.GL_BLEND_SRC_ALPHA, 0);
        final int dstAlpha = GL30.glGetIntegeri(GL14.GL_BLEND_DST_ALPHA, 0);
        final int rgb = GL30.glGetIntegeri(org.lwjgl.opengl.GL20.GL_BLEND_EQUATION_RGB, 0);
        final int alpha = GL30.glGetIntegeri(org.lwjgl.opengl.GL20.GL_BLEND_EQUATION_ALPHA, 0);

        void restore() {
            GL40.glBlendFuncSeparatei(0, src, dst, srcAlpha, dstAlpha);
            GL40.glBlendEquationSeparatei(0, rgb, alpha);
            if (!enabled) GL30.glDisablei(GL_BLEND, 0);
        }
    }

    /** In chase view only the short portion between the model and camera is visible.
     * Sample the actual interpolated wing instead of projecting a tick-end position across the near plane. */
    private static void chaseWake(FlightView v, Vec3 pos, Vec3 cam, float pt) {
        if (v.blend(pt) < .8f || v.mach() < .35) return;
        FlightView.TrailPoint head = sample(v, pos, RemoteFlights.ticks(), pt);
        Vec3 aft = new Vec3(v.forward(pt)).scale(-1);
        Vec3 slip = v.velocity(pt).normalize().scale(-1);
        if (aft.dot(slip) < .45) return;
        Vec3 dir = aft.lerp(slip, .35).normalize();
        double span = Math.min(3.2, cam.subtract(head.core()).dot(dir) - 1.65);
        if (span < .4) return;
        float a = .33f + .23f * head.load();
        for (int wing = 0; wing < 2; wing++) {
            Vec3 root = (wing == 0 ? head.left() : head.right()).add(aft.scale(.07));
            Vec3 end = root.add(dir.scale(span));
            if (end.distanceToSqr(cam) < 2.25) continue;
            beam(TRAIL, root, end, cam, .022f, .045f, 0, 1, 0x55beff, a, 0);
        }
    }

    private static void trails(FlightView v, Vec3 cam, float now, Vec3 pos, float partial) {
        long maxAge = AeroClientConfig.TRAIL_SECONDS.get() * 20L;
        var last = v.trail.peekLast();
        var head = pos != null && v.active && last.tick() == RemoteFlights.ticks()
                ? sample(v, pos, last.tick(), partial) : last;
        FlightView.TrailPoint prev = null;
        for (var sample : v.trail) {
            var pt = sample == last ? head : sample;
            if (prev != null && pt.tick() - prev.tick() == 1
                    && pt.core().distanceToSqr(prev.core()) < 20000.0 * 20000.0 // only teleports break a trail: OVERDRIVE++ covers thousands of blocks per tick
                    && cam.distanceToSqr(pt.core()) > 4 && cam.distanceToSqr(prev.core()) > 4) {
                float age = Math.max(0, now - pt.tick()) / maxAge;
                float alpha = Math.max(0, 1 - age);
                float u = prev.tick() * .35f;
                float far = (float) FlightView.smoothstep(96, 480, cam.distanceTo(pt.core()));
                float width = (.14f + 1.14f * far) * (1 + age * 6);
                float strength = alpha * (.075f + .028f * Math.min(pt.mach(), 6));
                for (int wing = 0; wing < 2; wing++) {
                    Vec3 a = wing == 0 ? prev.left() : prev.right();
                    Vec3 b = wing == 0 ? pt.left() : pt.right();
                    trailSeg(TRAIL, a, b, cam, width, u, u + .35f, far > .12f ? 0xd7f3ff : 0x73bdf2, strength * (1.6f + far * 2.0f), head.core(), 38);
                    float vortex = pt.load() * Math.max(0, 1 - (now - pt.tick()) / 20f) * .32f;
                    if (vortex > .01f && pt.mach() > .35f)
                        beam(TRAIL, a, b, cam, .024f, .024f, u, u + .35f, 0x5ebfff, vortex, vortex);
                }
                trailSeg(TRAIL, prev.core(), pt.core(), cam, (.27f + far * 1.72f) * (1 + age * 2), u, u + .35f,
                        far > .12f ? 0xe5f8ff : 0x699bc7, alpha * alpha * (.19f + .30f * far), head.core(), 22);
            }
            prev = pt;
        }
    }

    private static void exhaust(FlightView v, Vec3 pos, Vec3 cam, float pt, float now, Vector3f left, Vector3f up) {
        float[] field = JetField.load();
        Vec3[] jets = nozzle(v, pos, pt);
        float power = Mth.clamp(v.throttle, 0, 1);
        float mach = (float) Math.min(6, v.mach());
        float drive = Math.min(1, power * .75f + mach * .22f);
        float length = .68f + power * .98f + Math.min(mach, 4) * .29f + (v.overdrive ? .55f : 0);
        // OD / OD++ ignition: for about a second the jet runs at full power, hotter and up to 2.5x as long
        float burst = v.burst(pt);
        if (burst > 0.01f) {
            length *= 1 + (v.burstPlus ? 1.5f : 1.0f) * burst;
            power = Math.min(1f, power + burst);
            drive = Math.min(1f, drive + burst);
        }
        Matrix4f body = FlightRender.modelToWorld(v, pt);
        // gas temperature along the jet (isentropic exit, shock-diamond reheating, mixing) -> black-body colour and
        // T^4 brightness. In HDR the brightness is used as is (two orders of magnitude from Mach disk to tail);
        // in the 8-bit fallback it is compressed so the cooler tail stays visible
        PlumeThermo th = new PlumeThermo(power, v.overdrive, v.overdrivePlus);
        float peak = th.peak();
        if (burst > 0.01f) {
            int flare = v.burstPlus ? 0xd8f4ff : 0xfff0c8;
            for (int jet = 2; jet <= 3; jet++) {
                Vec3 o = jets[jet].add(jets[1].scale(0.12));
                sprite(GLOWS, o, cam, left, up, .22f + .38f * burst, 0, 0, 0, 1, 1, flare, 0.9f * burst);
                sprite(STAR, o, cam, left, up, (v.burstPlus ? 1.1f : 0.8f) * (0.3f + burst), now * 0.05f + jet, 0, 0, 1, 1,
                        flare, 0.7f * burst);
            }
        }
        // Two or four density samples per section, falling back to a single glow at long range.
        double d2 = pos.distanceToSqr(cam);
        int step = d2 < 32 * 32 ? 1 : 2;
        int layers = step == 1 ? 4 : 2;
        Vector3f offset = new Vector3f();
        for (int jet = 2; jet <= 3; jet++) {
            Vec3 root = jets[jet];
            sprite(GLOWS, root, cam, left, up, .29f + .11f * drive, 0, 0, 0, 1, 1, Blackbody.rgb(th.te), .32f * glowWeight(Blackbody.exitance(th.te, peak)));
            if (field == null || d2 > 110 * 110) continue;
            float phase = now * 2.4f + jet * 17.4f + (v.entityId & 31);
            int t = Mth.floor(phase);
            float f = phase - t;
            int start = Math.floorMod(t, JetField.FRAMES) * JetField.STRIDE;
            int next = (start + JetField.STRIDE) % field.length;
            float len = length * (1 + .028f * Mth.sin(phase * .81f) + .017f * Mth.sin(phase * 1.63f));
            // At high speed world particles travel outside the chase view in a fraction of a tick.
            // Keep the first wisps in nozzle space, then hand off to the free smoke particles.
            if (mach > .22f && d2 < 32 * 32) {
                for (int w = 0; w < 7; w++) {
                    float tSmoke = (w + phase * .19f) / 7;
                    float age = tSmoke - Mth.floor(tSmoke);
                    float swirl = phase * .18f - age * 5;
                    float drift = .025f + .11f * age;
                    body.transformDirection(offset.set(drift * Mth.cos(swirl), 0, drift * Mth.sin(swirl)));
                    Vec3 puff = root.add(jets[1].scale(len * (.56f + .69f * age))).add(offset.x, offset.y, offset.z);
                    float opacity = (.11f + drive * .08f) * Mth.sin(age * (float) Math.PI);
                    sprite(SMOKE, puff, cam, left, up, .105f + .25f * age, swirl * .35f, 0, 0, .5f, .5f,
                            mix(0x407ec4, 0x526480, age), opacity);
                }
            }
            Vec3 toEye = cam.subtract(root);
            boolean fromRear = toEye.dot(jets[1]) > 0;
            // Integrate from back to front. Fewer overlapping particles are needed looking up the jet.
            float gain = (.57f + .43f * drive) * (float) Math.max(.36, toEye.normalize().cross(jets[1]).length());
            gain *= (.72f + .46f * len) * step;
            for (int n = 0; n < JetField.SECTIONS; n += step) {
                int i = fromRear ? n : JetField.SECTIONS - 1 - n;
                float h = i / (JetField.SECTIONS - 1f);
                float tCore = th.core(h * len), tEdge = th.edge(h * len);
                int edge = Blackbody.rgb(tEdge), coreRgb = Blackbody.rgb(tCore);
                float wEdge = glowWeight(Blackbody.exitance(tEdge, peak)), wCore = glowWeight(Blackbody.exitance(tCore, peak));
                for (int j = 0; j < layers; j++) {
                    int slot = i * 16 + (layers == 2 && j == 1 ? 3 : j) * 4;
                    int a = start + slot, b = next + slot;
                    float alpha = JetField.sample(field, a+3, b+3, f) * gain;
                    if (alpha < .004f) continue;
                    float x = JetField.sample(field, a, b, f), z = JetField.sample(field, a+1, b+1, f);
                    float r = JetField.sample(field, a+2, b+2, f) * (.88f + .19f * drive);
                    body.transformDirection(offset.set(x, 0, z));
                    Vec3 center = root.add(jets[1].scale(h * len)).add(offset.x, offset.y, offset.z);
                    boolean core = j == layers - 1;
                    // The bright compression cells sit on top of the cooler envelope. Repeated alpha
                    // blending converges to amber/cyan, even when looking straight up the jet.
                    int color = core ? coreRgb : edge;
                    float glow = alpha * (core ? 1.26f : 1.28f) * (core ? wCore : wEdge);
                    sprite(core ? GLOWS : FLAME, center, cam, left, up, core ? r * .89f : r, 0, 0, 0, 1, 1,
                            color, hdrFrame ? Math.min(1f, glow * 0.9f) : Math.min(.86f, glow));
                }
            }
        }
    }

    /** Relative T^4 brightness to particle weight: as is in HDR, compressed for the 8-bit fallback. */
    private static float glowWeight(float relative) {
        return hdrFrame ? Math.min(1f, relative) : (float) Math.pow(Math.min(1f, relative), 0.35);
    }

    private static void vaporCone(FlightView v, Vec3 pos, Vec3 cam, float pt, float now) {
        double m = v.mach();
        float k = (float) (FlightView.smoothstep(0.985, 1.0, m) * (1 - FlightView.smoothstep(1.05, 1.15, m)));
        if (k <= 0.01f) return;
        k *= 0.85f + 0.15f * Mth.sin(now * 3.1f + v.entityId) * Mth.sin(now * 1.7f);
        Quaternionf q = v.orient(pt);
        Vector3f f = q.transform(new Vector3f(0, 0, 1));
        Vec3 fwd = new Vec3(f.x, f.y, f.z);
        // the shock sits at the shoulders/pack; the cone opens backward from there
        Vec3 apex = pos.add(0, 0.9, 0).add(fwd.scale(0.35));
        shell(VAPOR, apex, fwd.scale(-1), cam, 0.35f, 1.25f, 1.6f, 0x94ccf3, 0.48f * k, 28, now * 0.03f);
        shell(VAPOR, apex.subtract(fwd.scale(0.2)), fwd.scale(-1), cam, 0.45f, 1.05f, 1.0f, 0x6ab5ef, 0.32f * k, 28, -now * 0.02f);
    }

    private static void sparks(Vec3 cam, Vector3f left, Vector3f up, float pt) {
        for (Spark s : SPARKS) {
            float t = (s.age + pt) / s.life;
            if (t >= 1) continue;
            Vec3 p = new Vec3(Mth.lerp(pt, s.px, s.x), Mth.lerp(pt, s.py, s.y), Mth.lerp(pt, s.pz, s.z));
            if (p.distanceToSqr(cam) > 256 * 256) continue;
            float size = s.size + s.grow * pt;
            switch (s.kind) {
                case STREAK -> {
                    // tail = where the spark was one tick ago: continuous streaks however fast the flyer goes
                    Vec3 tail = new Vec3(p.x - s.vx, p.y - s.vy, p.z - s.vz);
                    float a = s.alpha * (1 - t);
                    beam(SPARK, tail, p, cam, size * 2.5f, size * 2.5f, 0, 1, s.color, a, a);
                }
                case ARC -> sprite(PLASMA, p, cam, left, up, size, s.rot, 0, 0, 1, 1, s.color, s.alpha * (1 - t));
                case PUFF -> {
                    float a = s.alpha * 2.2f * Math.min(1, t * 6) * (1 - t) * (1 - t);
                    float u0 = (s.variant % 2) * 0.5f, v0 = (s.variant / 2) * 0.5f;
                    sprite(SMOKE, p, cam, left, up, size * 1.6f, s.rot + t * 0.6f, u0, v0, u0 + 0.5f, v0 + 0.5f, s.color, Math.min(1, a));
                }
                default -> {
                    float a = s.alpha * (1 - t) * (1 - t);
                    sprite(GLOWS, p, cam, left, up, size * 3f, 0, 0, 0, 1, 1, s.color, a);
                }
            }
        }
    }

    private static void ring(Ring r, Vec3 cam, float now) {
        float t = (now - r.tick()) / 30f;
        if (t < 0 || t > 1) return;
        float radius = (2f + 55f * (1 - (1 - t) * (1 - t))) * r.scale();
        float alpha = (1 - t) * (1 - t) * 0.8f;
        // the bright band sits at 75% of the texture's half-size
        orientedQuad(RING, r.pos(), r.normal(), cam, radius / 0.75f, r.color(), alpha);
    }

    // ------------------------------------------------------------------ OD++ meteor

    /**
     * The meteor. Minecraft renders without HDR bloom, so the glow is built from layers: every light element is drawn
     * as a sharp bright core plus a wide faint halo around it.
     * <ul>
     *   <li>envelope: a plasma sheath around the whole body (a short bright cone opening back from just ahead of the
     *       nose), a body-sized white core and a wide blue halo, with the star flare on top - the flyer sits inside
     *       the light;</li>
     *   <li>tail: two wide light cones (white inside, blue outside) and a fan of ~110 long streamlines radiating back
     *       from the body, each a thin line with its own halo and shimmer, with bright pulses racing along them.</li>
     * </ul>
     * While the core charges only a growing, flickering glow shows. In first person the head rides the flight path 30
     * blocks ahead (so the star marks the way and the light opens towards the eye).
     */
    private static void meteor(FlightView v, Vec3 pos, Vec3 cam, float pt, float now, Vector3f left, Vector3f up, boolean localFp) {
        float fade = Mth.lerp(pt, v.prevMeteorFade, v.meteorFade);
        float charge = Mth.lerp(pt, v.prevCharge, v.charge);
        Vector3f f = v.forward(pt);
        Vec3 dir = v.vel.lengthSqr() > 1e-2 ? v.vel.normalize() : new Vec3(f.x, f.y, f.z);
        Vec3 body = localFp ? cam.add(dir.scale(30)) : pos.add(0, 0.9, 0);
        float pulse = 1 + 0.07f * Mth.sin(now * 1.9f) + 0.04f * Mth.sin(now * 5.3f);
        if (charge > 0.01f && !localFp) {
            float flick = 0.85f + 0.15f * Mth.sin(now * 9f);
            Vec3 nose = body.add(dir.scale(1.2));
            sprite(MGLOW, body, cam, left, up, (1f + 3.5f * charge) * pulse, 0, 0, 0, 1, 1, 0x7fd8ff, (0.2f + 0.45f * charge) * flick);
            sprite(STAR, nose, cam, left, up, (0.8f + 3.6f * charge) * pulse, now * 0.04f, 0, 0, 1, 1, 0xeaf9ff, (0.35f + 0.65f * charge) * flick);
        }
        if (fade <= 0.01f) return;
        // against a bright day sky additive light only bleaches: thin the broad layers there
        var level = Minecraft.getInstance().level;
        float day = level == null ? 0 : Mth.clamp((level.getSkyDarken(pt) - 0.25f) / 0.75f, 0f, 1f);
        float broad = 1 - 0.5f * day;
        Vec3 back = dir.scale(-1);
        Vec3[] bs = basis(back);

        // head: a compact star over the (hidden) body, drawn a little towards the camera so it covers it
        Vec3 toCam = cam.subtract(body);
        Vec3 shell = toCam.lengthSqr() > 1e-4 ? body.add(toCam.normalize().scale(Math.min(1.3, toCam.length() * 0.5))) : body;
        sprite(MGLOW, shell, cam, left, up, 4.5f * pulse, 0, 0, 0, 1, 1, 0x6fb8ff, 0.5f * fade * broad * meteorEnvelope);
        sprite(MGLOW, shell, cam, left, up, 1.8f * pulse, 0, 0, 0, 1, 1, 0xffffff, 0.9f * fade);
        sprite(STAR, shell, cam, left, up, 9f * pulse, 0, 0, 0, 1, 1, 0xffffff, fade * meteorEnvelope);
        sprite(STAR, shell, cam, left, up, 4f * pulse, (float) (Math.PI / 4), 0, 0, 1, 1, 0xcfefff, 0.45f * fade * meteorEnvelope);

        // linear trail: four nested light beams, white core -> cyan -> blue -> violet rim, widening and fading back
        trailLayer(body, back, cam, 0.15f, 1.6f, 140, 0xffffff, 0.95f * fade);
        trailLayer(body, back, cam, 0.4f, 6f, 175, 0xa8ecff, 0.7f * fade);
        trailLayer(body, back, cam, 0.9f, 14f, 205, 0x4f86ff, 0.55f * fade * broad * meteorCone);
        trailLayer(body, back, cam, 1.8f, 24f, 225, 0x7a4dff, 0.36f * fade * broad * meteorCone);

        // a tight bundle of streamlines along the trail, coloured by how far out they run
        int seed = v.entityId * 977;
        for (int i = 0; i < 70; i++) {
            float h1 = hash(seed + i * 5 + 1), h2 = hash(seed + i * 5 + 2), h3 = hash(seed + i * 5 + 3), h4 = hash(seed + i * 5 + 4);
            double ang = h1 * Math.PI * 2;
            float rf = (float) Math.pow(h2, 0.8);
            Vec3 e = bs[1].scale(Math.cos(ang)).add(bs[2].scale(Math.sin(ang)));
            Vec3 a = body.add(e.scale(0.3 + 0.5 * rf));
            Vec3 b = body.add(back.scale(90 + 120 * h3)).add(e.scale(1 + 8 * rf));
            float shimmer = 0.65f + 0.35f * Mth.sin(now * (0.6f + 1.4f * h4) + h1 * 40);
            int col = rf < 0.25f ? 0xffffff : rf < 0.55f ? 0xbff2ff : rf < 0.8f ? 0x7fb4ff : 0x9a7cff;
            streamline(a, b, cam, 0.04f + 0.05f * (1 - rf), col, fade * shimmer * (0.4f + 0.4f * (1 - rf)) * meteorLines, now * 0.6f + h1 * 7);
            float t = (now * (0.03f + 0.03f * h3) + h2) % 1f, t2 = Math.min(1f, t + 0.08f);
            Vec3 pa = a.lerp(b, t), pb = a.lerp(b, t2);
            float pulseA = fade * 0.9f * (float) Math.sin(t * Math.PI) * nearFade(pa, cam);
            beam(MSTREAK, pa, pb, cam, 0.12f + 0.2f * t, 0.12f + 0.2f * t2, 0, 1, 0xffffff, pulseA, pulseA);
        }

        // speed streaks rushing back past the meteor (and the camera) all around
        for (int i = 0; i < 80; i++) {
            float h1 = hash(seed + 5000 + i * 4), h2 = hash(seed + 5001 + i * 4), h3 = hash(seed + 5002 + i * 4), h4 = hash(seed + 5003 + i * 4);
            double ang = h1 * Math.PI * 2;
            float radius = 4 + 38 * h2 * h2;
            float phase = ((h3 - now * (0.025f + 0.02f * h4)) % 1f + 1f) % 1f;
            float along = 70 - 150 * (1 - phase); // ahead of the meteor -> far behind it
            float len = 6 + 16 * h4;
            Vec3 e = bs[1].scale(Math.cos(ang)).add(bs[2].scale(Math.sin(ang)));
            Vec3 head = body.add(dir.scale(along)).add(e.scale(radius));
            Vec3 tail = head.add(back.scale(len));
            float ends = (float) Math.sin(phase * Math.PI);
            float alpha = 0.6f * fade * ends * nearFade(head, cam);
            int col = h1 < 0.5f ? 0xffffff : 0xbfe6ff;
            beam(MSTREAK, head, tail, cam, 0.05f + 0.07f * h4, 0.02f, 0, 1, col, alpha, alpha * 0.15f);
        }
    }

    /** One layer of the linear trail: a camera-facing beam in pieces, widening and fading towards its end. */
    private static void trailLayer(Vec3 body, Vec3 back, Vec3 cam, float w0, float w1, float len, int rgb, float alpha) {
        if (alpha <= 0.005f) return;
        Vec3 prev = body;
        float prevA = alpha * 0.3f * nearFade(body, cam), prevW = w0;
        for (int i = 1; i <= 10; i++) {
            float t = i / 10f;
            Vec3 next = body.add(back.scale(len * t * t)); // denser pieces near the head, where it is brightest
            float tt = t * t;
            float w = w0 + (w1 - w0) * tt;
            float a = alpha * Math.min(1f, tt / 0.01f + 0.3f) * (float) Math.pow(1 - tt, 1.4) * nearFade(next, cam);
            beam(MGLOW, prev, next, cam, prevW, w, 0.5f, 0.5f, rgb, prevA, a);
            prev = next; prevA = a; prevW = w;
        }
    }

    /**
     * A streamline from a (at the flyer) to b, fading out towards b: a thin bright core and a six times wider faint halo
     * (the stand-in for bloom), in pieces so the part passing the camera fades out.
     */
    private static void streamline(Vec3 a, Vec3 b, Vec3 cam, float width, int rgb, float alpha, float scroll) {
        if (alpha <= 0.01f) return;
        Vec3 prev = a;
        for (int i = 1; i <= 6; i++) {
            float t0 = (i - 1) / 6f, t1 = i / 6f;
            Vec3 next = a.lerp(b, t1);
            // zero at the body (a hundred lines starting at full strength there pile up into one white blot), brightest
            // a little way back, fading to the end
            float a0 = alpha * lineProfile(t0) * nearFade(prev, cam), a1 = alpha * lineProfile(t1) * nearFade(next, cam);
            float w0 = width * (1 + 3 * t0), w1 = width * (1 + 3 * t1);
            beam(MLINE, prev, next, cam, w0 * 6, w1 * 6, scroll + t0 * 3, scroll + t1 * 3, rgb, a0 * meteorHalo, a1 * meteorHalo);
            beam(MLINE, prev, next, cam, w0, w1, scroll + t0 * 3, scroll + t1 * 3, rgb, a0, a1);
            prev = next;
        }
    }

    /** Light cone from the apex (radius r0) to radius r1 at {@code len}, brightest at the apex, soft at its silhouette. */
    private static void cone(Vec3 apex, Vec3 dir, Vec3 cam, float r0, float r1, float len, int rgb, float alpha) {
        float[] ts = {0f, 0.04f, 0.1f, 0.2f, 0.35f, 0.55f, 0.78f, 1f};
        int seg = 22;
        Vec3[] bs = basis(dir);
        BufferBuilder buf = MGLOW.buf();
        for (int s = 0; s < ts.length - 1; s++) {
            float ta = ts[s], tb = ts[s + 1];
            Vec3 ca = apex.add(bs[0].scale(len * ta)), cb = apex.add(bs[0].scale(len * tb));
            float ra = r0 + (r1 - r0) * (float) Math.pow(ta, 0.8), rb = r0 + (r1 - r0) * (float) Math.pow(tb, 0.8);
            float aa = alpha * Math.min(1f, ta / 0.1f + 0.15f) * (float) Math.pow(1 - ta, 1.7),
                    ab = alpha * Math.min(1f, tb / 0.1f + 0.15f) * (float) Math.pow(1 - tb, 1.7);
            for (int i = 0; i < seg; i++) {
                double a0 = i * Math.PI * 2 / seg, a1 = (i + 1) * Math.PI * 2 / seg;
                Vec3 e0 = bs[1].scale(Math.cos(a0)).add(bs[2].scale(Math.sin(a0)));
                Vec3 e1 = bs[1].scale(Math.cos(a1)).add(bs[2].scale(Math.sin(a1)));
                Vec3 p00 = ca.add(e0.scale(ra)), p01 = ca.add(e1.scale(ra)), p11 = cb.add(e1.scale(rb)), p10 = cb.add(e0.scale(rb));
                vtx(buf, p00, cam, 0.5f, 0.5f, rgb, aa * edgeSoft(e0, p00, cam));
                vtx(buf, p01, cam, 0.5f, 0.5f, rgb, aa * edgeSoft(e1, p01, cam));
                vtx(buf, p11, cam, 0.5f, 0.5f, rgb, ab * edgeSoft(e1, p11, cam));
                vtx(buf, p10, cam, 0.5f, 0.5f, rgb, ab * edgeSoft(e0, p10, cam));
            }
        }
    }

    /** Surfaces seen edge-on fade out (no hard silhouette), and so does anything right next to the camera. */
    private static float edgeSoft(Vec3 radial, Vec3 p, Vec3 cam) {
        return facing(radial, p, cam) * nearFade(p, cam);
    }

    private static float lineProfile(float t) {
        // up to full strength within a few blocks of the body, then fading: the stretch between the flyer and the
        // pulled-back chase camera is what shows on screen
        return Math.min(1f, t / 0.04f) * (float) Math.pow(1 - t, 1.5);
    }

    private static float nearFade(Vec3 p, Vec3 cam) {
        return (float) Mth.clamp((p.distanceTo(cam) - 2.0) / 9.0, 0.0, 1.0);
    }

    private static float hash(int n) {
        int x = n * 0x45d9f3b;
        x = ((x >>> 16) ^ x) * 0x45d9f3b;
        x = (x >>> 16) ^ x;
        return (x & 0xffff) / 65535f;
    }

    // ------------------------------------------------------------------ mesh helpers (all relative to camera)

    private static Vec3[] basis(Vec3 axis) {
        Vec3 a = axis.normalize();
        Vec3 ref = Math.abs(a.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 u = a.cross(ref).normalize();
        Vec3 w = a.cross(u).normalize();
        return new Vec3[]{a, u, w};
    }

    private static void vtx(BufferBuilder buf, Vec3 p, Vec3 cam, float u, float v, int rgb, float a) {
        buf.addVertex((float) (p.x - cam.x), (float) (p.y - cam.y), (float) (p.z - cam.z))
                .setUv(u, v)
                .setColor(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f, Mth.clamp(a, 0f, 1f));
    }

    /** Camera-facing textured quad, rotated by {@code rot} radians in the view plane. */
    private static void sprite(Batch b, Vec3 c, Vec3 cam, Vector3f left, Vector3f up, float size, float rot,
                               float u0, float v0, float u1, float v1, int rgb, float a) {
        // sprites right next to the camera would fill the screen: fade them out inside ~3 blocks
        a *= (float) Mth.clamp((c.distanceTo(cam) - 1.5) / 2.0, 0.0, 1.0);
        if (a <= 0.004f) return;
        float cs = Mth.cos(rot) * size, sn = Mth.sin(rot) * size;
        Vec3 l = new Vec3(left.x * cs + up.x * sn, left.y * cs + up.y * sn, left.z * cs + up.z * sn);
        Vec3 u = new Vec3(up.x * cs - left.x * sn, up.y * cs - left.y * sn, up.z * cs - left.z * sn);
        BufferBuilder buf = b.buf();
        vtx(buf, c.add(l).add(u), cam, u0, v0, rgb, a);
        vtx(buf, c.add(l).subtract(u), cam, u0, v1, rgb, a);
        vtx(buf, c.subtract(l).subtract(u), cam, u1, v1, rgb, a);
        vtx(buf, c.subtract(l).add(u), cam, u1, v0, rgb, a);
    }

    /** Textured quad lying in the plane perpendicular to {@code normal} (shock rings). */
    private static void orientedQuad(Batch b, Vec3 c, Vec3 normal, Vec3 cam, float half, int rgb, float a) {
        if (a <= 0.004f) return;
        Vec3[] bs = basis(normal);
        Vec3 u = bs[1].scale(half), w = bs[2].scale(half);
        BufferBuilder buf = b.buf();
        vtx(buf, c.add(u).add(w), cam, 0, 0, rgb, a);
        vtx(buf, c.add(u).subtract(w), cam, 0, 1, rgb, a);
        vtx(buf, c.subtract(u).subtract(w), cam, 1, 1, rgb, a);
        vtx(buf, c.subtract(u).add(w), cam, 1, 0, rgb, a);
    }

    /** Camera-facing textured beam from a to b: u along (ua..ub), v across (0..1). */
    private static void beam(Batch b, Vec3 a, Vec3 bp, Vec3 cam, float wa, float wb, float ua, float ub, int rgb, float aa, float ab) {
        Vec3 seg = bp.subtract(a);
        if (seg.lengthSqr() < 1e-6) return;
        Vec3 side = seg.cross(a.subtract(cam));
        if (side.lengthSqr() < 1e-8) return;
        side = side.normalize();
        BufferBuilder buf = b.buf();
        vtx(buf, a.subtract(side.scale(wa)), cam, ua, 0, rgb, aa);
        vtx(buf, a.add(side.scale(wa)), cam, ua, 1, rgb, aa);
        vtx(buf, bp.add(side.scale(wb)), cam, ub, 1, rgb, ab);
        vtx(buf, bp.subtract(side.scale(wb)), cam, ub, 0, rgb, ab);
    }

    /** Trail segment: width and alpha ramp up over {@code taper} blocks from the flyer. */
    private static void trailSeg(Batch b, Vec3 a, Vec3 bp, Vec3 cam, float width, float ua, float ub, int rgb, float alpha, Vec3 head, double taper) {
        float ka = (float) Mth.clamp(a.distanceTo(head) / taper, 0.0, 1.0);
        float kb = (float) Mth.clamp(bp.distanceTo(head) / taper, 0.0, 1.0);
        beam(b, a, bp, cam, width * (0.25f + 0.75f * ka), width * (0.25f + 0.75f * kb), ua, ub, rgb, alpha * ka, alpha * kb);
    }


    private static float facing(Vec3 normal, Vec3 p, Vec3 cam) {
        Vec3 toCam = cam.subtract(p);
        double l = toCam.length();
        if (l < 1e-4) return 1;
        return (float) Math.abs(normal.dot(toCam) / l);
    }

    /** Open textured shell from apex (radius r0) to the rim (radius r1), alpha peaking mid-way: reads as vapour. */
    private static void shell(Batch b, Vec3 apex, Vec3 dir, Vec3 cam, float r0, float r1, float len, int rgb, float alpha, int seg, float scroll) {
        if (alpha <= 0.004f) return;
        Vec3[] bs = basis(dir);
        float[] ts = {0f, 0.55f, 1f};
        float[] as = {0f, alpha, 0f};
        BufferBuilder buf = b.buf();
        for (int s = 0; s < 2; s++) {
            Vec3 c0 = apex.add(bs[0].scale(len * ts[s])), c1 = apex.add(bs[0].scale(len * ts[s + 1]));
            float ra = Mth.lerp(ts[s], r0, r1), rb = Mth.lerp(ts[s + 1], r0, r1);
            for (int i = 0; i < seg; i++) {
                double a0 = i * Math.PI * 2 / seg, a1 = (i + 1) * Math.PI * 2 / seg;
                Vec3 e0 = bs[1].scale(Math.cos(a0)).add(bs[2].scale(Math.sin(a0)));
                Vec3 e1 = bs[1].scale(Math.cos(a1)).add(bs[2].scale(Math.sin(a1)));
                float u0 = i / (float) seg * 2 + scroll, u1 = (i + 1) / (float) seg * 2 + scroll;
                vtx(buf, c0.add(e0.scale(ra)), cam, u0, ts[s], rgb, as[s]);
                vtx(buf, c0.add(e1.scale(ra)), cam, u1, ts[s], rgb, as[s]);
                vtx(buf, c1.add(e1.scale(rb)), cam, u1, ts[s + 1], rgb, as[s + 1]);
                vtx(buf, c1.add(e0.scale(rb)), cam, u0, ts[s + 1], rgb, as[s + 1]);
            }
        }
    }

    private FlightEffects() {}
}
