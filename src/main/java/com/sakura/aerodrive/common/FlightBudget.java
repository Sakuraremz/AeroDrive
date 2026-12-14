package com.sakura.aerodrive.common;

/** Per flyer, in blocks. Bursts share credit across packets; a dive may coast down at the air-brake rate. */
final class FlightBudget {
    private int tick = Integer.MIN_VALUE;
    private long nanos;
    private double credit, envelope;
    private boolean free;

    boolean accept(int now, long time, double distance, double cap, double tier) {
        if (!Double.isFinite(distance)) return false;
        boolean first = tick == Integer.MIN_VALUE;
        boolean newTick = first || tick != now;
        double dt = first ? 1 : Math.clamp(Math.max(now - tick, (time - nanos) / 5e7), 0, 5);
        if (!Double.isFinite(cap)) {
            // Carry only measured entry speed into the descent, not the entire unlocked top speed.
            envelope = Math.min(tier, Math.max(distance, envelope * (newTick ? .94 : 1)));
            free = true;
            credit = 0;
            tick = now;
            nanos = time;
            return true;
        }
        double speed = Math.min(tier, cap);
        if (newTick || free) {
            envelope = Math.max(speed, envelope * .94);
            double rate = envelope + .005;
            credit = Math.min(5 * rate, credit + rate * (first ? 3 : free ? Math.max(2, dt) : dt));
            free = false;
            tick = now;
            nanos = time;
        }
        if (distance > credit + 1e-5) return false;
        credit -= distance;
        return true;
    }
}
