package com.sakura.aerodrive.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sakura.aerodrive.client.FlightRender;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lay the body along the flight attitude (pitch / yaw / roll) instead of standing upright. */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {
    @Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V",
            at = @At("HEAD"), cancellable = true)
    private void aerodrive$flightPose(AbstractClientPlayer player, PoseStack ps, float bob, float yBodyRot, float partialTick,
                                      float scale, CallbackInfo ci) {
        if (FlightRender.setupRotations(player, ps, partialTick)) ci.cancel();
    }
}
