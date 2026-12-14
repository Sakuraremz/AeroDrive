package com.sakura.aerodrive.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;

/**
 * Space warp around the edges of the view above Mach 20: a full-screen post pass (shaders/post/speed_warp.json)
 * run as the lowest GUI layer, i.e. on the finished world image right where vanilla runs its own post effects.
 * Strength rises from 0 at Mach 20 to 1 at Mach 50 and keeps creeping up beyond.
 */
public final class SpeedWarp {
    private static final ResourceLocation CHAIN = AeroDrive.id("shaders/post/speed_warp.json");
    private static PostChain chain;
    private static boolean failed;
    private static int width, height;
    private static float strength;
    private static long lastNanos;
    private static double phase;

    /** Target strength for the current speed (0 below Mach 20). */
    static float target(ClientFlightController c) {
        if (!c.active || !AeroClientConfig.SPEED_WARP.get()) return 0;
        double m = c.mach();
        if (m <= 20) return 0;
        double s = FlightView.smoothstep(20, 50, m) + Math.max(0, m - 50) / 200.0;
        return (float) Math.min(1.4, s);
    }

    public static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0 : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        float goal = target(ClientFlightController.INSTANCE);
        strength += (goal - strength) * Math.min(1, dt * 2.5f);
        if (goal == 0 && strength < 0.003f) strength = 0;
        if (strength <= 0 || mc.level == null || failed) return;
        phase += dt * (1 + strength);

        var main = mc.getMainRenderTarget();
        if (chain == null) {
            try {
                chain = new PostChain(mc.getTextureManager(), mc.getResourceManager(), main, CHAIN);
                width = height = -1;
            } catch (Exception e) {
                failed = true;
                AeroDrive.LOG.error("[AeroDrive] speed warp shader failed to load, effect disabled", e);
                return;
            }
        }
        if (width != main.width || height != main.height) {
            width = main.width;
            height = main.height;
            chain.resize(width, height);
        }
        g.flush();
        chain.setUniform("Strength", strength);
        chain.setUniform("Phase", (float) (phase % 1000.0));
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.resetTextureMatrix();
        chain.process(delta.getGameTimeDeltaTicks());
        main.bindWrite(true);
        RenderSystem.enableDepthTest();
    }

    /** Resource reload: the chain holds GL objects built from the old resources. */
    public static void reset() {
        if (chain != null) chain.close();
        chain = null;
        failed = false;
    }

    public static float strength() { return strength; }

    private SpeedWarp() {}
}
