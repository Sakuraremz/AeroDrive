package xaero.map.gui.dropdown.rightclick;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Style;
import xaero.map.gui.IRightClickableElement;

/** Compile-only stub of Xaero's World Map API (signatures from xaeroworldmap 1.47.0); never packaged. */
public abstract class RightClickOption {
    protected final String name;
    protected final Style style;
    protected int index;
    protected boolean active;
    protected IRightClickableElement target;
    protected Object[] nameFormatArgs;

    public RightClickOption(String name, Style style, int index, IRightClickableElement target) {
        throw new UnsupportedOperationException("stub");
    }

    public RightClickOption(String name, int index, IRightClickableElement target) {
        throw new UnsupportedOperationException("stub");
    }

    public abstract void onAction(Screen screen);

    public RightClickOption setNameFormatArgs(Object... args) { throw new UnsupportedOperationException("stub"); }
}
