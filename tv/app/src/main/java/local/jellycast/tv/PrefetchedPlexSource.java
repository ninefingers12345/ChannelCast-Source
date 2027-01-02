package local.jellycast.tv;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSpec;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import local.jellycast.tv.PlexRangeRequest.Chunk;

/** Two reusable windows provide a continuous, seekable stream to Media3. */
@androidx.media3.common.util.UnstableApi
final class PrefetchedPlexSource extends BaseDataSource {
    private static final int START_WINDOW = 512 * 1024;
    private final OkHttpClient transport;
    private final int window;
    private final Consumer<String> trace;
    private record RangeSession(AtomicReference<Call> inFlight, AtomicBoolean closed) {
        RangeSession() { this(new AtomicReference<>(), new AtomicBoolean()); }
    }
    private RangeSession session;
    private DataSpec spec;
    private long position;
    private long end;
    private long total;
    private String validator;
    private byte[] current;
    private byte[] spare;
    private int cursor;
    private int count;
    private boolean opened;
    private long openedAt;
    private boolean extractorRead;
    private FutureTask<Chunk> prefetch;

    PrefetchedPlexSource(OkHttpClient transport, int windowMiB, Consumer<String> trace) {
        super(true);
        if (windowMiB < 1 || windowMiB > 16) throw new IllegalArgumentException("Plex window must be 1–16 MiB");
        this.transport = transport;
        this.window = windowMiB * 1024 * 1024;
        this.trace = trace;
    }

    @Override public long open(DataSpec request) throws IOException {
        spec = request;
        openedAt = android.os.SystemClock.elapsedRealtime();
        extractorRead = false;
        session = new RangeSession();
        transferInitializing(request);
        position = request.position;
        end = request.length == C.LENGTH_UNSET || request.length > Long.MAX_VALUE - position
            ? Long.MAX_VALUE : position + request.length;
        try {
            use(await(fetch(position, Math.min(START_WINDOW, end - position), -1, null, new byte[START_WINDOW])));
            opened = true;
            transferStarted(request);
            queueNext();
            return end - position;
        } catch (IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    @Override public int read(byte[] target, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (position >= end) return C.RESULT_END_OF_INPUT;
        if (cursor == count) {
            spare = current;
            use(await(prefetch));
            prefetch = null;
            queueNext();
        }
        int copied = Math.min(length, count - cursor);
        System.arraycopy(current, cursor, target, offset, copied);
        cursor += copied;
        position += copied;
        bytesTransferred(copied);
        if (!extractorRead) {
            extractorRead = true;
            trace.accept("Plex range first extractor read offset=" + (position - copied) +
                " bytes=" + copied + " open_elapsed_ms=" + (android.os.SystemClock.elapsedRealtime() - openedAt));
        }
        return copied;
    }

    private void use(Chunk chunk) {
        current = chunk.bytes();
        count = chunk.length();
        cursor = 0;
        total = chunk.total();
        validator = chunk.validator();
        end = Math.min(end, total);
    }

    private void queueNext() {
        long next = position + (count - cursor);
        if (next >= end) return;
        byte[] target = spare != null && spare.length == window ? spare : new byte[window];
        spare = null;
        prefetch = fetch(next, Math.min(window, end - next), total, validator, target);
    }

    private FutureTask<Chunk> fetch(long first, long length, long size, String etag, byte[] target) {
        String url = spec.uri.toString();
        RangeSession owner = session;
        FutureTask<Chunk> task = new FutureTask<>(() -> PlexRangeRequest.download(url, first,
            first + length - 1, size, etag, target, transport, owner.closed(), owner.inFlight(), trace));
        trace.accept("Plex range worker queued active_http=" + transport.dispatcher().runningCallsCount());
        transport.dispatcher().executorService().execute(task);
        return task;
    }

    private static Chunk await(FutureTask<Chunk> task) throws IOException {
        try {
            return task.get();
        } catch (InterruptedException | java.util.concurrent.CancellationException cancelled) {
            if (cancelled instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new PlexRangeRequest.Cancelled();
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof IOException io) throw io;
            throw new IOException("Plex range failed", failure.getCause());
        }
    }

    @Override public Uri getUri() { return spec == null ? null : spec.uri; }

    @Override public void close() {
        RangeSession owner = session;
        session = null;
        if (owner != null) {
            owner.closed().set(true);
            Call call = owner.inFlight().getAndSet(null);
            if (call != null) call.cancel();
        }
        if (prefetch != null && prefetch.cancel(true)) trace.accept("Plex range worker cancelled");
        prefetch = null;
        spec = null;
        current = spare = null;
        validator = null;
        if (opened) {
            opened = false;
            transferEnded();
        }
    }
}
