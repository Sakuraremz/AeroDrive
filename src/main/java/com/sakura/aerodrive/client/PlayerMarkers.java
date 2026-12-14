package com.sakura.aerodrive.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ViewportEvent;

import java.util.ArrayList;
import java.util.List;

/** A single held target drives the camera, flight controller and remote pose lock. */
public final class PlayerMarkers {
    private static final int NO_TARGET = Integer.MIN_VALUE;
    private static final int REMOTE_GRACE_TICKS = 20;
    private static final double LEAD_TICKS = 2.0;
    private static final List<AbstractClientPlayer> visible = new ArrayList<>();
    private static final List<FlightView> remoteVisible = new ArrayList<>();
    private static AbstractClientPlayer target;
    private static int targetId = NO_TARGET;
    private static String targetName = "";
    private static int targetLostTicks;
    private static boolean held;

    static void clear() {
        visible.clear();
        remoteVisible.clear();
        clearTarget();
        held = false;
    }

    private static void clearTarget() {
        target = null;
        targetId = NO_TARGET;
        targetName = "";
        targetLostTicks = 0;
    }

    static void tick(Minecraft mc) {
        clearClicks();
        if (!ClientFlightController.INSTANCE.active || mc.level == null || mc.player == null ||
                mc.screen != null || mc.getCameraEntity() != mc.player || mc.options.getCameraType().isMirrored() ||
                ClientFlightController.INSTANCE.meteor || AeroClientConfig.MARKER.get() == AeroClientConfig.Marker.OFF) {
            clear();
            return;
        }

        visible.clear();
        remoteVisible.clear();
        double range = AeroClientConfig.RANGE.get();
        double rangeSq = range * range;
        for (var p : mc.level.players()) {
            if (p == mc.player || !p.isAlive() || p.isSpectator() || p.isInvisibleTo(mc.player)
                    || p.distanceToSqr(mc.player) > rangeSq || mc.level.clip(new net.minecraft.world.level.ClipContext(
                    mc.player.getEyePosition(), p.getEyePosition(), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player)).getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                continue;
            }
            visible.add(p);
        }

        // ServerFlightManager relays active poses beyond vanilla entity tracking. Keep those
        // views as marker candidates even when getEntity(id) returns null on this client.
        for (FlightView v : RemoteFlights.remotes()) {
            if (!v.active || v.networkPos == null || v.entityId == mc.player.getId()) continue;
            if (v.networkPos.distanceToSqr(mc.player.position()) > rangeSq) continue;
            Entity e = mc.level.getEntity(v.entityId);
            if (e instanceof AbstractClientPlayer p && visible.contains(p)) continue;
            remoteVisible.add(v);
        }

        if (!AeroDriveClient.KEY_LOCK.isDown()) {
            held = false;
            clearTarget();
        } else if (!held) {
            held = true;
            selectTarget(mc);
        } else {
            refreshTarget(mc);
        }
    }

    private static void selectTarget(Minecraft mc) {
        var cam = mc.gameRenderer.getMainCamera();
        Vec3 forward = new Vec3(cam.getLookVector());
        double best = -Double.MAX_VALUE;
        AbstractClientPlayer bestPlayer = null;
        FlightView bestRemote = null;
        for (var p : visible) {
            double score = aimScore(forward, cam.getPosition(), centre(p, 1));
            if (score > best) {
                best = score;
                bestPlayer = p;
                bestRemote = null;
            }
        }
        for (FlightView v : remoteVisible) {
            Vec3 pos = remotePosition(v, 1);
            if (pos == null) continue;
            double score = aimScore(forward, cam.getPosition(), pos);
            if (score > best) {
                best = score;
                bestPlayer = null;
                bestRemote = v;
            }
        }
        if (bestPlayer != null) {
            target = bestPlayer;
            targetId = bestPlayer.getId();
            targetName = bestPlayer.getGameProfile().getName();
            targetLostTicks = 0;
        } else if (bestRemote != null) {
            target = null;
            targetId = bestRemote.entityId;
            targetName = remoteName(mc, bestRemote.entityId);
            targetLostTicks = 0;
        }
    }

    private static double aimScore(Vec3 forward, Vec3 origin, Vec3 point) {
        Vec3 delta = point.subtract(origin);
        double distance = delta.length();
        return distance < 1e-6 ? -Double.MAX_VALUE : forward.dot(delta.scale(1 / distance)) - distance * 1e-7;
    }

