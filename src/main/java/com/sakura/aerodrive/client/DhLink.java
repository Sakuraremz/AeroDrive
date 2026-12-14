package com.sakura.aerodrive.client;

import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.lang.reflect.Method;

/**
 * Shares the CPU with Distant Horizons while flying (only when DH is installed; reached through its public API by
 * reflection, so there is no hard dependency).
 * <p>
 * DH's world-generator threads (and SeedGen's terrain-from-seed generator running on them) compete with the server's
 * own chunk generation. Near the ground, where the flyer needs real chunks, that halves or thirds the loading rate. Up
 * high the server skips chunks altogether, and the far terrain DH draws is all the pilot can see. So: few DH threads
 * low down, more up high, and the player's own setting back as soon as the engine is off. The value is
 * set as a DH API override, which DH does not write to its config file.
 */
final class DhLink {
    private static final int CHECK_TICKS = 40;
    private static boolean probed, available;
    private static Object threadCount; // IDhApiConfigValue<Integer>
    private static Method setValue, clearValue, getValue;
    private static int applied = -1, ticks;

    static void tick(Minecraft mc) {
        if (++ticks % CHECK_TICKS != 0) return;
        if (!AeroClientConfig.DH_THREAD_LINK.get()) { release(); return; }
        if (!probe()) return;
        LocalPlayer p = mc.player;
        ClientFlightController c = ClientFlightController.INSTANCE;
        if (p == null || !c.active) { release(); return; }
        // real chunks matter below the build limit (plus a margin for diving back into it); above it the server skips
        boolean nearTerrain = p.getY() < p.level().getMaxBuildHeight() + 48 && !c.serverSkipping;
        int want = nearTerrain ? AeroClientConfig.DH_THREADS_LOW.get() : AeroClientConfig.DH_THREADS_HIGH.get();
        if (want == applied) return;
        try {
            setValue.invoke(threadCount, want);
            applied = want;
            ClientFlightController.log("DH threads -> " + want + (nearTerrain ? " (near terrain: chunk loading first)" : " (high: far terrain first)"));
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /** Hand the thread count back to the player's own DH setting. */
    static void release() {
        if (applied < 0 || threadCount == null) return;
        try {
            clearValue.invoke(threadCount);
            ClientFlightController.log("DH threads -> player setting (" + getValue.invoke(threadCount) + ")");
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
        applied = -1;
    }

    private static boolean probe() {
        if (probed) return available;
        probed = true;
        try {
            Class<?> delayed = Class.forName("com.seibel.distanthorizons.api.DhApi$Delayed");
            Object configs = delayed.getField("configs").get(null);
            if (configs == null) { probed = false; return false; } // DH not initialised yet: try again later
            Object multiThreading = configs.getClass().getMethod("multiThreading").invoke(configs);
            threadCount = multiThreading.getClass().getMethod("threadCount").invoke(multiThreading);
            Class<?> value = Class.forName("com.seibel.distanthorizons.api.interfaces.config.IDhApiConfigValue");
            setValue = value.getMethod("setValue", Object.class);
            clearValue = value.getMethod("clearValue");
            getValue = value.getMethod("getValue");
            available = true;
            AeroDrive.LOG.info("[AeroDrive] Distant Horizons found: DH threads follow the flight (near terrain {}, high {})",
                    AeroClientConfig.DH_THREADS_LOW.get(), AeroClientConfig.DH_THREADS_HIGH.get());
        } catch (ClassNotFoundException e) {
            available = false; // DH not installed
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
        return available;
    }

    // ------------------------------------------------------------------ far-terrain pregen (single player)

    private static Object pregen; // DH PregenManager

    /**
     * Starts Distant Horizons' far-terrain pregeneration around (x, z) in {@code level}. DH 3.4.1 offers this only as
     * "/dh pregen" on dedicated servers: in single player its /dh commands are never registered on the integrated
     * server and its client-server world has no PregenManager. The manager itself only needs the server world, so one
     * is created here. Runs on the server thread; every message goes to {@code reply}.
     */
    static void startPregen(net.minecraft.server.MinecraftServer srv, net.minecraft.server.level.ServerLevel level, int x, int z, int radius,
                            java.util.function.Consumer<String> reply) {
        srv.execute(() -> {
            try {
                if (pregen != null && !pregenFuture().isDone()) { reply.accept("Pregen is already running: " + status()); return; }
                pregen = Class.forName("com.seibel.distanthorizons.core.generation.PregenManager").getConstructor().newInstance();
                Object wrapped = Class.forName("com.seibel.distanthorizons.common.wrappers.world.ServerLevelWrapper_neoforge")
                        .getMethod("getWrapper", net.minecraft.server.level.ServerLevel.class).invoke(null, level);
                Object pos = Class.forName("com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D")
                        .getConstructor(int.class, int.class).newInstance(x, z);
                Method start = null;
                for (Method m : pregen.getClass().getMethods()) if (m.getName().equals("startPregen")) start = m;
                var future = (java.util.concurrent.CompletableFuture<?>) start.invoke(pregen, wrapped, pos, radius);
                reply.accept("DH pregen started at " + x + " " + z + ", radius " + radius + " chunks (progress in the log; /aerodrive pregen status)");
                future.whenComplete((v, t) -> reply.accept(t == null ? "Pregen is complete"
                        : t instanceof java.util.concurrent.CancellationException ? "Pregen is cancelled" : "Pregen failed: " + t));
            } catch (ClassNotFoundException e) {
                reply.accept("Pregen failed: Distant Horizons is not installed");
            } catch (ReflectiveOperationException | RuntimeException e) {
                reply.accept("Pregen failed: " + e);
            }
        });
    }

    private static java.util.concurrent.CompletableFuture<?> pregenFuture() throws ReflectiveOperationException {
        return (java.util.concurrent.CompletableFuture<?>) pregen.getClass().getMethod("getRunningPregen").invoke(pregen);
    }

    static String status() {
        try {
            if (pregen == null || pregenFuture() == null || pregenFuture().isDone()) return "Pregen is not running";
            return (String) pregen.getClass().getMethod("getStatusString").invoke(pregen);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "Pregen status unavailable: " + e;
        }
    }

    static String stopPregen() {
        try {
            if (pregen == null || pregenFuture() == null || pregenFuture().isDone()) return "Pregen is not running";
            pregenFuture().cancel(true);
            return "Pregen stopped";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "Pregen stop failed: " + e;
        }
    }

    private static void fail(Exception e) {
        available = false;
        probed = true;
        AeroDrive.LOG.warn("[AeroDrive] Distant Horizons thread link disabled: {}", e.toString());
    }

    private DhLink() {}
}
