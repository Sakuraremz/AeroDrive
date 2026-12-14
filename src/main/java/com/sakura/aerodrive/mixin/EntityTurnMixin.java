package com.sakura.aerodrive.mixin;

import com.sakura.aerodrive.client.ClientFlightController;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Mouse look goes into the flight quaternion instead of yaw/pitch while the engine is on. */
@Mixin(Entity.class)
public abstract class EntityTurnMixin {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void aerodrive$turn(double yRot, double xRot, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer lp && ClientFlightController.INSTANCE.onMouseTurn(lp, yRot, xRot)) ci.cancel();
    }
}
