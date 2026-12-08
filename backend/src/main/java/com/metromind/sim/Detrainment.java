package com.metromind.sim;

/**
 * When passengers leave a train stuck between stations. A train that stands still on the track between two
 * platforms (no traction current, a breakdown or an injected stop while running) for {@code afterSeconds} is
 * detrained: everyone on board gets off and walks along the tunnel to the nearer of the two platforms at
 * {@code walkMetersPerSecond}, then carries on from there as if they had entered the network at that station.
 *
 * <p>The rule has no randomness: when and where passengers detrain only depends on where the train stopped and for
 * how long, so copies of an engine detrain the same passengers at the same time and what-if comparisons stay exact.
 *
 * @param afterSeconds        how long a train may stand between stations before it is detrained; 0 never detrains
 * @param walkMetersPerSecond walking speed along the tunnel to the platform, slower than on the street because
 *                            passengers are led in single file along the track walkway
 */
public record Detrainment(double afterSeconds, double walkMetersPerSecond) {

    /** Typical walking speed of an evacuation led along a tunnel walkway. */
    public static final double DEFAULT_WALK_METERS_PER_SECOND = 0.8;

    /** Passengers stay on board however long the train is stuck. */
    public static final Detrainment NONE = new Detrainment(0, DEFAULT_WALK_METERS_PER_SECOND);

    public Detrainment {
        if (!(afterSeconds >= 0) || Double.isInfinite(afterSeconds)) {
            throw new IllegalArgumentException("Detrainment threshold must be zero (never) or a positive time");
        }
        if (!(walkMetersPerSecond > 0) || Double.isInfinite(walkMetersPerSecond)) {
            throw new IllegalArgumentException("Detrainment walking speed must be positive");
        }
    }

    /** Detrains after {@code afterSeconds} standing between stations, at the default walking speed. */
    public static Detrainment after(double afterSeconds) {
        return new Detrainment(afterSeconds, DEFAULT_WALK_METERS_PER_SECOND);
    }

    /** Whether trains are ever detrained. */
    public boolean enabled() {
        return afterSeconds > 0;
    }

    /** Seconds to walk {@code meters} along the tunnel. */
    public double walkSeconds(double meters) {
        return meters / walkMetersPerSecond;
    }
}
