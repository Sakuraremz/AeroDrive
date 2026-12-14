package com.sakura.aerodrive.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.sakura.aerodrive.common.NonBlockingChunks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sakura.aerodrive.common.ServerFlightManager;
import net.minecraft.advancements.critereon.PlayerTrigger;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Vanilla runs the full player tick even in unloaded chunks unless the player is a spectator. That tick reads
 * blocks around the player (suffocation, fluids, ...) and so forces synchronous chunk generation on the server
 * thread; a hypersonic flyer outruns world generation and would stall the server. Propulsion flyers get the
 * spectator rule instead.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    @ModifyExpressionValue(method = "doTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
    private boolean aerodrive$tickLikeSpectator(boolean original) {
        return original || ServerFlightManager.isFlying((ServerPlayer) (Object) this);
    }

    /** The once-a-second location advancement check can generate structures/biomes on the spot. */
    @WrapOperation(method = "doTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/advancements/critereon/PlayerTrigger;trigger(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void aerodrive$skipLocationScan(PlayerTrigger trigger, ServerPlayer self, Operation<Void> op) {
        if (ServerFlightManager.isFlying(self) && self.touchingUnloadedChunk()) return;
        op.call(trigger, self);
    }

    @WrapMethod(method = "doTick")
    private void aerodrive$nonBlockingTick(Operation<Void> original) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        boolean guard = ServerFlightManager.isFlying(self);
        if (guard) NonBlockingChunks.enter();
        try {
            original.call();
        } finally {
            if (guard) NonBlockingChunks.exit();
        }
    }
}
