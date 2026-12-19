package local.jellycast.tv;

import android.os.SystemClock;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IndependentHttpRun {
    private static final long DURATION_MS = 3600000;
    private static final long BYTES_PER_SECOND = 375000;
    private static final long CHUNK = 8 * 1048576L;
    private static final Pattern RANGE = Pattern.compile("bytes (\\d{1,19})-(\\d{1,19})/(\\d{1,19})");
    interface Progress { void update(String message); }

    private IndependentHttpRun() {}

    static String run(DirectProvider provider, DirectProvider.Playback media, boolean bounded, Progress progress) {
        String session = UUID.randomUUID().toString();
        String label = bounded ? "Independent HTTP · 8 MiB ranges" : "Independent HTTP · open range";
        String context = "Playback Lab " + BuildConfig.VERSION_NAME + " · " + label +
            "\n" + provider.plexRoute + " · Endpoint: " + Integer.toHexString(provider.origin.hashCode()) +
            "\nSession: " + session;
        ArrayDeque<String> events = new ArrayDeque<>();
        long start = SystemClock.elapsedRealtime();
        long bytes = 0;
        long total = -1;
        long nextStatus = start;
        long nextPause = start + 60000;
        long paused = 0;
        int requests = 0;
        byte[] buffer = new byte[32768];
        String result = "Stopped";
        String errorExcerpt = "";
        try {
            while (SystemClock.elapsedRealtime() - start < DURATION_MS) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                long first = bytes;
                String requested = "bytes=" + first + "-" + (bounded ? Long.toString(first + CHUNK - 1) : "");
                HttpURLConnection wire = PlexEndpointCheck.open(provider, media.path);
                long requestedAt = SystemClock.elapsedRealtime();
                try {
                    wire.setReadTimeout(12000);
                    wire.setRequestProperty("Range", requested);
                    int status = wire.getResponseCode();
                    requests++;
                    String returned = wire.getHeaderField("Content-Range");
                    Matcher range = RANGE.matcher(returned == null ? "" : returned);
                    boolean hasRange = range.matches();
                    String line = "Request " + requests + " · elapsed " + (requestedAt - start) + " ms · HTTP " + status +
                        " · " + requested + " · headers " + (SystemClock.elapsedRealtime() - requestedAt) +
                        " ms · length " + wire.getContentLengthLong();
                    android.util.Log.i("PlaybackBaseline", "session=" + session + " " + line);
                    events.addLast(line);
                    if (events.size() > 12) events.removeFirst();
                    if (status != 206 && (status != 200 || bounded || first != 0)) {
                        try (InputStream error = wire.getErrorStream()) {
                            if (error != null) {
                                int count = 0;
                                while (count < 512) {
                                    int read = error.read(buffer, count, 512 - count);
                                    if (read < 0) break;
                                    count += read;
                                }
                                errorExcerpt = "\nError body (redacted): " + LabHttpReport.body(java.util.Arrays.copyOf(buffer, count));
                            }
                        }
                        result = "HTTP request rejected · " + LabHttpReport.contentType(wire.getContentType());
                        break;
                    }
                    long expected = wire.getContentLengthLong();
                    if (status == 206) {
                        if (!hasRange) throw new IOException("Missing Content-Range");
                        long returnedFirst = Long.parseLong(range.group(1));
                        long last = Long.parseLong(range.group(2));
                        long size = Long.parseLong(range.group(3));
                        if (returnedFirst != first || last < first || last >= size || (total >= 0 && total != size) ||
                                (bounded && last != Math.min(size - 1, first + CHUNK - 1)))
                            throw new IOException("Unexpected Content-Range");
                        total = size;
                        expected = last - first + 1;
                    }
                    try (InputStream data = wire.getInputStream()) {
                        while (SystemClock.elapsedRealtime() - start < DURATION_MS && (expected < 0 || bytes - first < expected)) {
                            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                            int max = expected < 0 ? buffer.length : (int)Math.min(buffer.length, expected - (bytes - first));
                            int count = data.read(buffer, 0, max);
                            if (count < 0) {
                                if (expected >= 0 && bytes - first != expected) throw new EOFException();
                                break;
                            }
                            bytes += count;
                            long now = SystemClock.elapsedRealtime();
                            if (now >= nextStatus) {
                                progress.update(label + " · " + ((now - start) / 1000) + " s · " + bytes + " bytes");
                                nextStatus = now + 5000;
                            }
                            if (now >= nextPause) {
                                Thread.sleep(3000);
                                paused += 3000;
                                nextPause = now + 60000;
                            }
                            long delay = start + bytes * 1000 / BYTES_PER_SECOND + paused - SystemClock.elapsedRealtime();
                            if (delay > 0) Thread.sleep(delay);
                        }
                    }
                    events.addLast("Request " + requests + " body read " + (bytes - first) + " of " + expected + " bytes");
                    if (events.size() > 12) events.removeFirst();
                    if (SystemClock.elapsedRealtime() - start >= DURATION_MS) { result = "60-minute HTTP sample completed"; break; }
                    if (!bounded || bytes == total) { result = "End of file before the 60-minute target"; break; }
                } finally {
                    wire.disconnect();
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            result = "Stopped by the user or activity";
        } catch (Exception error) {
            result = "Delivery ended: " + error.getClass().getSimpleName();
        }
        return context + "\n" + result + "\nReceived: " + bytes + " bytes · Requests: " + requests + " · Elapsed: " +
            (SystemClock.elapsedRealtime() - start) + " ms" + errorExcerpt + "\n\n" + android.text.TextUtils.join("\n", events);
    }
}
