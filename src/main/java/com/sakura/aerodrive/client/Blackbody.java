package com.sakura.aerodrive.client;

/**
 * Colour and brightness of a black body by temperature, for glowing exhaust.
 * <p>
 * Colour: Planck's law {@code B(λ,T) = 2hc² / λ⁵ / (exp(hc / λkT) − 1)} integrated against the CIE 1931 2° colour
 * matching functions (multi-lobe Gaussian fit of Wyman, Sloan and Shirley, JCGT 2013) to XYZ, then XYZ → linear sRGB
 * (D65), normalised so the brightest channel is 1. Brightness: Stefan–Boltzmann, radiant exitance ∝ T⁴.
 * The table covers 600 K – 16 000 K in 50 K steps and is built once.
 */
final class Blackbody {
    private static final int T_MIN = 600, T_MAX = 16000, STEP = 50;
    private static final float[] R, G, B;

    static {
        int n = (T_MAX - T_MIN) / STEP + 1;
        R = new float[n];
        G = new float[n];
        B = new float[n];
        final double h = 6.62607015e-34, c = 2.99792458e8, k = 1.380649e-23;
        for (int i = 0; i < n; i++) {
            double t = T_MIN + i * STEP, x = 0, y = 0, z = 0;
            for (int nm = 380; nm <= 780; nm += 5) {
                double l = nm * 1e-9;
                double planck = 2 * h * c * c / Math.pow(l, 5) / (Math.exp(h * c / (l * k * t)) - 1);
                x += planck * xBar(nm);
                y += planck * yBar(nm);
                z += planck * zBar(nm);
            }
            double r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z;
            double g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z;
            double b = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z;
            r = Math.max(0, r); g = Math.max(0, g); b = Math.max(0, b);
            double m = Math.max(r, Math.max(g, b));
            R[i] = (float) (r / m); G[i] = (float) (g / m); B[i] = (float) (b / m);
        }
    }

    private static double lobe(double nm, double mu, double s1, double s2) {
        double t = (nm - mu) / (nm < mu ? s1 : s2);
        return Math.exp(-0.5 * t * t);
    }

    private static double xBar(double nm) {
        return 1.056 * lobe(nm, 599.8, 37.9, 31.0) + 0.362 * lobe(nm, 442.0, 16.0, 26.7) - 0.065 * lobe(nm, 501.1, 20.4, 26.2);
    }

    private static double yBar(double nm) {
        return 0.821 * lobe(nm, 568.8, 46.9, 40.5) + 0.286 * lobe(nm, 530.9, 16.3, 31.1);
    }

    private static double zBar(double nm) {
        return 1.217 * lobe(nm, 437.0, 11.8, 36.0) + 0.681 * lobe(nm, 459.0, 26.0, 13.8);
    }

    /** Linear sRGB of a black body at {@code kelvin}, brightest channel = 1, packed 0xRRGGBB. */
    static int rgb(float kelvin) {
        float f = (Math.max(T_MIN, Math.min(T_MAX, kelvin)) - T_MIN) / STEP;
        int i = Math.min((int) f, R.length - 2);
        float t = f - i;
        int r = Math.round(255 * (R[i] + (R[i + 1] - R[i]) * t));
        int g = Math.round(255 * (G[i] + (G[i + 1] - G[i]) * t));
        int b = Math.round(255 * (B[i] + (B[i + 1] - B[i]) * t));
        return (r << 16) | (g << 8) | b;
    }

    /** Radiant exitance relative to a black body at {@code ref} kelvin (Stefan–Boltzmann, T⁴). */
    static float exitance(float kelvin, float ref) {
        float q = kelvin / ref;
        return q * q * q * q;
    }

    private Blackbody() {}
}
