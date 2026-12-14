package com.sakura.aerodrive.client.xaero;

import com.sakura.aerodrive.client.AeroClientConfig;
import com.sakura.aerodrive.client.ClientFlightController;
import com.sakura.aerodrive.client.Navigator;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.RightClickOption;
import xaero.map.mods.gui.Waypoint;

import java.util.ArrayList;

/**
 * Xaero's World Map integration: two entries in the map's right-click menu (on any spot, and on waypoints):
 * "navigate here" sets the {@link Navigator} target, "auto-cruise here" also closes the map and flies there.
 * Only loaded through the Xaero mixins, so nothing here runs without Xaero's World Map.
 */
public final class XaeroNav {
    /** Implemented by GuiMapMixin: the dimension and coordinate scale of the map that was right-clicked. */
    public interface MapClick {
        ResourceKey<Level> aerodrive$clickDim();
        double aerodrive$clickScale();
    }

    private static final Style STYLE = Style.EMPTY.withColor(0xFF8FC8);

    public static void addMapOptions(ArrayList<RightClickOption> list, IRightClickableElement map, int x, int y, int z) {
        if (list == null || !AeroClientConfig.NAV_XAERO.get()) return;
        // Xaero reports a y outside the world when the height there isn't known
        double ty = y > -2048 && y < 4096 && y != 32767 ? y : Double.NaN;
        String label = String.format("%d, %d", x, z);
        add(list, map, label, x + 0.5, ty, z + 0.5);
    }

    public static void addWaypointOptions(ArrayList<RightClickOption> list, IRightClickableElement target, Waypoint wp) {
        if (list == null || wp == null || !AeroClientConfig.NAV_XAERO.get()) return;
        add(list, target, wp.getName(), wp.getRenderX(), wp.getY(), wp.getRenderZ());
    }

    private static void add(ArrayList<RightClickOption> list, IRightClickableElement target, String label, double x, double y, double z) {
        int n = list.size();
        list.add(new RightClickOption("gui.aerodrive.xaero_nav", STYLE, n, target) {
            @Override public void onAction(Screen screen) { go(target, label, x, y, z, false); }
        });
        list.add(new RightClickOption("gui.aerodrive.xaero_cruise", STYLE, n + 1, target) {
            @Override public void onAction(Screen screen) { go(target, label, x, y, z, true); }
        });
    }

    private static void go(IRightClickableElement target, String label, double x, double y, double z, boolean cruise) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        // a spot on another dimension's map (e.g. the Nether map while in the Overworld): convert the coordinates
        double scaleFrom = target instanceof MapClick m && m.aerodrive$clickScale() > 0 ? m.aerodrive$clickScale() : 1;
        double scaleTo = mc.level.dimensionType().coordinateScale();
        double k = scaleFrom / scaleTo;
        boolean sameDim = !(target instanceof MapClick m) || m.aerodrive$clickDim() == null || m.aerodrive$clickDim() == mc.level.dimension();
        Navigator.set(label, x * k, sameDim ? y : Double.NaN, z * k, mc.level.dimension());
        ClientFlightController.log(String.format("NAV from Xaero map: '%s' (%.0f, %.0f) scale %.3f -> %.3f cruise=%s", label, x, z, scaleFrom, scaleTo, cruise));
        if (cruise) {
            mc.setScreen(null);
            Navigator.startCruise(mc.player);
        }
    }

    private XaeroNav() {}
}
