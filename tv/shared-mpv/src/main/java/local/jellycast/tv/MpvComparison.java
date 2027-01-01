package local.jellycast.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import com.edde746.mpv.EndFileReason;
import com.edde746.mpv.MpvEvent;
import com.edde746.mpv.MpvPlayer;
import java.io.File;
import java.io.FileWriter;
import java.security.KeyStore;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import kotlin.Unit;

final class MpvComparison extends SurfaceView implements SurfaceHolder.Callback {
    private final DirectProvider provider;
    private final DirectProvider.Playback media;
    private final long startPosition;
    private final Consumer<String> failure;
    private final Runnable finished;
    private final java.util.function.LongConsumer savePosition;
    private final Options playbackOptions;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final String session = UUID.randomUUID().toString();
    private final long started = SystemClock.elapsedRealtime();
    private final PlexTimelineSession timeline;
    private MpvPlayer player;
    private File caFile;
    private boolean loaded;
    private volatile long lastPosition;
    private volatile long durationMs;
    private java.util.function.LongConsumer positionListener;
    private Consumer<String> diagnostics;
    private boolean firstRestart;
    private long lastTimelineSample;
    private long lastQualitySample;

    void observePlayback(java.util.function.LongConsumer position, Consumer<String> events) {
        positionListener = position;
        diagnostics = events;
    }

    void seekTo(long positionMs) {
        command("seek", Double.toString(positionMs / 1000.0), "absolute+exact");
    }
    void seekBy(long offsetMs) {
        command("seek", Double.toString(offsetMs / 1000.0), "relative+exact");
    }

    private volatile boolean advanced;

    record Options(boolean software, boolean dolbyDigitalPassthrough, double audioDelay, double subtitleDelay) {
        static final Options DEFAULT = new Options(false, false, 0, 0);
    }

    MpvComparison(Context context, DirectProvider provider, DirectProvider.Playback media, long startPosition,
            Consumer<String> failure) {
        this(context, provider, media, startPosition, failure, () -> {});
    }

    MpvComparison(Context context, DirectProvider provider, DirectProvider.Playback media, long startPosition,
            Consumer<String> failure, Runnable finished) {
        this(context, provider, media, startPosition, failure, finished, true, null);
    }

    MpvComparison(Context context, DirectProvider provider, DirectProvider.Playback media, long startPosition,
            Consumer<String> failure, Runnable finished, boolean trackViewing, java.util.function.LongConsumer savePosition) {
        this(context, provider, media, startPosition, failure, finished, trackViewing, savePosition, Options.DEFAULT);
    }

