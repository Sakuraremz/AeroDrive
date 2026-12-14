package com.sakura.aerodrive.mixin.xaero;

import com.sakura.aerodrive.client.xaero.XaeroNav;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;
import xaero.map.mods.gui.Waypoint;

import java.util.ArrayList;

/** Xaero's World Map: right-clicking a waypoint (they come from Xaero's Minimap) offers the same nav options. */
@Pseudo
@Mixin(targets = "xaero.map.mods.gui.WaypointReader", remap = false)
public abstract class WaypointReaderMixin {
    @Inject(method = "getRightClickOptions(Lxaero/map/mods/gui/Waypoint;Lxaero/map/gui/IRightClickableElement;)Ljava/util/ArrayList;",
            at = @At("RETURN"), require = 0)
    private void aerodrive$navOptions(Waypoint wp, IRightClickableElement target, CallbackInfoReturnable<ArrayList<RightClickOption>> cir) {
        XaeroNav.addWaypointOptions(cir.getReturnValue(), target, wp);
    }
}
