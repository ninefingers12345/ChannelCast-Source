package local.jellycast.tv;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

@UnstableApi
final class AdaptivePlaybackLoadControl extends DefaultLoadControl {
    record Delivery(double bitsPerSecond, long latencyMs, long completedAtMs) {}

    static final class Observations {
        private volatile Delivery latest;
        private long previousCompletionMs;

        synchronized void record(long bytes, long elapsedMs, long latencyMs) {
            if (bytes < 128 * 1024 || elapsedMs <= 0 || latencyMs <= 0) return;
            long now = android.os.SystemClock.elapsedRealtime();
            long previousCompletion = previousCompletionMs;
            previousCompletionMs = now;
            if (previousCompletion == 0) return;
            double rate = bytes * 8000.0 / Math.max(elapsedMs, now - previousCompletion);
            Delivery previous = latest;
            latest = previous == null ? new Delivery(rate, latencyMs, now) :
                new Delivery(previous.bitsPerSecond() * .75 + rate * .25,
                    Math.max(latencyMs, previous.latencyMs() * 3 / 4), now);
        }
    }

    private final DefaultAllocator allocator;
    private final PlaybackMemoryPolicy memory;
    private final AdaptiveBufferBudget budget = new AdaptiveBufferBudget();
    private final Runtime heap = Runtime.getRuntime();
    private final androidx.media3.common.Timeline.Period period = new androidx.media3.common.Timeline.Period();
    private final androidx.media3.common.Timeline.Window window = new androidx.media3.common.Timeline.Window();
    private Object activePeriodUid;
    private Observations activeSource;
    private double bitrate;

    AdaptivePlaybackLoadControl(DefaultAllocator allocator, PlaybackMemoryPolicy memory) {
        super(allocator, DEFAULT_MIN_BUFFER_MS, DEFAULT_MIN_BUFFER_FOR_LOCAL_PLAYBACK_MS,
            DEFAULT_MAX_BUFFER_MS, DEFAULT_MAX_BUFFER_FOR_LOCAL_PLAYBACK_MS,
            DEFAULT_BUFFER_FOR_PLAYBACK_MS, DEFAULT_BUFFER_FOR_PLAYBACK_FOR_LOCAL_PLAYBACK_MS,
            DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS, DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_FOR_LOCAL_PLAYBACK_MS,
            memory.targetBytes(), false, false,
            memory.backBufferMs(), false);
        this.allocator = allocator;
        this.memory = memory;
    }

    @Override public void onTracksSelected(Parameters parameters, TrackGroupArray groups, ExoTrackSelection[] selections) {
        super.onTracksSelected(parameters, groups, selections);
        activePeriodUid = parameters.mediaPeriodId.periodUid;
        int index = parameters.timeline.getIndexOfPeriod(activePeriodUid);
        var configuration = index < 0 ? null : parameters.timeline.getWindow(
            parameters.timeline.getPeriod(index, period).windowIndex, window).mediaItem.localConfiguration;
        activeSource = configuration != null && configuration.tag instanceof MainActivity.PlaybackTiming timing
            ? timing.rangeObservations : null;
        bitrate = 0;
        for (ExoTrackSelection track : selections) {
            if (track != null) bitrate += Math.max(0, track.getSelectedFormat().bitrate);
        }
        budget.reset();
    }

    @Override public boolean shouldContinueLoading(Parameters parameters) {
        boolean normallyLoading = super.shouldContinueLoading(parameters);
        Delivery delivery = activeSource == null ? null : activeSource.latest;
        if (!parameters.mediaPeriodId.periodUid.equals(activePeriodUid) || delivery == null || !parameters.playWhenReady ||
                android.os.SystemClock.elapsedRealtime() - delivery.completedAtMs() > 15_000 ||
                parameters.bufferedDurationUs <= 0) {
            budget.reset();
            return normallyLoading;
        }
        int bytes = allocator.getTotalBytesAllocated();
        // Only infer a rate after the standard allocator target is reached. Before then, bytes include startup overhead.
        double measuredRate = bytes >= memory.targetBytes()
            ? bytes * 8_000_000.0 / parameters.bufferedDurationUs : 0;
        boolean topUp = budget.shouldTopUp((long)(parameters.bufferedDurationUs / parameters.playbackSpeed),
            Math.max(bitrate, measuredRate) * parameters.playbackSpeed, delivery.bitsPerSecond(), delivery.latencyMs(),
            bytes, memory.targetBytes(), heap.maxMemory() - heap.totalMemory() + heap.freeMemory(), memory.constrained());
        return normallyLoading || topUp;
    }
}
