package com.sakura.aerodrive.client;

import com.mojang.math.Axis;
import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.FlightTier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

import static com.sakura.aerodrive.client.HudDraw.*;

/**
 * Compact flight HUD, drawn entirely from vector primitives and the vanilla font (no textures).
 * One cluster under the crosshair:
 *   speed (km/h + Mach) | throttle ring | level indicator (artificial horizon) | heading ring | radar / barometric altitude
 * with a row of status pills below it (chunk engine, vertical speed, speed limit, OD).
 * In OD++ the cluster shrinks and slides to the bottom centre so the view (and the warp) stays open.
 * The centre of the screen only carries the nose mark and the flight-path vector.
 */
public final class AeroHud implements LayeredDraw.Layer {
    static final int CYAN = 0x7FF7FF, ICE = 0xC8F6FF, BLUE = 0x6FB8FF, PINK = 0xFF8FC8, GOLD = 0xFFC340, ORANGE = 0xFF8A3D,
            RED = 0xFF4D5E, GREEN = 0x6BFFA0, WHITE = 0xFFFFFF;
    private static final long SEED = 0x5A4B3C2D1E0FL;
    private static final float RING = 21;
    private static final float CLUSTER_SCALE = 0.85f, OD_PLUS_CLUSTER_SCALE = 0.6f, CAUTION_SCALE = 0.68f;
    /** 0..1 eased progress of the compact OD++ layout */
    private static float odPlusLayout;
    private static long lastFrameNs;

    @Override
    public void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        ClientFlightController c = ClientFlightController.INSTANCE;
        if (p == null || mc.options.hideGui) return;
        int w = g.guiWidth(), h = g.guiHeight();
        float pt = delta.getGameTimeDeltaPartialTick(true);
        float guiScale = (float) mc.getWindow().getGuiScale();
        HudDraw.px = 1f / guiScale;

        if (c.flash > 0.01f) g.fill(0, 0, w, h, argb(c.flashColor, Mth.clamp(c.flash, 0, 1) * 0.6f));
        long now = System.nanoTime();
        float dt = lastFrameNs == 0 ? 0 : Math.min(0.1f, (now - lastFrameNs) / 1e9f);
        lastFrameNs = now;
        if (!c.active) { odPlusLayout = 0; return; }
        // OD++ layout: the instruments glide down and in over ~0.8 s (and back out when it ends)
        odPlusLayout += ((c.overdrivePlus ? 1f : 0f) - odPlusLayout) * (1 - (float) Math.exp(-dt * 4.5f));
        float k = odPlusLayout * odPlusLayout * (3 - 2 * odPlusLayout);
        float time = c.clientTicks + pt;
        float boot = (time - c.engineOnTick) / 20f; // seconds since engine start

        if (AeroClientConfig.SPEED_LINES.get()) speedLines(g, c, w, h, time);
        if (c.overdrive && !c.overdrivePlus) odVignette(g, w, h, time);
        if (c.overdrivePlus) odPlusFrame(g, c, w, h, time);

        if (!AeroClientConfig.HUD.get()) return;

        PlayerMarkers.draw(g, mc, pt);
        Font font = mc.font;
        int theme = c.overdrive ? GOLD : CYAN;
        // lay the HUD out on a virtual canvas of at least 640x360 and scale it down on small windows
        float s = Math.min(1f, Math.min(w / 640f, h / 360f));
        HudDraw.px = 1f / (guiScale * s);
        g.pose().pushPose();
        g.pose().scale(s, s, 1f);
        w = Math.round(w / s);
        h = Math.round(h / s);
        int cx = w / 2, cy = h / 2;
        // centre line of the instrument cluster (clear of the hotbar and the action-bar message); lower in OD++
        int row = Math.round(Mth.lerp(k, h - 140, h - 80));
        float clusterScale = Mth.lerp(k, CLUSTER_SCALE, OD_PLUS_CLUSTER_SCALE);
        float spread = Mth.lerp(k, 1f, 0.7f);

