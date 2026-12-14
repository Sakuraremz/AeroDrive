package com.sakura.aerodrive;

import com.mojang.logging.LogUtils;
import com.sakura.aerodrive.common.AeroConfig;
import com.sakura.aerodrive.common.ModItems;
import com.sakura.aerodrive.common.ServerFlightManager;
import com.sakura.aerodrive.net.AeroNetwork;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(AeroDrive.MODID)
public final class AeroDrive {
    public static final String MODID = "aerodrive";
    public static final Logger LOG = LogUtils.getLogger();

    public AeroDrive(IEventBus modBus, ModContainer container) {
        ModItems.register(modBus);
        com.sakura.aerodrive.common.AeroSounds.register(modBus);
        modBus.addListener(AeroNetwork::register);
        container.registerConfig(ModConfig.Type.COMMON, AeroConfig.SPEC);
        NeoForge.EVENT_BUS.register(ServerFlightManager.class);
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MODID, path);
    }
}
