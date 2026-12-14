package com.sakura.aerodrive.client;

import com.sakura.aerodrive.common.AeroSounds;
import com.sakura.aerodrive.net.FlightPose;
import com.sakura.aerodrive.net.FlightPosePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** All flyers this client knows about: the local player plus every tracked player whose pose the server relays. */
public final class RemoteFlights {
    private static final Map<Integer, FlightView> VIEWS = new HashMap<>();
    private static FlightView localView;
    private static long ticks;
    private static net.minecraft.client.multiplayer.ClientLevel world;

    public static long ticks() { return ticks; }

    /** Network thread hands us poses on the main thread (NeoForge default), so no locking needed. */
    public static void onPose(int entityId, FlightPose pose) {
        onPose(entityId, pose, null);
    }

    private static void checkWorld(Minecraft mc) {
        if (world != mc.level) {
            clear();
            world = mc.level;
        }
    }

    static Vec3 source(int id, Entity entity) {
        FlightView v = VIEWS.get(id);
        if (v != null && v.networkPos != null) return v.networkPos;
        return entity == null ? null : entity.position();
    }

    /** View for a relayed flyer when its vanilla entity is outside tracking range. */
    static FlightView view(int entityId) {
        FlightView v = VIEWS.get(entityId);
        return v != null && (v.active || v.blend > 0) ? v : null;
    }

    public static void onPose(int entityId, FlightPose pose, Vec3 pos) {
        checkWorld(Minecraft.getInstance());
        LocalPlayer me = Minecraft.getInstance().player;
        if (me != null && me.getId() == entityId) return;
        if (me == null || !pose.active() && !VIEWS.containsKey(entityId)) return;
        FlightView v = VIEWS.computeIfAbsent(entityId, id -> new FlightView(id, false));
        v.pending = pose;
        v.pendingPos = pos;
        v.lastUpdate = ticks;
    }

    /** View for rendering a player, or null when that player isn't flying (and has finished blending out). */
    public static FlightView view(Entity e) {
        FlightView v;
        if (e instanceof LocalPlayer) v = localView;
        else v = VIEWS.get(e.getId());
        return v != null && (v.active || v.blend > 0) ? v : null;
    }

    public static Collection<FlightView> all() {
        ArrayList<FlightView> list = new ArrayList<>(VIEWS.values());
        if (localView != null) list.add(localView);
        return list;
    }

    public static Collection<FlightView> remotes() { return VIEWS.values(); }

    public static void clear() {
        for (FlightView v : VIEWS.values()) v.audio.stop();
        VIEWS.clear();
        localView = null;
        world = null;
        FlightAudio.clearWaves();
    }

    public static void tick(Minecraft mc) {
        checkWorld(mc);
        ticks++;
        FlightAudio.tickWaves(mc);
        LocalPlayer me = mc.player;
        if (me == null || mc.level == null) return;
        if (localView == null || localView.entityId != me.getId()) localView = new FlightView(me.getId(), true);

        ClientFlightController c = ClientFlightController.INSTANCE;
        localView.tick();
        if (c.active) me.bob = me.oBob = 0;
        if (c.active && mc.getConnection() != null && mc.getConnection().hasChannel(FlightPosePayload.TYPE)) {
            PacketDistributor.sendToServer(new FlightPosePayload(poseOf(c)));
        }
        FlightEffects.recordTrail(localView, me.position(), ticks);

        Iterator<FlightView> it = VIEWS.values().iterator();
        while (it.hasNext()) {
            FlightView v = it.next();
            if (v.active && ticks - v.lastUpdate > 10) v.pending = FlightPose.OFF; // flyer left tracking range / stopped sending
            boolean wasActive = v.active, od = v.overdrive, wasMeteor = v.meteor;
            v.tick();
            Entity e = mc.level.getEntity(v.entityId);
            Vec3 pos = v.effectPosition(e, 1);
            if (pos == null || (!v.active && v.blend <= 0) || (e != null && e.isInvisible())) {
                v.audio.stop();
                FlightEffects.recordTrail(v, null, ticks);
                if (v.trail.isEmpty() && ticks - v.lastUpdate > 40) it.remove();
                continue;
            }
            if (v.bridgedTicks > 2) {
                int n = v.bridgedTicks;
                while (!v.trail.isEmpty() && v.trail.peekLast().tick() >= ticks - n) v.trail.removeLast();
                for (int i = 0; i < n; i++)
                    FlightEffects.recordTrail(v, v.prevPos.lerp(v.networkPos, (double) i / n), ticks - n + i);
                v.prevPos = v.prevPos.lerp(v.networkPos, 1 - 1.0 / n);
            }
            FlightEffects.recordTrail(v, pos, ticks);
            double mach = v.mach();
            if (v.active && e instanceof AbstractClientPlayer player) ClientFlightController.clearWalk(player); // no running limbs at Mach 5
            if (v.active && !wasActive) v.machLevel = (int) Math.floor(mach);
            if (v.active && wasActive) {
                Vector3f f = v.forward(1f);
                int level = (int) Math.floor(mach);
                if (level > v.machLevel && level >= 1)
                    for (int l = v.machLevel + 1; l <= Math.min(level, 20); l++) FlightEffects.machLevelEffects(v, pos, f, v.vel, l);
                if (mach < v.machLevel - 0.1) v.machLevel = Math.max(0, (int) Math.floor(mach + 0.1));
                else v.machLevel = Math.max(v.machLevel, level);
                if (!wasMeteor && v.meteor) { // another flyer's meteor burst
                    FlightEffects.meteorBurst(pos.add(0, 0.9, 0), v.vel);
                    FlightAudio.playAt(pos, AeroSounds.METEOR_RELEASE.get(), 4f, 1f);
                }
                if (!od && v.overdrive) {
                    FlightEffects.shockRing(pos.add(0, 0.9, 0), f, v.color(), 1.6f);
                    FlightEffects.overdriveBurst(pos.add(0, 0.9, 0), v.vel);
                    FlightAudio.playAt(pos, AeroSounds.OVERDRIVE_ENGAGE.get(), 2.5f, 1f);
                }
            }
            v.prevMach = mach;
            FlightAudio.tickRemote(mc, v, v.networkPos != null ? v.networkPos : pos);
        }
        localView.prevMach = localView.mach();
    }

    static FlightPose poseOf(ClientFlightController c) {
        Vec3 v = c.velocity;
        byte flags = (byte) (FlightPose.ACTIVE | (c.overdrive ? FlightPose.OVERDRIVE : 0)
                | (c.overdrivePlus ? FlightPose.OVERDRIVE_PLUS : 0) | (c.meteor ? FlightPose.METEOR : 0)
                | (c.charging ? FlightPose.CHARGING : 0));
        return new FlightPose(c.orient.x, c.orient.y, c.orient.z, c.orient.w, (float) v.x, (float) v.y, (float) v.z,
                c.throttle, (byte) c.tier, flags);
    }

    private RemoteFlights() {}
}
