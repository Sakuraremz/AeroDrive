package com.sakura.aerodrive.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Locale;

final class FlightScreen extends Screen {
    private final Screen parent;
    private AeroClientConfig.Marker style = AeroClientConfig.MARKER.get();
    private int range = AeroClientConfig.RANGE.get();
    private EditBox low, mid, serverLow, serverMid;
    private boolean editing, enabled;
    private com.sakura.aerodrive.common.AltitudeLimits initial;
    private Button save;
    private int top;

    private static Component text(String id, Object... args) {
        return Component.translatable("screen.aerodrive." + id, args);
    }

    FlightScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
        initial = FlightSettings.server;
        enabled = initial != null && initial.enabled();
    }

    private EditBox field(int x, String id, String value) {
        EditBox box = new EditBox(font, x, top + 35, 139, 19, text(id));
        box.setMaxLength(5);
        box.setFilter(s -> s.matches("[0-9]{0,2}(\\.[0-9]{0,2})?"));
        box.setValue(value);
        return addRenderableWidget(box);
    }

    private Component marker() {
        return text("style", text(style.name().toLowerCase(Locale.ROOT)));
    }

    @Override protected void init() {
        int x = width / 2 - 150;
        top = Math.max(4, (height - 190) / 2);
        if (editing && initial != null) {
            serverLow = field(x + 3, "low", serverLow == null ? number(initial.low()) : serverLow.getValue());
            serverMid = field(x + 158, "mid", serverMid == null ? number(initial.mid()) : serverMid.getValue());
            addRenderableWidget(Button.builder(toggleLabel(), b -> {
                enabled = !enabled;
                b.setMessage(toggleLabel());
            }).bounds(x, top + 95, 300, 20).build());
        } else {
            low = field(x + 3, "low", low == null ? number(AeroClientConfig.LOW.get()) : low.getValue());
            mid = field(x + 158, "mid", mid == null ? number(AeroClientConfig.MID.get()) : mid.getValue());
            addRenderableWidget(Button.builder(marker(), b -> {
                var styles = AeroClientConfig.Marker.values();
                style = styles[(style.ordinal() + 1) % styles.length];
                b.setMessage(marker());
            }).bounds(x, top + 95, 146, 20).build());
            addRenderableWidget(new AbstractSliderButton(x + 154, top + 95, 146, 20, text("range", range), (range - 16) / 496.0) {
                protected void updateMessage() { setMessage(text("range", range)); }
                protected void applyValue() { range = 16 + (int) Math.round(value * 496); }
            });
        }
        if (FlightSettings.canEdit()) {
            addRenderableWidget(Button.builder(text(editing ? "personal" : "manage"), b -> {
                editing = !editing;
                rebuildWidgets();
            }).bounds(x, top + 136, 300, 20).build());
        }
        addRenderableWidget(Button.builder(text("reset"), b -> {
            if (editing) {
                serverLow.setValue("0.60");
                serverMid.setValue("1.50");
                enabled = true;
                rebuildWidgets();
                return;
            }
            low.setValue("0");
            mid.setValue("0");
            style = AeroClientConfig.Marker.BOX;
            range = 192;
            rebuildWidgets();
        }).bounds(x, top + 164, 96, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose())
                .bounds(x + 102, top + 164, 96, 20).build());
        save = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> {
            if (!ready()) return;
            if (serverLow != null && FlightSettings.canEdit() &&
                    (enabled != initial.enabled() || read(serverLow) != initial.low() || read(serverMid) != initial.mid())) {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                        new com.sakura.aerodrive.net.SetLimitsPayload(enabled, read(serverLow), read(serverMid)));
            }
            AeroClientConfig.LOW.set(read(low));
            AeroClientConfig.MID.set(read(mid));
            AeroClientConfig.MARKER.set(style);
            AeroClientConfig.RANGE.set(range);
            AeroClientConfig.SPEC.save();
            onClose();
        }).bounds(x + 204, top + 164, 96, 20).build());
    }

    private Component toggleLabel() { return text(enabled ? "limited" : "unlimited"); }

    private boolean serverValid() {
        return serverLow == null || com.sakura.aerodrive.common.AltitudeLimits.validServerValues(read(serverLow), read(serverMid));
    }

    private boolean ready() { return valid(low) && valid(mid) && serverValid(); }

    private static String number(double d) { return String.format(Locale.ROOT, "%.2f", d); }
    private static double read(EditBox box) {
        try { return Double.parseDouble(box.getValue()); }
        catch (NumberFormatException ignored) { return -1; }
    }
    private static boolean valid(EditBox box) {
        double d = read(box);
        return d == 0 || (d >= .1 && d <= 20);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float pt) {
        save.active = ready();
        super.render(g, mx, my, pt);
        int cx = width / 2;
        g.drawCenteredString(font, editing ? text("manage") : title, cx, top, 0x84ffbd);
        g.drawString(font, text("low"), cx - 148, top + 20, 0xffffff);
        g.drawString(font, text("mid"), cx + 7, top + 20, 0xffffff);
        g.drawCenteredString(font, text(editing || !serverValid() ? "bounds" : "hint"), cx, top + 60, save.active ? 0xb9cddd : 0xff967c);
        var limit = FlightSettings.server;
        if (limit != null && limit.enabled())
            g.drawCenteredString(font, text("server", number(limit.low()), number(limit.mid()), limit.fullHeight()), cx, top+75, 0xffd079);
        else if (limit != null) g.drawCenteredString(font, text("unlimited"), cx, top+75, 0xffd079);
        else g.drawCenteredString(font, text("curve", com.sakura.aerodrive.common.AeroConfig.LOW_ALT_FULL_HEIGHT.get()), cx, top+75, 0x84ffbd);
        if (editing) g.drawCenteredString(font, text("apply"), cx, top+121, 0x84ffbd);
        else {
            g.drawCenteredString(font, text("lock", AeroDriveClient.KEY_LOCK.getTranslatedKeyMessage()), cx, top+121, 0x84ffbd);
            if (!FlightSettings.canEdit()) g.drawCenteredString(font, text("view"), cx, top+140, 0xb9cddd);
        }
    }

    @Override public void onClose() { minecraft.setScreen(parent); }
}
