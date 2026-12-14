package com.sakura.aerodrive.common;

import java.util.Random;

/** Standalone regression tests for the shared client sweep and server lookahead. */
public final class FlightPathTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Flight path regression");
    }

    public static void main(String[] args) {
        check(AltitudeLimits.validServerValues(.1, .2));
        check(AltitudeLimits.validServerValues(20, 20));
        check(!AltitudeLimits.validServerValues(.1, .15));
        check(!AltitudeLimits.validServerValues(.6, .4));
        check(!AltitudeLimits.validServerValues(.6, Double.NaN));
        check(!AltitudeLimits.validServerValues(Double.POSITIVE_INFINITY, 20));
        check(!AltitudeLimits.validServerValues(-1, 20));
        check(!AltitudeLimits.validServerValues(.1, 20.01));
        AltitudeLimits limits = new AltitudeLimits(true, .25, 1.25, 128);
        check(limits.at(0) == .25 && limits.at(16) == .25 && limits.at(72) == .75);
        check(limits.at(128) == 1.25 && limits.at(-1) == 1.25);
        check(Double.isInfinite(new AltitudeLimits(false, .25, 1.25, 128).at(30)));
        FlightBudget budget = new FlightBudget();
        for (int t = 0; t < 40; t++) check(budget.accept(t, t * 50000000L, 4, 4, 86));
        check(!budget.accept(39, 1950000000L, 30, 4, 86));
        int accepted = 0;
        while (accepted < 25 && budget.accept(39, 1950000000L, 1, 4, 86)) accepted++;
        check(accepted < 10);
        check(!budget.accept(39, 1950000000L, Double.NaN, 4, 86));
        check(budget.accept(40, 2000000000L, 85, Double.POSITIVE_INFINITY, 86));
        double descent = 85;
        for (int t = 41; t <= 130; t++) {
            descent = Math.max(4, descent * .91);
            check(budget.accept(t, t * 50000000L, descent, 4, 86));
        }
        System.out.println("Altitude limits: interpolation, packet budget and dive recovery passed");
        check(FlightPath.walk(4, 2, 0, 0, .31, 400, (i, j, d) -> true) == Double.POSITIVE_INFINITY);
        check(FlightPath.walk(-16, 0, -1, 0, .31, 100, (i, j, d) -> i != -2) == 0);
        check(FlightPath.walk(-16, 3, -1, 0, 0, 40, (i, j, d) -> i != -2) == 0);
        check(FlightPath.walk(2, 2, 1, 0, .31, 3, (i, j, d) -> i == 0) == Double.POSITIVE_INFINITY);
        check(FlightPath.safeSpeed(Double.POSITIVE_INFINITY, 24, 15) == 24);
        check(FlightPath.safeSpeed(0, 24, 15) == 0);
        check(FlightPath.safeSpeed(1, 24, 15) > 0);
        Random rng = new Random(8182);
        // Compare first contact against a slab intersection with a single expanded chunk.
        for (int n = 0; n < 25000; n++) {
            double x = rng.nextDouble(-128, 128), z = rng.nextDouble(-128, 128);
            double a = rng.nextDouble(-Math.PI, Math.PI);
            double dx = Math.cos(a), dz = Math.sin(a);
            double r = n % 2 == 0 ? .31 : .40;
            double along = rng.nextDouble(0, 450);
            int cx = (int) Math.floor((x + dx * along + rng.nextDouble(-3, 3)) / 16);
            int cz = (int) Math.floor((z + dz * along + rng.nextDouble(-3, 3)) / 16);
            double ax = (cx * 16 - r - x) / dx, bx = (cx * 16 + 16 + r - x) / dx;
            double az = (cz * 16 - r - z) / dz, bz = (cz * 16 + 16 + r - z) / dz;
            double enter = Math.max(0, Math.max(Math.min(ax, bx), Math.min(az, bz)));
            double exit = Math.min(450, Math.min(Math.max(ax, bx), Math.max(az, bz)));
            double first = FlightPath.walk(x, z, dx, dz, r, 450, (i, j, d) -> i != cx || j != cz);
            if (enter <= exit) {
                check(Math.abs(first - enter) < 1e-7);
                check(FlightPath.safeSpeed(first, 343, 10) <= enter + 1e-7);
            } else check(first == Double.POSITIVE_INFINITY);
        }
        for (double angle : new double[]{15, 45, 75, 89.99, 90}) {
            double clearance = 180, speed = 50;
            for (int i = 0; i < 120; i++) {
                double down = speed * Math.sin(Math.toRadians(angle));
                var glide = FlightPath.glide(clearance, down, speed, speed);
                double next = Math.hypot(glide.horizontal(), glide.down());
                check(next > 0 && next <= speed + 1e-7 && next >= speed * .92 - 1e-7);
                check(glide.down() <= clearance && glide.down() >= 0);
                clearance -= glide.down();
                speed = next;
            }
        }
        check(FlightPath.glide(0, 5, 5, 5).horizontal() == 5);
        check(FlightPath.glide(1, 0, 0, 0).horizontal() == 0);
        System.out.println("FlightPath: 25000 seeded sweeps, boundary cases and five dive profiles passed");
    }
}
