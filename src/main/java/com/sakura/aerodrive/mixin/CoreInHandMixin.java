package com.sakura.aerodrive.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sakura.aerodrive.client.RemoteFlights;
import com.sakura.aerodrive.common.PropulsionCoreItem;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The core is seated in the pack once the wings deploy. Keep normal hand rendering for all other items. */
@Mixin(ItemInHandLayer.class)
public abstract class CoreInHandMixin {
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void aerodrive$stowCore(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                      HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light, CallbackInfo ci) {
        if (!(entity instanceof AbstractClientPlayer) || !(stack.getItem() instanceof PropulsionCoreItem)) return;
        var view = RemoteFlights.view(entity);
        if (view != null && view.active && view.blend > .55f) ci.cancel();
    }
}
