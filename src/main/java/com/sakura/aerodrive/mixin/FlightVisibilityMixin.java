package com.sakura.aerodrive.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sakura.aerodrive.client.ClientFlightController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The player's model is independent of terrain mesh compilation. Only affect the entity render loop. */
@Mixin(LevelRenderer.class)
public abstract class FlightVisibilityMixin {
    // The dispatcher uses the tick-end distance. In OD++ the pilot can be a thousand blocks
    // ahead of the interpolated camera. Keep the usual first-person, spectator and pose checks below.
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"))
    private boolean aerodrive$checkPilot(EntityRenderDispatcher dispatcher, Entity entity, Frustum frustum,
                                         double x, double y, double z, Operation<Boolean> original) {
        Minecraft mc = Minecraft.getInstance();
        if (entity == mc.player && mc.getCameraEntity() == entity && !mc.options.getCameraType().isFirstPerson()
                && ClientFlightController.INSTANCE.active) return true;
        return original.call(dispatcher, entity, frustum, x, y, z);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiled(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean aerodrive$showPilot(LevelRenderer renderer, BlockPos pos, Operation<Boolean> original) {
        var player = Minecraft.getInstance().player;
        // The loop passes entity.blockPosition() directly. Identity limits the exception to the local pilot.
        if (player != null && player.blockPosition() == pos && ClientFlightController.INSTANCE.active) return true;
        return original.call(renderer, pos);
    }
}
