package com.sakura.aerodrive.common;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

public class PropulsionCoreItem extends Item {
    public final int tier;

    public PropulsionCoreItem(int tier, Properties props) {
        super(props);
        this.tier = tier;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return tier >= 6;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
        FlightTier t = FlightTier.of(tier);
        lines.add(Component.translatable("tooltip.aerodrive.max_speed", String.format("%.1f", t.maxMach),
                String.format("%,d", Math.round(t.maxMach * 343 * 3.6))).withStyle(ChatFormatting.AQUA));
        if (tier >= 6) lines.add(Component.translatable("tooltip.aerodrive.od").withStyle(ChatFormatting.GOLD));
        lines.add(Component.translatable("tooltip.aerodrive.usage").withStyle(ChatFormatting.GRAY));
    }
}
