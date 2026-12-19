package local.jellycast.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import java.util.Map;
import java.util.UUID;
import okhttp3.OkHttpClient;

@androidx.media3.common.util.UnstableApi
final class IndependentPlayback {
    enum State { IDLE, PREPARING, PLAYING, PAUSED, BUFFERING, FAILED, STOPPED }
    enum Release { SOURCE_REPLACEMENT, ACTIVITY_BACKGROUND, ACTIVITY_DESTROYED }

    private static final String TAG = "PlaybackBaseline";
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private PlayerView view;
    private OkHttpClient client;
    private Runnable sample;
    private PlexTimelineSession timeline;
    private String id;
    private long started;
    private State state = State.IDLE;

    IndependentPlayback(Context context) { this.context = context; }

    interface Failure { void show(String report, long failedOffset); }

    PlayerView start(DirectProvider provider, DirectProvider.Playback media, long position, int rangeMiB, boolean plexSession, Failure failure) {
        requireMain();
        if (media.conversion) throw new IllegalArgumentException("Baseline requires original quality");
        stop(Release.SOURCE_REPLACEMENT);
        String session = UUID.randomUUID().toString();
        PlexTimelineSession reporter = plexSession ? new PlexTimelineSession(provider, media.item, session) : null;
        timeline = reporter;
        id = session;
        started = SystemClock.elapsedRealtime();
        long began = started;
        String mode = plexSession ? "Plex session direct play (comparison)" : rangeMiB == 0 ? "Media3 + OkHttp" : "Bounded ranges (" + rangeMiB + " MiB)";
        java.util.concurrent.atomic.AtomicReference<String> lastBody = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicLong failedOffset = new java.util.concurrent.atomic.AtomicLong(-1);
        java.util.concurrent.atomic.AtomicReference<String> deliveryEnd = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.Map<okhttp3.Connection, Long> knownConnections = new java.util.WeakHashMap<>();
        java.util.concurrent.atomic.AtomicReference<String> lastFailure = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> lastSuccess = new java.util.concurrent.atomic.AtomicReference<>();
        OkHttpClient.Builder route = new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .eventListenerFactory(call -> new okhttp3.EventListener() {
                private int status;
                private long connectionAge;
                private boolean reused;
                private String peer = "unavailable";

                @Override public void connectionAcquired(okhttp3.Call ignored, okhttp3.Connection connection) {
                    long now = SystemClock.elapsedRealtime();
                    synchronized (knownConnections) {
                        Long firstSeen = knownConnections.get(connection);
                        reused = firstSeen != null;
                        if (firstSeen == null) knownConnections.put(connection, now);
                        connectionAge = firstSeen == null ? 0 : now - firstSeen;
                    }
                    java.net.InetSocketAddress address = connection.route().socketAddress();
                    if (address.getAddress() != null) peer = "peer-" +
                        Integer.toHexString(address.getAddress().getHostAddress().hashCode()) + ":" + address.getPort();
                }

                @Override public void responseHeadersEnd(okhttp3.Call ignored, okhttp3.Response response) {
                    status = response.code();
                }

                @Override public void responseBodyEnd(okhttp3.Call ignored, long bytes) {
                    if (status >= 200 && status < 300) deliveryEnd.set("Last successful body closed: " + bytes +
                        " bytes read · reused=" + reused + " · connection age=" + connectionAge + " ms · " + peer);
                }

                @Override public void callFailed(okhttp3.Call failed, java.io.IOException error) {
                    if (status >= 200 && status < 300 || status == 0)
                        deliveryEnd.set("Media call failed: " + error.getClass().getSimpleName() +
                            " · cancelled=" + failed.isCanceled() + " · reused=" + reused +
                            " · connection age=" + connectionAge + " ms · " + peer);
                }
            })
            .addNetworkInterceptor(chain -> {
                long requestAt = SystemClock.elapsedRealtime();
                okhttp3.Response response = chain.proceed(chain.request());
                okhttp3.Connection connection = chain.connection();
                java.net.URI origin = java.net.URI.create(provider.origin);
                String family = origin.getHost().endsWith(".plex.direct") ? "plex.direct" : "other host";
                String proxy = connection == null ? "unknown" : connection.route().proxy().type().name();
                String observation = utcNow() + "\nHTTP " + response.code() + " · " + response.protocol() +
                    "\nRange: " + PlaybackRecovery.safeRange(chain.request().header("Range")) +
                    "\nContent-Range: " + safeHeader(response.header("Content-Range"), "bytes [0-9* /-]{1,55}") +
                    "\nContent-Length: " + safeHeader(response.header("Content-Length"), "[0-9]{1,19}") +
                    "\nRetry-After: " + safeHeader(response.header("Retry-After"), "[0-9]{1,9}") +
                    "\nServer signature: " + PlaybackRecovery.responseSignature("", response.header("Server"), null) +
                    " · Via signature: " + PlaybackRecovery.responseSignature("", null, response.header("Via")) +
                    "\nAuth header present: " + (chain.request().header("X-Plex-Token") != null ||
                        chain.request().header("Authorization") != null) +
                    "\nRequest time: " + (SystemClock.elapsedRealtime() - requestAt) + " ms" +
                    " · Session elapsed: " + (requestAt - began) + " ms";
                observation += "\nHost family: " + family + " · Socket proxy mode: " + proxy + " · Redirects disabled";
                observation += "\nContent-Type: " + LabHttpReport.contentType(response.header("Content-Type"));
                if (!response.isSuccessful()) {
                    failedOffset.set(PlaybackRecovery.probeOffset(chain.request().header("Range")));
                    try {
                        observation += "\nError body (redacted): " + LabHttpReport.body(response.peekBody(512).bytes());
                    } catch (java.io.IOException unavailable) {
                        observation += "\nError body unavailable: " + unavailable.getClass().getSimpleName();
                    }
                }
                (response.isSuccessful() ? lastSuccess : lastFailure).set(observation);
                Log.i(TAG, "session=" + session + " " + observation.replace('\n', ' '));
                if (response.isSuccessful() && response.body() != null)
                    return response.newBuilder().body(trackBody(response.body(), lastBody, began)).build();
                return response;
            }).addInterceptor(chain -> {
                ServerAddress.requireSameOrigin(provider.origin, chain.request().url().toString(), false);
                okhttp3.Request.Builder request = chain.request().newBuilder();
                for (Map.Entry<String, String> field : DirectProvider.headers(provider.kind, provider.device, provider.token).entrySet())
                    request.header(field.getKey(), field.getValue());
                if (reporter != null) request.header(PlexTimelineSession.HEADER, session);
                return chain.proceed(request.build());
            });
        if (provider.origin.startsWith("http:")) route.proxy(java.net.Proxy.NO_PROXY);
        client = route.build();
        OkHttpDataSource.Factory wire = new OkHttpDataSource.Factory(client);
        androidx.media3.datasource.DataSource.Factory source = rangeMiB == 0 ? wire :
            () -> new BoundedRangeSource(wire.createDataSource(), rangeMiB * 1048576L);
        ExoPlayer engine = new ExoPlayer.Builder(context)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(source)).build();
        player = engine;
        view = new PlayerView(context);
        view.setPlayer(engine);
        event("created engine=media3 provider=" + provider.kind + " route=" + provider.plexRoute +
            " endpoint=" + Integer.toHexString(provider.origin.hashCode()) +
            " item=" + Integer.toHexString(media.item.hashCode()) + " start_ms=" + position);
        change(State.PREPARING);
        engine.addListener(new Player.Listener() {
            @Override public void onEvents(Player source, Player.Events events) {
                if (player != engine || state == State.FAILED) return;
                int value = source.getPlaybackState();
                if (value == Player.STATE_ENDED) change(State.STOPPED);
                else if (value == Player.STATE_BUFFERING)
                    change(source.getPlayWhenReady() ? State.BUFFERING : State.PAUSED);
                else if (value == Player.STATE_READY) change(source.isPlaying() ? State.PLAYING : State.PAUSED);
                reportTimeline(engine);
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (player != engine) return;
                change(State.FAILED);
                reportTimeline(engine);
                event("error=" + error.errorCode + " position_ms=" + engine.getCurrentPosition() +
                    " forward_ms=" + Math.max(0, engine.getBufferedPosition() - engine.getCurrentPosition()));
                String lastHttpFailure = lastFailure.get();
                String lastHttpSuccess = lastSuccess.get();
                String report = "Playback Lab " + BuildConfig.VERSION_NAME + " · " + utcNow() +
                    "\n" + error.getErrorCodeName() + " (" + error.errorCode + ")" +
                    "\nTransport: " + mode + "\n" + provider.kind + " · " + provider.plexRoute +
                    "\nEndpoint: " + Integer.toHexString(provider.origin.hashCode()) +
                    "\nPosition: " + engine.getCurrentPosition() + " ms · Elapsed: " +
                    (SystemClock.elapsedRealtime() - began) + " ms" +
                    "\nForward buffer: " + Math.max(0, engine.getBufferedPosition() - engine.getCurrentPosition()) + " ms" +
                    "\nSession: " + session + "\n" + (deliveryEnd.get() == null ? "No earlier body ending recorded" : deliveryEnd.get()) +
                    "\n\nLast unsuccessful HTTP response\n" + (lastHttpFailure == null ? "None observed" : lastHttpFailure) +
                    "\n\nLast successful HTTP response\n" + (lastHttpSuccess == null ? "None observed" : lastHttpSuccess);
                if (reporter != null) report += "\n\nLast Plex timeline result: " + reporter.lastResult();
                StringBuilder causes = new StringBuilder();
                for (Throwable cause = error; cause != null && causes.length() < 512; cause = cause.getCause()) {
                    if (causes.length() > 0) causes.append(" > ");
                    causes.append(cause.getClass().getSimpleName());
                }
                report += "\n\nException types: " + causes + "\n" +
                    (lastBody.get() == null ? "No earlier body read result" : lastBody.get());
                failure.show(report, failedOffset.get());
            }
        });
        engine.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onVideoDecoderInitialized(EventTime time, String decoder, long timestamp, long duration) {
                Log.i(TAG, "session=" + session + " decoder_initialized_ms=" + duration);
            }

