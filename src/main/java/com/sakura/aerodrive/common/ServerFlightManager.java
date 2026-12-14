package com.sakura.aerodrive.common;

import com.sakura.aerodrive.net.FlightPose;
import com.sakura.aerodrive.net.LimitsPayload;
import com.sakura.aerodrive.net.SetLimitsPayload;
import net.minecraft.network.chat.Component;
import com.sakura.aerodrive.net.FlightPosePayload;
import com.sakura.aerodrive.net.FlightStatePayload;
import com.sakura.aerodrive.net.RemoteFlightPayload;
import com.sakura.aerodrive.net.ServerStatusPayload;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server half of the high-speed chunk engine:
 *  - predictive / directional loading: short-lived chunk tickets placed along the measured velocity vector
 *  - adaptive budget: number of new tickets per tick shrinks as MSPT rises
 *  - chunk skipping: above the build limit at speed, the player stops holding chunk tickets at all
 *    (see ChunkMapMixin), so nothing is generated under a hypersonic flyer
 *  - unloading: tickets expire on their own, so chunks behind the flyer are released
 */
public final class ServerFlightManager {
    public static final TicketType<ChunkPos> LOOKAHEAD =
            TicketType.create("aerodrive_lookahead", Comparator.comparingLong(ChunkPos::toLong), 100);

    static final class State {
        boolean active, overdrive, overdrivePlus, skipping;
        /** server tick OVERDRIVE++ began (its ceiling is bounded by the ramp over wall-clock time) */
        int odPlusStart;
        /** Mach added by OD++ meteor bursts (each one needs a full charge time since the last), and the last burst */
        double meteorBonus;
        int lastMeteorTick;
        /** highest speed (Mach) this flyer may currently have; decays slowly so coasting down from a boost is legal */
        double allowedMach;
        AltitudeLimits sentLimits;
        final FlightBudget budget = new FlightBudget();
        /** pose relay rate limit */
        int poseTick = -1;
        FlightPose latestPose;
        Vec3 last;
        Vec3 vel = Vec3.ZERO;
        Vec3 course = Vec3.ZERO;
        double planningSpeed;
        int coastTicks;
        int warmupTicks;

        void resetCourse() {
            last = null;
            latestPose = null;
            vel = course = Vec3.ZERO;
            planningSpeed = 0;
            coastTicks = 0;
            warmupTicks = 0;
            skipping = false;
            recentTickets.clear();
        }
        final Long2IntOpenHashMap recentTickets = new Long2IntOpenHashMap();
        int ticketsAlive;
        int age;
        boolean lastSentSkip;
    }

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    public static boolean isFlying(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        return s != null && s.active;
    }

    public static boolean isSkipping(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        return s != null && s.active && s.skipping;
    }

