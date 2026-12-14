package com.sakura.aerodrive.client;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.neoforged.neoforge.client.ClientCommandHandler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;

/**
 * Developer self-test: if config/aerodrive-autotest.txt exists when a world is joined, its lines are run one per tick.
 *   wait <ticks> | wait_ap | /command | camera first|third | shot <name> | look <yaw> <pitch> | quit
 * The file is renamed to .done afterwards so it only runs once.
 */
public final class AutoTest {
    private static final ArrayDeque<String> QUEUE = new ArrayDeque<>();
    private static int waitTicks;
    /** wait_chat: substring we are waiting for in a chat / system message, how long at most, and whether it came */
    private static String waitChat;
    private static int waitChatTicks;
    private static volatile boolean chatSeen;
    private static boolean waitAutopilot;
    /** wait_mode: "od" or "odpp" until that mode engages, with a tick limit */
    private static String waitMode;
    private static int waitModeTicks;
    /** intercept in progress (samples the target's track over two ticks, then moves us); null when idle */
    private static Runnable intercept;
    private static net.minecraft.client.KeyMapping heldKey;
    private static int heldTicks;

    private static boolean worldRequested;
    private static Runnable pendingWorld;
    private static int pendingDelay;

    /** Title screen: "world <name> [seed]" as first line opens or creates that world (creative, peaceful, cheats on). */
    public static void onTitleScreen(net.minecraft.client.gui.screens.Screen screen) {
        if (worldRequested) return;
        Minecraft mc = Minecraft.getInstance();
        Path file = mc.gameDirectory.toPath().resolve("config").resolve("aerodrive-autotest.txt");
        if (!Files.exists(file)) return;
        try {
            String join = Files.readAllLines(file).stream().filter(l -> l.startsWith("connect ")).findFirst().orElse(null);
            if (join != null) { // connect <host:port>: join another lab client's LAN world (multiplayer tests)
                worldRequested = true;
                String addr = join.trim().split("\\s+")[1];
                pendingWorld = () -> {
                    ClientFlightController.log("AUTOTEST connecting to " + addr);
                    net.minecraft.client.gui.screens.ConnectScreen.startConnecting(screen, mc,
                            net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(addr),
                            new net.minecraft.client.multiplayer.ServerData("lab", addr, net.minecraft.client.multiplayer.ServerData.Type.OTHER),
                            false, null);
                };
                pendingDelay = 60;
                return;
            }
            String first = Files.readAllLines(file).stream().filter(l -> l.startsWith("world ")).findFirst().orElse(null);
            if (first == null) return;
            worldRequested = true;
            String[] a = first.trim().split("\\s+");
            String name = a[1];
            long seed = a.length > 2 ? Long.parseLong(a[2]) : 20261211L;
            pendingWorld = () -> {
                if (Files.isDirectory(mc.gameDirectory.toPath().resolve("saves").resolve(name))) {
                    ClientFlightController.log("AUTOTEST opening world " + name);
                    mc.createWorldOpenFlows().openWorld(name, () -> mc.setScreen(screen));
                } else {
                    ClientFlightController.log("AUTOTEST creating world " + name + " seed " + seed);
                    var settings = new net.minecraft.world.level.LevelSettings(name, net.minecraft.world.level.GameType.CREATIVE, false,
                            net.minecraft.world.Difficulty.PEACEFUL, true, new net.minecraft.world.level.GameRules(),
                            net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(name, settings,
                            new net.minecraft.world.level.levelgen.WorldOptions(seed, true, false),
                            net.minecraft.world.level.levelgen.presets.WorldPresets::createNormalWorldDimensions, screen);
                }
            };
            pendingDelay = 60; // let other mods finish their first-tick init
        } catch (Exception e) {
            ClientFlightController.log("AUTOTEST world step failed: " + e);
        }
    }

    public static void onJoin() {
        Minecraft mc = Minecraft.getInstance();
        Path file = mc.gameDirectory.toPath().resolve("config").resolve("aerodrive-autotest.txt");
        if (!Files.exists(file)) return;
        try {
            List<String> lines = Files.readAllLines(file);
            Files.move(file, file.resolveSibling("aerodrive-autotest.txt.done"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            QUEUE.clear();
            for (String l : lines) if (!l.isBlank() && !l.startsWith("#") && !l.startsWith("world ")) QUEUE.add(l.trim());
            waitTicks = 100; // let the world settle
            ClientFlightController.log("AUTOTEST loaded " + QUEUE.size() + " steps");
        } catch (Exception e) {
            ClientFlightController.log("AUTOTEST failed to read: " + e);
        }
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (pendingWorld != null && mc.level == null && --pendingDelay <= 0) {
            Runnable r = pendingWorld; pendingWorld = null; r.run(); return;
        }
        if (heldKey != null && --heldTicks <= 0) { heldKey.setDown(false); heldKey = null; }
        if (QUEUE.isEmpty() || mc.player == null) return;
        if (waitTicks > 0) { waitTicks--; return; }
        if (waitAutopilot) {
            if (ClientFlightController.INSTANCE.autopilot.running) return;
            waitAutopilot = false;
        }
        if (intercept != null) { intercept.run(); return; }
        if (waitMode != null) {
            ClientFlightController fc = ClientFlightController.INSTANCE;
            boolean on = waitMode.equals("odpp") ? fc.overdrivePlus : fc.overdrive;
            if (!on && --waitModeTicks > 0) return;
            ClientFlightController.log("AUTOTEST wait_mode " + waitMode + (on ? " engaged" : " timed out"));
            waitMode = null;
        }
        if (waitChat != null) {
            if (!chatSeen && --waitChatTicks > 0) return;
            ClientFlightController.log("AUTOTEST wait_chat '" + waitChat + "' " + (chatSeen ? "seen" : "timed out"));
            waitChat = null;
        }
        String line = QUEUE.poll();
        ClientFlightController.log("AUTOTEST > " + line);
        String[] a = line.split("\\s+");
        try {
            switch (a[0]) {
                case "wait" -> waitTicks = Integer.parseInt(a[1]);
                case "wait_ap" -> waitAutopilot = true;
                case "wait_mode" -> { waitModeTicks = Integer.parseInt(a[1]); waitMode = a[2]; } // wait_mode <max ticks> od|odpp
                case "camera" -> mc.options.setCameraType(switch (a[1]) {
                    case "third" -> CameraType.THIRD_PERSON_BACK;
                    case "front" -> CameraType.THIRD_PERSON_FRONT;
                    default -> CameraType.FIRST_PERSON;
                });
                case "engine" -> ClientFlightController.INSTANCE.setActive(mc.player, a[1].equals("on"));
                case "look_rel" -> {
                    mc.player.setYRot(mc.player.getYRot() + Float.parseFloat(a[1]));
                    mc.player.setXRot(Float.parseFloat(a[2]));
                }
                case "shot" -> Screenshot.grab(mc.gameDirectory, "aerodrive_" + a[1] + ".png", mc.getMainRenderTarget(),
                        msg -> ClientFlightController.log("AUTOTEST screenshot " + msg.getString()));
                case "look" -> {
                    mc.player.setYRot(Float.parseFloat(a[1]));
                    mc.player.setXRot(Float.parseFloat(a[2]));
                }
                case "roll" -> ClientFlightController.INSTANCE.orient.rotateZ((float) Math.toRadians(Float.parseFloat(a[1])));
                case "quit" -> mc.stop();
                case "hold" -> { // hold <forward|back|left|right|jump|sneak> <ticks>, runs alongside the next steps
                    heldKey = switch (a[1]) {
                        case "forward" -> mc.options.keyUp;
                        case "back" -> mc.options.keyDown;
                        case "left" -> mc.options.keyLeft;
                        case "right" -> mc.options.keyRight;
                        case "jump" -> mc.options.keyJump;
                        case "od" -> AeroDriveClient.KEY_OD;
                        default -> mc.options.keyShift;
                    };
                    heldKey.setDown(true);
                    heldTicks = Integer.parseInt(a[2]);
                }
                case "cruise" -> ClientFlightController.INSTANCE.toggleCruise(mc.player);
                case "log" -> {
                    var c = ClientFlightController.INSTANCE;
                    ClientFlightController.log(String.format(
                            "STATE %s active=%s hover=%s cruise=%s pos=(%.2f,%.2f,%.2f) mach=%.3f speed=%.2f thr=%.2f roll=%.1f g=%.2f pose=%s onGround=%s od++=%s ceiling=%.1f warp=%.2f nav=%s",
                            a.length > 1 ? a[1] : "", c.active, c.hovering, c.cruise, mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                            c.mach(), c.speed(), c.throttle, c.rollDegrees(), c.gLoad, mc.player.getPose(), mc.player.onGround(),
                            c.overdrivePlus, c.odPlusCeiling, SpeedWarp.strength(), c.autopilot.navPhase));
                }
                case "key" -> { // key <name substring>: one press of a key mapping (e.g. another mod's)
                    for (var k : mc.options.keyMappings)
                        if (k.getName().contains(a[1])) { net.minecraft.client.KeyMapping.click(k.getKey()); ClientFlightController.log("AUTOTEST key " + k.getName()); break; }
                }
                case "xaero_menu" -> { // list the open Xaero map's right-click options; "xaero_menu <index>" runs one
                    var s = mc.screen;
                    ClientFlightController.log("AUTOTEST screen " + (s == null ? "none" : s.getClass().getName()));
                    if (s == null) break;
                    var opts = (java.util.List<?>) s.getClass().getMethod("getRightClickOptions").invoke(s);
                    for (int i = 0; i < opts.size(); i++) {
                        Object o = opts.get(i);
                        Object name = o.getClass().getMethod("getDisplayName").invoke(o);
                        ClientFlightController.log("AUTOTEST xaero option " + i + ": " + ((net.minecraft.network.chat.Component) name).getString());
                    }
                    if (a.length > 1) { // run the first option whose text contains the argument
                        Object o = null;
                        for (Object x : opts) {
                            Object nm = x.getClass().getMethod("getDisplayName").invoke(x);
                            if (((net.minecraft.network.chat.Component) nm).getString().contains(a[1])) { o = x; break; }
                        }
                        if (o == null) { ClientFlightController.log("AUTOTEST xaero option not found: " + a[1]); break; }
                        ClientFlightController.log("AUTOTEST xaero run option: " + a[1]);
                        var m = o.getClass().getMethod("onAction", net.minecraft.client.gui.screens.Screen.class);
                        m.setAccessible(true);
                        m.invoke(o, s);
                    }
                }
                case "close" -> mc.setScreen(null);
                case "dhpregen" -> { // dhpregen <x> <z> <chunk radius>: Distant Horizons far-terrain pregen in the overworld
                    var srv = mc.getSingleplayerServer();
                    if (srv != null) DhLink.startPregen(srv, srv.overworld(), Integer.parseInt(a[1]), Integer.parseInt(a[2]),
                            Integer.parseInt(a[3]), AutoTest::onChat);
                }
                case "srvcmd" -> { // NeoForge routes every player command through the client handler first, so run it on
                    // the integrated server with full permission and feed its replies to wait_chat
                    var srv = mc.getSingleplayerServer();
                    String cmd = line.substring(7).trim();
                    net.minecraft.commands.CommandSource replies = new net.minecraft.commands.CommandSource() {
                        @Override public void sendSystemMessage(net.minecraft.network.chat.Component c) { onChat(c.getString()); }
                        @Override public boolean acceptsSuccess() { return true; }
                        @Override public boolean acceptsFailure() { return true; }
                        @Override public boolean shouldInformAdmins() { return false; }
                    };
                    if (srv != null) srv.execute(() -> srv.getCommands().performPrefixedCommand(
                            srv.createCommandSourceStack().withSource(replies), cmd));
                }
                case "publish" -> { // publish <port>: open this world to LAN, offline accounts welcome (lab only)
                    var srv = mc.getSingleplayerServer();
                    if (srv != null) {
                        int port = Integer.parseInt(a[1]);
                        srv.execute(() -> {
                            srv.setUsesAuthentication(false);
                            boolean ok = srv.publishServer(net.minecraft.world.level.GameType.CREATIVE, true, port);
                            ClientFlightController.log("AUTOTEST publish " + port + " -> " + ok);
                        });
                    }
                }
                case "intercept" -> startIntercept(mc, a[1], Integer.parseInt(a[2]), Double.parseDouble(a[3]),
                        Double.parseDouble(a[4]), Double.parseDouble(a[5]));
                case "wait_chat" -> { // wait_chat <max ticks> <text>: wait until a chat/system message contains <text>
                    waitChatTicks = Integer.parseInt(a[1]);
                    waitChat = line.substring(line.indexOf(a[1]) + a[1].length()).trim();
                    chatSeen = false;
                }
                case "server" -> {
                    // run a command directly on the integrated server, bypassing client command handling
                    var srv = mc.getSingleplayerServer();
                    String cmd = line.substring(7);
                    if (srv != null) srv.execute(() -> srv.getCommands().performPrefixedCommand(
                            srv.createCommandSourceStack().withSuppressedOutput(), cmd));
                }
                default -> {
                    if (line.startsWith("/")) {
                        String cmd = line.substring(1);
                        if (!ClientCommandHandler.runCommand(cmd)) mc.player.connection.sendCommand(cmd);
                    }
                }
            }
        } catch (Exception e) {
            ClientFlightController.log("AUTOTEST step failed: " + e);
        }
    }

    /**
     * intercept <player> <lead ticks> <side> <up> <upstream>: observer placement for multiplayer fly-by tests (host only).
     * Samples the other player's server position over two ticks, predicts where they will be {@code lead} ticks later,
     * and teleports us {@code side} blocks to the side of that point and {@code up} above it, flying, looking at a point
     * {@code upstream} blocks back along their track: they come in from the distance and cross the view past us.
     */
    private static void startIntercept(Minecraft mc, String name, int lead, double side, double up, double upstream) {
        var srv = mc.getSingleplayerServer();
        if (srv == null || mc.player == null) return;
        var target = srv.getPlayerList().getPlayerByName(name);
        if (target == null) { ClientFlightController.log("AUTOTEST intercept: no player " + name); return; }
        net.minecraft.world.phys.Vec3 p0 = target.position();
        int[] wait = {2};
        intercept = () -> {
            if (--wait[0] > 0) return;
            intercept = null;
            net.minecraft.world.phys.Vec3 p2 = target.position();
            net.minecraft.world.phys.Vec3 v = p2.subtract(p0).scale(0.5);
            if (v.lengthSqr() < 1e-4) { ClientFlightController.log("AUTOTEST intercept: " + name + " is not moving"); return; }
            net.minecraft.world.phys.Vec3 dir = v.normalize();
            net.minecraft.world.phys.Vec3 flat = new net.minecraft.world.phys.Vec3(-dir.z, 0, dir.x);
            flat = flat.lengthSqr() < 1e-6 ? new net.minecraft.world.phys.Vec3(1, 0, 0) : flat.normalize();
            net.minecraft.world.phys.Vec3 meet = p2.add(v.scale(lead));
            net.minecraft.world.phys.Vec3 eye = meet.add(flat.scale(side)).add(0, up, 0);
            net.minecraft.world.phys.Vec3 look = meet.subtract(dir.scale(upstream)).subtract(eye);
            float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));
            var self = srv.getPlayerList().getPlayer(mc.player.getUUID());
            ClientFlightController.log(String.format("AUTOTEST intercept %s v=%.1f b/t (M%.1f) meet=(%.0f,%.0f,%.0f) eye=(%.0f,%.0f,%.0f)",
                    name, v.length(), v.length() / com.sakura.aerodrive.common.FlightTier.MACH, meet.x, meet.y, meet.z, eye.x, eye.y, eye.z));
            if (self == null) return;
            srv.execute(() -> {
                self.getAbilities().flying = true;
                self.onUpdateAbilities();
                self.teleportTo(self.serverLevel(), eye.x, eye.y - self.getEyeHeight(), eye.z, yaw, pitch);
            });
        };
    }

    /** Every chat / system message while a test runs (logged, so command feedback lands in latest.log). */
    public static void onChat(String text) {
        if (QUEUE.isEmpty() && waitChat == null) return;
        ClientFlightController.log("AUTOTEST chat: " + text);
        if (waitChat != null && text.contains(waitChat)) chatSeen = true;
    }

    private AutoTest() {}
}