        // the nose mark and flight-path vector go away inside a meteor (nothing to aim, the view is a chase shot)
        FlightView view = RemoteFlights.view(p);
        float aim = view == null ? 1f : 1f - Mth.lerp(pt, view.prevMeteorFade, view.meteorFade);
        centre(g, c, cx, cy, h, theme, reveal(boot, 0.1f, time) * aim, pt);
        navMarker(g, font, c, p, cx, cy, h, reveal(boot, 0.15f, time), time);
        // the instrument cluster is drawn at 85% and split into two wings (speed / throttle / level on the left,
        // heading / altitude on the right) so the middle of the screen - and the flyer in third person - stays clear
        g.pose().pushPose();
        g.pose().translate(cx, row, 0);
        g.pose().scale(clusterScale, clusterScale, 1f);
        g.pose().translate(-cx, -row, 0);
        int thrX = cx - Math.round(245 * spread), lvlX = cx - Math.round(182 * spread), hdgX = cx + Math.round(182 * spread);
        speedBlock(g, font, c, thrX - 32, row, theme, reveal(boot, 0.2f, time));
        throttleRing(g, font, c, thrX, row, theme, reveal(boot, 0.3f, time), time);
        levelIndicator(g, font, c, lvlX, row, theme, reveal(boot, 0.4f, time));
        headingRing(g, font, c, hdgX, row, theme, reveal(boot, 0.5f, time));
        altitudeBlock(g, font, c, p, hdgX + 32, row, theme, reveal(boot, 0.6f, time));
        boolean chase = mc.options.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_BACK;
        pills(g, font, c, cx, chase ? Math.round(row + (22 - row) / clusterScale) : row + Math.round(Mth.lerp(k, 52, 44)), theme, reveal(boot, 0.7f, time), time);
        g.pose().popPose();
        warnings(g, font, c, p, cx, cy - 70, w, h, time);
        meteorHud(g, font, c, cx - 215, Math.min(cy + 20, row - 110), time); // left of the flyer, like a side panel
        if (c.overdrivePlus) {
            g.pose().pushPose();
            g.pose().translate(10, 28, 0);
            g.pose().scale(CAUTION_SCALE, CAUTION_SCALE, 1f);
            HudDraw.px = 1f / (guiScale * s * CAUTION_SCALE);
            odPlusCautions(g, font, c, p, 0, 0, time, k);
            HudDraw.px = 1f / (guiScale * s);
            g.pose().popPose();
        }
        if (boot < 2.6f) bootBanner(g, font, c, cx, cy - 46, boot, time);
        g.pose().popPose();
        HudFont.flush(g);
    }

    /** Fade-in with a little glitch flicker while an element "boots". */
    private static float reveal(float boot, float delay, float time) {
        float a = Mth.clamp((boot - delay) / 0.3f, 0f, 1f);
        if (a > 0 && a < 1 && ((int) (time * 7.3f + delay * 13)) % 3 == 0) a *= 0.35f;
        return a;
    }

    private static void bootBanner(GuiGraphics g, Font font, ClientFlightController c, int cx, int y, float boot, float time) {
        float a = boot < 2.0f ? Mth.clamp(boot / 0.2f, 0, 1) : Mth.clamp((2.6f - boot) / 0.6f, 0, 1);
        int theme = c.overdrive ? GOLD : CYAN;
        String title = "PROPULSION CORE " + FlightTier.of(Math.max(1, c.tier)).label + " ONLINE";
        int chars = Mth.clamp((int) (boot * 40), 0, title.length());
        float lw = Math.min(1, boot / 0.5f) * 90;
        glowLine(g, cx - lw, y + 12, cx + lw, y + 12, 1, theme, 0.8f * a);
        textCentered(g, font, title.substring(0, chars) + (chars < title.length() && ((int) (time / 3)) % 2 == 0 ? "_" : ""), cx, y, ICE, a);
    }

    // ------------------------------------------------------------------ centre: nose mark + flight path vector

    private static float pxPerRad(int h) {
        float fov = AeroDriveClient.lastFov > 1 ? AeroDriveClient.lastFov : 70f;
        return (h / 2f) / (float) Math.tan(Math.toRadians(fov) / 2);
    }

    private static void centre(GuiGraphics g, ClientFlightController c, int cx, int cy, int h, int theme, float a, float pt) {
        if (a <= 0) return;
        line(g, cx - 14, cy, cx - 6, cy, 1.2f, theme, 0.8f * a);
        line(g, cx + 6, cy, cx + 14, cy, 1.2f, theme, 0.8f * a);
        line(g, cx, cy + 4, cx, cy + 8, 1.2f, theme, 0.6f * a);
        // Only measured travel moves the flight path marker. Shake stays in the world camera.
        if (!Minecraft.getInstance().options.getCameraType().isMirrored()) {
            var vel = c.displayVelocity(pt);
            Vector3f path = AeroDriveClient.instrumentFrame.transform(vel.toVector3f());
            double speed = vel.length();
            if (speed > .3 && path.z > .05 * speed) {
                float ppr = pxPerRad(h);
                float dx = -ppr * path.x / path.z, dy = -ppr * path.y / path.z;
                float edge = Math.max(Math.abs(dx) / 160, Math.abs(dy) / 110);
                if (edge < 1) {
                    a *= (float) (FlightView.smoothstep(.3, .65, speed) * (1 - FlightView.smoothstep(.83, 1, edge)));
                    float settle = (float) FlightView.smoothstep(.25, 1.5, Math.hypot(dx, dy));
                    float fx = cx + dx * settle, fy = cy + dy * settle;
                    arc(g, fx, fy, 3.5f, 0, 360, 1.2f, GREEN, 0.9f * a);
                    line(g, fx - 9, fy, fx - 4.5f, fy, 1.2f, GREEN, 0.9f * a);
                    line(g, fx + 4.5f, fy, fx + 9, fy, 1.2f, GREEN, 0.9f * a);
                    line(g, fx, fy - 4.5f, fx, fy - 8, 1.2f, GREEN, 0.9f * a);
                }
            }
        }
    }

    // ------------------------------------------------------------------ navigation marker (Xaero map / "/aerodrive nav")

    private static final float NAV_R = 46;

    /**
     * Inside the crosshair circle the target sits where it really is (a diamond with its distance); outside it, or
     * behind us, it rides the rim of the circle as an arrow pointing the way to turn.
     */
    private static void navMarker(GuiGraphics g, Font font, ClientFlightController c, LocalPlayer p, int cx, int cy, int h, float a, float time) {
        if (a <= 0 || !Navigator.inDimension(p.level())) return;
        var cam = Minecraft.getInstance().gameRenderer.getMainCamera();
        net.minecraft.world.phys.Vec3 eye = cam.getPosition();
        net.minecraft.world.phys.Vec3 to = Navigator.point(p.level(), eye.y).subtract(eye);
        Vector3f look = cam.getLookVector(), up = cam.getUpVector(), left = cam.getLeftVector();
        float vx = (float) (to.x * left.x + to.y * left.y + to.z * left.z);
        float vy = (float) (to.x * up.x + to.y * up.y + to.z * up.z);
        float vz = (float) (to.x * look.x + to.y * look.y + to.z * look.z);
        float ppr = pxPerRad(h);
        float sx = -vx, sy = -vy; // screen-space direction (camera left = screen -X, up = screen -Y)
        boolean inside = false;
        float fx = 0, fy = 0;
        if (vz > 0.01f) {
            fx = ppr * sx / vz; fy = ppr * sy / vz;
            inside = fx * fx + fy * fy <= NAV_R * NAV_R;
        }
        double dist = to.length();
        String d = dist >= 10000 ? String.format("%.0f km", dist / 1000) : dist >= 1000 ? String.format("%.1f km", dist / 1000) : String.format("%.0f m", dist);
        boolean cruising = c.autopilot.navigating();
        // the circle itself: dashed, brighter while the autopilot is flying us there
        for (int i = 0; i < 24; i++)
            arc(g, cx, cy, NAV_R, i * 15, i * 15 + 8, 1, PINK, (cruising ? 0.55f : 0.3f) * a);
        if (inside) {
            float x = cx + fx, y = cy + fy;
            line(g, x, y - 5, x + 5, y, 1.4f, PINK, a);
            line(g, x + 5, y, x, y + 5, 1.4f, PINK, a);
            line(g, x, y + 5, x - 5, y, 1.4f, PINK, a);
            line(g, x - 5, y, x, y - 5, 1.4f, PINK, a);
            g.fill(Math.round(x), Math.round(y), Math.round(x) + 1, Math.round(y) + 1, argb(PINK, a));
            textCentered(g, font, d, x, y + 8, PINK, a);
        } else {
            float len = (float) Math.sqrt(sx * sx + sy * sy);
            float ux = len < 1e-4f ? 0 : sx / len, uy = len < 1e-4f ? -1 : sy / len;
            float ang = (float) Math.toDegrees(Math.atan2(uy, ux));
            float x = cx + ux * NAV_R, y = cy + uy * NAV_R;
            boolean pulse = ((int) (time / 6)) % 2 == 0;
            triangle(g, x, y, 5, ang, PINK, (pulse ? 1f : 0.7f) * a);
            float tx = cx + ux * (NAV_R + 16), ty = cy + uy * (NAV_R + 12);
            textCentered(g, font, d, tx, ty - 4, PINK, a);
        }
    }

    // ------------------------------------------------------------------ speed (left)

    private static void speedBlock(GuiGraphics g, Font font, ClientFlightController c, int right, int y, int theme, float a) {
        if (a <= 0) return;
        double mach = c.mach();
        String kmh = String.format("%,.0f", c.speed() * 20 * 3.6);
        int unitW = Math.round(tw(font, "km/h")) + 3;
        bigText(g, font, kmh, right - unitW - tw(font, kmh) * 2.2f, y - 16, 2.2f, WHITE, a, false);
        text(g, font, "km/h", right - unitW + 3, y - 7, BLUE, a);
        String m = String.format("%.2f", mach);
        int mc = c.overdrive ? GOLD : c.speedLimited ? ORANGE : WHITE;
        bigText(g, font, m, right - unitW - tw(font, m) * 1.4f, y + 6, 1.4f, mc, a, false);
        text(g, font, "M", right - unitW + 3, y + 8, BLUE, a);
    }

    // ------------------------------------------------------------------ throttle ring

    private static void throttleRing(GuiGraphics g, Font font, ClientFlightController c, int x, int y, int theme, float a, float time) {
        if (a <= 0) return;
        arc(g, x, y, RING, 0, 360, 3.5f, 0x0A1418, 0.55f * a);
        for (int i = 0; i < 10; i++) HudDraw.tick(g, x, y, RING + 2.5f, RING + (i % 5 == 0 ? 5 : 3.5f), -90 + i * 36, 1, theme, 0.45f * a);
        if (c.throttle > 0.002f) glowArc(g, x, y, RING, -90, -90 + 360 * c.throttle, 2.5f, theme, 0.95f * a);
        // actual output (speed / top speed) as a bright marker riding the ring
        float out = (float) Mth.clamp(c.mach() / Math.max(0.01, c.maxMach()), 0, 1);
        HudDraw.tick(g, x, y, RING - 4, RING + 3, -90 + 360 * out, 1.5f, WHITE, a);
        // overdrive charge: thin inner ring (MK-VI only)
        if (c.tier >= 6) {
            float ch = c.overdrive ? 1f : (float) Mth.clamp(c.mach() / AeroConfig.OD_UNLOCK_MACH.get(), 0, 1);
            boolean ready = ch >= 0.999f;
            int col = c.overdrive || (ready && ((int) (time / 4)) % 2 == 0) ? GOLD : ORANGE;
            arc(g, x, y, RING - 5.5f, -90, -90 + 360 * ch, 1, col, 0.8f * a);
        }
        textCentered(g, font, String.format("%.0f%%", c.throttle * 100), x, y - 4, WHITE, a);
        FlightTier t = FlightTier.of(Math.max(1, c.tier));
        textCentered(g, font, c.overdrivePlus ? "OD++" : c.overdrive ? "OD" : t.label, x, y + RING + 5, c.overdrive ? GOLD : t.color, a);
        textCentered(g, font, String.format("G %.1f", c.gLoad), x, y + RING + 14, c.gLoad > 6 ? RED : ICE, 0.7f * a);
    }

    // ------------------------------------------------------------------ level indicator (artificial horizon)

    private static void levelIndicator(GuiGraphics g, Font font, ClientFlightController c, int x, int y, int theme, float a) {
        if (a <= 0) return;
        float pitch = -c.pitchDegrees(); // + = nose up
        float roll = Mth.wrapDegrees(c.rollDegrees());
        boolean level = Math.abs(pitch) < 2 && Math.abs(roll) < 2;
        float r = RING - 2;
        float pxPerDeg = r / 45f;
        float hy = Mth.clamp(pitch * pxPerDeg, -r * 1.6f, r * 1.6f); // horizon offset, down when the nose is up

        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().mulPose(Axis.ZP.rotationDegrees(-roll));
        // sky and ground, scan-filled inside the ball
        for (float yy = -r + 1; yy < r; yy += 2) {
            float half = (float) Math.sqrt(r * r - yy * yy);
            boolean ground = yy > hy;
            line(g, -half, yy, half, yy, 1, ground ? ORANGE : theme, (ground ? 0.2f : 0.08f) * a);
        }
        // horizon line and a short pitch ladder (every 10°)
        if (Math.abs(hy) < r) {
            float half = (float) Math.sqrt(r * r - hy * hy);
            glowLine(g, -half, hy, half, hy, 1.2f, WHITE, 0.95f * a);
        }
        for (int deg = -40; deg <= 40; deg += 10) {
            if (deg == 0) continue;
            float ly = hy - deg * pxPerDeg;
            if (Math.abs(ly) > r - 3) continue;
            float half = deg % 20 == 0 ? 7 : 4;
            line(g, -half, ly, half, ly, 1, ICE, 0.6f * a);
        }
        // sky pointer on the rim (rolls with the horizon)
        triangle(g, 0, -r + 3.5f, 3, 270, WHITE, 0.9f * a);
        g.pose().popPose();

        // fixed parts: bezel, bank scale on the upper rim, aircraft symbol
        int bezel = level ? GREEN : theme;
        arc(g, x, y, RING, 0, 360, 1.2f, bezel, 0.9f * a);
        for (int b : new int[]{-60, -30, -20, -10, 0, 10, 20, 30, 60})
            HudDraw.tick(g, x, y, RING + 1.5f, RING + (b % 30 == 0 ? 5 : 3), 270 + b, 1, bezel, 0.75f * a);
        line(g, x - 12, y, x - 4, y, 1.6f, GOLD, a);
        line(g, x + 4, y, x + 12, y, 1.6f, GOLD, a);
        line(g, x - 4, y, x - 4, y + 3, 1.6f, GOLD, a);
        line(g, x + 4, y, x + 4, y + 3, 1.6f, GOLD, a);
        g.fill(x, y, x + 1, y + 1, argb(GOLD, a));

        if (level) textCentered(g, font, "LEVEL", x, y + RING + 5, GREEN, a);
        else textCentered(g, font, String.format("P%+.0f°", pitch), x, y + RING + 5, ICE, a);
        String rs = Math.abs(roll) < 0.5f ? "R 0" : String.format("R %s%.0f", roll > 0 ? "R" : "L", Math.abs(roll));
        textCentered(g, font, rs, x, y + RING + 14, ICE, 0.7f * a);
    }

    // ------------------------------------------------------------------ heading ring

    private static void headingRing(GuiGraphics g, Font font, ClientFlightController c, int x, int y, int theme, float a) {
        if (a <= 0) return;
        float hdg = Mth.wrapDegrees(c.yawDegrees() + 180f); // MC yaw 0 = south -> compass 180
        if (hdg < 0) hdg += 360;
        arc(g, x, y, RING, 0, 360, 1.2f, theme, 0.9f * a);
        // compass card: rotates so the current heading is at the top
        for (int d = 0; d < 360; d += 30) {
            float ang = d - hdg - 90;
            HudDraw.tick(g, x, y, RING - (d % 90 == 0 ? 5 : 3), RING, ang, 1, d == 0 ? PINK : ICE, 0.8f * a);
            if (d % 90 == 0) {
                double t = Math.toRadians(ang);
                String l = switch (d) { case 0 -> "N"; case 90 -> "E"; case 180 -> "S"; default -> "W"; };
                g.pose().pushPose();
                g.pose().translate(x + Math.cos(t) * (RING - 10), y + Math.sin(t) * (RING - 10), 0);
                g.pose().scale(0.7f, 0.7f, 1);
                textCentered(g, font, l, 0, -4, d == 0 ? PINK : ICE, 0.9f * a);
                g.pose().popPose();
            }
        }
        triangle(g, x, y - RING - 1, 3.5f, 90, WHITE, a); // lubber line
        LocalPlayer pl = Minecraft.getInstance().player;
        if (pl != null && Navigator.inDimension(pl.level())) {
            net.minecraft.world.phys.Vec3 tp = Navigator.point(pl.level(), pl.getY());
            float brg = (float) Math.toDegrees(Math.atan2(-(tp.x - pl.getX()), tp.z - pl.getZ())) + 180f; // compass bearing
            double t = Math.toRadians(brg - hdg - 90);
            float bx = x + (float) Math.cos(t) * (RING + 4), by = y + (float) Math.sin(t) * (RING + 4);
            triangle(g, bx, by, 3, (float) Math.toDegrees(t) + 180, PINK, a);
        }
        // ground track (where the velocity points) vs heading = slip
        double vx = c.velocity.x, vz = c.velocity.z;
        float slip = 0;
        if (vx * vx + vz * vz > 0.01) {
            float track = (float) Math.toDegrees(Math.atan2(-vx, vz)) + 180f;
            slip = Mth.wrapDegrees(track - hdg);
            double t = Math.toRadians(slip - 90);
            float tx = x + (float) Math.cos(t) * (RING - 1), ty = y + (float) Math.sin(t) * (RING - 1);
            arc(g, tx, ty, 2, 0, 360, 1.2f, GREEN, a);
            line(g, x, y, x + (float) Math.cos(t) * 8, y + (float) Math.sin(t) * 8, 1, GREEN, 0.7f * a);
        }
        line(g, x - 4, y, x + 4, y, 1, WHITE, 0.8f * a);
        line(g, x, y - 4, x, y + 4, 1, WHITE, 0.8f * a);
        textCentered(g, font, String.format("HDG %03.0f", hdg), x, y + RING + 5, WHITE, a);
        String ss = Math.abs(slip) < 0.5f ? "SLIP 0" : String.format("SLIP %s%.0f", slip > 0 ? "R" : "L", Math.abs(slip));
        textCentered(g, font, ss, x, y + RING + 14, BLUE, 0.8f * a);
    }

    // ------------------------------------------------------------------ altitude (right, text only)

    private static void altitudeBlock(GuiGraphics g, Font font, ClientFlightController c, LocalPlayer p, int left, int y, int theme, float a) {
        if (a <= 0) return;
        text(g, font, "RALT", left, y - 7, BLUE, a);
        String r = c.radarAlt < 0 ? "---" : String.format("%.0f", c.radarAlt);
        boolean low = c.radarAlt >= 0 && c.radarAlt < 20;
        int lx = Math.round(left + tw(font, "RALT") + 4);
        bigText(g, font, r, lx, y - 16, 2.2f, low ? ORANGE : WHITE, a, false);
        text(g, font, "M", lx + tw(font, r) * 2.2f + 3, y - 7, BLUE, a);
        text(g, font, "ALT", left, y + 9, BLUE, a);
        String alt = String.format("%.0f", p.getY());
        bigText(g, font, alt, lx, y + 6, 1.4f, WHITE, a, false);
        text(g, font, "M", lx + tw(font, alt) * 1.4f + 3, y + 9, BLUE, a);
    }

    // ------------------------------------------------------------------ status pills

    private record Pill(String text, int color, int arrow) {} // arrow: 0 none, 1 up, -1 down

    private static void pills(GuiGraphics g, Font font, ClientFlightController c, int cx, int y, int theme, float a, float time) {
        if (a <= 0) return;
        boolean blink = ((int) (time / 5)) % 2 == 0;
        List<Pill> list = new ArrayList<>();
        if (c.serverSkipping) list.add(new Pill("CHUNK SKIP", CYAN, 0));
        else if (c.terrainSync) list.add(new Pill("TERRAIN SYNC", c.speed() < 0.05 ? RED : ORANGE, 0));
        else list.add(new Pill("STREAMING", GREEN, 0));
        float vs = (float) c.velocity.y * 20;
        list.add(new Pill(String.format("%.0f BLK/S", Math.abs(vs)), vs >= 0 ? GREEN : ORANGE, Math.abs(vs) < 0.5f ? 0 : vs > 0 ? 1 : -1));
        if (c.speedLimited || c.mach() > c.speedCapMach + 0.02)
            list.add(new Pill(String.format("LOW ALT  M%.1f", c.speedCapMach), ORANGE, 0));
        if (c.tier >= 6) {
            boolean ready = c.mach() >= AeroConfig.OD_UNLOCK_MACH.get() - 0.01;
            if (c.overdrivePlus) list.add(new Pill(String.format("OD++  M%.1f", c.odPlusCeiling), GOLD, 1));
            else if (c.odPlusReady()) list.add(new Pill("OD++ READY [R]", blink ? GOLD : WHITE, 0));
            else if (c.overdrive) list.add(new Pill("OD", GOLD, 0));
            else if (ready) list.add(new Pill("OD READY [R]", blink ? GOLD : WHITE, 0));
        }
        if (c.cruise) list.add(new Pill("CRUISE", BLUE, 0));
        else if (c.hovering) list.add(new Pill("HOVER", ICE, 0));
        if (c.autopilot.navigating()) list.add(new Pill("NAV " + c.autopilot.navPhase, PINK, 0));
        else if (c.autopilot.running) list.add(new Pill("AUTOPILOT", GREEN, 0));
        if (Navigator.inDimension(Minecraft.getInstance().level)) {
            double dist = Navigator.horizontalDistance(Minecraft.getInstance().player.position());
            double v = c.speed() * 20;
            String eta = v > 1 ? String.format("  %d:%02d", (int) (dist / v) / 60, (int) (dist / v) % 60) : "";
            String nm = Navigator.name().length() > 14 ? Navigator.name().substring(0, 13) + "." : Navigator.name();
            list.add(new Pill(String.format("%s  %.1f KM%s%s", nm, dist / 1000, eta, c.autopilot.navigating() ? "" : "  [N]"), PINK, 0));
        }

        int gap = 6, ph = 13;
        int total = -gap;
        int[] widths = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Pill pl = list.get(i);
            widths[i] = Math.round(tw(font, pl.text())) + 14 + (pl.arrow() != 0 ? 8 : 0);
            total += widths[i] + gap;
        }
        int x = cx - total / 2;
        for (int i = 0; i < list.size(); i++) {
            Pill pl = list.get(i);
            pill(g, x, y, widths[i], ph, pl.color(), a);
            int tx = x + 7;
            if (pl.arrow() != 0) {
                triangle(g, tx + 2, y + ph / 2f, 3, pl.arrow() > 0 ? 270 : 90, pl.color(), a);
                tx += 8;
            }
            text(g, font, pl.text(), tx, y + 3, pl.color(), a);
            x += widths[i] + gap;
        }
    }

    // ------------------------------------------------------------------ warnings

    private static void warnings(GuiGraphics g, Font font, ClientFlightController c, LocalPlayer p, int cx, int y, int w, int h, float time) {
        boolean blink = ((int) (time / 5)) % 2 == 0;
        if (c.overdrivePlus) {
            // centre stage for five seconds, then the banner glides down to the lower right corner and stays there
            float age = (c.clientTicks - c.odPlusTick + time % 1f) / 20f;
            float dock = (float) FlightView.smoothstep(5.0, 5.8, age);
            odPlusBanner(g, font, c, cx, y, w, h, dock, time);
            y -= Math.round(28 * (1 - dock));
        }
        if (c.timeToImpact > 0 && c.timeToImpact < 4) {
            warnBox(g, font, "PULL UP", String.format("IMPACT %.1fs", c.timeToImpact), cx, y, RED, blink ? 1f : 0.55f);
            y -= 28;
        }
        if (c.speedLimited || c.mach() > c.speedCapMach + 0.02) {
            warnBox(g, font, "LOW ALTITUDE SPEED LIMIT", String.format("MAX M%.1f  -  CLIMB ABOVE Y%d TO GO FASTER",
                    c.speedCapMach, p.level().getMaxBuildHeight()), cx, y, ORANGE, blink ? 1f : 0.75f);
            y -= 28;
        }
        if (c.terrainSync && c.speed() < 0.05) {
            warnBox(g, font, Component.translatable("hud.aerodrive.terrain_sync").getString(), "WAITING FOR TERRAIN", cx, y, RED, blink ? 1f : 0.6f);
        } else if (c.clientTicks - c.lastBoomTick < 40) {
            float k = 1 - (c.clientTicks - c.lastBoomTick) / 40f;
            warnBox(g, font, c.lastBoomLevel <= 1 ? "SUPERSONIC" : "MACH " + c.lastBoomLevel, null, cx, y,
                    c.lastBoomLevel <= 1 ? ICE : FlightEffects.machColor(c.lastBoomLevel), k);
        }
    }

    /** The OD++ banner, {@code dock} = 0 in its slot above the centre, 1 shrunk into the lower right corner. */
    private static void odPlusBanner(GuiGraphics g, Font font, ClientFlightController c, int cx, int y, int w, int h, float dock, float time) {
        double m = c.mach();
        int col = m >= 20 ? RED : GOLD;
        String title = "OD++  " + odPlusStage(m);
        String sub = String.format("CEILING M%.1f   +%.1f M/S   NO UPPER LIMIT", c.odPlusCeiling, AeroConfig.ODPP_RAMP.get());
        boolean on = ((int) (time / 4)) % 2 == 0;
        float a = Mth.lerp(dock, on ? 1f : 0.5f, on ? 0.85f : 0.6f);
        if (dock <= 0) { warnBox(g, font, title, sub, cx, y, col, a); return; }
        float bw = Math.max(tw(font, title) + 28, tw(font, sub) + 16);
        float sc = Mth.lerp(dock, 1f, 0.8f);
        float x = Mth.lerp(dock, cx, w - 10 - bw * sc / 2), top = Mth.lerp(dock, y, h - 12 - 24 * sc);
        float px0 = HudDraw.px;
        g.pose().pushPose();
        g.pose().translate(x, top, 0);
        g.pose().scale(sc, sc, 1f);
        HudDraw.px = px0 / sc;
        warnBox(g, font, title, sub, 0, 0, col, a);
        HudDraw.px = px0;
        g.pose().popPose();
    }

    private static void warnBox(GuiGraphics g, Font font, String title, String sub, int cx, int y, int rgb, float a) {
        int w = Math.round(Math.max(tw(font, title) + 28, sub == null ? 0 : tw(font, sub) + 16));
        int h = sub == null ? 15 : 24;
        pill(g, cx - w / 2, y, w, h, rgb, a);
        textCentered(g, font, title, cx, y + 4, rgb, a);
        if (sub != null) textCentered(g, font, sub, cx, y + 14, WHITE, 0.75f * a);
    }

    // ------------------------------------------------------------------ OD++ alarms (visual only, no sound)

    static String odPlusStage(double mach) {
        return mach < 15 ? "THERMAL LOAD RISING"
                : mach < 20 ? "HULL TEMPERATURE CRITICAL"
                : mach < 30 ? "PLASMA SHEATH - COMMS BLACKOUT"
                : mach < 50 ? "STRUCTURAL LIMIT EXCEEDED"
                : "BEYOND DESIGN ENVELOPE";
    }

    /** Stagnation (skin) temperature in kelvin: T0 = T (1 + 0.2 M^2), standard atmosphere, 1 block = 1 m. */
    static double skinKelvin(double mach, double y) {
        double t = Math.max(216.65, 288.15 - 0.0065 * Math.max(0, y - 63));
        return t * (1 + 0.2 * mach * mach);
    }

    /** Master-warning frame: red screen edges that flash, harder the faster we go. */
    private static void odPlusFrame(GuiGraphics g, ClientFlightController c, int w, int h, float time) {
        // an alarm, not a permanent frame: five seconds after OD++ engages it fades out over the last one
        float age = (c.clientTicks - c.odPlusTick + time % 1f) / 20f;
        float life = Mth.clamp(5f - age, 0f, 1f);
        if (life <= 0) return;
        float sev = (float) Mth.clamp((c.mach() - 10) / 40.0, 0, 1);
        boolean on = ((int) (time / 4)) % 2 == 0;
        float a = (on ? 0.5f : 0.18f) * (0.45f + 0.55f * sev) * life;
        float edge = h * (0.05f + 0.07f * sev);
        // two nested bands give an eased falloff (strong at the rim, long soft tail)
        edgeBand(g, w, h, 0, edge * 0.35f, argb(RED, a), argb(RED, a * 0.4f));
        edgeBand(g, w, h, edge * 0.35f, edge, argb(RED, a * 0.4f), argb(RED, 0));
    }

    /**
     * A frame around the screen from inset {@code i0} (colour {@code c0}) to inset {@code i1} (colour {@code c1}), built
     * from four trapezoids that meet on the diagonals. Every point takes its colour from the nearest screen edge, so the
     * corners join without the overlaps or gaps that separate strips leave.
     */
    private static void edgeBand(GuiGraphics g, float w, float h, float i0, float i1, int c0, int c1) {
        quadC(g, i0, i0, c0, w - i0, i0, c0, w - i1, i1, c1, i1, i1, c1);                 // top
        quadC(g, i1, h - i1, c1, w - i1, h - i1, c1, w - i0, h - i0, c0, i0, h - i0, c0); // bottom
        quadC(g, i0, i0, c0, i1, i1, c1, i1, h - i1, c1, i0, h - i0, c0);                 // left
        quadC(g, w - i1, i1, c1, w - i0, i0, c0, w - i0, h - i0, c0, w - i1, h - i1, c1); // right
    }

    // ------------------------------------------------------------------ OD++ meteor

    /** Charge state above the instrument cluster: CHARGING + bar, RELEASE when full, METEOR while it lasts. */
    private static void meteorHud(GuiGraphics g, Font font, ClientFlightController c, int cx, int y, float time) {
        if (!c.overdrivePlus) return;
        boolean blink = ((int) (time / 3)) % 2 == 0;
        if (c.meteor) {
            String t = String.format("METEOR  +%.0f M", c.meteorBonus);
            warnBox(g, font, t, String.format("M%.1f   EASE OFF TO END", c.odPlusCeiling), cx, y - 30, blink ? WHITE : CYAN, 1f);
        }
        if (c.charging) {
            float k = c.meteorCharge;
            boolean full = k >= 0.999f;
            String label = full ? "RELEASE  [R]" : "CHARGING";
            int col = full ? (blink ? WHITE : CYAN) : CYAN;
            int pw = Math.round(tw(font, label)) + 20;
            pill(g, cx - pw / 2, y, pw, 13, col, 1f);
            textCentered(g, font, label, cx, y + 3, col, 1f);
            int bw = 150, by = y + 18;
            pill(g, cx - bw / 2, by, bw, 9, CYAN, 0.8f);
            int fill = Math.round((bw - 4) * k);
            if (fill > 0) {
                g.fill(cx - bw / 2 + 2, by + 2, cx - bw / 2 + 2 + fill, by + 7, argb(full ? WHITE : 0x9FE4FF, 0.9f));
                glowLine(g, cx - bw / 2 + 2, by + 4.5f, cx - bw / 2 + 2 + fill, by + 4.5f, 1, CYAN, 0.5f);
            }
            text(g, font, String.format("+%.0f M", com.sakura.aerodrive.common.OverdrivePlus.METEOR_MAX_MACH * k), cx + bw / 2f + 6, by + 1, WHITE, 0.9f);
        } else if (!c.meteor) {
            textCentered(g, font, "HOLD [R]  METEOR", cx, y + 3, CYAN, 0.45f);
        }
    }

    /** First person in a meteor: the view edges glow white-blue and pulse. */
    private static void meteorFrame(GuiGraphics g, int w, int h, float time) {
        float pulse = 0.75f + 0.25f * Mth.sin(time * 0.6f);
        float edge = h * 0.16f;
        edgeBand(g, w, h, 0, edge * 0.3f, argb(0xBFEAFF, 0.42f * pulse), argb(0x6FB8FF, 0.2f * pulse));
        edgeBand(g, w, h, edge * 0.3f, edge, argb(0x6FB8FF, 0.2f * pulse), argb(0x6FB8FF, 0));
    }

    /** Caution list (upper left), lines are added as the speed climbs through each regime. */
    private static void odPlusCautions(GuiGraphics g, Font font, ClientFlightController c, LocalPlayer p, int x, int y, float time, float fade) {
        if (fade <= 0.01f) return;
        double m = c.mach();
        boolean blink = ((int) (time / 4)) % 2 == 0;
        record Line(String s, int col, boolean flash) {}
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("MASTER WARNING", RED, true));
        lines.add(new Line(String.format("OD++ CEILING  M%.1f", c.odPlusCeiling), GOLD, false));
        double skin = skinKelvin(m, p.getY());
        lines.add(new Line(String.format("SKIN TEMP  %,.0f K", skin), skin > 3000 ? RED : ORANGE, skin > 3000));
        lines.add(new Line(String.format("HULL STRESS  %.0f %%", Math.min(999, m * m / 4)), m >= 20 ? RED : ORANGE, m >= 30));
        if (m >= 20) lines.add(new Line("PLASMA SHEATH  COMMS BLACKOUT", RED, false));
        if (m >= 30) lines.add(new Line("STRUCTURAL LIMIT EXCEEDED", RED, true));
        if (m >= 50) lines.add(new Line("BEYOND DESIGN ENVELOPE", PINK, true));
        if (c.speedLimited) lines.add(new Line("LOW ALT - CEILING FROZEN", ORANGE, false));
        float w = 0;
        for (Line l : lines) w = Math.max(w, tw(font, l.s()));
        int bw = Math.round(w) + 18, bh = lines.size() * 11 + 6;
        g.fill(x, y, x + bw, y + bh, argb(0x10060A, 0.55f * fade));
        line(g, x, y, x, y + bh, 1.5f, RED, (blink ? 1f : 0.5f) * fade);
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            float a = (l.flash() && !blink ? 0.4f : 1f) * fade;
            triangle(g, x + 7, y + 8.5f + i * 11, 2.5f, 270, l.col(), a);
            text(g, font, l.s(), x + 13, y + 4 + i * 11, l.col(), a);
        }
    }

    // ------------------------------------------------------------------ screen effects

    private static void odVignette(GuiGraphics g, int w, int h, float time) {
        float pulse = 0.5f + 0.5f * Mth.sin(time * 0.25f);
        int edge = (int) (h * 0.18f);
        int c0 = argb(ORANGE, 0.2f + 0.08f * pulse), c1 = argb(ORANGE, 0f);
        g.fillGradient(0, 0, w, edge, c0, c1);
        g.fillGradient(0, h - edge, w, h, c1, c0);
    }

    private static void speedLines(GuiGraphics g, ClientFlightController c, int w, int h, float time) {
        double mach = c.mach();
        if (mach < 0.6) return;
        float k = (float) Mth.clamp((mach - 0.6) / 4.0, 0, 1);
        int n = (int) (12 + 70 * k);
        int base = c.overdrive ? 0xFFD070 : 0xDDF6FF;
        float maxR = (float) Math.hypot(w, h) / 2f;
        java.util.Random rnd = new java.util.Random(SEED);
        float cx = w / 2f, cy = h / 2f;
        for (int i = 0; i < n; i++) {
            float ang = rnd.nextFloat() * (float) (Math.PI * 2);
            float phase = rnd.nextFloat();
            float speed = 0.6f + rnd.nextFloat() * 0.8f;
            boolean accent = rnd.nextInt(7) == 0;
            float t = (phase + time * 0.04f * speed * (1 + k * 3)) % 1f;
            float r = maxR * (0.45f + 0.7f * t);
            float len = 10 + 70 * k * t;
            float alpha = k * 0.4f * t + 0.05f * k;
            float cs = (float) Math.cos(ang), sn = (float) Math.sin(ang);
            line(g, cx + cs * r, cy + sn * r, cx + cs * (r + len), cy + sn * (r + len), accent ? 1.5f : 1f,
                    accent ? (c.overdrive ? ORANGE : PINK) : base, alpha);
        }
    }
}