    MpvComparison(Context context, DirectProvider provider, DirectProvider.Playback media, long startPosition,
            Consumer<String> failure, Runnable finished, boolean trackViewing, java.util.function.LongConsumer savePosition,
            Options playbackOptions) {
        super(context);
        this.provider = provider;
        this.media = media;
        this.startPosition = startPosition;
        this.failure = failure;
        this.finished = finished;
        this.savePosition = savePosition;
        this.playbackOptions = playbackOptions;
        timeline = trackViewing ? new PlexTimelineSession(provider, media.item, session) : null;
        getHolder().addCallback(this);
        setFocusableInTouchMode(true);
        setKeepScreenOn(true);
        requestFocus();
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        android.view.Surface surface = holder.getSurface();
        if (stopped.get()) return;
        worker.execute(() -> {
            if (stopped.get()) return;
            String startupStage = "validate-source";
            try {
                String url = provider.origin + media.path;
                ServerAddress.requireSameOrigin(provider.origin, url, false);
                if (!provider.plex() || media.conversion) throw new IllegalArgumentException();
                if (provider.origin.startsWith("https:")) caFile = writeTrustRoots();
                startupStage = "create-engine";
                player = MpvPlayer.Companion.create(getContext().getApplicationContext(), new MpvPlayer.Listener() {
                    @Override public void onEvent(MpvEvent event) {
                        main.post(() -> {
                            if (stopped.get()) return;
                            if (event instanceof MpvEvent.StartFile) reportStage("start-file");
                            else if (event instanceof MpvEvent.FileLoaded) reportStage("file-loaded");
                            else if (event instanceof MpvEvent.PlaybackRestart && !firstRestart) {
                                firstRestart = true;
                                reportStage("playback-restart");
                            }
                            if (!(event instanceof MpvEvent.EndFile end)) return;
                            if (end.getReason() == EndFileReason.Error || end.getReason() == EndFileReason.Redirect)
                                fail("mpv ended with " + end.getReason() + " / " + end.getError());
                            else if (end.getReason() == EndFileReason.Eof) {
                                completeFile();
                            }
                        });
                    }
                }, 0, options -> {
                    options.setLogLevel("no");
                    options.setOption("config", "no");
                    options.setOption("vo", "gpu-next");
                    options.setOption("hwdec", playbackOptions.software() ? "no" : "mediacodec");
                    if (playbackOptions.dolbyDigitalPassthrough()) options.setOption("audio-spdif", "ac3");
                    if (playbackOptions.audioDelay() != 0)
                        options.setOption("audio-delay", Double.toString(playbackOptions.audioDelay()));
                    if (playbackOptions.subtitleDelay() != 0)
                        options.setOption("sub-delay", Double.toString(playbackOptions.subtitleDelay()));
                    options.setOption("access-references", "no");
                    options.setOption("ytdl", "no");
                    options.setOption("stream-lavf-o", "max_redirects=0");
                    options.setOption("demuxer-lavf-o", "max_redirects=0");
                    options.setOption("tls-verify", "yes");
                    if (caFile != null) options.setOption("tls-ca-file", caFile.getAbsolutePath());
                    options.setOption("start", Double.toString(startPosition / 1000.0));
                    StringBuilder headers = new StringBuilder(PlexTimelineSession.HEADER + ": " + session);
                    for (Map.Entry<String, String> entry : DirectProvider.headers(provider.kind, provider.device, provider.token).entrySet()) {
                        if (entry.getValue().matches("[^,\\r\\n]+"))
                            headers.append(',').append(entry.getKey()).append(": ").append(entry.getValue());
                    }
                    options.setOption("http-header-fields", headers.toString());
                    return Unit.INSTANCE;
                });
                if (stopped.get() || !surface.isValid()) return;
                startupStage = "attach-surface";
                // The native binding accepts an output change only on an already attached surface.
                player.attachSurfaces(surface, null, 1, 0, null);
                reportStage("surface-attached");
                reportStage("load-file-submitted");
                startupStage = "load-file";
                player.command("loadfile", url);
                loaded = true;
                main.post(sample);
            } catch (Exception | LinkageError error) {
                String stage = startupStage;
                String message = error.getMessage();
                String detail = stage.equals("attach-surface") && message != null &&
                    message.matches("Failed to attach MPV surfaces: error -?[0-9]+") ? " / " + message : "";
                main.post(() -> fail("mpv startup failed stage=" + stage + " / " +
                    error.getClass().getSimpleName() + detail));
            }
        });
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override public void surfaceDestroyed(SurfaceHolder holder) { stop(); }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (stopped.get()) return super.onKeyDown(key, event);
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                command("cycle", "pause");
            case KeyEvent.KEYCODE_MEDIA_PAUSE -> command("set", "pause", "yes");
            case KeyEvent.KEYCODE_MEDIA_PLAY -> command("set", "pause", "no");
            case KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> command("seek", "-10", "relative");
            case KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> command("seek", "30", "relative");
            default -> { return super.onKeyDown(key, event); }
        }
        return true;
    }

    private void command(String... arguments) {
        worker.execute(() -> { if (player != null && !stopped.get()) player.command(arguments); });
    }

    private final Runnable sample = new Runnable() {
        @Override public void run() {
            if (stopped.get()) return;
            worker.execute(() -> {
                if (!loaded || stopped.get()) return;
                String state = Boolean.TRUE.equals(player.getFlag("pause")) ? "paused"
                    : Boolean.TRUE.equals(player.getFlag("paused-for-cache")) ? "buffering" : "playing";
                lastPosition = millis("time-pos");
                durationMs = millis("duration");
                if (!advanced && lastPosition > startPosition + 100) {
                    advanced = true;
                    reportStage("position-advanced");
                }
                long position = lastPosition;
                if (positionListener != null) main.post(() -> {
                    if (!stopped.get()) positionListener.accept(position);
                });
                long now = SystemClock.elapsedRealtime();
                if (diagnostics != null && timeline != null && now - started - lastQualitySample >= 60_000) {
                    lastQualitySample = now - started;
                    diagnosticQuality(qualitySample());
                }
                if (timeline != null && now - lastTimelineSample >= 3000) {
                    lastTimelineSample = now;
                    timeline.report(state, position, durationMs);
                }
            });
            main.postDelayed(this, positionListener == null ? 3000 : 500);
        }
    };

    private void completeFile() {
        worker.execute(() -> {
            if (stopped.get()) return;
            long position = loaded ? millis("time-pos") : startPosition;
            boolean completed = advanced || position > startPosition + 100;
            main.post(() -> {
                if (stopped.get()) return;
                if (completed) {
                    stop("natural_end", true);
                    finished.run();
                } else fail("mpv reached end of file before playback advanced");
            });
        });
    }

    record QualitySample(long elapsedMs, long positionMs, Integer outputDrops, Integer decoderDrops, Double fps) {}

    void sampleQuality(Consumer<QualitySample> callback) {
        if (stopped.get()) return;
        worker.execute(() -> {
            if (loaded && !stopped.get()) callback.accept(qualitySample());
        });
    }

    private QualitySample qualitySample() {
        return new QualitySample(SystemClock.elapsedRealtime() - started, lastPosition, player.getInt("frame-drop-count"),
            player.getInt("decoder-frame-drop-count"), player.getDouble("container-fps"));
    }

    private void diagnosticQuality(QualitySample quality) {
        diagnostics.accept("mpv video quality session=" + session + " elapsed_ms=" + quality.elapsedMs() +
            " position_ms=" + quality.positionMs() + " vo_drops=" + quality.outputDrops() +
            " decoder_drops=" + quality.decoderDrops() + " source_fps=" + quality.fps());
    }

    long durationMs() { return durationMs; }

    long fallbackPosition() {
        return advanced ? lastPosition : startPosition;
    }

    private long millis(String property) {
        Double seconds = player.getDouble(property);
        return seconds == null ? 0 : Math.max(0, Math.round(seconds * 1000));
    }

    private void fail(String reason) {
        if (stopped.get()) return;
        String report = "Playback Lab " + BuildConfig.VERSION_NAME + " / mpv direct play\n" + reason +
            "\nRoute: " + provider.plexRoute + "\nElapsed: " + (SystemClock.elapsedRealtime() - started) +
            " ms" + (timeline == null ? "" : "\nLast Plex timeline result: " + timeline.lastResult());
        stop("engine_failure", false);
        failure.accept(report);
    }

    PlexTimelineSession timelineSession() { return timeline; }

    void stop() {
        stop("surface_or_session_closed", false);
    }

    private void stop(String reason, boolean completed) {
        if (!stopped.compareAndSet(false, true)) return;
        main.removeCallbacks(sample);
        worker.execute(() -> {
            try {
                long position = loaded ? millis("time-pos") : startPosition;
                long duration = loaded ? millis("duration") : 0;
                if (diagnostics != null) {
                    String event = "Playback engine disposed engine=mpv session=" + session + " reason=" + reason +
                        " position_ms=" + position + " duration_ms=" + duration;
                    main.post(() -> diagnostics.accept(event));
                }
                if (timeline != null) timeline.report("stopped", completed && duration > 0 ? duration : position, duration);
                if (loaded && savePosition != null) savePosition.accept(completed ? 0 : position);
            } finally {
                try {
                    if (player != null) player.close();
                } finally {
                    if (caFile != null) caFile.delete();
                }
            }
        });
        worker.shutdown();
    }

    private void reportStage(String stage) {
        Consumer<String> listener = diagnostics;
        if (listener != null) listener.accept("mpv " + stage + " session=" + session +
            " elapsed_ms=" + (SystemClock.elapsedRealtime() - started));
    }
    private File writeTrustRoots() throws Exception {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init((KeyStore) null);
        File file = File.createTempFile("mpv-trust-", ".pem", getContext().getCacheDir());
        boolean complete = false;
        try {
            try (FileWriter writer = new FileWriter(file)) {
                for (var manager : factory.getTrustManagers()) {
                    if (!(manager instanceof X509TrustManager trust)) continue;
                    for (var certificate : trust.getAcceptedIssuers()) {
                        writer.write("-----BEGIN CERTIFICATE-----\n");
                        writer.write(Base64.encodeToString(certificate.getEncoded(), Base64.DEFAULT));
                        writer.write("-----END CERTIFICATE-----\n");
                    }
                }
            }
            complete = true;
            return file;
        } finally {
            if (!complete) file.delete();
        }
    }
}
