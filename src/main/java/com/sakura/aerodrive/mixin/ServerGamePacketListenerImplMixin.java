package com.sakura.aerodrive.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.sakura.aerodrive.common.NonBlockingChunks;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sakura.aerodrive.common.ServerFlightManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
    @Shadow public ServerPlayer player;

    /** "moved too quickly" is skipped for the singleplayer owner; extend that to propulsion flyers. */
    @ModifyExpressionValue(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;isSingleplayerOwner()Z"))
    private boolean aerodrive$allowFastMove(boolean original) {
        return original || ServerFlightManager.isFlying(player);
    }

    /** Don't kick propulsion flyers for "flying is not enabled". */
    @ModifyExpressionValue(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;isFlightAllowed()Z"))
    private boolean aerodrive$allowFlight(boolean original) {
        return original || ServerFlightManager.isFlying(player);
    }

    @Unique private int aerodrive$lastMoveTick;

    @org.spongepowered.asm.mixin.injection.Inject(method = "handleMovePlayer", cancellable = true,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"))
    private void aerodrive$validateAltitude(ServerboundMovePlayerPacket packet,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (!packet.hasPosition() || !ServerFlightManager.isFlying(player)) return;
        Vec3 target = new Vec3(packet.getX(player.getX()), packet.getY(player.getY()), packet.getZ(player.getZ()));
        if (!ServerFlightManager.acceptAltitudeMove(player, target)) {
            player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
            ci.cancel();
        }
    }

    /**
     * The server re-simulates every move with one swept collision box; at Mach 5 that box is ~85 blocks long.
     * <ul>
     *   <li>Singleplayer owner: the client already resolved collision in short sub-steps, so long hops are accepted
     *       as they are (cheap, and the integrated server trusts its own client anyway).</li>
     *   <li>Everyone else: a move longer than the flyer's allowed speed (tier / overdrive / OVERDRIVE++ ramp, +25 %)
     *       is refused - vanilla then puts the player back ("moved wrongly"). Accepted long moves are re-simulated in
     *       6-block sub-steps with real collision below the build limit, so a modified client cannot fly through
     *       walls; above the build limit there is nothing to hit and the position is taken directly.</li>
     * </ul>
     */
    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"))
    private void aerodrive$cheapMove(ServerPlayer self, MoverType type, Vec3 delta, Operation<Void> op) {
        if (!ServerFlightManager.isFlying(self)) { op.call(self, type, delta); return; }
        int now = self.server.getTickCount();
        int ticks = Math.max(1, Math.min(40, now - aerodrive$lastMoveTick));
        aerodrive$lastMoveTick = now;
        boolean owner = self.server.isSingleplayerOwner(self.getGameProfile());
        if (delta.lengthSqr() <= 64.0) { op.call(self, type, delta); return; }
        if (owner) {
            self.setPos(self.getX() + delta.x, self.getY() + delta.y, self.getZ() + delta.z);
            return;
        }
        double len = delta.length();
        if (len > ServerFlightManager.allowedMove(self, ticks)) return; // refused: vanilla rubber-bands the player
        double ceiling = self.level().getMaxBuildHeight() + 2;
        if (Math.min(self.getY(), self.getY() + delta.y) >= ceiling) {
            self.setPos(self.getX() + delta.x, self.getY() + delta.y, self.getZ() + delta.z);
            return;
        }
        int steps = (int) Math.ceil(len / 6.0);
        Vec3 step = delta.scale(1.0 / steps);
        for (int i = 0; i < steps; i++) {
            Vec3 before = self.position();
            op.call(self, type, step);
            if (self.position().subtract(before).lengthSqr() < step.lengthSqr() * 0.25) break; // blocked
        }
    }

    /** Both of these read the block at the player's feet, which would load/generate an unloaded chunk synchronously. */
    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;hasLandedInLiquid()Z"))
    private boolean aerodrive$liquid(ServerPlayer self, Operation<Boolean> op) {
        if (ServerFlightManager.isFlying(self) && self.touchingUnloadedChunk()) return false;
        return op.call(self);
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;onClimbable()Z"))
    private boolean aerodrive$climbable(ServerPlayer self, Operation<Boolean> op) {
        if (ServerFlightManager.isFlying(self) && self.touchingUnloadedChunk()) return false;
        return op.call(self);
    }

    /** Everything the move handler does for a flyer runs without synchronous chunk loads (see NonBlockingChunks). */
    @WrapMethod(method = "handleMovePlayer")
    private void aerodrive$nonBlockingMove(ServerboundMovePlayerPacket packet, Operation<Void> original) {
        boolean guard = player.server.isSameThread() && ServerFlightManager.isFlying(player);
        if (guard) NonBlockingChunks.enter();
        try {
            original.call(packet);
        } finally {
            if (guard) NonBlockingChunks.exit();
        }
    }

    @WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;checkMovementStatistics(DDD)V"))
    private void aerodrive$stats(ServerPlayer self, double dx, double dy, double dz, Operation<Void> op) {
        if (ServerFlightManager.isFlying(self) && self.touchingUnloadedChunk()) return;
        op.call(self, dx, dy, dz);
    }
}
