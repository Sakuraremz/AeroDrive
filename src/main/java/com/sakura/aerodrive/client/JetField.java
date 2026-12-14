package com.sakura.aerodrive.client;

import com.sakura.aerodrive.AeroDrive;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

import java.io.DataInputStream;
import java.io.IOException;

/** Periodic density samples in nozzle space, baked by tools/bake_jets.py. */
final class JetField {
    static final int FRAMES = 48, SECTIONS = 64, STRIDE = SECTIONS * 4 * 4;
    private static float[] samples;
    private static boolean failed;

    static void invalidate() {
        samples = null;
        failed = false;
    }

    static float[] load() {
        if (samples != null || failed) return samples;
        try (var in = new DataInputStream(Minecraft.getInstance().getResourceManager()
                .open(AeroDrive.id("models/entity/jet_field.bin")))) {
            if (in.readInt() != 0x4a455431 || in.readUnsignedShort() != FRAMES || in.readUnsignedShort() != SECTIONS)
                throw new IOException("Unexpected jet field dimensions");
            float[] data = new float[STRIDE * FRAMES];
            for (int i = 0; i < data.length; i++) {
                float x = in.readFloat();
                if (!Float.isFinite(x) || Math.abs(x) > 2) throw new IOException("Bad jet particle");
                data[i] = x;
            }
            return samples = data;
        } catch (IOException ex) {
            failed = true;
            AeroDrive.LOG.warn("Jet field unavailable, using nozzle glow", ex);
            return null;
        }
    }

    static float sample(float[] src, int offset, int next, float fraction) {
        return Mth.lerp(fraction, src[offset], src[next]);
    }

    private JetField() {}
}
