package local.jellycast.tv;

/** A cooldown shared by all Live TV channels using the same media connection. */
final class EndpointRecovery {
    private static final int MAX_AUTOMATIC_PROBES = 6;
    private int failures;
    private long retryAt;

    long failed(long now, long retryAfter, long jitter) {
        long exponential = Math.min(60_000, 2_000L << Math.min(failures, 5));
        if (failures <= MAX_AUTOMATIC_PROBES) failures++;
        long delay = Math.max(retryAfter, exponential + Math.min(499, Math.max(0, jitter)));
        retryAt = Math.max(retryAt, now + delay);
        return remaining(now);
    }

    boolean exhausted() { return failures > MAX_AUTOMATIC_PROBES; }

    int failures() { return failures; }

    long remaining(long now) {
        return Math.max(0, retryAt - now);
    }
}
