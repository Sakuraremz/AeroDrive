package xaero.map.gui;

import java.util.ArrayList;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

/** Compile-only stub of Xaero's World Map API (signatures from xaeroworldmap 1.47.0); never packaged. */
public interface IRightClickableElement {
    ArrayList<RightClickOption> getRightClickOptions();
    boolean isRightClickValid();
    default int getRightClickTitleBackgroundColor() { return 0; }
}
