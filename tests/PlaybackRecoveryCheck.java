package local.jellycast.tv;

public final class PlaybackRecoveryCheck {
    private static void check(boolean passed, String name) {
        if (!passed) throw new AssertionError(name);
    }

    public static void main(String[] args) {
        int mib = PlaybackMemoryPolicy.MIB;
        var policy = PlaybackMemoryPolicy.select(192, 192L * mib, 160L * mib, false, false);
        check(policy.rangeWindowMiB(8, 100L * mib) == 8, "keep the configured window with headroom");
        check(policy.rangeWindowMiB(8, 24L * mib) == 3, "bound both windows under heap pressure");
        check(policy.rangeWindowMiB(8, 16L * mib) == 0, "avoid allocating range windows at critical headroom");
        var buffering = new AdaptiveBufferBudget();
        check(buffering.shouldTopUp(1_700_000, 80e6, 130e6, 600, 16 * mib, 16 * mib, 112L * mib, true),
            "high bitrate can request more samples before starvation with measured capacity");
        check(buffering.shouldTopUp(2_500_000, 80e6, 130e6, 600, 20 * mib, 16 * mib, 108L * mib, true),
            "continue a refill above the low-water threshold");
        check(!buffering.shouldTopUp(3_000_000, 80e6, 130e6, 600, 20 * mib, 16 * mib, 108L * mib, true),
            "stop refilling at the high-water threshold");
        check(!buffering.shouldTopUp(3_500_000, 80e6, 130e6, 100, 16 * mib, 16 * mib, 112L * mib, true),
            "short response delay does not need an early refill");
        check(buffering.shouldTopUp(3_500_000, 80e6, 130e6, 1300, 16 * mib, 16 * mib, 112L * mib, true),
            "longer response delay starts refilling earlier");
        check(!buffering.shouldTopUp(94_000, 80e6, 75e6, 1300, 16 * mib, 16 * mib, 112L * mib, true),
            "network deficit does not trigger more heap allocation");
        check(!buffering.shouldTopUp(94_000, 80e6, 130e6, 1300, 16 * mib, 16 * mib, 32L * mib, true),
            "low heap headroom blocks supplemental allocations");
        check(!buffering.shouldTopUp(94_000, 80e6, 130e6, 1300, 24 * mib, 16 * mib, 112L * mib, true),
            "cap supplemental allocations at eight MiB");
        var outage = new EndpointRecovery();
        check(outage.failed(100, 12_000, 0) == 12_000, "honour Retry-After");
        check(outage.remaining(12_100) == 0, "cooldown expires");
        check(!outage.canTuneManually(12_099) && outage.canTuneManually(12_100), "manual tuning respects server Retry-After");
        var localBackoff = new EndpointRecovery();
        localBackoff.failed(100, 0, 0);
        check(localBackoff.canTuneManually(200), "manual tuning bypasses app-generated cooldown");
        check(!localBackoff.claimAlternateProbe(), "first failure does not probe a second endpoint");
        localBackoff.failed(3000, 0, 0);
        check(localBackoff.claimAlternateProbe() && !localBackoff.claimAlternateProbe(),
            "an outage permits only one alternative endpoint probe");
        for (int attempt = 2; attempt <= 6; attempt++) {
            outage.failed(100_000L * attempt, 0, 0);
            check(!outage.exhausted(), "retry remains available at failure " + attempt);
        }
        outage.failed(700_000, 0, 0);
        check(outage.exhausted(), "persistent endpoint failure cannot retry indefinitely");
        check(!new EndpointRecovery().exhausted(), "a separate connection starts healthy");
        check(PlaybackRecovery.waitForBuffer(true, false, 3000, 3000), "brief underrun");
        check(PlaybackRecovery.waitForBuffer(true, false, 8000, 1000), "buffer still filling");
        check(!PlaybackRecovery.waitForBuffer(true, false, 6000, 5000), "mid-programme stall");
        check(!PlaybackRecovery.waitForBuffer(true, false, 15000, 1000), "absolute rebuffer budget");
        check(PlaybackRecovery.waitForBuffer(false, true, 11000, 11000), "transcode startup");
        check(!PlaybackRecovery.waitForBuffer(false, true, 26000, 1000), "absolute startup budget");
        check(!PlaybackRecovery.tryCompatibility(false, true, 1), "renew the original after a transport failure");
        check(PlaybackRecovery.tryCompatibility(false, true, 2), "escalate after two transport renewals");
        check(PlaybackRecovery.tryCompatibility(true, true, 0), "unsupported decoder needs immediate fallback");
        check("missing".equals(PlaybackRecovery.httpCategory(404)), "missing media is separate from network");
        check("range".equals(PlaybackRecovery.httpCategory(416)), "out-of-range request can restart at zero");
        check("rate_limit".equals(PlaybackRecovery.httpCategory(429)), "rate limit honours backoff");
        for (int code : new int[]{408, 500, 502, 503, 504}) {
            check("server".equals(PlaybackRecovery.httpCategory(code)), "temporary HTTP " + code);
        }
        check("request".equals(PlaybackRecovery.httpCategory(400)), "invalid request must stop");
        check(!PlaybackRecovery.isTransport("range"), "range correction is not a network retry");
        check(PlaybackRecovery.isTransport("buffering"), "buffer exhaustion is not codec evidence");
        check("none".equals(PlaybackRecovery.safeRange(null)), "initial request with no Range header");
        check("bytes=524137-".equals(PlaybackRecovery.safeRange("bytes=524137-")), "single byte range");
        check("redacted".equals(PlaybackRecovery.safeRange("bytes=0-9,15-19")), "multiple ranges are not logged");
        check("redacted".equals(PlaybackRecovery.safeRange("bytes=unexpected")), "unexpected header is not logged");
        check(PlaybackRecovery.probeOffset("bytes=4294967300-") == 4294967300L, "preserve large failed offset");
        check(PlaybackRecovery.probeOffset("bytes=9999999999999999999-") == 0, "offset overflow");
        check(PlaybackRecovery.probeOffset("bytes=0-9,15-19") == 0, "only valid single range is probed");
        check(PlaybackRecovery.matchesProbeRange("bytes 4294967300-4294967300/5368709120", 4294967300L),
            "verify returned range at original offset");
        check(!PlaybackRecovery.matchesProbeRange("bytes 0-0/5368709120", 4294967300L), "reject unrelated range");
        check(PlaybackRecovery.isUnavailable(503), "503 permits targeted connection recovery");
        check(!PlaybackRecovery.isUnavailable(416), "invalid ranges do not initiate endpoint probing");
        check("nginx:service_unavailable".equals(PlaybackRecovery.responseSignature(
            "503 Service Unavailable token=private", "nginx", null)), "only known signatures are retained");
        check("unknown".equals(PlaybackRecovery.responseSignature(
            "https://private-host/secret", "arbitrary", "sensitive")), "omit arbitrary response text");
        System.out.println("Playback recovery thresholds passed.");
    }
}
