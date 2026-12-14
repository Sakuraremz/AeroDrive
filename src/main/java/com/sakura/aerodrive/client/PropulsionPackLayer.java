package com.sakura.aerodrive.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The VX-07 propulsion pack. FlightEffects renders the jets in a separate world pass.
 * <ul>
 *   <li>propulsion_pack.obj - the pack in player-model space, UV-mapped onto a baked atlas.
 *       Groups include body, glow, core_glow,
 *       wing_L/R (+ _glow), and the moving control surfaces wing_L/R_flap, wing_L/R_ail, tail_L/R_rud (+ _glow).</li>
 *   <li>propulsion_pack_rig.json - hinge axes of the control surfaces (from the Blender model).</li>
 * </ul>
 * Control-surface deflections come from {@link FlightView}: ailerons follow the roll rate, the V-tail rudders mix pitch
 * and yaw rate, flaps go down at low flying speed and up as air brakes when slowing hard.
 */
public final class PropulsionPackLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private static final ResourceLocation PACK = AeroDrive.id("models/entity/propulsion_pack.obj");
    private static final ResourceLocation RIG = AeroDrive.id("models/entity/propulsion_pack_rig.json");
    private static final ResourceLocation TEXTURE = AeroDrive.id("textures/entity/propulsion_pack.png");
    /** nozzle exit of the left nacelle in model space (the right one is mirrored in x) */
    public static final float NOZZLE_X = 0.300f, NOZZLE_Y = 0.857f, NOZZLE_Z = 0.315f;
    /** wing hinge (left wing; mirrored for the right) and fold angle */
    private static final float HINGE_X = 0.345f, HINGE_Y = 0.340f, HINGE_Z = 0.248f;
    private static final float FOLD_DEG = 67f, DIHEDRAL_DEG = 7.5f, EXTEND = .290f, LIFT = .150f;
    /** Outboard trailing edge of the aileron, transformed by the same hinge as the rendered wing. */
    static Vector3f tip(org.joml.Matrix4f body, int side, FlightView view, float pt) {
        float fold = 1 - Mth.clamp(view.blend(pt) * 1.4f, 0f, 1f);
        Vector3f tip = new Vector3f(side * 1.404f, .834f, .258f);
        Hinge h = HINGES.get(side > 0 ? "wing_L_ail" : "wing_R_ail");
        if (h != null) {
            float ail = side > 0 ? Mth.lerp(pt, view.prevAilL, view.ailL) : Mth.lerp(pt, view.prevAilR, view.ailR);
            tip.sub(h.a()).rotateAxis((float) Math.toRadians(ail * (1 - fold)), h.axis().x, h.axis().y, h.axis().z).add(h.a());
        }
        tip.sub(side * HINGE_X, HINGE_Y, HINGE_Z)
                .rotateY((float) Math.toRadians(-side * DIHEDRAL_DEG * (1 - fold)))
                .rotateZ((float) Math.toRadians(side * FOLD_DEG * fold))
                .add(side * (HINGE_X + EXTEND * fold), HINGE_Y, HINGE_Z + LIFT * fold);
        return body.transformPosition(tip);
    }

    static org.joml.Matrix4f wingMatrix(org.joml.Matrix4f body, int side, float fold) {
        return body.translate(side * (HINGE_X + EXTEND * fold), HINGE_Y, HINGE_Z + LIFT * fold)
                .rotateZ((float) Math.toRadians(side * FOLD_DEG * fold))
                .rotateY((float) Math.toRadians(-side * DIHEDRAL_DEG * (1 - fold)))
                .translate(-side * HINGE_X, -HINGE_Y, -HINGE_Z);
    }

    /** One OBJ group as flat triangle arrays: xyz, uv, normal per vertex. */
    record Mesh(float[] pos, float[] uv, float[] nrm) {}

    private record Hinge(Vector3f a, Vector3f axis) {}

    private static Map<String, Mesh> pack;
    private static final Map<String, Hinge> HINGES = new HashMap<>();
    private static boolean failed;

    public PropulsionPackLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack ps, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float pt, float ageInTicks, float netHeadYaw, float headPitch) {
        FlightView v = RemoteFlights.view(player);
        if (v == null || player.isInvisible()) return;
        float k = v.blend(pt);
        if (!v.active && k <= 0.01f) return;
        // in first person the pack would sit right behind the camera: skip it (and its plumes) for our own player
        if (v.local && Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        if (!v.local && v.active) {
            // Vanilla tracking mostly follows horizontal distance. An overhead pilot can still
            // be tracked hundreds of blocks up. Hysteresis prevents a swap every other frame.
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            int threshold = v.distantPack ? 128 : 160;
            v.distantPack = player.getPosition(pt).distanceToSqr(camera) > threshold * threshold;
            if (v.distantPack) return;
        }
        if (!load()) return;

        v.fullFrame = DistantPack.frame;
        int glow = v.color();
        // The leading-edge emissive paint runs warmer with airspeed and load. Keep the shift subtle so the
        // tier colour remains readable while the pack gains a heat-soaked amber tint at high Mach.
        float machHeat = Mth.clamp((float) ((v.mach() - 2.0) / 8.0), 0f, 1f);
        float heat = Mth.clamp(machHeat * (0.35f + 0.65f * v.throttle)
                + (v.overdrive ? 0.18f : 0f) + (v.overdrivePlus ? 0.16f : 0f), 0f, 1f);
        int thermalGlow = blendRgb(glow, 0xff8a48, heat * 0.34f);
        float loadPulse = Mth.clamp((v.gEstimate - 1f) / 5f, 0f, 1f);
        float pulse = 0.8f + 0.2f * Mth.sin(ageInTicks * 0.3f) + 0.25f * v.throttle
                + 0.08f * heat + 0.05f * loadPulse;
        ps.pushPose();
        getParentModel().body.translateAndRotate(ps);
        // A BufferSource may reuse one builder for different render types. Finish each pass
        // before acquiring the next consumer.
        pass(ps, buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE)), v, pt, k, light, 0xFFFFFF, 1f, false);
        VertexConsumer emissive = buffers.getBuffer(RenderType.eyes(TEXTURE));
        pass(ps, emissive, v, pt, k, 0xF000F0, thermalGlow, pulse, true);
        float phase = ageInTicks * (v.overdrive ? 0.62f : 0.27f);
        float beat = 0.5f + 0.5f * Mth.sin(phase);
        draw(ps, emissive, pack.get("core_glow"), 0xF000F0, thermalGlow,
                0.28f + 0.56f * beat + 0.16f * v.throttle + 0.12f * heat);
        ps.popPose();
    }

    private static int blendRgb(int a, int b, float t) {
        t = Mth.clamp(t, 0f, 1f);
        int r = Mth.clamp((int) Mth.lerp(t, (a >> 16) & 255, (b >> 16) & 255), 0, 255);
        int g = Mth.clamp((int) Mth.lerp(t, (a >> 8) & 255, (b >> 8) & 255), 0, 255);
        int bl = Mth.clamp((int) Mth.lerp(t, a & 255, b & 255), 0, 255);
        return r << 16 | g << 8 | bl;
    }

    private static void pass(PoseStack ps, VertexConsumer vc, FlightView v, float pt, float k,
                             int light, int glow, float pulse, boolean lit) {
        draw(ps, vc, pack.get(lit ? "glow" : "body"), light, glow, pulse);
        ps.pushPose();
        ps.translate(0, .254f, .424f);
        ps.mulPose(Axis.ZP.rotationDegrees(v.rotorAngle + v.rotorStep * pt));
        ps.translate(0, -.254f, -.424f);
        draw(ps, vc, pack.get(lit ? "rotor_glow" : "rotor"), light, glow, lit ? pulse : 1);
        ps.popPose();
        part(ps, vc, lit, "tail_L_rud", Mth.lerp(pt, v.prevRudL, v.rudL), light, glow, pulse);
        part(ps, vc, lit, "tail_R_rud", Mth.lerp(pt, v.prevRudR, v.rudR), light, glow, pulse);

        float fold = 1f - Mth.clamp(k * 1.4f, 0f, 1f); // wings fully out a little before the flight pose is complete
        float flap = Mth.lerp(pt, v.prevFlap, v.flap);
        for (int side = -1; side <= 1; side += 2) {
            String w = side > 0 ? "wing_L" : "wing_R";
            if (!lit) {
                for (int i = 0; i < 2; i++) {
                    float extension = fold * (i + 1) * .5f;
                    ps.pushPose();
                    ps.translate(side * EXTEND * extension, 0, LIFT * extension);
                    draw(ps, vc, pack.get(w + "_link" + i), light, glow, 1);
                    ps.popPose();
                }
            }
            ps.pushPose();
            ps.translate(side * (HINGE_X + EXTEND * fold), HINGE_Y, HINGE_Z + LIFT * fold);
            ps.mulPose(Axis.ZP.rotationDegrees(side * FOLD_DEG * fold));
            ps.mulPose(Axis.YP.rotationDegrees(-side * DIHEDRAL_DEG * (1 - fold)));
            ps.translate(-side * HINGE_X, -HINGE_Y, -HINGE_Z);
            draw(ps, vc, pack.get(lit ? w + "_glow" : w), light, glow, lit ? pulse * (1 - fold) : 1f);
            float ail = side > 0 ? Mth.lerp(pt, v.prevAilL, v.ailL) : Mth.lerp(pt, v.prevAilR, v.ailR);
            part(ps, vc, lit, w + "_ail", ail * (1 - fold), light, glow, pulse * (1 - fold));
            part(ps, vc, lit, w + "_flap", flap * (1 - fold), light, glow, pulse * (1 - fold));
            ps.popPose();
        }
    }

    /** A control surface turned about its hinge line by {@code deg} (positive = trailing edge toward the belly). */
    private static void part(PoseStack ps, VertexConsumer vc, boolean lit, String name, float deg,
                             int light, int glow, float pulse) {
        Hinge h = HINGES.get(name);
        ps.pushPose();
        if (h != null && Math.abs(deg) > 0.01f) {
            ps.translate(h.a().x, h.a().y, h.a().z);
            ps.mulPose(new Quaternionf().rotationAxis((float) Math.toRadians(deg), h.axis()));
            ps.translate(-h.a().x, -h.a().y, -h.a().z);
        }
        draw(ps, vc, pack.get(lit ? name + "_glow" : name), light, glow, lit ? pulse : 1f);
        ps.popPose();
    }

    static void invalidate() {
        pack = null;
        JetField.invalidate();
        HINGES.clear();
        failed = false;
    }

    private static void draw(PoseStack ps, VertexConsumer vc, Mesh mesh, int light, int rgb, float intensity) {
        if (mesh == null || intensity <= 0.01f) return;
        PoseStack.Pose pose = ps.last();
        float in = Math.min(1f, intensity);
        int r = (int) (((rgb >> 16) & 255) * in), g = (int) (((rgb >> 8) & 255) * in), b = (int) ((rgb & 255) * in);
        float[] p = mesh.pos(), uv = mesh.uv(), n = mesh.nrm();
        int verts = p.length / 3;
        for (int i = 0; i < verts; i++) {
            int reps = i % 3 == 2 ? 2 : 1; // the entity render types draw quads: repeat the last vertex of every triangle
            for (int rep = 0; rep < reps; rep++)
                vc.addVertex(pose, p[i * 3], p[i * 3 + 1], p[i * 3 + 2])
                        .setColor(r, g, b, 255)
                        .setUv(uv[i * 2], uv[i * 2 + 1])
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light)
                        .setNormal(pose, n[i * 3], n[i * 3 + 1], n[i * 3 + 2]);
        }
    }

    // ------------------------------------------------------------------ loading

    private static boolean load() {
        if (pack != null) return true;
        if (failed) return false;
        try {
            var rm = Minecraft.getInstance().getResourceManager();
            Map<String, Mesh> p = readObj(rm.open(PACK));
            try (var in = new InputStreamReader(rm.open(RIG), StandardCharsets.UTF_8)) {
                JsonObject rig = JsonParser.parseReader(in).getAsJsonObject();
                for (var e : rig.entrySet()) {
                    if (e.getKey().startsWith("_")) continue;
                    var o = e.getValue().getAsJsonObject();
                    Vector3f a = vec(o.getAsJsonArray("a")), b = vec(o.getAsJsonArray("b"));
                    Vector3f axis = new Vector3f(b).sub(a).normalize();
                    // the trailing edge lies further down the body (+y) than the hinge; orient the axis so that a
                    // positive angle swings it toward the belly (-z)
                    if (new Vector3f(axis).cross(new Vector3f(0, 1, 0)).z > 0) axis.negate();
                    HINGES.put(e.getKey(), new Hinge(a, axis));
                }
            }
            pack = p;
            AeroDrive.LOG.info("[AeroDrive] propulsion pack model loaded: {} groups, {} hinges",
                    pack.size(), HINGES.size());
            return true;
        } catch (Exception ex) {
            failed = true;
            AeroDrive.LOG.warn("[AeroDrive] could not load the propulsion pack model: {}", ex.toString());
            return false;
        }
    }

    private static Vector3f vec(com.google.gson.JsonArray a) {
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    static Map<String, Mesh> readObj(java.io.InputStream stream) throws java.io.IOException {
        try (var rd = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            List<float[]> v = new ArrayList<>(), vt = new ArrayList<>(), vn = new ArrayList<>();
            Map<String, List<int[]>> faces = new HashMap<>();
            List<int[]> cur = null;
            String line;
            while ((line = rd.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') continue;
                String[] t = line.trim().split("\\s+");
                switch (t[0]) {
                    case "o", "g" -> cur = faces.computeIfAbsent(t[1], x -> new ArrayList<>());
                    case "v" -> v.add(new float[]{Float.parseFloat(t[1]), Float.parseFloat(t[2]), Float.parseFloat(t[3])});
                    case "vt" -> vt.add(new float[]{Float.parseFloat(t[1]), Float.parseFloat(t[2])});
                    case "vn" -> vn.add(new float[]{Float.parseFloat(t[1]), Float.parseFloat(t[2]), Float.parseFloat(t[3])});
                    case "f" -> {
                        if (cur == null) cur = faces.computeIfAbsent("body", x -> new ArrayList<>());
                        for (int i = 1; i <= 3; i++) {
                            String[] ix = t[i].split("/");
                            cur.add(new int[]{Integer.parseInt(ix[0]) - 1, Integer.parseInt(ix[1]) - 1, Integer.parseInt(ix[2]) - 1});
                        }
                    }
                    default -> {}
                }
            }
            Map<String, Mesh> out = new HashMap<>();
            for (var e : faces.entrySet()) {
                List<int[]> f = e.getValue();
                float[] pos = new float[f.size() * 3], uv = new float[f.size() * 2], nrm = new float[f.size() * 3];
                for (int i = 0; i < f.size(); i++) {
                    float[] a = v.get(f.get(i)[0]), b = vt.get(f.get(i)[1]), c = vn.get(f.get(i)[2]);
                    System.arraycopy(a, 0, pos, i * 3, 3);
                    uv[i * 2] = b[0]; uv[i * 2 + 1] = b[1];
                    System.arraycopy(c, 0, nrm, i * 3, 3);
                }
                out.put(e.getKey(), new Mesh(pos, uv, nrm));
            }
            return out;
        }
    }
}
