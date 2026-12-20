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

    record Chunk(byte[] bytes, int length, long total, String validator) {}

    static Chunk download(String url, long first, long last, long size, String etag, byte[] target, OkHttpClient transport, AtomicBoolean closed,
            AtomicReference<Call> inFlight, Consumer<String> trace) throws IOException {
        for (int attempt = 1; ; attempt++) {
            if (closed.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (attempt > 1) {
                try {
                    Thread.sleep(150L * (attempt - 1));
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Plex range cancelled");
                }
                if (closed.get()) throw new InterruptedIOException("Plex range cancelled");
            }
            Request.Builder request = new Request.Builder().url(url).header("Range", "bytes=" + first + "-" + last)
                .header("Accept-Encoding", "identity").header("Connection", "close");
            if (etag != null) request.header("If-Range", etag);
            Call call = transport.newCall(request.build());
            inFlight.set(call);
            if (closed.get()) call.cancel();
            long started = (System.nanoTime() / 1_000_000);
            int status = 0;
            int received = 0;
            try (Response response = call.execute()) {
                status = response.code();
                if ((status == 502 || status == 503 || status == 504) && attempt < 3 &&
                        response.header("Retry-After") == null) continue;
                if (status != 206) throw new IOException("Plex range HTTP " + status);
                PlexByteRange range = PlexByteRange.validate(response.header("Content-Range"), first, last, size);
                String encoding = response.header("Content-Encoding");
                if (encoding != null && !encoding.equalsIgnoreCase("identity"))
                    throw new IOException("Encoded Plex range");
                int expected = Math.toIntExact(range.last() - range.first() + 1);
                String serverTag = response.header("ETag");
                if (etag != null && serverTag != null && !etag.equals(serverTag))
                    throw new IOException("Plex media changed while streaming");
                if (etag == null && serverTag != null && serverTag.startsWith("\"")) etag = serverTag;
                if (response.body() == null || (response.body().contentLength() >= 0 &&
                        response.body().contentLength() != expected))
                    throw new IOException("Incorrect Plex range body length");
                InputStream input = response.body().byteStream();
                while (received < expected) {
                    int read = input.read(target, received, expected - received);
                    if (read == -1) throw new EOFException("Truncated Plex range");
                    received += read;
                }
                if (input.read() != -1) throw new IOException("Oversized Plex range");
                return new Chunk(target, expected, range.total(), etag);
            } finally {
                inFlight.compareAndSet(call, null);
                trace.accept("Plex range=" + first + "-" + last + " HTTP=" + status + " bytes=" + received +
                    " request_ms=" + ((System.nanoTime() / 1_000_000) - started) + " attempt=" + attempt);
            }
        }
    }

}
