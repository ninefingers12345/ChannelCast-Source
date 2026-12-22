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
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final String session = UUID.randomUUID().toString();
    private final long started = SystemClock.elapsedRealtime();
    private final PlexTimelineSession timeline;
    private MpvPlayer player;
    private File caFile;
    private boolean loaded;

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
        super(context);
        this.provider = provider;
        this.media = media;
        this.startPosition = startPosition;
        this.failure = failure;
        this.finished = finished;
        this.savePosition = savePosition;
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
            try {
                String url = provider.origin + media.path;
                ServerAddress.requireSameOrigin(provider.origin, url, false);
                if (!provider.plex() || media.conversion) throw new IllegalArgumentException();
                if (provider.origin.startsWith("https:")) caFile = writeTrustRoots();
                player = MpvPlayer.Companion.create(getContext().getApplicationContext(), new MpvPlayer.Listener() {
                    @Override public void onEvent(MpvEvent event) {
                        main.post(() -> {
                            if (stopped.get() || !(event instanceof MpvEvent.EndFile end)) return;
                            if (end.getReason() == EndFileReason.Error || end.getReason() == EndFileReason.Redirect)
                                fail("mpv ended with " + end.getReason() + " / " + end.getError());
                            else if (end.getReason() == EndFileReason.Eof) {
                                stop(true);
                                finished.run();
                            }
                        });
                    }
                }, 0, options -> {
                    options.setLogLevel("no");
                    options.setOption("config", "no");
                    options.setOption("vo", "gpu-next");
                    options.setOption("hwdec", "mediacodec");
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
                player.attachSurfaces(surface, null, 1, 0, "gpu-next");
                player.command("loadfile", url);
                loaded = true;
                if (timeline != null) main.post(sample);
            } catch (Exception | LinkageError error) {
                main.post(() -> fail("mpv startup failed / " + error.getClass().getSimpleName()));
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
            case KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> command("seek", "-30", "relative");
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
                timeline.report(state, millis("time-pos"), millis("duration"));
            });
            main.postDelayed(this, 3000);
        }
    };

    private long millis(String property) {
        Double seconds = player.getDouble(property);
        return seconds == null ? 0 : Math.max(0, Math.round(seconds * 1000));
    }

    private void fail(String reason) {
        if (stopped.get()) return;
        String report = "Playback Lab " + BuildConfig.VERSION_NAME + " / mpv direct play\n" + reason +
            "\nRoute: " + provider.plexRoute + "\nElapsed: " + (SystemClock.elapsedRealtime() - started) +
            " ms" + (timeline == null ? "" : "\nLast Plex timeline result: " + timeline.lastResult());
        stop();
        failure.accept(report);
    }

    PlexTimelineSession timelineSession() { return timeline; }

    void stop() {
        stop(false);
    }

    private void stop(boolean completed) {
        if (!stopped.compareAndSet(false, true)) return;
        main.removeCallbacks(sample);
        worker.execute(() -> {
            try {
                long position = loaded ? millis("time-pos") : startPosition;
                long duration = loaded ? millis("duration") : 0;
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
