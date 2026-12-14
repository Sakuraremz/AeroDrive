package com.sakura.aerodrive.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

@Mod(value = AeroDrive.MODID, dist = Dist.CLIENT)
public final class AeroDriveClient {
    private static final String CATEGORY = "key.categories.aerodrive";
    public static final KeyMapping KEY_ENGINE = new KeyMapping("key.aerodrive.engine", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, CATEGORY);
    public static final KeyMapping KEY_OD = new KeyMapping("key.aerodrive.overdrive", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, CATEGORY);
    public static final KeyMapping KEY_HUD = new KeyMapping("key.aerodrive.hud", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, CATEGORY);
    public static final KeyMapping KEY_CRUISE = new KeyMapping("key.aerodrive.cruise", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CATEGORY);
    public static final KeyMapping KEY_NAV = new KeyMapping("key.aerodrive.nav", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY);

    public static final KeyMapping KEY_LOCK = new KeyMapping("key.aerodrive.lock", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY);
    public static final KeyMapping KEY_SETTINGS = new KeyMapping("key.aerodrive.settings", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);

    private static float smoothFov = 1f;
    /** final vertical FOV of the last frame, for the HUD's conformal symbology */
    public static float lastFov = 70f;

    public AeroDriveClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, AeroClientConfig.SPEC);
        container.registerExtensionPoint(net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
                (mod, parent) -> new FlightScreen(parent));
        com.sakura.aerodrive.common.FlightState.clientCheck =
                p -> p == Minecraft.getInstance().player && ClientFlightController.INSTANCE.active;
        modBus.addListener(net.neoforged.neoforge.client.event.RegisterShadersEvent.class, FlightEffects::registerShader);
        modBus.addListener(net.neoforged.neoforge.client.event.RegisterShadersEvent.class, FlightEffects::registerHdrShader);
        modBus.addListener(RegisterKeyMappingsEvent.class, e -> {
            e.register(KEY_ENGINE);
            e.register(KEY_OD);
            e.register(KEY_HUD);
            e.register(KEY_CRUISE);
            e.register(KEY_NAV);
            e.register(KEY_LOCK);
            e.register(KEY_SETTINGS);
        });
        modBus.addListener(net.neoforged.neoforge.client.event.EntityRenderersEvent.AddLayers.class, e -> {
            for (var skin : e.getSkins()) {
                if (e.getSkin(skin) instanceof net.minecraft.client.renderer.entity.player.PlayerRenderer pr)
                    pr.addLayer(new PropulsionPackLayer(pr));
            }
        });
        modBus.addListener(RegisterGuiLayersEvent.class, e -> {
            // lowest layer = the finished world image, where vanilla runs its own post effects
            e.registerBelowAll(AeroDrive.id("speed_warp"), SpeedWarp::render);
            e.registerAbove(VanillaGuiLayers.CROSSHAIR, AeroDrive.id("hud"), new AeroHud());
        });

        modBus.addListener(net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent.class,
                e -> e.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener)
                        resources -> { PropulsionPackLayer.invalidate(); SpeedWarp.reset(); }));
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(ClientTickEvent.Post.class, e -> onClientTick());
        bus.addListener(net.neoforged.neoforge.client.event.ClientChatReceivedEvent.class, e -> AutoTest.onChat(e.getMessage().getString()));
        bus.addListener(RenderFrameEvent.Pre.class, e -> {
            DistantPack.frame++;
            ClientFlightController.INSTANCE.onFrame(Minecraft.getInstance());
        });
        bus.addListener(ViewportEvent.ComputeCameraAngles.class, AeroDriveClient::onCamera);
        // OD++ meteor: the flyer disappears into the light and the chase camera pulls back to take in the trail
        bus.addListener(net.neoforged.neoforge.client.event.RenderPlayerEvent.Pre.class, e -> {
            FlightView v = RemoteFlights.view(e.getEntity());
            if (v != null && v.active && v.meteorFade > 0.6f) e.setCanceled(true);
        });
        // ...and there is nothing to aim at in a meteor: no crosshair
        bus.addListener(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Pre.class, e -> {
            if (e.getName().equals(VanillaGuiLayers.CROSSHAIR) && ClientFlightController.INSTANCE.active
                    && ClientFlightController.INSTANCE.meteor) e.setCanceled(true);
        });
        bus.addListener(ViewportEvent.ComputeFov.class, AeroDriveClient::onFov);
        bus.addListener(RenderLevelStageEvent.class, e -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL)
                FlightEffects.render(e.getModelViewMatrix(), e.getCamera(), e.getFrustum(), e.getPartialTick().getGameTimeDeltaPartialTick(false));
        });
        bus.addListener(ClientPlayerNetworkEvent.LoggingOut.class, e -> {
            ClientFlightController.INSTANCE.reset();
            FlightEffects.clear();
            RemoteFlights.clear();
            FlightSettings.server = null;
            PlayerMarkers.clear();
            Wingman.stop();
        });
        bus.addListener(net.neoforged.neoforge.client.event.ScreenEvent.Init.Post.class, e -> {
            if (e.getScreen() instanceof net.minecraft.client.gui.screens.TitleScreen) AutoTest.onTitleScreen(e.getScreen());
        });
        bus.addListener(ClientPlayerNetworkEvent.LoggingIn.class, e -> AutoTest.onJoin());
        bus.addListener(RegisterClientCommandsEvent.class, AeroDriveClient::registerCommands);
    }

    private static void onClientTick() {
        Minecraft mc = Minecraft.getInstance();
        var c = ClientFlightController.INSTANCE;
        AutoTest.tick(); // also while paused: a test may open a screen that pauses the game (e.g. Xaero's map)
        if (mc.isPaused()) return;
        c.clientTicks++;
        if (mc.player == null) return;
        while (KEY_SETTINGS.consumeClick()) if (mc.screen == null) mc.setScreen(new FlightScreen(null));
        while (KEY_ENGINE.consumeClick()) c.toggle(mc.player);
        overdriveKey(mc, c);
        while (KEY_CRUISE.consumeClick()) c.toggleCruise(mc.player);
        while (KEY_NAV.consumeClick()) Navigator.onKey(mc.player);
        Navigator.tick(mc);
        DhLink.tick(mc);
        while (KEY_HUD.consumeClick()) AeroClientConfig.HUD.set(!AeroClientConfig.HUD.get());
        Wingman.tick(mc);
        RemoteFlights.tick(mc);
        PlayerMarkers.tick(mc);
        FlightEffects.tick(mc);
    }

    // World to instrument axes, sampled before cosmetic turbulence. +Z forward, +X left.
    static final org.joml.Quaternionf instrumentFrame = new org.joml.Quaternionf();
    private static float meteorCam;
    private static long meteorCamNs;

    /**
     * 0..1, eased: how far the chase camera has moved to its meteor position (far back, off to the side, wide FOV).
     * Out over ~0.8 s, back in over ~1.2 s, independent of the frame rate. Called once per frame by CameraMixin.
     */
    public static float meteorCamera() {
        long now = System.nanoTime();
        float dt = meteorCamNs == 0 ? 0 : Math.min(0.1f, (now - meteorCamNs) / 1e9f);
        meteorCamNs = now;
        FlightView v = RemoteFlights.view(Minecraft.getInstance().player);
        boolean on = v != null && v.active && v.meteor && !Minecraft.getInstance().options.getCameraType().isFirstPerson();
        float target = on ? 1f : 0f;
        meteorCam += (target - meteorCam) * (1 - (float) Math.exp(-dt * (target > meteorCam ? 4.5f : 3f)));
        return meteorCamEased();
    }

    static float meteorCamEased() {
        return meteorCam * meteorCam * (3 - 2 * meteorCam);
    }

    private static void onCamera(ViewportEvent.ComputeCameraAngles e) {
        var c = ClientFlightController.INSTANCE;
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        if (c.active && e.getCamera().getEntity() == player) {
            var type = Minecraft.getInstance().options.getCameraType();
            float meteorShot = meteorCamEased();
            if (!type.isMirrored() && meteorShot <= 1e-3f) {
                // use the live quaternion rather than tick-interpolated yaw/pitch so mouse look stays 1:1
                // (in the meteor chase shot CameraMixin aims the camera itself)
                e.setYaw(player.getYRot());
                e.setPitch(c.pitchDegrees());
            }
            if (AeroClientConfig.CAMERA_ROLL.get()) {
                float bank = c.rollDegrees() + c.cosmeticBank;
                FlightView view = RemoteFlights.view(player);
                if (!type.isFirstPerson() && !type.isMirrored() && view != null) {
                    // A little angular follow-through without lagging behind the position at high speed.
                    bank -= Math.clamp((float) Math.toDegrees(view.rollRate) * 1.25f, -12f, 12f) * view.blend;
                }
                e.setRoll(bank * (1 - meteorShot));
            }
            boolean locked = PlayerMarkers.aim(e);
            instrumentFrame.rotationYXZ((float) -Math.toRadians(e.getYaw()),
                    (float) Math.toRadians(e.getPitch()), (float) Math.toRadians(e.getRoll())).conjugate();
            if (locked) return;
        }
        double t = player.tickCount + e.getPartialTick();
        if (c.shake > 0.001f) {
            float amp = c.shake * c.shake * 2.2f;
            e.setYaw(e.getYaw() + (float) Math.sin(t * 4.1) * amp);
            e.setPitch(e.getPitch() + (float) Math.cos(t * 5.3) * amp);
            e.setRoll(e.getRoll() + (float) Math.sin(t * 3.3) * amp * 0.6f);
        }
        // continuous airframe buffet that grows with speed, peaks just past the sound barrier, and rattles in overdrive
        float strength = AeroClientConfig.SHAKE.get().floatValue();
        if (c.active && strength > 0) {
            double m = c.mach();
            float amp = (float) (0.03 + 0.22 * FlightView.smoothstep(0.2, 4.0, m)
                    + 0.3 * FlightView.smoothstep(0.95, 1.05, m) * (1 - FlightView.smoothstep(1.1, 1.6, m))
                    + (c.overdrive ? 0.2 : 0)) * strength;
            if (c.hovering) amp *= 0.3f;
            // Changing speed must not multiply world age and jump the noise phase each tick.
            double vertical = Math.abs(c.forward().y);
            amp *= (float) (1 - .95 * FlightView.smoothstep(.75, .995, vertical));
            float ny = (float) (Math.sin(t * 1.6) * .6 + Math.sin(t * 3.1 + 1.3) * .4);
            float np = (float) (Math.sin(t * 1.9 + 2.1) * .6 + Math.sin(t * 3.7) * .4);
            e.setYaw(e.getYaw() + ny * amp);
            e.setPitch(e.getPitch() + np * amp);
        }
    }

    private static void onFov(ViewportEvent.ComputeFov e) {
        var c = ClientFlightController.INSTANCE;
        float target = 1f;
        if (c.active && AeroClientConfig.DYNAMIC_FOV.get())
            target = 1f + (float) (Math.min(c.mach(), 10) * AeroClientConfig.FOV_STRENGTH.get()) + (c.overdrive ? 0.08f : 0f)
                    + 0.38f * meteorCamEased(); // meteor: a long lens-stretched view, as in a chase shot
        // fired twice a frame: for the world (configured FOV) and for the held item (fixed 70). Smooth once, and
        // remember the world's FOV, which is what the HUD has to project with.
        if (e.usedConfiguredFov()) smoothFov += (target - smoothFov) * 0.154f;
        if (Math.abs(smoothFov - 1f) > 1e-3) e.setFOV(Math.min(150, e.getFOV() * smoothFov));
        if (e.usedConfiguredFov()) lastFov = (float) e.getFOV();
    }

    /** ticks the overdrive key has been held in OD++, and whether the current press already did something else */
    private static int odHeld;
    private static boolean odPressUsed;
    private static final int OD_HOLD = 6;

    /**
     * Overdrive key: outside OD++ every press toggles as before. In OD++ a short tap leaves OD++, holding it longer
     * than {@link #OD_HOLD} ticks charges the meteor and letting go releases it.
     */
    private static void overdriveKey(Minecraft mc, ClientFlightController c) {
        boolean tapped = false;
        while (KEY_OD.consumeClick()) {
            if (!c.overdrivePlus) { c.toggleOverdrive(mc.player); odPressUsed = true; } // e.g. the press that engages OD++
            else tapped = true;
        }
        if (KEY_OD.isDown()) {
            if (!odPressUsed && c.overdrivePlus && ++odHeld > OD_HOLD) c.chargeMeteor(mc.player);
            return;
        }
        if (!odPressUsed && c.overdrivePlus && (odHeld > 0 || tapped)) {
            if (odHeld > OD_HOLD) c.releaseMeteor(mc.player);
            else c.toggleOverdrive(mc.player);
        }
        odHeld = 0;
        odPressUsed = false;
    }

    private static void registerCommands(RegisterClientCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("aerodrive")
                .then(Commands.literal("autopilot")
                        .then(Commands.argument("mach", FloatArgumentType.floatArg(0.1f, 1000f))
                                .then(Commands.argument("pitch", FloatArgumentType.floatArg(-90f, 90f))
                                        .then(Commands.argument("seconds", IntegerArgumentType.integer(1, 600))
                                                .executes(ctx -> {
                                                    var p = Minecraft.getInstance().player;
                                                    if (p == null) return 0;
                                                    ClientFlightController.INSTANCE.autopilot.start(p,
                                                            FloatArgumentType.getFloat(ctx, "mach"),
                                                            FloatArgumentType.getFloat(ctx, "pitch"),
                                                            IntegerArgumentType.getInteger(ctx, "seconds"));
                                                    return 1;
                                                })))))
                // multiplayer testing: open this world to LAN without the Microsoft login check, so a second (offline)
                // instance on this PC or the local network can join; cheats on so it can use commands too
                .then(Commands.literal("lan")
                        .executes(ctx -> openLan(net.minecraft.util.HttpUtil.getAvailablePort()))
                        .then(Commands.argument("port", IntegerArgumentType.integer(1024, 65535))
                                .executes(ctx -> openLan(IntegerArgumentType.getInteger(ctx, "port")))))
                .then(Commands.literal("wingman")
                        .then(Commands.argument("mach", FloatArgumentType.floatArg(0.1f, 60f))
                                .then(Commands.argument("offset", FloatArgumentType.floatArg(0f, 500f))
                                        .then(Commands.argument("passes", IntegerArgumentType.integer(1, 50))
                                                .executes(ctx -> {
                                                    Wingman.start(FloatArgumentType.getFloat(ctx, "mach"),
                                                            FloatArgumentType.getFloat(ctx, "offset"),
                                                            IntegerArgumentType.getInteger(ctx, "passes"));
                                                    return 1;
                                                }))))
                        .then(Commands.literal("stop").executes(ctx -> { Wingman.stop(); return 1; })))
                .then(Commands.literal("nav")
                        .then(Commands.literal("clear").executes(ctx -> { Navigator.clear(); return 1; }))
                        .then(Commands.literal("cruise").executes(ctx -> {
                            var p = Minecraft.getInstance().player;
                            if (p != null) Navigator.startCruise(p);
                            return 1;
                        }))
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                        .executes(ctx -> navCommand(ctx.getArgument("x", Double.class), Double.NaN, ctx.getArgument("z", Double.class)))
                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                .executes(ctx -> navCommand(ctx.getArgument("x", Double.class),
                                                        ctx.getArgument("y", Double.class), ctx.getArgument("z", Double.class)))))))
                .then(Commands.literal("stop").executes(ctx -> {
                    ClientFlightController.INSTANCE.autopilot.stop(false);
                    return 1;
                }))
                // effect brightness tuning (development): /aerodrive fx [<name> <value>]
                .then(Commands.literal("fx")
                        .executes(ctx -> { chat(FlightEffects.tuning()); return 1; })
                        .then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .then(Commands.argument("value", com.mojang.brigadier.arguments.FloatArgumentType.floatArg(0, 100)).executes(ctx -> {
                                    boolean ok = FlightEffects.tune(ctx.getArgument("name", String.class), ctx.getArgument("value", Float.class));
                                    chat(ok ? FlightEffects.tuning() : "unknown: " + ctx.getArgument("name", String.class));
                                    return ok ? 1 : 0;
                                }))))
                // Distant Horizons far terrain around the player (single player); see DhLink.startPregen
                .then(Commands.literal("pregen")
                        .then(Commands.literal("status").executes(ctx -> { chat(DhLink.status()); return 1; }))
                        .then(Commands.literal("stop").executes(ctx -> { chat(DhLink.stopPregen()); return 1; }))
                        .then(Commands.argument("chunkRadius", IntegerArgumentType.integer(8, 2048)).executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            var srv = mc.getSingleplayerServer();
                            if (srv == null || mc.player == null) { chat("Pregen works in single player only (on a server use /dh pregen)"); return 0; }
                            var level = srv.getLevel(mc.player.level().dimension());
                            DhLink.startPregen(srv, level, mc.player.getBlockX(), mc.player.getBlockZ(),
                                    ctx.getArgument("chunkRadius", Integer.class), msg -> mc.execute(() -> chat(msg)));
                            return 1;
                        }))));
    }

    private static int openLan(int port) {
        var srv = Minecraft.getInstance().getSingleplayerServer();
        if (srv == null) { chat("/aerodrive lan only works in a single-player world"); return 0; }
        srv.execute(() -> {
            srv.setUsesAuthentication(false);
            boolean ok = srv.isPublished() || srv.publishServer(net.minecraft.world.level.GameType.CREATIVE, true, port);
            Minecraft.getInstance().execute(() -> chat(ok
                    ? "LAN open on port " + srv.getPort() + " (no login check). Second instance: Multiplayer > Direct Connection > 127.0.0.1:" + srv.getPort()
                    : "could not open LAN on port " + port));
        });
        return 1;
    }

    private static void chat(String msg) {
        var pl = Minecraft.getInstance().player;
        if (pl != null) pl.displayClientMessage(net.minecraft.network.chat.Component.literal("[AeroDrive] " + msg), false);
    }

    private static int navCommand(double x, double y, double z) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return 0;
        Navigator.set(String.format("%.0f, %.0f", x, z), x, y, z, mc.level.dimension());
        return 1;
    }
}
