package local.jellycast.tv;

import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import android.net.Uri;
import java.io.EOFException;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@androidx.media3.common.util.UnstableApi
final class BoundedRangeSource implements DataSource {
    private static final Pattern RANGE = Pattern.compile("bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})");
    private final DataSource wire;
    private final long chunkSize;
    private DataSpec spec;
    private long position;
    private long end;
    private long total;
    private long chunkEnd;
    private boolean opened;

    BoundedRangeSource(DataSource wire, long chunkSize) {
        this.wire = wire;
        this.chunkSize = chunkSize;
    }

    @Override public long open(DataSpec request) throws IOException {
        spec = request;
        position = request.position;
        end = request.length == C.LENGTH_UNSET ? Long.MAX_VALUE : Math.addExact(position, request.length);
        total = -1;
        try {
            openChunk();
            return end - position;
        } catch (IOException | RuntimeException error) {
            try { close(); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    private void openChunk() throws IOException {
        long length = Math.min(chunkSize, end - position);
        opened = true;
        try {
            wire.open(spec.buildUpon().setPosition(position).setLength(length).build());
            String range = firstHeader(wire.getResponseHeaders(), "Content-Range");
            Matcher parsed = RANGE.matcher(range);
            if (!parsed.matches()) throw new IOException("Server did not return a verifiable partial response");
            long first, last, size;
            try {
                first = Long.parseLong(parsed.group(1));
                last = Long.parseLong(parsed.group(2));
                size = Long.parseLong(parsed.group(3));
            } catch (NumberFormatException invalid) {
                throw new IOException("Invalid Content-Range", invalid);
            }
            if (first != position || first > last || last >= size || last - first >= length ||
                    last != Math.min(size - 1, position + length - 1) || (total >= 0 && total != size))
                throw new IOException("Returned range does not match requested media");
            total = size;
            end = Math.min(end, size);
            chunkEnd = last + 1;
        } catch (IOException | RuntimeException error) {
            try { closeChunk(); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    @Override public int read(byte[] target, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (position >= end) return C.RESULT_END_OF_INPUT;
        if (position == chunkEnd) {
            closeChunk();
            openChunk();
        }
        int count = wire.read(target, offset, (int)Math.min(length, chunkEnd - position));
        if (count == C.RESULT_END_OF_INPUT) throw new EOFException("Bounded response ended early");
        position += count;
        return count;
    }

    @Override public Uri getUri() { return wire.getUri(); }

    @Override public Map<String, List<String>> getResponseHeaders() {
        return opened ? wire.getResponseHeaders() : Collections.emptyMap();
    }

    @Override public void addTransferListener(TransferListener listener) { wire.addTransferListener(listener); }

    @Override public void close() throws IOException {
        spec = null;
        closeChunk();
    }

    private void closeChunk() throws IOException {
        if (!opened) return;
        opened = false;
        wire.close();
    }

    private static String firstHeader(Map<String, List<String>> headers, String name) {
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (name.equalsIgnoreCase(entry.getKey()) && !entry.getValue().isEmpty()) return entry.getValue().get(0);
        }
        return "";
    }
}
