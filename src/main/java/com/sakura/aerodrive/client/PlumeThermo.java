package com.sakura.aerodrive.client;

/**
 * Gas temperature along the exhaust plume, from textbook compressible-flow relations (γ = 1.3, hot plasma exhaust):
 * <ol>
 *   <li>stagnation temperature T₀ in the core: rises with throttle, more in OD and OD++;</li>
 *   <li>nozzle exit, isentropic expansion to the exit Mach number Mₑ: Tₑ = T₀ / (1 + (γ−1)/2 · Mₑ²);</li>
 *   <li>shock diamonds: cell spacing from Prandtl–Pack, L = 1.306 · D · √(Mₑ² − 1); behind each Mach disk the gas is
 *       reheated by the normal-shock temperature ratio
 *       T₂/T₁ = [2γM² − (γ−1)] · [(γ−1)M² + 2] / ((γ+1)² M²), weaker in every following cell;</li>
 *   <li>mixing with the ambient air: the excess temperature decays as exp(−x / Lₘ), Lₘ growing with throttle.</li>
 * </ol>
 * All lengths are in blocks; x is the distance from the nozzle exit.
 */
final class PlumeThermo {
    static final float GAMMA = 1.3f, AMBIENT = 288f;
    /** nozzle exit diameter (blocks) of the propulsion pack */
    static final float D = 0.22f;

    final float t0, te, exitMach, cell, mixLength, shockRatio;

    PlumeThermo(float throttle, boolean overdrive, boolean overdrivePlus) {
        t0 = 4000 + 4200 * throttle + (overdrive ? 3000 : 0) + (overdrivePlus ? 4500 : 0);
        exitMach = 1.6f + 0.8f * throttle + (overdrive ? 0.4f : 0);
        te = t0 / (1 + (GAMMA - 1) / 2 * exitMach * exitMach);
        cell = (float) (1.306 * D * Math.sqrt(Math.max(0.05, exitMach * exitMach - 1)));
        mixLength = D * (6f + 7f * throttle + (overdrive ? 3f : 0));
        float m2 = exitMach * exitMach;
        shockRatio = ((2 * GAMMA * m2 - (GAMMA - 1)) * ((GAMMA - 1) * m2 + 2)) / ((GAMMA + 1) * (GAMMA + 1) * m2);
    }

    /** Core gas temperature (K) at {@code x} blocks behind the nozzle exit. */
    float core(float x) {
        float reheat = 0;
        for (int k = 0; k < 5; k++) {
            float d = (x - (k + 0.65f) * cell) / (0.2f * cell);
            reheat += (shockRatio - 1) * (float) Math.exp(-0.6 * k) * (float) Math.exp(-0.5 * d * d);
        }
        float excess = (te - AMBIENT) * (float) Math.exp(-x / mixLength);
        return AMBIENT + excess * (1 + reheat);
    }

    /** The mixing layer around the core is cooler: entrained air at the edge of the jet. */
    float edge(float x) {
        return AMBIENT + (core(x) - AMBIENT) * 0.62f;
    }

    /** Hottest temperature in the plume (the first Mach disk), for normalising brightness. */
    float peak() {
        return core(0.65f * cell);
    }
}
