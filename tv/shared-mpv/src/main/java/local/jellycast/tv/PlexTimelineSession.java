package local.jellycast.tv;

import android.os.SystemClock;
import android.util.Log;
import java.net.Proxy;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class PlexTimelineSession {
    static final String HEADER = "X-Plex-Session-Identifier";
    private final DirectProvider provider;
    private final String item;
    private final String session;
    private final OkHttpClient client;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pending = new AtomicBoolean();
    private volatile String result = "No response recorded yet";
    private String lastState = "";
    private long lastSent;
    private boolean stopped;
    private final java.util.concurrent.CountDownLatch stopSent = new java.util.concurrent.CountDownLatch(1);

    PlexTimelineSession(DirectProvider provider, String item, String session) {
        this.provider = provider;
        this.item = item;
        this.session = session;
        OkHttpClient.Builder builder = new OkHttpClient.Builder().followRedirects(false)
            .followSslRedirects(false).retryOnConnectionFailure(false).callTimeout(4, TimeUnit.SECONDS);
        if (provider.origin.startsWith("http:")) builder.proxy(Proxy.NO_PROXY);
        client = builder.build();
    }

    void report(String state, long position, long duration) {
        if (stopped) return;
        long now = SystemClock.elapsedRealtime();
        if ("stopped".equals(state)) {
            stopped = true;
            worker.execute(() -> {
                try { send(state, position, duration); }
                finally {
                    client.connectionPool().evictAll();
                    stopSent.countDown();
                }
            });
            worker.shutdown();
            return;
        }
        if (state.equals(lastState) && now - lastSent < 10_000) return;
        if (!pending.compareAndSet(false, true)) return;
        lastState = state;
        lastSent = now;
        worker.execute(() -> {
            try {
                send(state, position, duration);
            } finally {
                pending.set(false);
            }
        });
    }

    void awaitStop() throws InterruptedException {
        stopSent.await(4500, TimeUnit.MILLISECONDS);
    }

    String lastResult() {
        return result;
    }

    private void send(String state, long position, long duration) {
        try {
            HttpUrl.Builder url = HttpUrl.get(provider.origin + "/:/timeline").newBuilder()
                .addQueryParameter("ratingKey", item)
                .addQueryParameter("key", "/library/metadata/" + item)
                .addQueryParameter("state", state)
                .addQueryParameter("time", Long.toString(Math.max(0, position)));
            if (duration > 0) url.addQueryParameter("duration", Long.toString(duration));
            HttpUrl endpoint = url.build();
            ServerAddress.requireSameOrigin(provider.origin, endpoint.toString(), provider.preview);
            Request.Builder request = new Request.Builder().url(endpoint).header(HEADER, session)
                .post(RequestBody.create(new byte[0], null));
            for (Map.Entry<String, String> header : DirectProvider.headers(provider.kind, provider.device, provider.token).entrySet()) {
                request.header(header.getKey(), header.getValue());
            }
            try (Response response = client.newCall(request.build()).execute()) {
                result = state + " / HTTP " + response.code();
            }
        } catch (java.io.IOException | IllegalArgumentException failure) {
            result = state + " / " + failure.getClass().getSimpleName();
        }
        Log.i("PlaybackBaseline", "session=" + session + " timeline=" + result);
    }
}
