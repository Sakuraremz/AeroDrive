package com.sakura.aerodrive.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Player body pose while flying: the whole body is laid along the flight quaternion (pitch, yaw and roll),
 * and the limbs take a streamlined "superman" pose. Blends from an upright hover pose at low speed.
 */
public final class FlightRender {
    private static final float PIVOT = 0.9f;

    /** Replaces PlayerRenderer#setupRotations while flying. Returns false to leave vanilla alone. */
    public static boolean setupRotations(AbstractClientPlayer player, PoseStack ps, float partialTick) {
        FlightView v = RemoteFlights.view(player);
        if (v == null || player.isSleeping() || player.deathTime > 0) return false;
        Quaternionf body = bodyQuat(v, partialTick);

        ps.translate(0, PIVOT, 0);
        ps.mulPose(body);
        // subtle buffeting just after breaking Mach 1 and in overdrive
        double m = v.mach();
        float buffet = (float) (FlightView.smoothstep(0.98, 1.02, m) * (1 - FlightView.smoothstep(1.1, 1.35, m)) * 1.2 + (v.overdrive ? 0.5 : 0));
        if (buffet > 0) {
            float t = player.tickCount + partialTick;
            ps.mulPose(Axis.ZP.rotationDegrees(Mth.sin(t * 2.7f) * buffet));
            ps.mulPose(Axis.XP.rotationDegrees(Mth.cos(t * 3.1f) * buffet * 0.6f));
        }
        ps.translate(0, -PIVOT, 0);
        ps.mulPose(Axis.YP.rotationDegrees(180f));
        return true;
    }

    private static float launchWeight(FlightView v, float pt) {
        if (!v.local || !v.active) return 0;
        ClientFlightController c = ClientFlightController.INSTANCE;
        return (float) (1 - FlightView.smoothstep(0, 5, c.clientTicks - c.engineOnTick + pt));
    }

    /** Body orientation: upright hover pose blended into the flight pose along the quaternion. */
    static Quaternionf bodyQuat(FlightView v, float partialTick) {
        float k = v.blend(partialTick);
        Quaternionf orient = v.orient(partialTick);
        // hover: upright, facing the flight yaw, leaning slightly into the throttle
        Vector3f f = orient.transform(new Vector3f(0, 0, 1));
        float yaw = (float) Math.atan2(f.x, f.z);
        float start = launchWeight(v, partialTick);
        if (v.local) {
            ClientFlightController c = ClientFlightController.INSTANCE;
            yaw = (float) -Math.toRadians(Mth.rotLerp(start, c.yawDegrees(), c.launchYaw));
        }
        Quaternionf hover = new Quaternionf().rotationY(yaw).rotateX((float) Math.toRadians((8 + 10 * v.throttle) * (1 - start)));
        // flight: body axis along the nose, chest toward the aircraft's "down"
        Quaternionf flight = new Quaternionf(orient).rotateX((float) Math.toRadians(90));
        return hover.slerp(flight, Mth.clamp(k, 0f, 1f));
    }

    /**
     * Transform from player-model space (blocks; origin at the top of the torso, +y down, +z = back) to an offset
     * from the entity position, matching setupRotations + LivingEntityRenderer's flip/scale/translate.
     */
    static org.joml.Matrix4f modelToWorld(FlightView v, float partialTick) {
        return new org.joml.Matrix4f()
                .translate(0, PIVOT, 0).rotate(bodyQuat(v, partialTick)).translate(0, -PIVOT, 0)
                .rotateY((float) Math.PI)
                .scale(-0.9375f, -0.9375f, 0.9375f)
                .translate(0, -1.501f, 0);
    }

    /** Streamlined limbs. Called at the tail of HumanoidModel#setupAnim. */
    public static void poseModel(HumanoidModel<?> model, LivingEntity entity, float ageInTicks) {
        if (!(entity instanceof AbstractClientPlayer player)) return;
        FlightView v = RemoteFlights.view(player);
        if (v == null) return;
        float pt = Mth.clamp(ageInTicks - entity.tickCount, 0f, 1f);
        float k = Mth.clamp(v.blend(pt), 0f, 1f);
        // The walk clock is stopped. Ease the last stride into hover once, even with W held.
        float swing = launchWeight(v, pt) * ClientFlightController.INSTANCE.launchSwing;
        model.rightArm.xRot -= swing;
        model.leftArm.xRot += swing;
        model.rightLeg.xRot += swing * 1.4f;
        model.leftLeg.xRot -= swing * 1.4f;
        if (k <= 0.001f) return;
        double m = v.mach();
        float flutter = (float) (1 - FlightView.smoothstep(0.5, 2.0, m)) * 0.06f;

        // undo the crouch offsets (Shift is the airbrake)
        model.body.xRot = 0; model.body.y = 0; model.head.y = 0;
        model.rightArm.y = 2; model.leftArm.y = 2;
        model.rightLeg.y = 12; model.leftLeg.y = 12; model.rightLeg.z = 0; model.leftLeg.z = 0;

        // Keep the head aligned with the back-mounted unit in forward flight.
        model.head.xRot = Mth.lerp(k, model.head.xRot, -.05f);
        model.head.yRot = Mth.lerp(k, model.head.yRot, 0f);
        model.head.zRot = 0;

        // Symmetric tucked posture, with clearance for the two pack inlets and folding roots.
        float tuck = v.overdrive ? 1 : (float) FlightView.smoothstep(.18, 1.25, m);
        float rx = Mth.lerp(tuck, .085f, .025f), lx = rx;
        float rz = Mth.lerp(tuck, .105f, .045f), lz = -rz;
        float t = ageInTicks;
        model.rightArm.xRot = Mth.lerp(k, model.rightArm.xRot, rx + Mth.sin(t * 0.21f) * flutter);
        model.rightArm.yRot = Mth.lerp(k, model.rightArm.yRot, 0);
        model.rightArm.zRot = Mth.lerp(k, model.rightArm.zRot, rz);
        model.leftArm.xRot = Mth.lerp(k, model.leftArm.xRot, lx + Mth.sin(t * 0.23f + 1f) * flutter);
        model.leftArm.yRot = Mth.lerp(k, model.leftArm.yRot, 0);
        model.leftArm.zRot = Mth.lerp(k, model.leftArm.zRot, lz);

        float legFlutter = Mth.sin(t * 0.35f) * flutter * 1.5f;
        model.rightLeg.xRot = Mth.lerp(k, model.rightLeg.xRot, 0.025f + legFlutter);
        model.leftLeg.xRot = Mth.lerp(k, model.leftLeg.xRot, -0.02f - legFlutter);
        model.rightLeg.yRot = Mth.lerp(k, model.rightLeg.yRot, 0);
        model.leftLeg.yRot = Mth.lerp(k, model.leftLeg.yRot, 0);
        model.rightLeg.zRot = Mth.lerp(k, model.rightLeg.zRot, 0.025f);
        model.leftLeg.zRot = Mth.lerp(k, model.leftLeg.zRot, -0.025f);
        model.hat.copyFrom(model.head);
    }

    private FlightRender() {}
}
