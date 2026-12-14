package com.sakura.aerodrive.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sakura.aerodrive.common.ServerFlightManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * NeoForge patches Entity#setPosRaw to load the chunk under the new position ("ensure target chunk is loaded").
 * On the server that is a blocking load + world generation on the main thread. A hypersonic flyer enters a new
 * chunk every tick, so this one call turned every flight into synchronous terrain generation along the whole path
 * (40-second ticks in testing). Propulsion flyers skip it; their chunks are scheduled by ServerFlightManager.
 */
@Mixin(Entity.class)
public abstract class EntityChunkLoadMixin {
    @WrapOperation(method = "setPosRaw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getChunk(II)Lnet/minecraft/world/level/chunk/LevelChunk;"))
    private LevelChunk aerodrive$noForcedLoad(Level level, int x, int z, Operation<LevelChunk> op) {
        if ((Object) this instanceof ServerPlayer sp && ServerFlightManager.isFlying(sp)) return null;
        return op.call(level, x, z);
    }
}