    private static void refreshTarget(Minecraft mc) {
        if (targetId == NO_TARGET) return;
        Entity e = mc.level.getEntity(targetId);
        if (e instanceof AbstractClientPlayer p && p.isAlive() && !p.isSpectator() && !p.isInvisibleTo(mc.player)) {
            target = p;
            targetName = p.getGameProfile().getName();
            targetLostTicks = 0;
            return;
        }
        target = null;
        FlightView remote = RemoteFlights.view(targetId);
        if (remote != null && remote.active && remote.networkPos != null) {
            targetLostTicks = 0;
        } else if (++targetLostTicks > REMOTE_GRACE_TICKS) {
            clearTarget();
        }
    }

    private static String remoteName(Minecraft mc, int id) {
        Entity e = mc.level.getEntity(id);
        return e instanceof AbstractClientPlayer p ? p.getGameProfile().getName() : "REMOTE " + id;
    }

    private static void clearClicks() {
        while (AeroDriveClient.KEY_LOCK.consumeClick()) { /* held state is sampled separately */ }
    }

    private static Vec3 centre(AbstractClientPlayer p, float pt) {
        return p.getPosition(pt).add(0, p.getBbHeight() * .55, 0);
    }

    private static Vec3 remotePosition(FlightView v, float pt) {
        if (v.networkPos == null) return null;
        Vec3 base = v.prevPos == null ? v.networkPos : v.prevPos.lerp(v.networkPos, Math.clamp(pt, 0, 1));
        return base.add(0, .9, 0);
    }

    private static FlightView targetView() {
        return targetId == NO_TARGET ? null : RemoteFlights.view(targetId);
    }

    private static Vec3 targetPoint(float pt, boolean lead) {
        if (targetId == NO_TARGET) return null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        Entity e = mc.level.getEntity(targetId);
        Vec3 point;
        if (e instanceof AbstractClientPlayer p && p.isAlive() && !p.isSpectator() && !p.isInvisibleTo(mc.player)) {
            point = centre(p, pt);
        } else {
            FlightView v = targetView();
            point = v == null || !v.active ? null : remotePosition(v, pt);
        }
        if (point == null) return null;
        if (lead) {
            FlightView v = targetView();
            if (v != null && v.active) point = point.add(v.velocity(pt).scale(LEAD_TICKS));
        }
        return point;
    }

    public static Vec3 focus(float pt) {
        Minecraft mc = Minecraft.getInstance();
        return AeroDriveClient.KEY_LOCK.isDown() && ClientFlightController.INSTANCE.active
                && !ClientFlightController.INSTANCE.meteor && !mc.options.getCameraType().isMirrored()
                ? targetPoint(pt, true) : null;
    }

