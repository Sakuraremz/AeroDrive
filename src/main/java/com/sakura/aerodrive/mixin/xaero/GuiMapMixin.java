package com.sakura.aerodrive.mixin.xaero;

import com.sakura.aerodrive.client.xaero.XaeroNav;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

import java.util.ArrayList;

/** Xaero's World Map: right-clicking a spot on the map offers "AeroDrive: navigate here" / "auto-cruise here". */
@Pseudo
@Mixin(targets = "xaero.map.gui.GuiMap", remap = false)
public abstract class GuiMapMixin implements XaeroNav.MapClick {
    @Shadow private int rightClickX;
    @Shadow private int rightClickY;
    @Shadow private int rightClickZ;
    @Shadow private ResourceKey<Level> rightClickDim;
    @Shadow private double rightClickCoordinateScale;

    @Inject(method = "getRightClickOptions", at = @At("RETURN"), require = 0)
    private void aerodrive$navOptions(CallbackInfoReturnable<ArrayList<RightClickOption>> cir) {
        XaeroNav.addMapOptions(cir.getReturnValue(), (IRightClickableElement) this, rightClickX, rightClickY, rightClickZ);
    }

    @Override public ResourceKey<Level> aerodrive$clickDim() { return rightClickDim; }
    @Override public double aerodrive$clickScale() { return rightClickCoordinateScale; }
}
