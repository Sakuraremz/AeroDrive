package com.sakura.aerodrive.mixin;

import com.sakura.aerodrive.common.FlightState;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the engine is on the player stays in the standing pose: Shift (sink in hover) must not crouch,
 * which would change the hitbox and eye height every time it is pressed and make the flyer twitch.
 */
@Mixin(Player.class)
public abstract class PlayerPoseMixin {
    @Inject(method = "updatePlayerPose", at = @At("HEAD"), cancellable = true)
    private void aerodrive$flightPose(CallbackInfo ci) {
        Player self = (Player) (Object) this;
        if (FlightState.isFlying(self)) {
            if (self.getPose() != Pose.STANDING) self.setPose(Pose.STANDING);
            ci.cancel();
        }
    }
}
