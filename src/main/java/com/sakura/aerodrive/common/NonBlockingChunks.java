package com.sakura.aerodrive.common;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Scope in which the server thread must not load or generate chunks synchronously on behalf of a propulsion flyer.
 * Vanilla reads blocks under a moving player in many places (liquids, ladders, statistics, suffocation, ...); each
 * of those would otherwise stall the server while terrain generates. Inside the scope an unloaded chunk reads as
 * empty air instead.
 */
public final class NonBlockingChunks {
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);


    public static void enter() { DEPTH.get()[0]++; }
    public static void exit() { DEPTH.get()[0]--; }
    public static boolean active() { return DEPTH.get()[0] > 0; }

    public static LevelChunk empty(ServerLevel level, int x, int z) {
        Holder<Biome> plains = level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS);
        return new EmptyLevelChunk(level, new ChunkPos(x, z), plains);
    }

    private NonBlockingChunks() {}
}
