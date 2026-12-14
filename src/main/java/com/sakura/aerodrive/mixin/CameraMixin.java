package com.sakura.aerodrive.mixin;

import com.sakura.aerodrive.client.FlightView;
import com.sakura.aerodrive.client.RemoteFlights;
import net.minecraft.client.Camera;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Orbit the same torso pivot as FlightRender, using NeoForge's already banked camera frame. */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow protected abstract void setPosition(Vec3 pos);
    @Shadow protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "setup", at = @At("TAIL"))
    private void aerodrive$chaseCam(BlockGetter level, Entity entity, boolean detached, boolean mirrored, float pt, CallbackInfo ci) {
        if (!detached || mirrored || !(entity instanceof LocalPlayer)) return;
        FlightView v = RemoteFlights.view(entity);
        Vec3 focus = com.sakura.aerodrive.client.PlayerMarkers.focus(pt);
        if (v == null || (focus == null && v.blend(pt) <= .001f)) return;
        Camera camera = (Camera) (Object) this;
        double k = focus == null ? v.blend(pt) : 1;
        double speed = Math.min(1, v.mach() / 4);
        Vec3 pivot = entity.getPosition(pt).add(0, .9, 0);
        Vec3 target = pivot.subtract(new Vec3(camera.getLookVector()).scale(4.65 + .25 * speed))
                .add(new Vec3(camera.getUpVector()).scale(focus == null ? 1.54 + .35 * speed : 2.15));
        Vec3 arm = camera.getPosition().lerp(target, k).subtract(pivot);
        // Test the whole raised camera arm, including the corners of its near plane.
        double length = arm.length();
        if (length < 1e-5) return;
        double fraction = 1;
        for (int i = 0; i < 8; i++) {
            Vec3 start = pivot.add((i & 1) == 0 ? -.1 : .1, (i & 2) == 0 ? -.1 : .1, (i & 4) == 0 ? -.1 : .1);
            HitResult hit = level.clip(new ClipContext(start, start.add(arm.scale(fraction)),
                    ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity));
            if (hit.getType() != HitResult.Type.MISS)
                fraction = Math.min(fraction, Math.max(0, start.distanceTo(hit.getLocation()) - .04) / length);
        }
        setPosition(pivot.add(arm.scale(fraction)));
        if (focus != null) {
            Vec3 d = focus.subtract(camera.getPosition());
            float yaw = d.horizontalDistanceSqr() < 1e-6 ? camera.getYRot() : (float) Math.toDegrees(Math.atan2(-d.x, d.z));
            setRotation(yaw, (float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance())));
        } else meteorShot(camera, v, pivot, pt);
    }

    /**
     * OD++ meteor: the camera swings out far behind, above and to the left of the flight path and looks a little to
     * the right of the meteor, so the trail runs out of the star across the frame instead of straight at the lens.
     */
    private void meteorShot(Camera camera, FlightView v, Vec3 pivot, float pt) {
        float m = com.sakura.aerodrive.client.AeroDriveClient.meteorCamera();
        if (m <= 1e-3f) return;
        Vec3 fwd = v.vel.lengthSqr() > 1e-2 ? v.vel.normalize() : new Vec3(camera.getLookVector());
        Vec3 right = fwd.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
        Vec3 up = right.cross(fwd).normalize();
        Vec3 shot = pivot.subtract(fwd.scale(26)).add(up.scale(6)).subtract(right.scale(11));
        Vec3 aim = pivot.add(fwd.scale(10)).add(right.scale(5.5)).subtract(up.scale(1.5));
        Vec3 pos = camera.getPosition().lerp(shot, m);
        setPosition(pos);
        Vec3 d = aim.subtract(pos).normalize();
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z)), pitch = (float) -Math.toDegrees(Math.asin(d.y));
        float baseYaw = camera.getYRot(), basePitch = camera.getXRot();
        setRotation(baseYaw + net.minecraft.util.Mth.wrapDegrees(yaw - baseYaw) * m, basePitch + (pitch - basePitch) * m);
    }
}
