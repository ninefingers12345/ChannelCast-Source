package local.jellycast.tv;

import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.Connection;
import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class RangeTransportRun {
    private static final long SIZE = 8 * 1048576L;
    private static final long DURATION = 30 * 60 * 1000L;
    private static final long BYTES_PER_SECOND = 375000;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d{1,19})-(\\d{1,19})/(\\d{1,19})");

    private RangeTransportRun() {}

    static String run(DirectProvider provider, DirectProvider.Playback media, String otherItem, boolean fresh,
                      IndependentHttpRun.Progress progress) {
        String session = UUID.randomUUID().toString();
        String mode = fresh ? "8 MiB · fresh connections" : "8 MiB · persistent pool";
        String header = "Playback Lab " + BuildConfig.VERSION_NAME + " · " + mode + "\n" +
            provider.plexRoute + " · endpoint " + Integer.toHexString(provider.origin.hashCode()) + "\nSession " + session;
        Map<Connection,long[]> connections = new WeakHashMap<>();
        AtomicLong nextId = new AtomicLong();
        long started = SystemClock.elapsedRealtime();
        ArrayList<String> records = new ArrayList<>();
        String other = resolveOther(provider, media, otherItem);
        OkHttpClient client = transport(provider, fresh).addNetworkInterceptor(chain -> {
            Connection connection = chain.connection();
            long requestedAt = SystemClock.elapsedRealtime();
            long[] identity;
            boolean reused;
            synchronized (connections) {
                identity = connections.get(connection);
                reused = identity != null;
                if (!reused) {
                    identity = new long[]{nextId.incrementAndGet(), requestedAt};
                    connections.put(connection, identity);
                }
            }
            Response response = chain.proceed(chain.request());
            String row = utc() + " · HTTP " + response.code() +
                " · " + PlaybackRecovery.safeRange(chain.request().header("Range")) + " · connection " + identity[0] +
                " · reused=" + reused + " · observed age " + (requestedAt - identity[1]) + " ms" +
                " · headers in " + (SystemClock.elapsedRealtime() - requestedAt) + " ms" +
                " · elapsed " + (requestedAt - started) + " ms";
            records.add(row);
            Log.i("PlaybackBaseline", "session=" + session + " " + row);
            return response;
        }).build();

        long position = 0, total = -1, transferred = 0;
        long earlier = -1, earlierEnd = -1;
        int wraps = 0;
        String result = "Completed 30-minute sample without terminal HTTP error";
        String investigation = "";
        byte[] bytes = new byte[32768];
        try {
            while (SystemClock.elapsedRealtime() - started < DURATION) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                long end = position + SIZE - 1;
                if (total >= 0) end = Math.min(end, total - 1);
                long requestAt = SystemClock.elapsedRealtime();
                try (Response response = client.newCall(request(provider, media.path, position, end, fresh)).execute()) {
                    if (response.code() == 503) {
                        String excerpt;
                        try { excerpt = LabHttpReport.body(response.peekBody(512).bytes()); }
                        catch (IOException unavailable) { excerpt = "unavailable: " + unavailable.getClass().getSimpleName(); }
                        result = "Failed with HTTP 503";
                        investigation = "\nContent-Type: " + LabHttpReport.contentType(response.header("Content-Type")) +
                            " · Content-Length: " + numeric(response.header("Content-Length")) +
                            " · Retry-After seconds: " + numeric(response.header("Retry-After")) +
                            "\nServer: " + PlaybackRecovery.responseSignature("", response.header("Server"), null) +
                            " · Via: " + PlaybackRecovery.responseSignature("", null, response.header("Via")) +
                            "\nError body (redacted): " + excerpt;
                        response.close();
                        investigation += checks(client, provider, media, other, position, end, earlier, earlierEnd);
                        break;
                    }
                    Matcher range = CONTENT_RANGE.matcher(response.header("Content-Range", ""));
                    if (response.code() != 206 || !range.matches()) throw new IOException("Unexpected range response");
                    long actualFirst = Long.parseLong(range.group(1));
                    long actualEnd = Long.parseLong(range.group(2));
                    long size = Long.parseLong(range.group(3));
                    if (actualFirst != position || size <= actualEnd || actualEnd < position ||
                            actualEnd != Math.min(end, size - 1) || (total >= 0 && total != size))
                        throw new IOException("Range mismatch");
                    total = size;
                    long remaining = actualEnd - position + 1;
                    try (InputStream input = response.body().byteStream()) {
                        while (remaining > 0) {
                            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                            int n = input.read(bytes, 0, (int)Math.min(bytes.length, remaining));
                            if (n < 0) throw new java.io.EOFException();
                            transferred += n;
                            remaining -= n;
                            long elapsed = SystemClock.elapsedRealtime() - started;
                            long wait = transferred * 1000 / BYTES_PER_SECOND - elapsed;
                            if (wait > 0) Thread.sleep(wait);
                        }
                    }
                    records.add("Full response in " + (SystemClock.elapsedRealtime() - requestAt) + " ms");
                    earlier = position;
                    earlierEnd = actualEnd;
                    position = actualEnd + 1;
                    if (position == total) { position = 0; wraps++; }
                    progress.update(mode + " · " + ((SystemClock.elapsedRealtime() - started) / 1000) + " s · " + transferred + " bytes");
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            result = "Stopped before completion";
        } catch (Exception failure) {
            result = "Failed before completion: " + failure.getClass().getSimpleName();
        } finally {
            client.dispatcher().cancelAll();
            client.connectionPool().evictAll();
        }
        return header + "\n" + result + "\nElapsed: " + (SystemClock.elapsedRealtime() - started) +
            " ms · Bytes read: " + transferred + " · File repeats: " + wraps + investigation +
            "\n\nRecorded requests\n" + android.text.TextUtils.join("\n", records);
    }

    private static String checks(OkHttpClient active, DirectProvider provider, DirectProvider.Playback media, String other,
                                 long failed, long end, long earlier, long earlierEnd) {
        OkHttpClient probe = transport(provider, false).build();
        try {
            StringBuilder result = new StringBuilder("\n\nImmediate checks on the locked endpoint");
            append(result, active, probe, provider, "Failed range", media.path, failed, end);
            if (earlier >= 0) append(result, active, probe, provider, "Earlier successful range", media.path, earlier, earlierEnd);
            if (!other.isEmpty()) append(result, active, probe, provider, "Other item", other, 0, 0);
            else result.append("\nOther item: no second media part resolved");
            append(result, active, probe, provider, "Plex identity", "/identity", -1, -1);
            return result.toString();
        } finally {
            probe.connectionPool().evictAll();
        }
    }

    private static void append(StringBuilder target, OkHttpClient active, OkHttpClient probe, DirectProvider provider,
                               String name, String path, long first, long last) {
        target.append('\n').append(name).append(" · test client: ").append(probe(active, provider, path, first, last))
            .append(" · independent pool: ").append(probe(probe, provider, path, first, last));
    }

    private static String probe(OkHttpClient client, DirectProvider provider, String path, long first, long last) {
        long at = SystemClock.elapsedRealtime();
        String result;
        try (Response reply = client.newCall(request(provider, path, first, last, false)).execute()) {
            result = "HTTP " + reply.code();
        } catch (Exception error) { result = error.getClass().getSimpleName(); }
        return result + " in " + (SystemClock.elapsedRealtime() - at) + " ms";
    }

    private static String resolveOther(DirectProvider provider, DirectProvider.Playback media, String id) {
        if (!id.matches("[0-9]{1,16}") || id.equals(media.item)) return "";
        try { return provider.play(id, false).path; }
        catch (Exception error) { return ""; }
    }

    private static OkHttpClient.Builder transport(DirectProvider provider, boolean fresh) {
        OkHttpClient.Builder client = new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(5, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            .connectionPool(new ConnectionPool(fresh ? 0 : 1, 5, TimeUnit.MINUTES));
        if (provider.origin.startsWith("http:")) client.proxy(java.net.Proxy.NO_PROXY);
        return client;
    }

    private static Request request(DirectProvider provider, String path, long first, long last, boolean fresh)
            throws IOException {
        Request.Builder request = new Request.Builder()
            .url(ServerAddress.requireSameOrigin(provider.origin, provider.origin + path, false).toString())
            .header("Accept-Encoding", "identity");
        for (Map.Entry<String,String> header : DirectProvider.headers(provider.kind, provider.device, provider.token).entrySet())
            request.header(header.getKey(), header.getValue());
        if (fresh) request.header("Connection", "close");
        if (first >= 0) request.header("Range", "bytes=" + first + "-" + last);
        return request.build();
    }

    private static String numeric(String value) {
        return value != null && value.matches("[0-9]{1,19}") ? value : "absent or redacted";
    }

    private static String utc() {
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", java.util.Locale.ROOT);
        format.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return format.format(new java.util.Date());
    }
}
