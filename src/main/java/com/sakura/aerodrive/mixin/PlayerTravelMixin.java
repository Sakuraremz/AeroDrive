package com.sakura.aerodrive.mixin;

import com.sakura.aerodrive.client.ClientFlightController;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces vanilla movement with the propulsion flight model for the local player. */
@Mixin(Player.class)
public abstract class PlayerTravelMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void aerodrive$travel(Vec3 input, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer lp && ClientFlightController.INSTANCE.travel(lp)) ci.cancel();
    }
}
