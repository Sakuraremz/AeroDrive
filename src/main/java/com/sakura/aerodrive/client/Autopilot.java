package com.sakura.aerodrive.client;

import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.FlightTier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Scripted straight-line flight used to benchmark the engine: "/aerodrive autopilot <mach> <pitch> <seconds>".
 * Logs one line per second and a summary to latest.log, so a run can be verified without a human at the controls.
 */
public final class Autopilot {
    public boolean running;
    public boolean braking;
    /** flying to the {@link Navigator} target rather than a scripted straight line */
    private boolean nav;
    /** nav phase for the HUD / log: CLIMB, CRUISE, DESCENT, HOLD (waiting for the target's terrain) */
    public String navPhase = "";

    public boolean navigating() { return running && nav; }
    private double targetMach, currentGoal;

    double goal() { return currentGoal; }
    private int ticks, duration;
    private double startX, startZ;
    // stats
    private int minFps, fpsSum, fpsN, syncTicks, skipTicks, maxClientChunks;
    private double maxMspt, maxMach, msptSum;
    private int stalledTicks, stallRun, longestStall, glideTicks;
    private double minGlide;

    public void start(LocalPlayer p, double mach, float pitch, int seconds) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        // pitch argument uses the aviation convention (+ = nose up), Minecraft's xRot is the opposite
        pitch = -pitch;
        p.setXRot(pitch);
        if (!c.active) c.setActive(p, true);
        if (!c.active) return;
        c.orient.identity().rotationY((float) Math.toRadians(-p.getYRot())).rotateX((float) Math.toRadians(pitch));
        c.resyncRotation(p);
        running = true; braking = false; nav = false;
        targetMach = mach; ticks = 0; duration = seconds * 20;
        startX = p.getX(); startZ = p.getZ();
        minFps = Integer.MAX_VALUE; fpsSum = fpsN = syncTicks = skipTicks = maxClientChunks = 0;
        maxMspt = maxMach = msptSum = 0;
        stalledTicks = stallRun = longestStall = glideTicks = 0;
        minGlide = Double.POSITIVE_INFINITY;
        ClientFlightController.log(String.format("AUTOPILOT START mach=%.2f xRot=%.1f duration=%ds tier=%d pos=(%.0f,%.0f,%.0f)",
                mach, pitch, seconds, c.tier, p.getX(), p.getY(), p.getZ()));
    }

    public void startNav(LocalPlayer p) {
        ClientFlightController c = ClientFlightController.INSTANCE;
        if (!c.active) c.setActive(p, true);
        if (!c.active) return;
        running = true; braking = false; nav = true; navPhase = "CLIMB";
        targetMach = Double.POSITIVE_INFINITY; ticks = 0; duration = Integer.MAX_VALUE;
        startX = p.getX(); startZ = p.getZ();
        minFps = Integer.MAX_VALUE; fpsSum = fpsN = syncTicks = skipTicks = maxClientChunks = 0;
        maxMspt = maxMach = msptSum = 0;
        stalledTicks = stallRun = longestStall = glideTicks = 0;
        minGlide = Double.POSITIVE_INFINITY;
        p.displayClientMessage(Component.translatable("message.aerodrive.nav_cruise", Navigator.name()), true);
        ClientFlightController.log(String.format("NAV CRUISE START to '%s' dist=%.0f pos=(%.0f,%.0f,%.0f)", Navigator.name(),
                Navigator.horizontalDistance(p.position()), p.getX(), p.getY(), p.getZ()));
    }

    /**
     * Steer to the nav target and pick the speed: as fast as we can still stop in the distance left (the engine brakes
     * at its own acceleration), climbing above the build limit for long trips where nothing caps the speed, then a
     * straight descent onto the target. Returns the speed goal in Mach.
     */
    private double navTick(ClientFlightController c, LocalPlayer p) {
        Level level = p.level();
        if (!Navigator.inDimension(level)) { stop(false); return 0; }
        Vec3 pos = p.position();
        double ty = Navigator.targetY(level);
        Vec3 aim = Navigator.point(level, pos.y);
        double horiz = Navigator.horizontalDistance(pos);
        int build = level.getMaxBuildHeight();
        int bx = Mth.floor(pos.x), bz = Mth.floor(pos.z);
        double groundHere = level.getChunkSource().hasChunk(bx >> 4, bz >> 4)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) : build;
        boolean longTrip = horiz > 2500;
        double cruiseAlt = longTrip ? build + 64
                : Math.min(build + 64, Math.max(groundHere + 40, Double.isNaN(ty) ? pos.y : ty + 60));
        Vec3 want;
        double remaining;
        double sp = c.speed();
        boolean known = !Double.isNaN(ty);
        if (known && horiz < 3.5) {
            // last few blocks: straight down onto the target, then hover there
            navPhase = "DESCENT";
            Vec3 d = aim.add(0, 1.5, 0).subtract(pos);
            remaining = d.length();
            if (remaining < 2.0 && sp < 0.4) {
                stop(true);
                Navigator.arrived();
                p.displayClientMessage(Component.translatable("message.aerodrive.nav_arrived", Navigator.name()), false);
                return 0;
            }
            want = remaining > 1e-3 ? d.scale(1 / remaining) : new Vec3(0, -1, 0);
        } else if (known && horiz < Math.max(60, sp * 25)) {
            // approach: level, clear of the trees around the target, slowing down as it gets close
            navPhase = "APPROACH";
            double approachAlt = Math.max(ty + 20, groundHere + 12);
            double hx = (aim.x - pos.x) / horiz, hz = (aim.z - pos.z) / horiz;
            want = new Vec3(hx, Mth.clamp((approachAlt - pos.y) / 20, -0.5, 0.8), hz).normalize();
            remaining = horiz + 3; // the drop at the end is slow anyway: pace the level approach on the distance across
        } else {
            double hx = (aim.x - pos.x) / Math.max(1e-3, horiz), hz = (aim.z - pos.z) / Math.max(1e-3, horiz);
            double climb = Mth.clamp((cruiseAlt - pos.y) / Math.max(30, sp * 8), -0.7, 1.2);
            want = new Vec3(hx, climb, hz).normalize();
            remaining = horiz + Math.abs(pos.y - (known ? ty : pos.y));
            navPhase = Math.abs(cruiseAlt - pos.y) > 20 ? (cruiseAlt > pos.y ? "CLIMB" : "DESCENT") : "CRUISE";
            if (!known && horiz < 80) { navPhase = "HOLD"; remaining = 0; } // wait above for the terrain to load
        }
        steer(c, p, want);
        double goal = stopSpeed(c, Math.max(0, remaining - 1.5));
        if (!"CRUISE".equals(navPhase) && remaining < 60) goal = Math.min(goal, Math.max(0.12, remaining * 0.1)); // creep in
        goal /= FlightTier.MACH;
        // don't race off at Mach 30 while the nose is still swinging round
        Vec3 vel = c.velocity;
        if (vel.lengthSqr() > 1e-4 && vel.normalize().dot(want) < 0.6) goal = Math.min(goal, 2.0);
        if (ticks % 20 == 0)
            ClientFlightController.log(String.format("NAV t=%ds %s pos=(%.0f,%.0f,%.0f) left=%.0f goal=M%.2f mach=%.2f od=%s od++=%s",
                    ticks / 20, navPhase, pos.x, pos.y, pos.z, remaining, Math.min(goal, 9999), c.mach(), c.overdrive, c.overdrivePlus));
        return goal;
    }

    /** Fastest speed (blocks/tick) from which the engine can still stop within d blocks. */
    private static double stopSpeed(ClientFlightController c, double d) {
        double lo = 0, hi = 20000;
        for (int i = 0; i < 28; i++) {
            double mid = (lo + hi) / 2;
            if (stopDistance(c, mid) <= d) lo = mid; else hi = mid;
        }
        return lo;
    }

    private static double stopDistance(ClientFlightController c, double v) {
        double tierAccel = FlightTier.of(Math.max(1, c.tier)).brake;
        double odBelow = AeroConfig.OD_UNLOCK_MACH.get() * 0.7 * FlightTier.MACH;
        double s = 0;
        for (int i = 0; i < 100000 && v > 0; i++) {
            v -= c.overdrive && v > odBelow ? 2.6 : tierAccel;
            s += Math.max(0, v);
        }
        return s;
    }

    /** Turn the nose toward a direction at a limited rate, wings level. */
    static void steer(ClientFlightController c, LocalPlayer p, Vec3 want) {
        float yaw = c.yawDegrees(), xRot = c.pitchDegrees();
        float wantYaw = (float) Math.toDegrees(Math.atan2(-want.x, want.z));
        float wantX = (float) Math.toDegrees(Math.asin(Mth.clamp(-want.y, -1, 1)));
        // degrees per tick: brisk at hover speeds, so the turning circle (speed / rate) stays well inside the distance
        // left and the final approach spirals in instead of orbiting the target
        double sp = c.speed();
        float rate = sp < 4 ? (float) Mth.lerp(sp / 4, 30, 7) : (float) Mth.clamp(7.0 - c.mach() * 0.15, 3.0, 7.0);
        float dy = Mth.clamp(Mth.wrapDegrees(wantYaw - yaw), -rate, rate);
        float dx = Mth.clamp(wantX - xRot, -rate, rate);
        c.orient.identity().rotationY((float) Math.toRadians(-(yaw + dy))).rotateX((float) Math.toRadians(Mth.clamp(xRot + dx, -89.5f, 89.5f)));
        c.resyncRotation(p);
    }

    void tick(ClientFlightController c, LocalPlayer p) {
        ticks++;
        double cap = c.tier < 6 ? FlightTier.of(c.tier).maxMach
                : com.sakura.aerodrive.common.OverdrivePlus.enabled() ? Double.POSITIVE_INFINITY : AeroConfig.OD_MAX_MACH.get();
        double goal = Math.min(nav ? navTick(c, p) : targetMach, cap);
        if (!running) { currentGoal = 0; return; }
        if (goal > FlightTier.of(c.tier).maxMach && !c.overdrive && c.mach() >= AeroConfig.OD_UNLOCK_MACH.get() - 0.01)
            c.toggleOverdrive(p);
        else if (goal > AeroConfig.OD_MAX_MACH.get() && c.odPlusReady())
            c.toggleOverdrive(p);
        braking = ticks > duration;
        currentGoal = goal; // the controller caps this at the current top speed until overdrive is engaged

        Minecraft mc = Minecraft.getInstance();
        int fps = mc.getFps();
        if (ticks > 40 && !braking) { minFps = Math.min(minFps, fps); fpsSum += fps; fpsN++; }
        if (c.terrainSync) syncTicks++;
        if (!braking && c.terrainSync && p.getY() >= p.level().getMaxBuildHeight() + 2) {
            glideTicks++;
            minGlide = Math.min(minGlide, c.speed());
        }
        if (!braking && c.terrainSync && c.speed() < 0.05) {
            stalledTicks++;
            longestStall = Math.max(longestStall, ++stallRun);
        } else stallRun = 0;
        if (c.serverSkipping) skipTicks++;
        int chunks = mc.level.getChunkSource().getLoadedChunksCount();
        maxClientChunks = Math.max(maxClientChunks, chunks);
        double mspt = serverMspt();
        maxMspt = Math.max(maxMspt, mspt); msptSum += mspt;
        maxMach = Math.max(maxMach, c.mach());

        if (ticks % 20 == 0 && !nav) {
            ClientFlightController.log(String.format(
                    "AP t=%3ds pos=(%.0f,%.0f,%.0f) mach=%.2f od=%s thr=%.2f fps=%d clientChunks=%d skip=%s sync=%s mspt=%.1f tickets=%d",
                    ticks / 20, p.getX(), p.getY(), p.getZ(), c.mach(), c.overdrive, c.throttle, fps, chunks,
                    c.serverSkipping, c.terrainSync, mspt, c.serverTickets));
        }
        if (braking && c.speed() < 0.05) stop(true);
    }

    private static double serverMspt() {
        IntegratedServer s = Minecraft.getInstance().getSingleplayerServer();
        if (s != null) return s.getAverageTickTimeNanos() / 1_000_000.0;
        return ClientFlightController.INSTANCE.serverMspt;
    }

    public void stop(boolean finished) {
        if (!running) return;
        running = false;
        braking = false;
        nav = false;
        navPhase = "";
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return;
        double dist = Math.hypot(p.getX() - startX, p.getZ() - startZ);
        String summary = String.format(
                "AUTOPILOT %s ticks=%d dist=%.0f blocks maxMach=%.2f fps(avg=%d,min=%d) maxMspt=%.1f avgMspt=%.1f syncTicks=%d skipTicks=%d maxClientChunks=%d",
                finished ? "DONE" : "ABORTED", ticks, dist, maxMach, fpsN == 0 ? 0 : fpsSum / fpsN,
                minFps == Integer.MAX_VALUE ? 0 : minFps, maxMspt, ticks == 0 ? 0 : msptSum / ticks, syncTicks, skipTicks, maxClientChunks);
        ClientFlightController.log(summary + " stalledTicks=" + stalledTicks + " longestStall=" + longestStall
                + " glideTicks=" + glideTicks + " minGlideSpeed=" + (glideTicks == 0 ? "-" : String.format("%.2f", minGlide)));
        p.displayClientMessage(Component.literal("§b[AeroDrive] §fautopilot " + (finished ? "done" : "aborted") + String.format(" — %.0f blocks", dist)), true);
    }
}
