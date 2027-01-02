package local.jellycast.tv;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class PlexRangeRequest {
    private PlexRangeRequest() {}

    static final class Cancelled extends InterruptedIOException {
        Cancelled() { super("Plex range cancelled"); }

        static boolean causedBy(Throwable failure) {
            for (Throwable error = failure; error != null; error = error.getCause())
                if (error instanceof Cancelled) return true;
            return false;
        }
    }
    static final class HttpFailure extends IOException {
        final int status;
        final String retryAfter;

        HttpFailure(int status, String retryAfter) {
            super("Plex media HTTP " + status);
            this.status = status;
            this.retryAfter = retryAfter;
        }
    }

    record Chunk(byte[] bytes, int length, long total, String validator) {}

    static Chunk download(String url, long first, long last, long size, String etag, byte[] target, OkHttpClient transport, AtomicBoolean closed,
            AtomicReference<Call> inFlight, Consumer<String> trace) throws IOException {
        if (first < 0 || last < first || last - first >= target.length)
            throw new IOException("Invalid Plex range window");
        int filled = 0;
        for (int attempt = 0; ; attempt++) {
            if (closed.get() || Thread.currentThread().isInterrupted()) throw new Cancelled();
            long start = first + filled;
            Request.Builder request = new Request.Builder().url(url).header("Range", "bytes=" + start + "-" + last)
                .header("Accept-Encoding", "identity");
            // A truncated response gets one retry on a fresh connection.
            if (attempt != 0) {
                transport.connectionPool().evictAll();
                request.header("Connection", "close");
            }
            if (etag != null) request.header("If-Range", etag);
            Call call = transport.newCall(request.build());
            inFlight.set(call);
            if (closed.get()) call.cancel();
            long started = System.nanoTime();
            int status = 0, received = 0, expected = 0;
            PlexByteRange range = null;
            try (Response response = call.execute()) {
                status = response.code();
                if (status != 206) throw new HttpFailure(status, response.header("Retry-After"));
                range = PlexByteRange.validate(response.header("Content-Range"), start, last, size);
                size = range.total();
                String encoding = response.header("Content-Encoding");
                if (encoding != null && !encoding.equalsIgnoreCase("identity"))
                    throw new IOException("Encoded Plex range");
                expected = Math.toIntExact(range.last() - range.first() + 1);
                String serverTag = response.header("ETag");
                if (etag != null && (filled > 0 || serverTag != null) && !etag.equals(serverTag))
                    throw new IOException("Plex media changed while streaming");
                if (etag == null && serverTag != null && serverTag.startsWith("\"")) etag = serverTag;
                if (response.body() == null || (response.body().contentLength() >= 0 &&
                        response.body().contentLength() != expected))
                    throw new IOException("Incorrect Plex range body length");

                InputStream input = response.body().byteStream();
                try {
                    while (received < expected) {
                        int read = input.read(target, filled + received, expected - received);
                        if (read == -1) throw new EOFException("Truncated Plex range");
                        received += read;
                    }
                    if (input.read() != -1) throw new IOException("Oversized Plex range");
                    return new Chunk(target, filled + expected, size, etag);
                } catch (IOException failure) {
                    if (attempt != 0 || call.isCanceled() || closed.get() || received == expected ||
                            !(failure instanceof EOFException || PlaybackRecovery.interruptedResponse(failure))) throw failure;
                    // Without a strong validator rebuild the unconsumed window from scratch.
                    filled = etag == null ? 0 : filled + received;
                    trace.accept("Plex range interrupted; recovery_offset=" + (first + filled) +
                        " retained_bytes=" + filled + " fresh_connection=true");
                }
            } catch (IOException failure) {
                if (closed.get() || Thread.currentThread().isInterrupted()) throw new Cancelled();
                if (attempt == 0 && status == 0 && !call.isCanceled() && endedBeforeHeaders(failure)) {
                    trace.accept("Plex range connection ended before response headers; fresh_connection=true");
                    continue;
                }
                throw failure;
            } finally {
                inFlight.compareAndSet(call, null);
                String outcome = closed.get() || Thread.currentThread().isInterrupted()
                    ? " cancelled=true" : status == 0 ? " response=none" : " HTTP=" + status;
                trace.accept("Plex range=" + start + "-" + last + outcome +
                    (range == null ? "" : " returned=" + range.first() + "-" + range.last() + "/" + range.total()) +
                    " expected=" + expected + " bytes=" + received +
                    " request_ms=" + ((System.nanoTime() - started) / 1_000_000));
            }
        }
    }

    private static boolean endedBeforeHeaders(IOException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof EOFException) return true;
        }
        return false;
    }
}
