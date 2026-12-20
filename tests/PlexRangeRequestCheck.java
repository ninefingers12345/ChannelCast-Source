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
        byte[] expected = {8, 6, 7, 5};
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/media", request -> {
            try (request) {
                requests.incrementAndGet();
                if (!("bytes=" + offset + "-" + (offset + 3)).equals(request.getRequestHeaders().getFirst("Range")) ||
                    !"identity".equals(request.getRequestHeaders().getFirst("Accept-Encoding"))) {
                    request.sendResponseHeaders(400, -1);
                    return;
                }
                if (failures.getAndDecrement() > 0) {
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
        server.start();
        OkHttpClient transport = new OkHttpClient.Builder().followRedirects(false).build();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/media";
            AtomicBoolean cancelled = new AtomicBoolean();
            AtomicReference<Call> inFlight = new AtomicReference<>();
            for (int error : new int[]{502, 503, 504}) {
                status.set(error);
                failures.set(2);
                requests.set(0);
                var result = PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                    transport, cancelled, inFlight, ignored -> {});
                if (requests.get() != 3 || result.total() != 5_000_000_000L || !Arrays.equals(expected, result.bytes()))
                    throw new AssertionError("Incorrect recovery from HTTP " + error);
            }
            wrongOffset.set(true);
            reject(() -> PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                transport, cancelled, inFlight, ignored -> {}));
            wrongOffset.set(false);
            reject(() -> PlexRangeRequest.download(url, offset, offset + 3, 4_999_999_999L, null,
                new byte[4], transport, cancelled, inFlight, ignored -> {}));
            cancelled.set(true);
            reject(() -> PlexRangeRequest.download(url, offset, offset + 3, -1, null, new byte[4],
                transport, cancelled, inFlight, ignored -> {}));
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