            @Override public void onVideoDecoderReleased(EventTime time, String decoder) {
                Log.i(TAG, "session=" + session + " decoder_released");
            }
        });
        engine.setMediaItem(MediaItem.fromUri(provider.origin + media.path), position);
        engine.prepare();
        engine.play();
        sample = new Runnable() {
            @Override public void run() {
                if (player != engine) return;
                event("sample position_ms=" + engine.getCurrentPosition() +
                    " buffered_ms=" + engine.getBufferedPosition() + " playing=" + engine.isPlaying() +
                    " java_heap_bytes=" + (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()));
                reportTimeline(engine);
                main.postDelayed(this, 5000);
            }
        };
        main.post(sample);
        return view;
    }

    void stop(Release reason) {
        requireMain();
        ExoPlayer engine = player;
        if (engine == null) return;
        event("release_requested component=harness reason=" + reason + " position_ms=" + engine.getCurrentPosition());
        change(State.STOPPED);
        reportTimeline(engine);
        timeline = null;
        player = null;
        main.removeCallbacks(sample);
        sample = null;
        view.setPlayer(null);
        view = null;
        engine.release();
        client.dispatcher().cancelAll();
        client.connectionPool().evictAll();
        client = null;
        event("released reason=" + reason);
    }

    private void reportTimeline(Player engine) {
        if (timeline == null) return;
        String status = switch (state) {
            case PLAYING -> "playing";
            case PAUSED -> "paused";
            case BUFFERING -> "buffering";
            case FAILED, STOPPED -> "stopped";
            default -> "";
        };
        if (!status.isEmpty()) timeline.report(status, engine.getCurrentPosition(), engine.getDuration());
    }

    private void change(State next) {
        if (state == next) return;
        event("state=" + state + "->" + next);
        state = next;
    }

    private void event(String text) {
        Log.i(TAG, "session=" + id + " elapsed_ms=" + (SystemClock.elapsedRealtime() - started) + " " + text);
    }

    private static okhttp3.ResponseBody trackBody(okhttp3.ResponseBody upstream,
            java.util.concurrent.atomic.AtomicReference<String> lastBody, long began) {
        return new okhttp3.ResponseBody() {
            private final okio.BufferedSource observed = okio.Okio.buffer(new okio.ForwardingSource(upstream.source()) {
                private long bytes;
                private boolean completed;

                @Override public long read(okio.Buffer sink, long requested) throws java.io.IOException {
                    try {
                        long count = super.read(sink, requested);
                        if (count == -1) { completed = true; save("EOF"); }
                        else bytes += count;
                        return count;
                    } catch (java.io.IOException failure) {
                        completed = true;
                        save("read error " + failure.getClass().getSimpleName());
                        throw failure;
                    }
                }

                @Override public void close() throws java.io.IOException {
                    if (!completed) save("client closed body");
                    super.close();
                }

                private void save(String outcome) {
                    lastBody.set("Successful response body: " + outcome + " · read " + bytes +
                        " of " + upstream.contentLength() + " bytes · session elapsed " +
                        (SystemClock.elapsedRealtime() - began) + " ms");
                }
            });

            @Override public okhttp3.MediaType contentType() { return upstream.contentType(); }
            @Override public long contentLength() { return upstream.contentLength(); }
            @Override public okio.BufferedSource source() { return observed; }
        };
    }

    private static String safeHeader(String value, String pattern) {
        if (value == null) return "absent";
        return value.matches(pattern) ? value : "redacted";
    }

    private static String utcNow() {
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", java.util.Locale.ROOT);
        format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return format.format(new java.util.Date());
    }

    private static void requireMain() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Playback requires the main thread");
    }
}
