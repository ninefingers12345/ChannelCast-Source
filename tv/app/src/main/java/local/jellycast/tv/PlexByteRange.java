package local.jellycast.tv;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

record PlexByteRange(long first, long last, long total) {
    private static final Pattern HEADER = Pattern.compile("bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})");

    static PlexByteRange validate(String header, long start, long requestedLast, long knownTotal) throws IOException {
        Matcher fields = HEADER.matcher(header == null ? "" : header);
        if (fields.matches()) {
            try {
                long first = Long.parseLong(fields.group(1));
                long last = Long.parseLong(fields.group(2));
                long total = Long.parseLong(fields.group(3));
                if (total > last && first == start && last >= first && last == Math.min(requestedLast, total - 1) &&
                        (knownTotal < 0 || knownTotal == total))
                    return new PlexByteRange(first, last, total);
            } catch (NumberFormatException ignored) { }
        }
        throw new IOException("Unexpected Plex Content-Range");
    }
}