    public static void onFlightState(FlightStatePayload msg, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p)) return;
        int tier = FlightTier.bestTier(p);
        State s = STATES.computeIfAbsent(p.getUUID(), u -> new State());
        if (!s.active && msg.active() && tier > 0) {
            s.warmupTicks = 60;
            s.allowedMach = FlightTier.of(tier).maxMach;
            s.sentLimits = sendLimits(p);
        }
        s.active = msg.active() && tier > 0 && p.isAlive() && !p.isSpectator() && !p.isPassenger();
        if (AeroConfig.DEBUG_LOG.get())
            com.sakura.aerodrive.AeroDrive.LOG.info("[AeroDrive/server] flight state from {}: active={} od={} tier={}",
                    p.getScoreboardName(), msg.active(), msg.overdrive(), tier);
        s.overdrive = s.active && msg.overdrive() && tier >= 6;
        boolean plus = s.overdrive && msg.overdrivePlus() && OverdrivePlus.enabled();
        int now = p.server.getTickCount();
        if (plus && !s.overdrivePlus) { s.odPlusStart = now; s.lastMeteorTick = now; s.meteorBonus = 0; }
        s.overdrivePlus = plus;
        if (!plus) s.meteorBonus = 0;
        else if (msg.meteorBonus() > s.meteorBonus + 1e-3) {
            // a burst can add at most what the time charged since the previous one allows
            double charged = Math.min(1.0, (now - s.lastMeteorTick) / (double) OverdrivePlus.METEOR_CHARGE_TICKS);
            s.meteorBonus = Math.min(msg.meteorBonus(), s.meteorBonus + OverdrivePlus.METEOR_MAX_MACH * charged + 0.5);
            s.lastMeteorTick = now;
        }
        if (!s.active) {
            s.resetCourse();
            relay(p, FlightPose.OFF);
        }
    }

    /** Relay the flyer's pose to everyone who can see them (they draw the flying body, trails and play spatial audio). */
    public static void onFlightPose(FlightPosePayload msg, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p)) return;
        State s = STATES.get(p.getUUID());
        if (s == null || !s.active) return;
        int tick = p.server.getTickCount();
        FlightPose pose = msg.pose().sanitized(FlightTier.bestTier(p));
        int flags = pose.flags();
        if (!s.overdrive) flags &= ~(FlightPose.OVERDRIVE | FlightPose.OVERDRIVE_PLUS);
        if (!s.overdrivePlus) flags &= ~(FlightPose.OVERDRIVE_PLUS | FlightPose.METEOR | FlightPose.CHARGING);
        if (flags != pose.flags()) pose = new FlightPose(pose.qx(), pose.qy(), pose.qz(), pose.qw(), pose.vx(), pose.vy(), pose.vz(),
                pose.throttle(), pose.tier(), (byte) flags);
        if (!pose.active()) return;
        // Keep both ends of a burst. During chunk-generation stalls many client ticks
        // may arrive in one server tick. Discarding the last position loses whole passes.
        if (s.poseTick != tick) {
            s.poseTick = tick;
            relay(p, pose);
        } else s.latestPose = pose;
    }

    // Never request a chunk or extend vanilla entity tracking for a flyover.
    private static void relay(ServerPlayer p, FlightPose pose) {
        if (pose.active() && (p.isInvisible() || p.isSpectator())) return;
        RemoteFlightPayload packet = new RemoteFlightPayload(p.getId(), p.position(), pose);
        for (ServerPlayer other : p.serverLevel().players()) {
            if (other != p && other.distanceToSqr(p) <= 1536.0 * 1536
                    && other.connection.hasChannel(RemoteFlightPayload.TYPE))
                PacketDistributor.sendToPlayer(other, packet);
        }
    }

    public static void onSetLimits(SetLimitsPayload request, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p)) return;
        if (!p.server.isSingleplayerOwner(p.getGameProfile()) && !p.hasPermissions(2)) {
            p.displayClientMessage(Component.translatable("message.aerodrive.limit_denied"), false);
            return;
        }
        if (!AltitudeLimits.validServerValues(request.low(), request.mid())) {
            p.displayClientMessage(Component.translatable("screen.aerodrive.bounds"), false);
            return;
        }
        AltitudeLimits old = AeroConfig.altitudeLimits();
        if (old.enabled() != request.enabled() || old.low() != request.low() || old.mid() != request.mid()) {
            AeroConfig.LOW_ALT_MIN_MACH.set(request.low());
            AeroConfig.LOW_ALT_MAX_MACH.set(request.mid());
            AeroConfig.LOW_ALT_LIMIT.set(request.enabled());
            AeroConfig.SPEC.save();
            com.sakura.aerodrive.AeroDrive.LOG.info("Flight limits updated by {}: {}", p.getScoreboardName(), AeroConfig.altitudeLimits());
        }
        // Broadcast to idle players too, including anyone with the settings screen open.
        for (ServerPlayer other : p.server.getPlayerList().getPlayers()) {
            AltitudeLimits current = sendLimits(other);
            State state = STATES.get(other.getUUID());
            if (state != null) state.sentLimits = current;
        }
        p.displayClientMessage(Component.translatable("message.aerodrive.limit_saved"), true);
    }

    private static AltitudeLimits sendLimits(ServerPlayer p) {
        AltitudeLimits limits = AeroConfig.altitudeLimits();
        if (p.connection.hasChannel(LimitsPayload.TYPE))
            PacketDistributor.sendToPlayer(p, new LimitsPayload(limits));
        return limits;
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) sendLimits(p);
    }

    /** Apply the server curve even to small, split movement packets. Never wait for terrain. */
    public static boolean acceptAltitudeMove(ServerPlayer p, Vec3 target) {
        State s = STATES.get(p.getUUID());
        if (s == null || !s.active || p.server.isSingleplayerOwner(p.getGameProfile())) return true;
        ServerLevel level = p.serverLevel();
        AltitudeLimits limits = AeroConfig.altitudeLimits();
        double cap = Double.POSITIVE_INFINITY;
        if (limits.enabled() && p.getY() < level.getMaxBuildHeight()) {
            int x = p.getBlockX(), z = p.getBlockZ();
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            double radar = chunk == null ? -1 : Math.max(0, p.getY() - 1 -
                    chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15));
            cap = limits.at(radar);
        }
        return s.budget.accept(p.server.getTickCount(), System.nanoTime(), p.position().distanceTo(target),
                cap * FlightTier.MACH, s.allowedMach * FlightTier.MACH);
    }

    /**
     * Driven from the server tick rather than PlayerTickEvent: a flyer in unloaded chunks skips the player tick
     * (see ServerPlayerMixin), but its chunk scheduling must keep running.
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (STATES.isEmpty()) return;
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) tickPlayer(p);
    }

    private static void tickPlayer(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        if (s == null || !s.active) return;
        if (FlightTier.bestTier(p) == 0 || !p.isAlive() || p.isSpectator() || p.isPassenger()) {
            s.active = false;
            s.resetCourse();
            relay(p, FlightPose.OFF);
            return;
        }

        if (s.latestPose != null) {
            relay(p, s.latestPose);
            s.latestPose = null;
        }
        p.resetFallDistance();
        s.age++;
        if (s.age % 20 == 0 && !AeroConfig.altitudeLimits().equals(s.sentLimits)) s.sentLimits = sendLimits(p);
        s.allowedMach = Math.max(stateMaxMach(p, s), s.allowedMach * 0.985);
        Vec3 pos = p.position();
        if (s.last != null) {
            Vec3 d = pos.subtract(s.last);
            // OD++ crosses 1,000 blocks/tick at Mach 58.31. Reuse the speed envelope for
            // scheduling so a valid step doesn't repeatedly reset chunk skipping. Packet checks are unchanged.
            double continuous = Math.max(1000.0, allowedMove(p, 1));
            if (d.lengthSqr() < continuous * continuous) s.vel = s.vel.scale(0.35).add(d.scale(0.65));
            else {
                s.resetCourse();
                s.warmupTicks = 60;
            }
        }
        s.last = pos;
        double speed = s.vel.length();
        ServerLevel level = p.serverLevel();

        // ---- chunk skipping (with hysteresis) ----
        double skipAlt = level.getMaxBuildHeight() + AeroConfig.SKIP_ALTITUDE_MARGIN.get();
        double skipSpeed = AeroConfig.SKIP_MIN_MACH.get() * FlightTier.MACH;
        // A descent must start streaming before it reaches the ceiling, even at high horizontal speed.
        double ceiling = level.getMaxBuildHeight() + 2;
        boolean approaching = pos.y + Math.min(0, s.vel.y * 50) <= ceiling;
        if (!AeroConfig.SKIP_ENABLED.get() || approaching) s.skipping = false;
        else if (!s.skipping) s.skipping = speed >= skipSpeed && pos.y >= skipAlt;
        else s.skipping = speed >= skipSpeed * 0.6 && pos.y >= skipAlt - 4;

        float mspt = (float) (level.getServer().getAverageTickTimeNanos() / 1_000_000.0);

        // ---- predictive look-ahead tickets ----
        // Keep the last productive course while the client is being paced by the stream.
        // A short stall at a chunk boundary must not turn off prefetching.
        if (s.warmupTicks > 0) s.warmupTicks--;
        if (speed > 0.45 && (s.vel.horizontalDistanceSqr() > 0.16 || s.vel.y < -0.45)) {
            s.course = s.vel.normalize();
            s.planningSpeed = Math.max(speed, s.planningSpeed * 0.95);
            s.coastTicks = 40;
            s.warmupTicks = 0;
        } else if (s.warmupTicks > 0 && pos.y < ceiling) {
            // Seed one short corridor at ignition. Do not follow every camera pan while hovering.
            if (s.course == Vec3.ZERO) s.course = p.getLookAngle();
            s.coastTicks = 1;
        } else if (s.coastTicks > 0) {
            s.coastTicks--;
        } else {
            s.planningSpeed = 0;
        }
        int tick = level.getServer().getTickCount();
        if (s.age % 20 == 0) s.recentTickets.long2IntEntrySet().removeIf(e -> tick - e.getIntValue() > 100);
        if (!s.skipping && AeroConfig.LOOKAHEAD_ENABLED.get() && s.coastTicks > 0)
            placeLookahead(p, s, level, tick, mspt);
        s.ticketsAlive = s.recentTickets.size();

        if (AeroConfig.DEBUG_LOG.get() && s.age % 40 == 0)
            com.sakura.aerodrive.AeroDrive.LOG.info("[AeroDrive/server] {} pos=({},{},{}) speed={} b/t skip={} tickets={} mspt={}",
                    p.getScoreboardName(), (int) pos.x, (int) pos.y, (int) pos.z, String.format("%.1f", speed), s.skipping,
                    s.ticketsAlive, String.format("%.1f", mspt));
        if (s.age % 10 == 0 || s.skipping != s.lastSentSkip) {
            s.lastSentSkip = s.skipping;
            PacketDistributor.sendToPlayer(p, new ServerStatusPayload(s.skipping, s.ticketsAlive, mspt));
        }
    }

    private static void placeLookahead(ServerPlayer p, State s, ServerLevel level, int tick, float mspt) {
        double soft = AeroConfig.MSPT_SOFT.get(), hard = AeroConfig.MSPT_HARD.get();
        int budget = AeroConfig.TICKET_BUDGET.get();
        if (mspt >= hard) return;
        if (mspt > soft) budget = (int) Math.floor(budget * (hard - mspt) / (hard - soft));
        if (budget <= 0) return;

        Vec3 dir = s.course;
        Vec3 pos = p.position();
        // Use a floor for planning, not actual movement. The cap also bounds work after a sharp turn.
        double horizon = Math.min(AeroConfig.LOOKAHEAD_MAX_BLOCKS.get(),
                Math.max(8.0, s.planningSpeed) * 20 * AeroConfig.LOOKAHEAD_SECONDS.get());
        if (s.warmupTicks > 0) horizon = Math.min(horizon, 256);
        // For a dive, start near the estimated crossing, not in the empty sky above it.
        double height = pos.y - (level.getMaxBuildHeight() + 64);
        if (height > 0) {
            if (dir.y >= -0.001) return;
            double entry = height / -dir.y;
            if (entry > horizon) return;
            pos = pos.add(dir.scale(entry));
            horizon -= entry;
        }
        final double entryY = pos.y;
        int quota = budget;
        var cache = level.getChunkSource();
        int[] placed = {0};
        FlightPath.walk(pos.x, pos.z, dir.x, dir.z, 0.40, horizon, (x, z, distance) -> {
            double y = entryY + dir.y * distance;
            if (y > level.getMaxBuildHeight() + 64.001 || y < level.getMinBuildHeight() - 64) return true;
            long key = ChunkPos.asLong(x, z);
            // Radius two promotes the eight neighbours to sendable status too. Reuse
            // their coverage rather than issuing nine tickets at each diagonal turn.
            for (int i = x - 1; i <= x + 1; i++) {
                for (int j = z - 1; j <= z + 1; j++) {
                    long near = ChunkPos.asLong(i, j);
                    if (s.recentTickets.containsKey(near) && tick - s.recentTickets.get(near) < 60) return true;
                }
            }
            // A loaded neighbour is not necessarily ticking or ready for the chunk sender.
            if (cache.chunkMap.getChunkToSend(key) != null) return true;
            ChunkPos cp = new ChunkPos(x, z);
            if (!level.getWorldBorder().isWithinBounds(cp)) return true;
            cache.addRegionTicket(LOOKAHEAD, cp, 2, cp);
            s.recentTickets.put(key, tick);
            return ++placed[0] < quota;
        });
    }

    /** Top speed (Mach) the flyer's state allows right now: tier, overdrive, or the OVERDRIVE++ ramp so far. */
    private static double stateMaxMach(ServerPlayer p, State s) {
        int tier = FlightTier.bestTier(p);
        if (s.overdrivePlus) {
            double c = OverdrivePlus.ceiling((p.server.getTickCount() - s.odPlusStart) / 20.0) + s.meteorBonus;
            double cap = AeroConfig.ODPP_MAX_MACH.get();
            return cap > 0 ? Math.min(c, cap) : c;
        }
        if (s.overdrive) return AeroConfig.OD_MAX_MACH.get();
        return FlightTier.of(Math.max(1, tier)).maxMach;
    }

    /**
     * Longest move (blocks) a flying player may make in one movement packet covering {@code ticks} ticks: the allowed
     * speed with a 25 % margin plus a few blocks for lag. Used to reject impossible moves from modified clients.
     */
    public static double allowedMove(ServerPlayer p, int ticks) {
        State s = STATES.get(p.getUUID());
        if (s == null || !s.active) return 10;
        return s.allowedMach * FlightTier.MACH * Math.max(1, ticks) * 1.25 + 10;
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        State old = STATES.remove(event.getEntity().getUUID());
        if (old != null && old.active && event.getEntity() instanceof ServerPlayer p) relay(p, FlightPose.OFF);
    }

    @SubscribeEvent
    public static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        State s = STATES.get(event.getEntity().getUUID());
        if (s != null) { s.resetCourse(); }
    }

    private ServerFlightManager() {}
}
