package local.jellycast.tv;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

final class TrendingFilms {
    private static final int MAX_BYTES = 4096;
    private static final long MAX_AGE = 7 * DirectSchedule.DAY;

    private TrendingFilms() {}

    static JSONObject fetch(String origin) throws Exception {
        HttpURLConnection connection = ServerAddress.open(origin, "/v1/trending-films", BuildConfig.DEBUG);
        try {
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(6000);
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != 200) throw new IOException("Trending Films unavailable.");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[1024];
                for (int count; (count = input.read(chunk)) != -1;) {
                    if (output.size() + count > MAX_BYTES) throw new IOException("Trending Films feed is too large.");
                    output.write(chunk, 0, count);
                }
                return new JSONObject(output.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    static List<String> ids(JSONObject feed, long now) {
        long refreshedAt = feed.optLong("refreshedAt");
        JSONArray rows = feed.optJSONArray("tmdbIds");
        if (rows == null || rows.length() > 100 || refreshedAt < now - MAX_AGE || refreshedAt > now + 60000)
            return null;
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            String id = rows.optString(i);
            if (!id.matches("[1-9][0-9]{0,15}")) return null;
            ids.add(id);
        }
        return ids;
    }

    static List<String> refresh(DirectGuide.Cache cache, long now) {
        String origin = BuildConfig.TRENDING_ORIGIN;
        if (origin.isEmpty()) return Collections.emptyList();
        try {
            JSONObject feed = fetch(origin);
            List<String> ids = ids(feed, now);
            if (ids != null) {
                cache.set("trendingFilms:" + origin, feed.toString());
                return ids;
            }
        } catch (Exception unavailable) {
            // A failed discovery request cannot interrupt a library scan.
        }
        try {
            List<String> cached = ids(new JSONObject(cache.value("trendingFilms:" + origin, "{}")), now);
            return cached == null ? Collections.emptyList() : cached;
        } catch (Exception invalid) { return Collections.emptyList(); }
    }
}
