package com.sakura.aerodrive.common;

import com.sakura.aerodrive.AeroDrive;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Sound events. Registered on both sides (the registry is shared); only ever played on the client. */
public final class AeroSounds {
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, AeroDrive.MODID);

    public static final DeferredHolder<SoundEvent, SoundEvent> ENGINE_HUM = reg("engine_hum");
    public static final DeferredHolder<SoundEvent, SoundEvent> ENGINE_WHINE = reg("engine_whine");
    public static final DeferredHolder<SoundEvent, SoundEvent> JET_ROAR = reg("jet_roar");
    public static final DeferredHolder<SoundEvent, SoundEvent> WIND = reg("wind");
    public static final DeferredHolder<SoundEvent, SoundEvent> OVERDRIVE_LOOP = reg("overdrive_loop");
    public static final DeferredHolder<SoundEvent, SoundEvent> SONIC_BOOM = reg("sonic_boom");
    public static final DeferredHolder<SoundEvent, SoundEvent> SONIC_BOOM_FAR = reg("sonic_boom_far");
    public static final DeferredHolder<SoundEvent, SoundEvent> ENGINE_START = reg("engine_start");
    public static final DeferredHolder<SoundEvent, SoundEvent> ENGINE_STOP = reg("engine_stop");
    public static final DeferredHolder<SoundEvent, SoundEvent> OVERDRIVE_ENGAGE = reg("overdrive_engage");
    public static final DeferredHolder<SoundEvent, SoundEvent> METEOR_CHARGE = reg("meteor_charge");
    public static final DeferredHolder<SoundEvent, SoundEvent> METEOR_RELEASE = reg("meteor_release");
    public static final DeferredHolder<SoundEvent, SoundEvent> METEOR_LOOP = reg("meteor_loop");
    public static final DeferredHolder<SoundEvent, SoundEvent> FLYBY = reg("flyby");
    public static final DeferredHolder<SoundEvent, SoundEvent> FLYBY_FAST = reg("flyby_fast");
    public static final DeferredHolder<SoundEvent, SoundEvent> FLYBY_SUPERSONIC = reg("flyby_supersonic");
    public static final DeferredHolder<SoundEvent, SoundEvent> REMOTE_JET = reg("remote_jet");
    public static final DeferredHolder<SoundEvent, SoundEvent> REMOTE_JET_FAR = reg("remote_jet_far");
    public static final DeferredHolder<SoundEvent, SoundEvent> HUD_BOOT = reg("hud_boot");
    public static final DeferredHolder<SoundEvent, SoundEvent> HUD_BEEP = reg("hud_beep");
    public static final DeferredHolder<SoundEvent, SoundEvent> WARNING = reg("warning");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT = reg("impact");

    private static DeferredHolder<SoundEvent, SoundEvent> reg(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(AeroDrive.id(name)));
    }

    public static void register(IEventBus modBus) { SOUNDS.register(modBus); }

    private AeroSounds() {}
}
