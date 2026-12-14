package com.sakura.aerodrive.common;

/** Walk the chunk strips entered by a moving square, in order of first contact. */
public final class FlightPath {
    @FunctionalInterface
    public interface Visitor {
        /** Return false to stop at this chunk. */
        boolean visit(int x, int z, double distance);
    }

    private static int chunk(double x) {
        return (int) Math.floor(x / 16.0);
    }

    /** dx and dz are the horizontal components of a unit 3D direction. No chunk access or allocations here. */
    public static double walk(double x, double z, double dx, double dz, double radius, double limit, Visitor visitor) {
        int sx = dx < 0 ? -1 : 1, sz = dz < 0 ? -1 : 1;
        double frontX = x + sx * radius, frontZ = z + sz * radius;
        int cx = chunk(frontX), cz = chunk(frontZ);
        for (int i = chunk(x - radius); i <= chunk(x + radius); i++)
            for (int j = chunk(z - radius); j <= chunk(z + radius); j++)
                if (!visitor.visit(i, j, 0)) return 0;
        double stepX = 16 / Math.abs(dx), stepZ = 16 / Math.abs(dz);
        double tx = dx == 0 ? Double.POSITIVE_INFINITY : ((cx + (sx > 0 ? 1 : 0)) * 16.0 - frontX) / dx;
        double tz = dz == 0 ? Double.POSITIVE_INFINITY : ((cz + (sz > 0 ? 1 : 0)) * 16.0 - frontZ) / dz;
        while (Math.min(tx, tz) <= limit) {
            if (tx <= tz) {
                cx += sx;
                double center = z + dz * tx;
                for (int j = chunk(center - radius); j <= chunk(center + radius); j++)
                    if (!visitor.visit(cx, j, tx)) return tx;
                tx += stepX;
            } else {
                cz += sz;
                double center = x + dx * tz;
                for (int i = chunk(center - radius); i <= chunk(center + radius); i++)
                    if (!visitor.visit(i, cz, tz)) return tz;
                tz += stepZ;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Spend the remaining loaded distance gradually, with a short final buffer for floating point error. */
    public static double safeSpeed(double distance, double speed, double bufferTicks) {
        if (!Double.isFinite(distance)) return speed;
        double available = Math.max(0, distance - 0.05);
        return Math.min(speed, Math.min(available, Math.max(0.12, available / bufferTicks)));
    }

    /** Smoothly redirect an unverified dive into level flight. Never increase the requested speed. */
    public record Glide(double horizontal, double down) {}

    public static Glide glide(double clearance, double down, double requested, double previous) {
        // Bleed at most 8% of existing speed here. Keep the path moving while the server catches up.
        double speed = Math.min(requested, Math.max(5.5, previous * .92));
        double sink = Math.min(Math.min(down, speed), Math.max(0, clearance) / 7.0);
        return new Glide(Math.sqrt(Math.max(0, speed * speed - sink * sink)), sink);
    }

    private FlightPath() {}
}
