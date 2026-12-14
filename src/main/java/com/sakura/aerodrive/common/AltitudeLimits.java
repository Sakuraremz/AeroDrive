package com.sakura.aerodrive.common;

/** Independent curves are combined by taking their minimum at the current radar height. */
public record AltitudeLimits(boolean enabled, double low, double mid, int fullHeight) {
    public static boolean validServerValues(double low, double mid) {
        return low >= .1 && mid >= .2 && low <= mid && mid <= 20;
    }

    public double at(double radar) {
        if (!enabled) return Double.POSITIVE_INFINITY;
        if (radar < 0) return mid;
        double t = Math.clamp((radar - 16) / (fullHeight - 16.0), 0, 1);
        return low + (mid - low) * t;
    }
}
