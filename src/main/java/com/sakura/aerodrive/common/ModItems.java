package com.sakura.aerodrive.common;

import com.sakura.aerodrive.AeroDrive;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.List;

public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(AeroDrive.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, AeroDrive.MODID);

    public static final List<DeferredItem<PropulsionCoreItem>> CORES = new ArrayList<>();

    static {
        for (int i = 1; i <= 6; i++) {
            final int tier = i;
            Rarity rarity = tier >= 6 ? Rarity.EPIC : tier >= 4 ? Rarity.RARE : Rarity.UNCOMMON;
            CORES.add(ITEMS.register("propulsion_core_mk" + tier,
                    () -> new PropulsionCoreItem(tier, new Item.Properties().stacksTo(1).fireResistant().rarity(rarity))));
        }
    }

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.aerodrive"))
            .icon(() -> new ItemStack(CORES.get(5).get()))
            .displayItems((params, out) -> CORES.forEach(c -> out.accept(c.get())))
            .build());

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        TABS.register(bus);
    }

    private ModItems() {}
}
