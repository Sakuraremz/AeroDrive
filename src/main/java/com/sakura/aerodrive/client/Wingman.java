package com.sakura.aerodrive.client;

import com.mojang.authlib.GameProfile;
import com.sakura.aerodrive.common.FlightTier;
import com.sakura.aerodrive.net.FlightPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.UUID;

/**
 * Test / showcase aid: "/aerodrive wingman <mach> <offset> <passes>" spawns a client-side player that makes
 * straight passes by you at the given Mach, fed through exactly the same {@link RemoteFlights} path as a real
 * relayed player. That exercises the flying body pose, plume and trails, and the spatial audio
 * (Doppler, Mach cone boom, fly-by) without needing a second client.
 */
public final class Wingman {
    private static final int ID = -42_4242;
    private static RemotePlayer entity;
    private static double speed;
    private static Vec3 dir, origin;
    private static float offset;
    private static int passesLeft, passTick, passTicks, passNo;
    private static double minDist;

    public static void start(float mach, float lateralOffset, int passes) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        stop();
        entity = new RemotePlayer(mc.level, new GameProfile(UUID.nameUUIDFromBytes("aerodrive-wingman".getBytes()), "Wingman"));
        entity.setId(ID);
        speed = mach * FlightTier.MACH;
        offset = lateralOffset;
        passesLeft = passes;
        passNo = 0;
        Vec3 look = mc.player.getLookAngle();
        dir = new Vec3(look.x, 0, look.z).normalize();
        newPass(mc);
        mc.level.addEntity(entity);
        ClientFlightController.log(String.format("WINGMAN START mach=%.2f offset=%.0f passes=%d", mach, lateralOffset, passes));
    }

    private static void newPass(Minecraft mc) {
        passNo++;
        // alternate direction each pass; approach takes ~5 s, plus a little slack
        if (passNo > 1) dir = dir.scale(-1);
        double approach = Math.max(250, speed * 20 * 5);
        Vec3 side = new Vec3(-dir.z, 0, dir.x);
        Vec3 listener = mc.player.position();
        origin = listener.subtract(dir.scale(approach)).add(side.scale(offset)).add(0, 12, 0);
        passTick = 0;
        passTicks = (int) Math.ceil(2 * approach / speed);
        minDist = Double.MAX_VALUE;
        if (entity != null) {
            entity.setPos(origin);
            entity.setOldPosAndRot();
        }
    }

    public static void tick(Minecraft mc) {
        if (entity == null) return;
        if (mc.level == null || mc.player == null || entity.level() != mc.level) { stop(); return; }
        passTick++;
        Vec3 pos = origin.add(dir.scale(speed * passTick));
        entity.setPos(pos);
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.x, dir.z));
        entity.setYRot(yaw);
        entity.setYHeadRot(yaw);
        entity.yBodyRot = yaw;
        double d = pos.distanceTo(mc.player.position());
        minDist = Math.min(minDist, d);

        Quaternionf q = new Quaternionf().rotationY((float) Math.toRadians(-yaw)).rotateZ((float) Math.toRadians(15 * Math.sin(passTick * 0.05)));
        boolean od = speed > 5.0 * FlightTier.MACH, odPlus = speed > 10.0 * FlightTier.MACH;
        byte flags = (byte) (FlightPose.ACTIVE | (od ? FlightPose.OVERDRIVE : 0) | (odPlus ? FlightPose.OVERDRIVE_PLUS : 0));
        Vec3 v = dir.scale(speed);
        RemoteFlights.onPose(ID, new FlightPose(q.x, q.y, q.z, q.w, (float) v.x, (float) v.y, (float) v.z, 1f, (byte) 6, flags));

        if (passTick >= passTicks) {
            ClientFlightController.log(String.format("WINGMAN PASS %d done: closest approach %.1f blocks", passNo, minDist));
            if (--passesLeft <= 0) stop();
            else newPass(mc);
        }
    }

    public static void stop() {
        if (entity != null) {
            Minecraft mc = Minecraft.getInstance();
            RemoteFlights.onPose(ID, FlightPose.OFF);
            if (mc.level != null) mc.level.removeEntity(ID, Entity.RemovalReason.DISCARDED);
            ClientFlightController.log("WINGMAN STOP");
        }
        entity = null;
    }

    private Wingman() {}
}
