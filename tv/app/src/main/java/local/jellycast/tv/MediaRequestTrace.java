package local.jellycast.tv;

import android.os.SystemClock;
import java.net.InetSocketAddress;
import java.net.Proxy;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;

/** Per-call observations. No request URLs, headers or exception messages are retained. */
final class MediaRequestTrace extends EventListener {
    final long revision;
    final int transport;
    private boolean connectedDuringCall;
    private int connection;
    private long responseAt, connectedAt;
    private volatile long bytes, lastBytesAt;
    private long expected = -1;
    private String contentRange = "";
    private final java.util.function.Consumer<String> diagnostics;
    private String success = "";
    private final long startedAt = SystemClock.elapsedRealtime();

    MediaRequestTrace(long revision, int transport, java.util.function.Consumer<String> diagnostics) {
        this.revision = revision;
        this.transport = transport;
        this.diagnostics = diagnostics;
    }

    @Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
        connectedDuringCall = true;
    }

    @Override public void connectionAcquired(Call call, Connection value) {
        connection = System.identityHashCode(value);
        connectedAt = SystemClock.elapsedRealtime();
    }

    @Override public void responseHeadersEnd(Call call, okhttp3.Response response) {
        responseAt = SystemClock.elapsedRealtime();
        if (response.isSuccessful()) {
            success = "status=" + response.code() + " range=" +
                PlaybackRecovery.safeRange(response.request().header("Range")) + connectionDetails();
        }
    }

    okhttp3.Response observeBody(okhttp3.Response response) {
        okhttp3.ResponseBody body = response.body();
        if (body == null || !response.isSuccessful()) return response;
        expected = body.contentLength();
        String range = response.header("Content-Range", "");
        if (range.length() <= 64 && range.matches("bytes [0-9]+-[0-9]+/[0-9*]+")) contentRange = range;
        okio.BufferedSource stream = okio.Okio.buffer(new okio.ForwardingSource(body.source()) {
            @Override public long read(okio.Buffer sink, long count) throws java.io.IOException {
                try {
                    long read = super.read(sink, count);
                    if (read > 0) {
                        bytes += read;
                        lastBytesAt = SystemClock.elapsedRealtime();
                    }
                    return read;
                } catch (java.io.IOException failure) {
                    diagnostics.accept("Media body interrupted revision=" + revision + connectionDetails() +
                        bodyDetails() + " exception=" + failure.getClass().getSimpleName() +
                        " unexpected_eof=" + PlaybackRecovery.interruptedResponse(failure));
                    throw failure;
                }
            }
        });
        okhttp3.ResponseBody traced = new okhttp3.ResponseBody() {
            @Override public okhttp3.MediaType contentType() { return body.contentType(); }
            @Override public long contentLength() { return body.contentLength(); }
            @Override public okio.BufferedSource source() { return stream; }
        };
        return response.newBuilder().body(traced).build();
    }

    private String bodyDetails() {
        long now = SystemClock.elapsedRealtime();
        return " bytes_received=" + bytes + " bytes_expected=" + expected +
            " returned_range=" + (contentRange.isEmpty() ? "none" : contentRange) +
            " response_lifetime_ms=" + (now - responseAt) +
            " last_byte_ms_ago=" + (lastBytesAt == 0 ? -1 : now - lastBytesAt) +
            " connection_acquired_ms_ago=" + (connectedAt == 0 ? -1 : now - connectedAt);
    }

    String connectionDetails() {
        return " transport=" + Integer.toHexString(transport) +
            " connection=" + Integer.toHexString(connection) +
            " connect_observed=" + connectedDuringCall;
    }

    String successDetails() {
        return success.isEmpty() ? "" : " previous_headers_ms_ago=" +
            (SystemClock.elapsedRealtime() - responseAt) + " previous_" + success + bodyDetails();
    }

    long elapsedMs() {
        return SystemClock.elapsedRealtime() - startedAt;
    }
}