    /** Returns a speed in blocks/tick, or -1 for normal control. Keep a small gap at the destination. */
    static double pursue(ClientFlightController c, net.minecraft.client.player.LocalPlayer pilot) {
        Vec3 point = targetPoint(1, false);
        if (point == null) return -1;
        c.autopilot.stop(false);
        c.cruise = false;
        Vec3 delta = point.subtract(pilot.position().add(0, .9, 0));
        double distance = delta.length();
        if (distance < .1) return 0;
        Vec3 axis = delta.scale(1 / distance);
        Autopilot.steer(c, pilot, axis);
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.keyDown.isDown()) return 0;
        // Brake through a turn, then accelerate along the new course. Match the relayed flyer's velocity.
        double alignment = Math.clamp(new Vec3(c.forward()).dot(axis), 0, 1);
        FlightView view = targetView();
        Vec3 motion = view != null && view.active ? view.vel
                : target != null ? target.position().subtract(target.xo, target.yo, target.zo) : Vec3.ZERO;
        double outbound = Math.clamp(motion.dot(axis), 0, c.maxMach() * com.sakura.aerodrive.common.FlightTier.MACH);
        double gap = Math.max(0, distance - 5);
        double brake = c.overdrive ? 2.6 : com.sakura.aerodrive.common.FlightTier.of(c.tier).brake;
        double closing = Math.min(gap * .24, Math.sqrt(2 * brake * gap) * .86);
        return (closing + outbound * Math.min(1, gap * .5)) * alignment * alignment;
    }

    static boolean aim(ViewportEvent.ComputeCameraAngles e) {
        float pt = (float) e.getPartialTick();
        Vec3 to = targetPoint(pt, true);
        if (to == null) return false;
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        Vec3 origin = mc.options.getCameraType().isFirstPerson() ? p.getEyePosition(pt) : p.getPosition(pt).add(0, .9, 0);
        Vec3 d = to.subtract(origin);
        if (d.horizontalDistanceSqr() > 1e-6) e.setYaw((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        e.setPitch((float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance())));
        e.setRoll(0);
        return true;
    }

    static void draw(GuiGraphics g, Minecraft mc, float pt) {
        var cam = mc.gameRenderer.getMainCamera();
        if ((visible.isEmpty() && remoteVisible.isEmpty()) || mc.screen != null) return;
        Vec3 forward = new Vec3(cam.getLookVector()), left = new Vec3(cam.getLeftVector()), up = new Vec3(cam.getUpVector());
        double focal = g.guiHeight() * .5 / Math.tan(Math.toRadians(AeroDriveClient.lastFov * .5));
        for (var p : visible) drawLive(g, mc, p, pt, cam.getPosition(), forward, left, up, focal);
        for (FlightView v : remoteVisible) drawRemote(g, mc, v, pt, cam.getPosition(), forward, left, up, focal);
    }

    private static void drawLive(GuiGraphics g, Minecraft mc, AbstractClientPlayer p, float pt, Vec3 camPos,
                                 Vec3 forward, Vec3 left, Vec3 up, double focal) {
        if (p.isRemoved() || p.level() != mc.level) return;
        boolean face = AeroClientConfig.MARKER.get() == AeroClientConfig.Marker.FACE;
        Vec3 worldPoint = face ? p.getPosition(pt).add(0, p.getBbHeight()+.25, 0) : centre(p, pt);
        drawBox(g, mc, p.getId(), p.getGameProfile().getName(), worldPoint, p.getBbHeight(), face, p.getSkin(),
                camPos, forward, left, up, focal);
    }

    private static void drawRemote(GuiGraphics g, Minecraft mc, FlightView v, float pt, Vec3 camPos,
                                   Vec3 forward, Vec3 left, Vec3 up, double focal) {
        Vec3 worldPoint = remotePosition(v, pt);
        if (worldPoint == null) return;
        drawBox(g, mc, v.entityId, v.entityId == targetId ? targetName : remoteName(mc, v.entityId), worldPoint, 1.8f,
                false, null, camPos, forward, left, up, focal);
    }

    private static void drawBox(GuiGraphics g, Minecraft mc, int id, String name, Vec3 worldPoint, float height,
                                boolean face, PlayerSkin skin, Vec3 camPos, Vec3 forward, Vec3 left,
                                Vec3 up, double focal) {
        Vec3 d = worldPoint.subtract(camPos);
        double z = d.dot(forward);
        if (z < .3) return;
        double scale = focal / z;
        int x = (int) Math.round(g.guiWidth() * .5 - d.dot(left) * scale);
        int y = (int) Math.round(g.guiHeight() * .5 - d.dot(up) * scale);
        boolean locked = targetId == id;
        int color = locked ? 0xffffcc53 : 0xff48ff74;
        int h = (int) Math.clamp(Math.ceil(scale * height * .6), 7, g.guiHeight() / 3);
        int w = Math.max(7, h * 2 / 3);
        if (face) y -= 10;
        if (face) w = h = 7;
        if (x < -w || x > g.guiWidth()+w || y < -h || y > g.guiHeight()+h) return;
        g.renderOutline(x-w-1, y-h-1, 2*w+3, 2*h+3, 0xaa072019);
        g.renderOutline(x-w, y-h, 2*w+1, 2*h+1, color);
        if (face && skin != null) PlayerFaceRenderer.draw(g, skin, x-6, y-6, 12);
        if (locked) {
            long meters = Math.round(mc.player.position().distanceTo(worldPoint));
            String label = (name == null || name.isBlank() ? "REMOTE" : name) + "  " + meters + " m";
            if (!face && !mc.options.getCameraType().isFirstPerson() && meters < 15)
                g.drawString(mc.font, label, x+w+5, y-4, color);
            else g.drawCenteredString(mc.font, label, x, face ? y-h-12 : y+h+4, color);
        }
    }

    private PlayerMarkers() {}
}
