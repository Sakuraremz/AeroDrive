package com.sakura.aerodrive.mixin;

import com.sakura.aerodrive.common.ServerFlightManager;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Chunk skipping: a hypersonic flyer above the build limit is treated like a spectator with
 * spectatorsGenerateChunks=false, i.e. it holds no chunk tickets. ChunkMap#move already handles the
 * transition in and out of this state, re-adding the player's tickets when it slows down / descends.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
    @Inject(method = "skipPlayer", at = @At("HEAD"), cancellable = true)
    private void aerodrive$skipPlayer(ServerPlayer player, CallbackInfoReturnable<Boolean> cir) {
        if (ServerFlightManager.isSkipping(player)) cir.setReturnValue(true);
    }
}
