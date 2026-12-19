package local.jellycast.tv;

import android.os.SystemClock;
import java.net.HttpURLConnection;
import java.util.Map;

final class PlexEndpointCheck {
    private PlexEndpointCheck() {}

    static String run(DirectProvider provider, DirectProvider.Playback media, long failedOffset, String otherItem) {
        StringBuilder result = new StringBuilder("Same-origin health checks");
        result.append('\n').append(check(provider, "Identity", "/identity", -1));
        result.append('\n').append(check(provider, "Authenticated metadata", "/library/metadata/" + media.item, -1));
        if (failedOffset >= 0) {
            result.append('\n').append(check(provider, "Original failed byte " + failedOffset, media.path, failedOffset));
        }
        result.append('\n').append(check(provider, "Original comparison byte", media.path, failedOffset == 0 ? 1 : 0));
        if (otherItem.matches("[0-9]{1,16}") && !otherItem.equals(media.item)) {
            try {
                DirectProvider.Playback other = provider.play(otherItem, false);
                result.append('\n').append(check(provider, "Other Plex item byte zero", other.path, 0));
            } catch (Exception failure) {
                result.append("\nOther Plex item resolution: ").append(failure.getClass().getSimpleName());
            }
        } else {
            result.append("\nOther item: add a second rating key before playing to enable this check.");
        }
        return result.toString();
    }

    private static String check(DirectProvider provider, String label, String path, long offset) {
        long start = SystemClock.elapsedRealtime();
        HttpURLConnection request = null;
        try {
            request = open(provider, path);
            request.setRequestProperty("Connection", "close");
            if (offset >= 0) request.setRequestProperty("Range", "bytes=" + offset + "-" + offset);
            int status = request.getResponseCode();
            return label + ": HTTP " + status + " · " + (SystemClock.elapsedRealtime() - start) + " ms";
        } catch (Exception failure) {
            return label + ": " + failure.getClass().getSimpleName() + " · " + (SystemClock.elapsedRealtime() - start) + " ms";
        } finally {
            if (request != null) request.disconnect();
        }
    }

    static HttpURLConnection open(DirectProvider provider, String path) throws Exception {
        HttpURLConnection connection = ServerAddress.open(provider.origin, path, false);
        connection.setConnectTimeout(3500);
        connection.setReadTimeout(3500);
        for (Map.Entry<String,String> h : DirectProvider.headers(provider.kind, provider.device, provider.token).entrySet())
            connection.setRequestProperty(h.getKey(), h.getValue());
        return connection;
    }
}
