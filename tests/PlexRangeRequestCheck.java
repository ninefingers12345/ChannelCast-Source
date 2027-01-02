package local.jellycast.tv;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Call;
import okhttp3.OkHttpClient;

final class PlexRangeRequestCheck {
    public static void main(String[] args) throws Exception {
        long offset = 4_500_000_000L;
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger(2);
        AtomicInteger status = new AtomicInteger(503);
        AtomicBoolean wrongOffset = new AtomicBoolean();
        AtomicInteger remotePort = new AtomicInteger();
        byte[] expected = {8, 6, 7, 5};
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/media", request -> {
            try (request) {
                requests.incrementAndGet();
                remotePort.set(request.getRemoteAddress().getPort());
                if (!("bytes=" + offset + "-" + (offset + 3)).equals(request.getRequestHeaders().getFirst("Range")) ||
                    !"identity".equals(request.getRequestHeaders().getFirst("Accept-Encoding"))) {
                    request.sendResponseHeaders(400, -1);
                    return;
                }
                if (failures.getAndDecrement() > 0) {
                    request.getResponseHeaders().set("Retry-After", "7");
                    request.sendResponseHeaders(status.get(), -1);
                    return;
                }
                long first = offset + (wrongOffset.get() ? 1 : 0);
                request.getResponseHeaders().set("Content-Range", "bytes " + first + "-" + (offset + 3) + "/5000000000");
                request.getResponseHeaders().set("ETag", "\"fixture\"");
                request.sendResponseHeaders(206, expected.length);
                request.getResponseBody().write(expected);
            }
        });
        AtomicInteger resumes = new AtomicInteger();
        AtomicInteger emptyResponses = new AtomicInteger();
        server.createContext("/empty-response", request -> {
            try (request) {
                if (emptyResponses.getAndIncrement() == 0) return;
                request.getResponseHeaders().set("Content-Range", "bytes " + offset + "-" + (offset + 3) + "/5000000000");
                request.sendResponseHeaders(206, expected.length);
                request.getResponseBody().write(expected);
            }
        });
        AtomicReference<String> fixture = new AtomicReference<>();
        server.createContext("/truncated", request -> {
            try (request) {
                String[] options = fixture.get().split(":");
                long first = Long.parseLong(options[0]);
                String mode = options[1];
                boolean initial = resumes.getAndIncrement() == 0;
                long start = initial || mode.equals("unvalidated") ? first : first + 2;
                if (!("bytes=" + start + "-" + (first + 3)).equals(request.getRequestHeaders().getFirst("Range")) ||
                    (!initial && !mode.equals("unvalidated") &&
                        !"\"fixture\"".equals(request.getRequestHeaders().getFirst("If-Range")))) {
                    request.sendResponseHeaders(400, -1);
                    return;
                }
                if (!mode.equals("unvalidated"))
                    request.getResponseHeaders().set("ETag", !initial && mode.equals("changed") ? "\"changed\"" : "\"fixture\"");
                request.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + (first + 3) + "/" + (first + 100));
                request.sendResponseHeaders(206, first + 4 - start);
                int index = (int) (start - first);
                request.getResponseBody().write(expected, index, initial ? 2 : mode.equals("repeat") ? 1 : expected.length - index);
            } catch (IOException ignored) {
                // Closing a deliberately short fixed-length fixture response is expected.
            }
        });
        server.start();
        OkHttpClient transport = new OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false).build();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/media";
            AtomicBoolean cancelled = new AtomicBoolean();
            AtomicReference<Call> inFlight = new AtomicReference<>();
            for (int error : new int[]{502, 503, 504}) {
                status.set(error);
                failures.set(1);
                requests.set(0);
                try {
                    PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                        transport, cancelled, inFlight, ignored -> {});
                    throw new AssertionError("Expected HTTP " + error);
                } catch (PlexRangeRequest.HttpFailure rejected) {
                    if (rejected.status != error || !"7".equals(rejected.retryAfter) || requests.get() != 1 || inFlight.get() != null)
                        throw new AssertionError("HTTP failure lost its status, retry delay or cancellation state");
                }
                var result = PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                    transport, cancelled, inFlight, ignored -> {});
                if (requests.get() != 2 || result.total() != 5_000_000_000L || !Arrays.equals(expected, result.bytes()))
                    throw new AssertionError("Incorrect subsequent range after HTTP " + error);
            }
            wrongOffset.set(true);
            reject(() -> PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                transport, cancelled, inFlight, ignored -> {}));
            wrongOffset.set(false);
            PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                transport, cancelled, inFlight, ignored -> {});
            int firstPort = remotePort.get();
            PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                transport, cancelled, inFlight, ignored -> {});
            if (remotePort.get() != firstPort)
                throw new AssertionError("A fully consumed range did not reuse the healthy HTTP connection");
            reject(() -> PlexRangeRequest.download(url, offset, offset + 3, 4_999_999_999L, null,
                new byte[4], transport, cancelled, inFlight, ignored -> {}));
            String truncated = url.replace("/media", "/truncated");
            for (long start : new long[]{2L << 30, 4L << 30, 8L << 30, 20L << 30, 51_647_121_375L}) {
                for (String mode : new String[]{"resume", "unvalidated", "changed", "repeat"}) {
                    resumes.set(0);
                    fixture.set(start + ":" + mode);
                    Checked download = () -> {
                        var chunk = PlexRangeRequest.download(truncated, start, start + 3, -1, null,
                            new byte[4], transport, cancelled, inFlight, ignored -> {});
                        if (!Arrays.equals(expected, chunk.bytes()) || chunk.length() != expected.length)
                            throw new AssertionError("Corrupt recovered bytes at " + start);
                    };
                    if (mode.equals("changed") || mode.equals("repeat")) reject(download);
                    else download.run();
                    if (resumes.get() != 2 || inFlight.get() != null)
                        throw new AssertionError("Incorrect retry or resource lifecycle");
                }
            }
            var entered = new java.util.concurrent.CountDownLatch(1);
            var release = new java.util.concurrent.CountDownLatch(1);
            server.createContext("/pending", exchange -> {
                try (exchange) {
                    entered.countDown();
                    try { release.await(5, java.util.concurrent.TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }
            });
            var result = new AtomicReference<Throwable>();
            var recovered = PlexRangeRequest.download(url.replace("/media", "/empty-response"), offset, offset + 3,
                -1, null, new byte[4], transport, cancelled, inFlight, ignored -> {});
            if (!Arrays.equals(expected, recovered.bytes()) || emptyResponses.get() != 2)
                throw new AssertionError("EOF before response headers did not retry the original range once");
            var trace = new java.util.concurrent.CopyOnWriteArrayList<String>();
            Thread pending = new Thread(() -> {
                try {
                    PlexRangeRequest.download(url.replace("/media", "/pending"), offset, offset + 3, -1, null,
                        new byte[4], transport, cancelled, inFlight, trace::add);
                } catch (IOException failure) { result.set(failure); }
            });
            pending.start();
            try {
                if (!entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    throw new AssertionError("Cancellation fixture never received request");
                cancelled.set(true);
                Call call = inFlight.get();
                if (call == null) throw new AssertionError("Range request was not tracked");
                call.cancel();
                pending.join(5000);
                if (pending.isAlive() || !PlexRangeRequest.Cancelled.causedBy(new IOException(result.get())) ||
                    trace.stream().noneMatch(line -> line.contains("cancelled=true")) ||
                    trace.stream().anyMatch(line -> line.contains("HTTP=0")))
                    throw new AssertionError("Intentional cancellation was not recorded correctly");
                if (PlexRangeRequest.Cancelled.causedBy(new java.net.SocketTimeoutException()))
                    throw new AssertionError("A genuine socket timeout was treated as cancellation");
            } finally { release.countDown(); }
            PlexByteRange.validate("bytes 4-5/6", 4, 10, 6);
            reject(() -> PlexByteRange.validate("bytes 4-5/9223372036854775808", 4, 10, -1));
            System.out.println("Plex range HTTP 502/503/504 recovery, 64-bit offsets, continuity, body and cancellation checks passed.");
        } finally {
            server.stop(0);
            transport.connectionPool().evictAll();
            transport.dispatcher().executorService().shutdownNow();
        }
    }

    private interface Checked { void run() throws IOException; }

    private static void reject(Checked action) throws Exception {
        try {
            action.run();
            throw new AssertionError("Invalid or cancelled range accepted");
        } catch (IOException expected) { }
    }
}
