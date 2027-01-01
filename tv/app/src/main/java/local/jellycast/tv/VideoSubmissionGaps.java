package local.jellycast.tv;

final class VideoSubmissionGaps {
    interface Reporter {
        void gap(long observedNs, long presentationUs, long callbackGapNs, long releaseGapNs, long presentationGapUs);
    }

    private static final long MIN_GAP_NS = 350_000_000L;
    private static final long REPORT_INTERVAL_NS = 5_000_000_000L;
    private record State(boolean playing) {}

    private final Reporter reporter;
    private volatile State state = new State(false);
    private State observedState;
    private long previousCallbackNs;
    private long previousReleaseNs;
    private long previousPresentationUs;
    private long lastReportNs = Long.MIN_VALUE;

    VideoSubmissionGaps(Reporter reporter) {
        this.reporter = reporter;
    }

    // A new state discards the previous sampling interval after a pause, rebuffer, or seek.
    void reset(boolean playing) {
        state = new State(playing);
    }

    void frame(long observedNs, long releaseNs, long presentationUs) {
        State current = state;
        if (!current.playing()) return;
        if (current == observedState) {
            long callbackGap = observedNs - previousCallbackNs;
            long releaseGap = releaseNs - previousReleaseNs;
            long presentationGap = presentationUs - previousPresentationUs;
            if (callbackGap >= MIN_GAP_NS &&
                    (lastReportNs == Long.MIN_VALUE || observedNs - lastReportNs >= REPORT_INTERVAL_NS)) {
                lastReportNs = observedNs;
                reporter.gap(observedNs, presentationUs, callbackGap, releaseGap, presentationGap);
            }
        }
        observedState = current;
        previousCallbackNs = observedNs;
        previousReleaseNs = releaseNs;
        previousPresentationUs = presentationUs;
    }
}
