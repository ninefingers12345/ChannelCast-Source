package local.jellycast.tv;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class DirectGuide {
    private static final Pattern GRID = Pattern.compile("/channels/grid\\?from=(\\d+)&to=(\\d+)");
    private static final Pattern CHANNEL = Pattern.compile("/channels/([a-f0-9-]{36})/guide\\?from=(\\d+)&to=(\\d+)");
    private static final Pattern ENTRY = Pattern.compile("/channels/([a-f0-9-]{36})/programmes/(\\d+)/(\\d+)/(details(?:\\?text=2)?|play(?:/720p)?)");
    private static final Pattern LOCAL_MEDIA = Pattern.compile("/local/media/([a-fA-F0-9-]{1,36})/play(?:/720p)?");
    private static final Pattern LOCAL_EPISODE = Pattern.compile("/local/episodes/([a-fA-F0-9-]{1,36})/play(?:/720p)?");

    static final class Cache extends SQLiteOpenHelper {
        Cache(Context context, String id) {
            super(context, "jellycast-direct-" + id + ".sqlite", null, 1,
                db -> android.util.Log.w("JellyCastGuide", "SQLite corruption detected; database retained"));
        }

        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE media(id TEXT PRIMARY KEY, body TEXT NOT NULL)");
            db.execSQL("CREATE TABLE channel(id TEXT PRIMARY KEY, title TEXT NOT NULL, category TEXT NOT NULL, lineup TEXT NOT NULL)");
            db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY, value TEXT NOT NULL)");
            db.execSQL("CREATE TABLE progress(id TEXT PRIMARY KEY, position INTEGER NOT NULL)");
        }

        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            throw new IllegalStateException("Unsupported catalogue database upgrade.");
        }

        String value(String name, String fallback) {
            try (Cursor result = getReadableDatabase().rawQuery("SELECT value FROM settings WHERE name = ?", new String[]{name})) {
                return result.moveToFirst() ? result.getString(0) : fallback;
            }
        }

        Map<String, String> startupSettings() {
            Map<String, String> settings = new HashMap<>();
            try (Cursor rows = getReadableDatabase().rawQuery(
                    "SELECT name, value FROM settings WHERE name IN ('anchor','customChannels','synced','rotationVaries','rules')",
                    null)) {
                while (rows.moveToNext()) settings.put(rows.getString(0), rows.getString(1));
            }
            return settings;
        }

        Map<String, JSONObject> channelSettings() {
            Map<String, JSONObject> settings = new LinkedHashMap<>();
            try (Cursor rows = getReadableDatabase().rawQuery("SELECT name, value FROM settings WHERE name LIKE 'channel:%'", null)) {
                while (rows.moveToNext()) {
                    try { settings.put(rows.getString(0).substring(8), new JSONObject(rows.getString(1))); }
                    catch (org.json.JSONException ignored) { }
                }
            }
            return settings;
        }

        void set(String name, String value) {
            ContentValues row = new ContentValues();
            row.put("name", name); row.put("value", value);
            getWritableDatabase().replaceOrThrow("settings", null, row);
        }

        long resume(String id) {
            try (Cursor result = getReadableDatabase().rawQuery("SELECT position FROM progress WHERE id = ?", new String[]{id})) {
                return result.moveToFirst() ? result.getLong(0) : 0;
            }
        }

        void progress(String id, long position) {
            ContentValues row = new ContentValues();
            row.put("id", id); row.put("position", position);
            getWritableDatabase().replaceOrThrow("progress", null, row);
        }

        void replace(List<DirectSchedule.Item> items, Map<String,DirectSchedule.Channel> channels, long anchor,
                     boolean varied, String signature, JSONObject libraryCounts) {
            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                db.delete("channel", null, null);
                db.delete("media", null, null);
                for (DirectSchedule.Item item : items) {
                    ContentValues row = new ContentValues();
                    row.put("id", item.id);
                    row.put("body", mediaBody(item));
                    db.insertOrThrow("media", null, row);
                }
                for (Map.Entry<String,DirectSchedule.Channel> row : channels.entrySet()) {
                    DirectSchedule.Channel channel = row.getValue();
                    JSONArray lineup = new JSONArray();
                    for (DirectSchedule.Item item : channel.lineup) lineup.put(item.id);
                    ContentValues values = new ContentValues();
                    values.put("id", row.getKey()); values.put("title", channel.name);
                    values.put("category", channel.category); values.put("lineup", lineup.toString());
                    db.insertOrThrow("channel", null, values);
                }
                set("scheduleRefreshes", "{}");
                set("anchor", Long.toString(anchor));
                set("synced", Long.toString(System.currentTimeMillis()));
                set("ruleVersion", Integer.toString(DirectSchedule.RULE_VERSION));
                set("rotationVaries", Boolean.toString(varied));
                set("catalogueSignature", signature);
                set("libraryCounts", libraryCounts.toString());
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }

        private static final class SavedChannel {
            final String id, title, category;
            final JSONArray lineup;

            SavedChannel(String id, String title, String category, JSONArray lineup) {
                this.id = id;
                this.title = title;
                this.category = category;
                this.lineup = lineup;
            }
        }

        Map<String,DirectSchedule.Channel> read() throws Exception {
            Set<String> needed = new HashSet<>();
            List<SavedChannel> saved = new ArrayList<>();
            SQLiteDatabase db = getReadableDatabase();
            try (Cursor rows = db.rawQuery("SELECT id, title, category, lineup FROM channel ORDER BY rowid", null)) {
                while (rows.moveToNext()) {
                    JSONArray lineup;
                    try { lineup = new JSONArray(rows.getString(3)); }
                    catch (org.json.JSONException invalid) { continue; }
                    saved.add(new SavedChannel(rows.getString(0), rows.getString(1), rows.getString(2), lineup));
                    for (int i = 0; i < lineup.length(); i++) needed.add(lineup.optString(i));
                }
            }
            Map<String,DirectSchedule.Channel> channels = new LinkedHashMap<>();
            if (needed.isEmpty()) return channels;

            Map<String,DirectSchedule.Item> items = new HashMap<>();
            long mediaCount = android.database.DatabaseUtils.queryNumEntries(db, "media");
            if (needed.size() * 3L < mediaCount) {
                // The primary-key index avoids loading unused media bodies on sparse lineups.
                List<String> ids = new ArrayList<>(needed);
                for (int first = 0; first < ids.size(); first += 256) {
                    List<String> batch = ids.subList(first, Math.min(first + 256, ids.size()));
                    String placeholders = android.text.TextUtils.join(",", java.util.Collections.nCopies(batch.size(), "?"));
                    try (Cursor rows = db.rawQuery("SELECT id, body FROM media WHERE id IN (" + placeholders + ")",
                            batch.toArray(new String[0]))) {
                        readNeededMedia(rows, needed, items);
                    }
                }
            } else {
                try (Cursor rows = db.rawQuery("SELECT id, body FROM media", null)) {
                    readNeededMedia(rows, needed, items);
                }
            }
            for (SavedChannel row : saved) {
                List<DirectSchedule.Item> lineup = new ArrayList<>();
                for (int i = 0; i < row.lineup.length(); i++) {
                    DirectSchedule.Item item = items.get(row.lineup.optString(i));
                    if (item != null) lineup.add(item);
                }
                if (!lineup.isEmpty())
                    channels.put(row.id, new DirectSchedule.Channel(row.id, row.title, row.category, lineup));
            }
            return channels;
        }

        private void readNeededMedia(Cursor rows, Set<String> needed, Map<String, DirectSchedule.Item> items) {
            while (!needed.isEmpty() && rows.moveToNext()) {
                String id = rows.getString(0);
                if (!needed.remove(id)) continue;
                try {
                    JSONObject item = new JSONObject(rows.getString(1));
                    if (item.optLong("duration") > 0) items.put(id, readMedia(id, item));
                } catch (org.json.JSONException invalid) {
                    android.util.Log.w("JellyCastGuide", "Skipped unreadable cached media");
                }
            }
        }
    }

    private static DirectSchedule.Item readMedia(String id, JSONObject item) {
        DirectSchedule.Item media = new DirectSchedule.Item(id, item.optString("title"), item.optString("series"),
            item.optString("seriesTitle"), item.optString("genres"), item.optString("studio"), item.optString("country"),
            item.optString("rating"), item.optLong("duration"), item.optLong("added"),
            item.optInt("year"), item.optInt("season"), item.optInt("episode"));
        media.summary = item.optString("summary");
        media.reviewScores = item.optString("reviewScores");
        media.resolution = item.optString("resolution");
        JSONArray libraries = DirectProvider.array(item, "libraries");
        for (int i = 0; i < libraries.length(); i++) media.libraryIds.add(libraries.optString(i));
        return media;
    }

    private static String mediaBody(DirectSchedule.Item item) {
        JSONObject data = DirectProvider.json("title",item.title,"series",item.series,"seriesTitle",item.seriesTitle,
            "genres",item.genres,"studio",item.studio,"country",item.country,"rating",item.rating,
            "duration",item.duration,"added",item.added,"year",item.year,"season",item.season,"episode",item.episode,
            "summary",item.summary,"resolution",item.resolution,
            "libraries",new JSONArray(new java.util.TreeSet<>(item.libraryIds)));
        if (!item.reviewScores.isEmpty()) {
            try { data.put("reviewScores", item.reviewScores); }
            catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        }
        return data.toString();
    }

    private static void digest(java.security.MessageDigest fingerprint, String value) {
        fingerprint.update(value.getBytes(StandardCharsets.UTF_8));
        fingerprint.update((byte)0);
    }

    private static String signature(DirectProvider.Snapshot snapshot, DirectSchedule.Settings settings) throws Exception {
        java.security.MessageDigest fingerprint = java.security.MessageDigest.getInstance("SHA-256");
        digest(fingerprint, DirectProvider.json("version",DirectSchedule.RULE_VERSION,"series",settings.series,
            "films",settings.films,"playlistFilms",settings.playlistFilms,"singleSeries",settings.singleSeries,
            "starterChannels",settings.starterChannels,
            "playlists",settings.playlists,"collections",settings.collections,"order",settings.order,
            "calendarDay",System.currentTimeMillis() / DirectSchedule.DAY).toString());
        for (DirectSchedule.Item item : snapshot.items) {
            digest(fingerprint, item.id);
            digest(fingerprint, mediaBody(item));
        }
        for (DirectSchedule.Group group : snapshot.groups) {
            digest(fingerprint, group.key);
            digest(fingerprint, group.name);
            digest(fingerprint, group.type);
            for (DirectSchedule.Item item : group.items) digest(fingerprint, item.id);
        }
        return android.util.Base64.encodeToString(fingerprint.digest(), android.util.Base64.NO_WRAP);
    }

    final DirectProvider provider;
    final String connection;
    final Cache cache;
    private volatile long anchor;
    private volatile Map<String,DirectSchedule.Channel> channels;

    private JSONObject customChannels() throws org.json.JSONException {
        return new JSONObject(cache.value("customChannels", "{}"));
    }

    JSONArray customDirectory() throws Exception {
        JSONObject definitions = customChannels();
        JSONArray result = new JSONArray();
        java.util.Iterator<String> ids = definitions.keys();
        while (ids.hasNext()) {
            String id = ids.next();
            JSONObject definition = definitions.getJSONObject(id);
            DirectSchedule.Channel channel = channels.get(id);
            result.put(DirectProvider.json("id", id, "definition", definition,
                "summary", channel == null ? new JSONObject() : stationSummary(channel)));
        }
        return result;
    }

    JSONArray cataloguePage(String query, int offset) throws Exception {
        JSONArray result = new JSONArray();
        java.util.Set<String> series = new java.util.HashSet<>();
        String needle = query.trim().toLowerCase(java.util.Locale.ROOT);
        int matched = 0;
        try (Cursor rows = cache.getReadableDatabase().rawQuery("SELECT id, body FROM media ORDER BY rowid", null)) {
            while (rows.moveToNext() && result.length() < 41) {
                JSONObject item = new JSONObject(rows.getString(1));
                String parent = item.optString("series");
                String title = parent.isEmpty() ? item.optString("title") : item.optString("seriesTitle");
                if (!title.toLowerCase(java.util.Locale.ROOT).contains(needle)) continue;
                if (!parent.isEmpty() && !series.add(parent)) continue;
                if (matched++ < offset) continue;
                result.put(DirectProvider.json("key", parent.isEmpty() ? "movie:" + rows.getString(0) : "series:" + parent,
                    "label", title, "type", parent.isEmpty() ? "Film" : "Series"));
            }
        }
        return result;
    }

    private List<JSONObject> titleIndex;
    private String titleSignature;

    private synchronized List<JSONObject> studioIndex() throws Exception {
        String signature = cache.value("catalogueSignature", "");
        if (titleIndex != null && signature.equals(titleSignature)) return titleIndex;
        List<JSONObject> items = new ArrayList<>();
        Map<String, JSONObject> seen = new HashMap<>();
        try (Cursor rows = cache.getReadableDatabase().rawQuery("SELECT id, body FROM media", null)) {
            while (rows.moveToNext()) {
                JSONObject item = new JSONObject(rows.getString(1));
                String parent = item.optString("series");
                boolean tv = !parent.isEmpty();
                String id = tv ? parent : rows.getString(0);
                String key = (tv ? "series:" : "movie:") + id;
                JSONObject indexed = seen.get(key);
                if (indexed == null) {
                    indexed = DirectProvider.json("key", key, "label", item.optString(tv ? "seriesTitle" : "title"),
                        "year", item.optInt("year"), "added", item.optLong("added"), "artId", id, "tv", tv, "genre", item.optString("genres"),
                        "country", item.optString("country"), "studio", item.optString("studio"),
                        "rating", item.optString("rating"), "libraries", new JSONArray());
                    if (!tv) indexed.put("durationMs", item.optLong("duration"));
                    seen.put(key, indexed);
                    items.add(indexed);
                }
                if (item.optLong("added") > indexed.optLong("added")) indexed.put("added", item.optLong("added"));
                JSONArray ids = DirectProvider.array(item, "libraries");
                JSONArray selected = indexed.getJSONArray("libraries");
                for (int i = 0; i < ids.length(); i++) {
                    String library = ids.optString(i);
                    boolean present = false;
                    for (int j = 0; j < selected.length(); j++) present |= library.equals(selected.optString(j));
                    if (!present && !library.isEmpty()) selected.put(library);
                }
            }
        }
        java.util.Collections.sort(items, (left, right) -> left.optString("label").compareToIgnoreCase(right.optString("label")));
        titleSignature = signature;
        titleIndex = items;
        return items;
    }

    JSONArray browserLibraries() throws Exception {
        return new JSONArray(cache.value("libraries", "[]"));
    }

    List<JSONObject> browserTitles() throws Exception {
        return studioIndex();
    }

    List<JSONObject> browserInProgress() throws Exception {
        List<JSONObject> result = new ArrayList<>();
        try (Cursor rows = cache.getReadableDatabase().rawQuery(
                "SELECT media.id, media.body, progress.position FROM progress JOIN media ON media.id = progress.id " +
                "WHERE progress.position > 0 ORDER BY progress.rowid DESC", null)) {
            while (rows.moveToNext() && result.size() < 40) {
                JSONObject programme = browserProgramme(rows.getString(0), new JSONObject(rows.getString(1)), rows.getLong(2));
                if (programme.optLong("resumeMs") > 0) result.add(programme);
            }
        }
        return result;
    }

    JSONObject browserProgramme(String id) throws Exception {
        if (provider.plex()) return provider.plexBrowserProgramme(id);
        try { return provider.jellyfinBrowserProgramme(id); }
        catch (DirectProvider.Rejected unavailable) { if (unavailable.status != 404) throw unavailable; }
        try (Cursor selected = cache.getReadableDatabase().rawQuery("SELECT body FROM media WHERE id = ?", new String[]{id})) {
            if (!selected.moveToFirst()) throw new DirectProvider.Rejected(404);
            return browserProgramme(id, new JSONObject(selected.getString(0)), cache.resume(id));
        }
    }

    private JSONObject browserProgramme(String id, JSONObject item, long position) {
        boolean episode = !item.optString("series").isEmpty();
        long duration = item.optLong("duration");
        return DirectProvider.json("id", "media/" + id, "itemId", id, "title", item.optString("title"),
            "seriesTitle", item.optString("seriesTitle"), "seriesId", item.optString("series"),
            "season", item.optInt("season"), "episode", item.optInt("episode"), "year", item.optInt("year"),
            "summary", item.optString("summary"), "genres", item.optString("genres"), "rating", item.optString("rating"),
            "durationMs", duration, "resolution", item.optString("resolution"),
            "mediaType", episode ? "episode" : "movie", "resumeMs", position < duration ? position : 0);
    }

    JSONArray stationTitles(String kind, String query, String genre, boolean ascending) throws Exception {
        String needle = query.trim().toLowerCase(java.util.Locale.ROOT);
        JSONArray result = new JSONArray();
        List<JSONObject> items = studioIndex();
        for (int i = 0; i < items.size(); i++) {
            JSONObject row = items.get(ascending ? i : items.size() - 1 - i);
            if (row.optBoolean("tv") != kind.equals("tv") ||
                !row.optString("label").toLowerCase(java.util.Locale.ROOT).contains(needle) ||
                (!genre.isEmpty() && !row.optString("genre").contains("|" + genre + "|"))) continue;
            result.put(row);
        }
        return result;
    }

    Map<String,Integer> metadataValues(String category) throws Exception {
        Map<String,Integer> values = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (JSONObject row : studioIndex()) {
            int year = row.optInt("year");
            String raw = category.equals("decade") ? year > 0 ? Integer.toString(year / 10 * 10) : "" : row.optString(category);
            java.util.Set<String> unique = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (String value : raw.split("\\|")) if (!value.trim().isEmpty()) unique.add(value.trim());
            for (String value : unique) {
                Integer count = values.get(value);
                values.put(value, count == null ? 1 : count + 1);
            }
        }
        return values;
    }

    private static boolean matchesValues(JSONObject definition, String category, String value, boolean tags) {
        JSONArray selected = definition.optJSONArray(category);
        if (selected == null || selected.length() == 0) return true;
        for (int i = 0; i < selected.length(); i++) {
            String wanted = selected.optString(i);
            if (tags ? value.toLowerCase(java.util.Locale.ROOT).contains("|" + wanted.toLowerCase(java.util.Locale.ROOT) + "|")
                    : value.equalsIgnoreCase(wanted)) return true;
        }
        return false;
    }

    JSONObject stationPreview(JSONObject definition) throws Exception {
        DirectSchedule.Channel result = customLineup("preview", definition, stationCatalogue(), System.currentTimeMillis(), true);
        if (result == null) return DirectProvider.json("movies", 0, "series", 0, "episodes", 0,
            "duration", 0, "sample", new JSONArray());
        return stationSummary(result, definition.has("recommendationId"));
    }

    private JSONObject stationSummary(DirectSchedule.Channel station) {
        return stationSummary(station, false);
    }

    private JSONObject stationSummary(DirectSchedule.Channel station, boolean recommendation) {
        int movies = 0, episodes = 0;
        long available = 0;
        java.util.Set<String> distinct = new java.util.HashSet<>();
        java.util.Set<String> series = new java.util.HashSet<>();
        JSONArray sample = new JSONArray();
        Map<String, java.util.Set<Integer>> seasons = new LinkedHashMap<>();
        for (DirectSchedule.Item item : station.lineup) {
            if (!distinct.add(item.id)) continue;
            available += item.duration;
            if (item.tv()) {
                series.add(item.series);
                episodes++;
            } else movies++;
            if (recommendation) {
                if (item.tv()) {
                    java.util.Set<Integer> numbers = seasons.get(item.seriesTitle);
                    if (numbers == null) { numbers = new java.util.TreeSet<>(); seasons.put(item.seriesTitle, numbers); }
                    if (item.season >= 0) numbers.add(item.season);
                } else if (sample.length() < 32) sample.put(item.title);
            } else if (sample.length() < 6) sample.put(item.tv() ? item.seriesTitle + "  ·  " + item.title : item.title);
        }
        if (recommendation) {
            for (Map.Entry<String, java.util.Set<Integer>> show : seasons.entrySet()) {
                if (sample.length() >= 32) break;
                sample.put(show.getKey() + (show.getValue().isEmpty() ? "" : "  ·  Seasons " +
                    android.text.TextUtils.join(", ", show.getValue())));
            }
            int remaining = movies + seasons.size() - sample.length();
            if (remaining > 0) sample.put("And " + remaining + " more");
        }
        DirectSchedule.Item first = station.lineup.get(0);
        return DirectProvider.json("movies", movies, "series", series.size(), "episodes", episodes,
            "duration", available, "sample", sample, "artId", first.tv() ? first.series : first.id);
    }

    private List<DirectSchedule.Item> stationCatalogue() throws Exception {
        List<DirectSchedule.Item> catalogue = new ArrayList<>();
        try (Cursor rows = cache.getReadableDatabase().rawQuery("SELECT id, body FROM media", null)) {
            while (rows.moveToNext()) catalogue.add(readMedia(rows.getString(0), new JSONObject(rows.getString(1))));
        }
        return catalogue;
    }

    List<JSONObject> seriesEpisodes(String series) throws Exception {
        if (!series.matches("[a-fA-F0-9-]{1,36}")) return java.util.Collections.emptyList();
        java.util.Map<Long, JSONObject> episodes = new java.util.TreeMap<>();
        try (Cursor rows = cache.getReadableDatabase().rawQuery(
                "SELECT id, body FROM media WHERE body LIKE ? ORDER BY rowid",
                new String[]{"%\"series\":\"" + series + "\"%"})) {
            while (rows.moveToNext()) {
                JSONObject item = new JSONObject(rows.getString(1));
                if (!series.equals(item.optString("series"))) continue;
                int season = item.optInt("season", -1), number = item.optInt("episode", -1);
                if (season < 0 || number < 1) continue;
                long key = ((long)season << 32) + number;
                if (episodes.containsKey(key)) continue;
                String id = rows.getString(0);
                episodes.put(key, DirectProvider.json("id", "local/" + id, "itemId", id, "seriesId", series,
                    "title", item.optString("title"), "seriesTitle", item.optString("seriesTitle"),
                    "season", season, "episode", number, "summary", item.optString("summary"),
                    "durationMs", item.optLong("duration"), "resolution", item.optString("resolution"),
                    "mediaType", "episode"));
            }
        }
        return new ArrayList<>(episodes.values());
    }

    JSONObject nextEpisode(JSONObject current) throws Exception {
        for (JSONObject episode : seriesEpisodes(current.optString("seriesId"))) {
            if (episode.optInt("season") > current.optInt("season") ||
                episode.optInt("season") == current.optInt("season") && episode.optInt("episode") > current.optInt("episode"))
                return episode;
        }
        return null;
    }

    private static String legacyValue(JSONObject definition, String key) {
        return definition.optJSONArray(key) == null ? definition.optString(key) : "";
    }

    private DirectSchedule.Channel customLineup(String id, JSONObject entry, Iterable<DirectSchedule.Item> catalogue, long now) {
        return customLineup(id, entry, catalogue, now, false);
    }

    private DirectSchedule.Channel customLineup(String id, JSONObject entry, Iterable<DirectSchedule.Item> catalogue,
                                                 long now, boolean preview) {
        java.util.Set<String> selections = new java.util.HashSet<>();
        JSONArray selected = DirectProvider.array(entry, "selected");
        for (int i = 0; i < selected.length(); i++) selections.add(selected.optString(i));
        String mode = entry.optString("mode");
        String genre = legacyValue(entry, "genre"), country = legacyValue(entry, "country");
        String studio = legacyValue(entry, "studio"), rating = legacyValue(entry, "rating");
        int decade = entry.optInt("decade");
        java.util.Calendar date = java.util.Calendar.getInstance();
        date.setTimeInMillis(now);
        int currentYear = date.get(java.util.Calendar.YEAR);
        List<DirectSchedule.Item> lineup = new ArrayList<>();
        boolean television = false;
        JSONArray selectedLibraries = DirectProvider.array(entry, "libraries");
        Set<String> allowedLibraries = new HashSet<>();
        for (int j = 0; j < selectedLibraries.length(); j++) allowedLibraries.add(selectedLibraries.optString(j));
        for (DirectSchedule.Item item : catalogue) {
            if (!allowedLibraries.isEmpty() && java.util.Collections.disjoint(allowedLibraries, item.libraryIds)) continue;
            if (mode.equals("playlist")) {
                if (!selections.contains(item.id)) continue;
            } else if (mode.equals("manual")) {
                if (!selections.contains(item.tv() ? "series:" + item.series : "movie:" + item.id)) continue;
            } else if (mode.equals("recentReleases")) {
                if (item.tv() || item.year < currentYear - 1 || item.year > currentYear) continue;
            } else if (mode.equals("recentFilms") || mode.equals("recentTV")) {
                if (item.tv() != mode.equals("recentTV") || item.added <= 0 ||
                    item.added < now - entry.optInt("days", 30) * DirectSchedule.DAY) continue;
            } else {
                if (!matchesValues(entry, "genre", item.genres, true) ||
                    !matchesValues(entry, "country", item.country, true) ||
                    !matchesValues(entry, "studio", item.studio, false) ||
                    !matchesValues(entry, "rating", item.rating, false) ||
                    !matchesValues(entry, "decade", Integer.toString(item.year / 10 * 10), false)) continue;
                if ((entry.optBoolean("filmsOnly") && item.tv()) || (entry.optBoolean("tvOnly") && !item.tv()) || (!genre.isEmpty() && !item.tag(genre)) ||
                    (!country.isEmpty() && !item.country.contains("|" + country + "|")) ||
                    (!studio.isEmpty() && !item.studio.toLowerCase(java.util.Locale.ROOT).contains(studio)) ||
                    (!rating.isEmpty() && !item.rating.equalsIgnoreCase(rating)) ||
                    (decade != 0 && (item.year < decade || item.year >= decade + 10))) continue;
            }
            lineup.add(item);
            television |= item.tv();
        }
        if (lineup.isEmpty()) return null;
        if (mode.equals("playlist")) {
            Map<String, DirectSchedule.Item> matched = new java.util.HashMap<>();
            for (DirectSchedule.Item item : lineup) matched.put(item.id, item);
            List<DirectSchedule.Item> ordered = new ArrayList<>();
            for (int index = 0; index < selected.length(); index++) {
                DirectSchedule.Item item = matched.remove(selected.optString(index));
                if (item != null) ordered.add(item);
            }
            String order = entry.optString("order", "source");
            return new DirectSchedule.Channel(id, entry.optString("name"), "Playlist",
                preview || "source".equals(order) ? ordered : DirectSchedule.rotate(ordered, television, order, id.hashCode()));
        }
        return new DirectSchedule.Channel(id, entry.optString("name"), mode.startsWith("recent") ? "Dynamic" : "Custom",
            preview ? lineup : DirectSchedule.rotate(lineup, television, entry.optString("order", "shuffle"), id.hashCode()));
    }

    synchronized void saveCustom(String id, JSONObject entry) throws Exception {
        if (id == null) id = UUID.randomUUID().toString();
        JSONObject definitions = customChannels();
        Map<String,DirectSchedule.Channel> updated = new LinkedHashMap<>(channels);
        if (entry == null) {
            if (!definitions.has(id)) return;
            definitions.remove(id);
            updated.remove(id);
        } else {
            DirectSchedule.Channel channel = customLineup(id, entry, stationCatalogue(), System.currentTimeMillis());
            if (channel == null) throw new IllegalStateException("No matching programmes in the saved libraries.");
            definitions.put(id, entry);
            updated.put(id, channel);
        }
        SQLiteDatabase db = cache.getWritableDatabase();
        db.beginTransaction();
        try {
            cache.set("customChannels", definitions.toString());
            if (entry == null) {
                db.delete("channel", "id = ?", new String[]{id});
                cache.set("channel:" + id, "{}");
                cache.set("order:" + id, "");
            }
            else {
                DirectSchedule.Channel channel = updated.get(id);
                ContentValues values = new ContentValues();
                JSONArray lineup = new JSONArray();
                for (DirectSchedule.Item item : channel.lineup) lineup.put(item.id);
                values.put("id", id);
                values.put("title", channel.name);
                values.put("category", channel.category);
                values.put("lineup", lineup.toString());
                db.replaceOrThrow("channel", null, values);
            }
            JSONObject history = scheduleRefreshes();
            history.remove(id);
            cache.set("scheduleRefreshes", history.toString());
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        fixedCycleChannels = fixedCycles(definitions);
        channels = updated;
    }
    private volatile Set<String> fixedCycleChannels = java.util.Collections.emptySet();

    private static Set<String> fixedCycles(JSONObject definitions) {
        Set<String> ids = new HashSet<>();
        java.util.Iterator<String> keys = definitions.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            JSONObject definition = definitions.optJSONObject(id);
            if (definition != null && "unique".equals(definition.optString("order"))) ids.add(id);
        }
        return ids;
    }

    private int rotationShift(DirectSchedule.Channel channel, long cycle) {
        return channel.shift(cycle, varyCycles && !fixedCycleChannels.contains(channel.key));
    }

    private volatile boolean varyCycles;
    private DirectProvider.Playback playing;
    private DirectProvider playingProvider;

    DirectGuide(Context context, String connection, DirectProvider provider) throws Exception {
        this.provider = provider; this.connection = connection;
        cache = new Cache(context, connection);
        Map<String, String> savedSettings = cache.startupSettings();
        try { anchor = Long.parseLong(savedSettings.getOrDefault("anchor", "0")); }
        catch (NumberFormatException invalid) { anchor = 0; }
        channels = cache.read();
        Map<String, DirectSchedule.Channel> visible = new LinkedHashMap<>(channels);
        JSONObject savedCustom = new JSONObject(savedSettings.getOrDefault("customChannels", "{}"));
        fixedCycleChannels = fixedCycles(savedCustom);
        for (String legacyKey : new String[]{"recent", "recent-tv"}) {
            String generatedId = UUID.nameUUIDFromBytes((connection + "/" + legacyKey).getBytes(StandardCharsets.UTF_8)).toString();
            if (!savedCustom.has(generatedId)) visible.remove(generatedId);
        }
        channels = visible;
        if (anchor <= 0 && !channels.isEmpty()) {
            // Lineups are usable even if the stored schedule start is missing.
            long now = System.currentTimeMillis();
            long reference = now;
            try {
                long synced = Long.parseLong(savedSettings.getOrDefault("synced", "0"));
                if (synced > 0 && synced <= now) reference = synced;
            } catch (NumberFormatException ignored) { }
            anchor = reference - reference % DirectSchedule.DAY;
            cache.set("anchor", Long.toString(anchor));
        }
        String storedMode = savedSettings.getOrDefault("rotationVaries", "");
        if (storedMode.isEmpty()) {
            try {
                storedMode = Boolean.toString(varies(new JSONObject(savedSettings.getOrDefault("rules", "{}")).optString("order", "shuffle")));
            } catch (org.json.JSONException ignored) { }
        }
        varyCycles = Boolean.parseBoolean(storedMode);
    }

    boolean ready() { return anchor > 0 && !channels.isEmpty(); }

    private static boolean varies(String order) { return order.equals("shuffle") || order.equals("random"); }

    void refresh(JSONArray libraries, DirectSchedule.Settings settings) throws Exception {
        refresh(libraries, settings, (stage, completed, total) -> {});
    }

    void refresh(JSONArray libraries, DirectSchedule.Settings settings, DirectProvider.Progress progress) throws Exception {
        // Fetch and build independently. Existing channels remain readable on a failed refresh.
        long started = android.os.SystemClock.elapsedRealtime();
        progress.phase(0, "Reading selected libraries from " + provider.name);
        DirectProvider.Snapshot snapshot = provider.scan(libraries, settings.playlists, settings.collections, progress);
        if (snapshot.items.isEmpty())
            throw new IllegalStateException("The media server returned no playable titles. The saved guide was kept.");
        JSONObject previousCounts;
        try { previousCounts = new JSONObject(cache.value("libraryCounts", "{}")); }
        catch (org.json.JSONException invalid) { previousCounts = new JSONObject(); }
        for (int i = 0; i < libraries.length(); i++) {
            JSONObject library = libraries.getJSONObject(i);
            String id = library.optString("id");
            if (previousCounts.optInt(id) > 0 && snapshot.libraryCounts.optInt(id) == 0)
                throw new IllegalStateException("A previously populated library returned no playable titles. The saved guide was kept.");
        }
        DirectProvider.timing("catalogue", started);
        long now = System.currentTimeMillis();
        progress.phase(1, "Checking for library changes");
        String signature = signature(snapshot, settings);
        if (ready() && signature.equals(cache.value("catalogueSignature", ""))) {
            cache.set("synced", Long.toString(now));
            cache.set("libraryCounts", snapshot.libraryCounts.toString());
            return;
        }
        long epoch = anchor <= 0 ? now - now % DirectSchedule.DAY : anchor;
        Map<String,DirectSchedule.Channel> next = new LinkedHashMap<>();
        Map<String, DirectSchedule.Item> available = new HashMap<>();
        for (DirectSchedule.Item item : snapshot.items) available.put(item.id, item);
        progress.update("Creating your personal channels", 0, 0);
        started = android.os.SystemClock.elapsedRealtime();
        for (DirectSchedule.Channel channel : DirectSchedule.generate(snapshot.items, snapshot.groups, settings, connection.hashCode(), now)) {
            String id = UUID.nameUUIDFromBytes((connection + "/" + channel.key).getBytes(StandardCharsets.UTF_8)).toString();
            next.put(id, channel);
        }
        DirectProvider.timing("channels_and_rotations", started);
        progress.phase(2, next.size() + " channels generated · Saving the programme guide");
        started = android.os.SystemClock.elapsedRealtime();
        synchronized (this) {
            for (Map.Entry<String, DirectSchedule.Channel> entry : next.entrySet()) {
                String id = entry.getKey();
                DirectSchedule.Channel channel = entry.getValue();
                JSONArray extras = new JSONArray(cache.value("extraGenerated:" + id, "[]"));
                if (extras.length() == 0 && "[]".equals(cache.value("excludeGenerated:" + id, "[]"))) continue;
                List<DirectSchedule.Item> merged = new ArrayList<>(channel.lineup);
                Set<String> used = new HashSet<>();
                for (DirectSchedule.Item item : merged) used.add(item.id);
                for (int i = 0; i < extras.length(); i++) {
                    DirectSchedule.Item item = available.get(extras.getString(i));
                    if (item != null && used.add(item.id)) merged.add(item);
                }
                JSONArray source = new JSONArray();
                for (DirectSchedule.Item item : merged) source.put(item.id);
                cache.set("sourceGenerated:" + id, source.toString());
                entry.setValue(applyGeneratedExclusions(id,
                    new DirectSchedule.Channel(channel.key, channel.name, channel.category, merged)));
            }
            // Keep existing public-list channels playable without contacting a list provider.
            for (Map.Entry<String, DirectSchedule.Channel> existing : channels.entrySet()) {
                DirectSchedule.Channel previous = existing.getValue();
                if (next.containsKey(existing.getKey()) || !DirectSchedule.LIVE_CHANNELS.equals(previous.category)) continue;
                List<DirectSchedule.Item> retained = new ArrayList<>();
                for (DirectSchedule.Item original : previous.lineup) {
                    DirectSchedule.Item item = available.get(original.id);
                    if (item != null) retained.add(item);
                }
                if (!retained.isEmpty())
                    next.put(existing.getKey(), new DirectSchedule.Channel(previous.key, previous.name, previous.category, retained));
            }
            JSONObject definitions = customChannels();
            java.util.Iterator<String> ids = definitions.keys();
            while (ids.hasNext()) {
                String id = ids.next();
                DirectSchedule.Channel channel = customLineup(id, definitions.getJSONObject(id), snapshot.items, now);
                if (channel != null) next.put(id, channel);
            }
            if (next.isEmpty())
                throw new IllegalStateException("No playable channel schedules could be generated. The saved guide was kept.");
            for (DirectSchedule.Channel lineup : next.values())
                if (lineup.lineup.isEmpty() || lineup.duration() <= 0)
                    throw new IllegalStateException("A replacement schedule was invalid. The saved guide was kept.");
            java.util.Set<String> previouslyGenerated = new java.util.HashSet<>(channels.keySet());
            cache.replace(snapshot.items, next, epoch, varies(settings.order), signature, snapshot.libraryCounts);
            savePlaylistSourceOrder(snapshot.groups, next);
            anchor = epoch;
            channels = next;
            varyCycles = varies(settings.order);
            for (String id : next.keySet()) {
                String override = cache.value("order:" + id, "");
                if (override.isEmpty() && !previouslyGenerated.contains(id) && settings.starterChannels &&
                    "Playlist".equals(next.get(id).category)) override = "random";
                if (!override.isEmpty()) try { refreshSchedules(id, override); }
                catch (Exception error) { android.util.Log.w("JellyCastGuide", "Advanced channel rotation could not be restored"); }
            }
        }
        DirectProvider.timing("catalogue_commit", started);
    }

    private DirectSchedule.Channel applyGeneratedExclusions(String id, DirectSchedule.Channel base) throws org.json.JSONException {
        JSONArray exclusions = new JSONArray(cache.value("excludeGenerated:" + id, "[]"));
        if (exclusions.length() == 0) return base;
        Set<String> excluded = new HashSet<>();
        for (int i = 0; i < exclusions.length(); i++) excluded.add(exclusions.getString(i));
        List<DirectSchedule.Item> lineup = new ArrayList<>();
        for (DirectSchedule.Item item : base.lineup) if (!excluded.contains(item.id)) lineup.add(item);
        return lineup.isEmpty() ? base : new DirectSchedule.Channel(base.key, base.name, base.category, lineup);
    }

    synchronized JSONArray generatedContent(String id) throws Exception {
        DirectSchedule.Channel channel = channels.get(id);
        if (channel == null || customChannels().has(id)) return new JSONArray();
        JSONArray source = new JSONArray(cache.value("sourceGenerated:" + id, "[]"));
        if (source.length() == 0) for (DirectSchedule.Item item : channel.lineup) source.put(item.id);
        Set<String> included = new HashSet<>();
        for (DirectSchedule.Item item : channel.lineup) included.add(item.id);
        Map<String, DirectSchedule.Item> catalogue = new HashMap<>();
        for (DirectSchedule.Item item : stationCatalogue()) catalogue.put(item.id, item);
        JSONArray result = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            DirectSchedule.Item item = catalogue.get(source.getString(i));
            if (item != null) result.put(DirectProvider.json("id", item.id,
                "title", item.tv() ? item.seriesTitle + " - " + item.title : item.title,
                "included", included.contains(item.id)));
        }
        return result;
    }

    synchronized JSONArray compatibleGeneratedContent(String id, String query) throws Exception {
        DirectSchedule.Channel channel = channels.get(id);
        if (channel == null || customChannels().has(id)) return new JSONArray();
        Set<String> current = new HashSet<>();
        for (DirectSchedule.Item item : channel.lineup) current.add(item.id);
        String token = query.trim().toLowerCase(java.util.Locale.ROOT);
        boolean television = channel.lineup.get(0).tv();
        JSONArray matches = new JSONArray();
        if (token.isEmpty()) return matches;
        for (DirectSchedule.Item item : stationCatalogue()) {
            if (!item.playable() || item.tv() != television || current.contains(item.id)) continue;
            String label = item.tv() ? item.seriesTitle + " - " + item.title : item.title;
            if (label.toLowerCase(java.util.Locale.ROOT).contains(token)) {
                matches.put(DirectProvider.json("id", item.id, "title", label));
                if (matches.length() == 100) break;
            }
        }
        return matches;
    }

    synchronized void addGeneratedContent(String id, JSONArray choices, boolean[] selected) throws Exception {
        JSONArray items = generatedContent(id);
        Map<String, JSONObject> existing = new HashMap<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            existing.put(item.getString("id"), item);
        }
        JSONArray extras = new JSONArray(cache.value("extraGenerated:" + id, "[]"));
        for (int i = 0; i < choices.length(); i++) {
            if (!selected[i]) continue;
            JSONObject choice = choices.getJSONObject(i);
            String itemId = choice.getString("id");
            JSONObject member = existing.get(itemId);
            if (member != null) member.put("included", true);
            else {
                choice.put("included", true);
                items.put(choice);
                extras.put(itemId);
            }
        }
        boolean[] included = new boolean[items.length()];
        for (int i = 0; i < items.length(); i++) included[i] = items.getJSONObject(i).optBoolean("included");
        saveGeneratedContent(id, items, included, extras);
    }

    synchronized void restoreGeneratedContent(String id) throws Exception {
        JSONArray selection = generatedContent(id);
        JSONArray extras = new JSONArray(cache.value("extraGenerated:" + id, "[]"));
        Set<String> added = new HashSet<>();
        for (int i = 0; i < extras.length(); i++) added.add(extras.getString(i));
        JSONArray source = new JSONArray();
        for (int i = 0; i < selection.length(); i++) {
            JSONObject item = selection.getJSONObject(i);
            if (!added.contains(item.getString("id"))) source.put(item);
        }
        boolean[] included = new boolean[source.length()];
        java.util.Arrays.fill(included, true);
        saveGeneratedContent(id, source, included, new JSONArray());
    }

    synchronized void saveGeneratedContent(String id, JSONArray selection, boolean[] included) throws Exception {
        saveGeneratedContent(id, selection, included, null);
    }

    private void saveGeneratedContent(String id, JSONArray selection, boolean[] included, JSONArray extras) throws Exception {
        DirectSchedule.Channel channel = channels.get(id);
        if (channel == null || customChannels().has(id)) throw new IllegalStateException("Channel is unavailable.");
        Map<String, DirectSchedule.Item> catalogue = new HashMap<>();
        for (DirectSchedule.Item item : stationCatalogue()) catalogue.put(item.id, item);
        JSONArray source = new JSONArray(), exclusions = new JSONArray(), saved = new JSONArray();
        List<DirectSchedule.Item> lineup = new ArrayList<>();
        for (int i = 0; i < selection.length(); i++) {
            String itemId = selection.getJSONObject(i).getString("id");
            DirectSchedule.Item item = catalogue.get(itemId);
            if (item == null) throw new IllegalStateException("The library changed. Open the channel again.");
            source.put(itemId);
            if (included[i]) {
                lineup.add(item);
                saved.put(itemId);
            } else exclusions.put(itemId);
        }
        if (lineup.isEmpty()) throw new IllegalStateException("Keep at least one programme in the channel.");
        DirectSchedule.Channel updated = new DirectSchedule.Channel(channel.key, channel.name, channel.category, lineup);
        SQLiteDatabase db = cache.getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("lineup", saved.toString());
            db.update("channel", values, "id = ?", new String[]{id});
            cache.set("sourceGenerated:" + id, source.toString());
            cache.set("excludeGenerated:" + id, exclusions.toString());
            if (extras != null) cache.set("extraGenerated:" + id, extras.toString());
            JSONObject history = scheduleRefreshes();
            history.remove(id);
            cache.set("scheduleRefreshes", history.toString());
            // Publish the edited lineup after committing it.
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        Map<String, DirectSchedule.Channel> next = new LinkedHashMap<>(channels);
        next.put(id, updated);
        channels = next;
        String order = cache.value("order:" + id, "");
        if (!order.isEmpty()) refreshSchedules(id, order);
    }

    private void savePlaylistSourceOrder(List<DirectSchedule.Group> groups,
            Map<String, DirectSchedule.Channel> generated) {
        Map<String, DirectSchedule.Group> playlists = new HashMap<>();
        for (DirectSchedule.Group group : groups) {
            if ("Playlist".equals(group.type)) playlists.put(group.key, group);
        }
        for (Map.Entry<String, DirectSchedule.Channel> row : generated.entrySet()) {
            DirectSchedule.Channel channel = row.getValue();
            int suffix = channel.key.lastIndexOf('-');
            if (!"Playlist".equals(channel.category) || suffix < 0) continue;
            DirectSchedule.Group source = playlists.get(channel.key.substring(0, suffix));
            if (source == null) continue;
            Set<String> members = new HashSet<>();
            for (DirectSchedule.Item item : channel.lineup) members.add(item.id);
            JSONArray sequence = new JSONArray();
            for (DirectSchedule.Item item : source.items) {
                if (members.remove(item.id)) sequence.put(item.id);
            }
            cache.set("playlistSource:" + row.getKey(), sequence.toString());
        }
    }


    private JSONObject preference(String id) {
        try { return new JSONObject(cache.value("channel:" + id, "{}")); }
        catch (org.json.JSONException invalid) { return new JSONObject(); }
    }

    private boolean enabled(DirectSchedule.Channel channel, JSONObject preference, boolean starter) {
        return preference.optBoolean("enabled", (!starter && !channel.category.equals(DirectSchedule.LIVE_CHANNELS))
            || channel.defaultStarter || channel.category.equals("Custom") || channel.category.equals("Dynamic"));
    }

    synchronized void saveStarterChannels(java.util.Set<String> selected) throws org.json.JSONException {
        SQLiteDatabase db = cache.getWritableDatabase();
        db.beginTransaction();
        try {
            Map<String,JSONObject> preferences = cache.channelSettings();
            for (String id : channels.keySet()) {
                JSONObject preference = preferences.get(id);
                if (preference == null) preference = new JSONObject();
                preference.put("enabled", selected.contains(id));
                cache.set("channel:" + id, preference.toString());
            }
            cache.set("starterChannels", "true");
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    synchronized JSONArray directory() {
        JSONArray result = new JSONArray();
        Map<String,JSONObject> preferences = cache.channelSettings();
        boolean starter = Boolean.parseBoolean(cache.value("starterChannels", "false"));
        JSONObject definitions;
        try { definitions = customChannels(); } catch (org.json.JSONException invalid) { definitions = new JSONObject(); }
        List<Map.Entry<String,DirectSchedule.Channel>> rows = new ArrayList<>(channels.entrySet());
        java.util.Calendar date = java.util.Calendar.getInstance();
        java.util.Collections.sort(rows, (left, right) -> {
            int order = Integer.compare(channelRank(preferences.get(left.getKey())), channelRank(preferences.get(right.getKey())));
            return order != 0 ? order : Boolean.compare(DirectSchedule.activeSeason(right.getValue().category, date),
                DirectSchedule.activeSeason(left.getValue().category, date));
        });
        for (Map.Entry<String,DirectSchedule.Channel> row : rows) {
            JSONObject set = preferences.get(row.getKey());
            if (set == null) set = new JSONObject();
            DirectSchedule.Channel channel = row.getValue();
            JSONObject custom = definitions.optJSONObject(row.getKey());
            DirectSchedule.Item first = channel.lineup.get(0);
            result.put(DirectProvider.json("id",row.getKey(),"name",set.optString("name", channel.name),
                "category",channel.category.startsWith("Seasonal:") ? "Seasonal" : channel.category,
                "seasonal",DirectSchedule.activeSeason(channel.category, date),"defaultStarter",channel.defaultStarter,"enabled",enabled(channel,set,starter),"favourite",set.optBoolean("favourite",false),
                "generated", custom == null, "television", first.tv(), "hasArtwork", custom != null, "artStyle", custom == null ? 0 : custom.optInt("artStyle"),
                "artId", custom == null ? "" : first.tv() ? first.series : first.id));
        }
        return result;
    }

    private static int channelRank(JSONObject preference) { return preference == null ? 0 : preference.optInt("rank"); }

    synchronized void configure(String id, String name, boolean enabled, boolean favourite, boolean moveFirst) {
        if (!channels.containsKey(id)) return;
        int rank = channelRank(preference(id));
        if (moveFirst) {
            for (JSONObject row : cache.channelSettings().values()) rank = Math.min(rank, channelRank(row));
            rank--;
        }
        cache.set("channel:" + id, DirectProvider.json("name",name,"enabled",enabled,"favourite",favourite,"rank",rank).toString());
    }

    private JSONObject entry(String id, DirectSchedule.Channel channel, long cycle, int index, long now, int shift) {
        DirectSchedule.Item item = channel.programme(index, shift);
        long start = anchor + cycle * channel.duration() + channel.start(index, shift);
        long end = start + item.duration;
        return DirectProvider.json("id",id + "/" + cycle + "/" + index,"title",
            item.tv() ? item.seriesTitle + " - " + item.title : item.title, "startsAt",start,"endsAt",end,"durationMs",item.duration,
            "live",start <= now && now < end,"season",item.season,"episode",item.episode,
            "mediaType",item.tv() ? "episode" : "movie","seriesTitle",item.seriesTitle,"episodeTitle",item.tv() ? item.title : "",
            "seriesId",item.series,"itemId",item.id,
            "summary",item.summary,"resolution",item.resolution,"reviewScores",item.reviewScores);
    }

    private JSONObject scheduleRefreshes() {
        try {
            JSONObject root = new JSONObject(cache.value("scheduleRefreshes", "{}"));
            java.util.Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                JSONArray events = root.optJSONArray(keys.next());
                if (events == null) { keys.remove(); continue; }
                for (int i = events.length() - 1; i >= 0; i--) {
                    JSONObject event = events.optJSONObject(i);
                    if (event == null || event.optLong("cycle", -1) < 0 || event.optInt("cut", -1) < 0)
                        events.remove(i);
                }
            }
            return root;
        }
        catch (org.json.JSONException ignored) { return new JSONObject(); }
    }

    synchronized int refreshSchedules(String onlyChannel) throws org.json.JSONException {
        return refreshSchedules(onlyChannel, null);
    }

    String channelOrder(String id) {
        String defaultOrder;
        try { defaultOrder = new JSONObject(cache.value("rules", "{}")).optString("order", "shuffle"); }
        catch (org.json.JSONException ignored) { defaultOrder = "shuffle"; }
        String saved = cache.value("order:" + id, "");
        return saved.isEmpty() ? defaultOrder : saved;
    }

    record ScheduleRefresh(int updated, int failed) {}

    synchronized int refreshSchedules(String onlyChannel, String order) throws org.json.JSONException {
        ScheduleRefresh result = refreshSchedules(onlyChannel, order, (stage, completed, total) -> {});
        if (result.failed() != 0 && result.updated() == 0)
            throw new IllegalStateException("Replacement scheduling failed. The saved schedules were kept.");
        return result.updated();
    }

    synchronized ScheduleRefresh refreshSchedules(String onlyChannel, String order, DirectProvider.Progress progress)
            throws org.json.JSONException {
        if (!ready()) throw new IllegalStateException("No saved schedules are available. Use Recover programme guide.");
        JSONObject refreshes = scheduleRefreshes();
        int updated = 0, failed = 0, processed = 0;
        int total = onlyChannel == null ? channels.size() : 1;
        long elapsed = Math.max(0, System.currentTimeMillis() - anchor);
        for (Map.Entry<String, DirectSchedule.Channel> pair : channels.entrySet()) {
            String id = pair.getKey();
            DirectSchedule.Channel base = pair.getValue();
            int size = base.lineup.size();
            if (onlyChannel != null && !onlyChannel.equals(id)) continue;
            progress.update("Generating channel schedules", ++processed, total);
            if (size < 2) continue;
            try {
                refreshSchedule(id, base, elapsed, order, refreshes);
                updated++;
            } catch (org.json.JSONException | IllegalStateException | IndexOutOfBoundsException invalid) {
                failed++;
                android.util.Log.w("JellyCastGuide", "Retained channel schedule: " + invalid.getClass().getSimpleName());
            }
        }
        if (updated != 0) {
            progress.update("Saving channel schedules", processed, total);
            SQLiteDatabase db = cache.getWritableDatabase();
            db.beginTransaction();
            try {
                cache.set("scheduleRefreshes", refreshes.toString());
                if (onlyChannel != null && order != null) cache.set("order:" + onlyChannel, order);
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
        return new ScheduleRefresh(updated, failed);
    }

    private void refreshSchedule(String id, DirectSchedule.Channel base, long elapsed, String order, JSONObject refreshes)
            throws org.json.JSONException {
            int size = base.lineup.size();
            long cycle = elapsed / base.duration();
            JSONArray savedHistory = DirectProvider.array(refreshes, id);
            JSONArray history = new JSONArray();
            for (int i = 0; i < savedHistory.length(); i++) history.put(savedHistory.getJSONObject(i));
            DirectSchedule.Channel current = refreshedRotation(base, cycle, history);
            int shift = current == base ? rotationShift(base, cycle) : 0;
            int cut = current.at(elapsed % base.duration(), shift) + 1;
            if (size - cut < 2) { cycle++; cut = 0; }
            while (history.length() > 0) {
                JSONObject last = history.optJSONObject(history.length() - 1);
                if (last.optLong("cycle") < cycle || last.optLong("cycle") == cycle && last.optInt("cut") < cut) break;
                history.remove(history.length() - 1);
            }
            // Preserve the past occurrence mapping and replace the untouched suffix.
            history.put(DirectProvider.json("cycle", cycle, "cut", cut, "complete", true,
                "order", order == null ? channelOrder(id) : order, "seed",
                java.util.concurrent.ThreadLocalRandom.current().nextLong()));
            DirectSchedule.Channel candidate = refreshedRotation(base, cycle, history);
            if (candidate.lineup.size() != size || candidate.duration() != base.duration())
                throw new IllegalStateException("A replacement schedule was invalid. The saved guide was kept.");
            long oldestCycle = Math.max(0, (elapsed - 9 * DirectSchedule.DAY) / base.duration());
            int keep = 0;
            while (keep + 1 < history.length() && history.optJSONObject(keep + 1).optLong("cycle") < oldestCycle) keep++;
            while (keep-- > 0) history.remove(0);
            refreshes.put(id, history);
    }

    private DirectSchedule.Channel refreshedRotation(DirectSchedule.Channel channel, long cycle, JSONArray history) {
        int first = 0;
        while (first < history.length() && history.optJSONObject(first).optLong("cycle") < cycle) first++;
        if (first == 0 && (history.length() == 0 || history.optJSONObject(0).optLong("cycle") > cycle))
            return channel;
        int size = channel.lineup.size();
        int shift = rotationShift(channel, cycle);
        java.util.List<DirectSchedule.Item> items = new java.util.ArrayList<>(size);
        for (int i = 0; i < size; i++) items.add(channel.programme(i, shift));
        for (int i = Math.max(0, first - 1); i < history.length(); i++) {
            JSONObject event = history.optJSONObject(i);
            long eventCycle = event.optLong("cycle");
            if (eventCycle > cycle) break;
            int cut = eventCycle < cycle ? 0 : Math.max(0, Math.min(size, event.optInt("cut")));
            if (size - cut < 2) continue;
            java.util.List<DirectSchedule.Item> suffix = items.subList(cut, size);
            String order = event.optString("order", "shuffle");
            long seed = event.optLong("seed") ^ cycle;
            java.util.List<DirectSchedule.Item> next = event.optBoolean("complete") ?
                DirectSchedule.rotateFullSchedule(new java.util.ArrayList<>(suffix), items.get(0).tv(), order, seed) :
                DirectSchedule.rotate(new java.util.ArrayList<>(suffix), items.get(0).tv(), order, seed);
            // Legacy rotations sampled episodes to form a channel and can change the suffix length or duration.
            if (next.size() != suffix.size()) continue;
            if (!event.optBoolean("complete")) {
                long duration = 0;
                for (int index = 0; index < next.size(); index++)
                    duration += next.get(index).duration - suffix.get(index).duration;
                if (duration != 0) continue;
            }
            if ("source".equals(order) && "Playlist".equals(channel.category)) {
                java.util.Map<String, Integer> sourceRank = new java.util.HashMap<>();
                for (int index = 0; index < size; index++) sourceRank.put(channel.lineup.get(index).id, size + index);
                try {
                    String channelId = channel.key.matches("[a-f0-9-]{36}") ? channel.key :
                        UUID.nameUUIDFromBytes((connection + "/" + channel.key).getBytes(StandardCharsets.UTF_8)).toString();
                    JSONArray source = new JSONArray(cache.value("playlistSource:" + channelId, "[]"));
                    for (int index = 0; index < source.length(); index++) sourceRank.put(source.optString(index), index);
                } catch (org.json.JSONException invalid) {
                    // A legacy channel without source metadata uses the saved lineup order.
                }
                java.util.Collections.sort(next, (left, right) -> Integer.compare(
                    sourceRank.get(left.id), sourceRank.get(right.id)));
            }
            boolean varied = varies(order);
            if (varied && next.equals(suffix)) java.util.Collections.rotate(next, 1);
            if (varied && cut > 0 && items.get(0).tv() && items.get(cut - 1).series.equals(next.get(0).series)) {
                for (int candidate = 1; candidate < next.size(); candidate++) {
                    if (next.get(candidate).series.equals(items.get(cut - 1).series)) continue;
                    java.util.Collections.rotate(next, -candidate);
                    break;
                }
            }
            for (int j = 0; j < next.size(); j++) items.set(cut + j, next.get(j));
        }
        return new DirectSchedule.Channel(channel.key, channel.name, channel.category, items);
    }

    private JSONArray guide(String id, DirectSchedule.Channel channel, long from, long to, JSONArray history) {
        JSONArray result = new JSONArray();
        if (from >= to || to - from > 21600000 || to <= anchor) return result;
        long now = System.currentTimeMillis();
        long position = Math.max(0, from - anchor);
        long cycle = position / channel.duration();
        DirectSchedule.Channel rotation = refreshedRotation(channel, cycle, history);
        int shift = rotation == channel ? rotationShift(channel, cycle) : 0;
        int index = rotation.at(position % channel.duration(), shift);
        while (true) {
            JSONObject entry = entry(id, rotation, cycle, index, now, shift);
            if (entry.optLong("startsAt") >= to) break;
            result.put(entry);
            if (++index == channel.lineup.size()) {
                index = 0;
                rotation = refreshedRotation(channel, ++cycle, history);
                shift = rotation == channel ? rotationShift(channel, cycle) : 0;
            }
        }
        return result;
    }

    JSONArray discoveryWindow(long from, long to) throws Exception {
        return guideWindow(from, to, "", false);
    }

    private synchronized JSONArray guideWindow(long from, long to, String category, boolean favouritesOnly) throws Exception {
        JSONArray rows = directory(), result = new JSONArray();
        JSONObject refreshes = scheduleRefreshes();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (!row.optBoolean("enabled") || (favouritesOnly && !row.optBoolean("favourite")) ||
                (!category.isEmpty() && !category.equals(row.optString("category")))) continue;
            String id = row.getString("id");
            DirectSchedule.Channel lineup = channels.get(id);
            if (lineup == null) continue;
            row.put("programmes", guide(id, lineup, from, to, DirectProvider.array(refreshes, id)));
            result.put(row);
        }
        return result;
    }

    private long playbackPosition;
    private boolean trackViewing;

    Object request(String method, String path, JSONObject payload) throws Exception {
        Matcher localMedia = LOCAL_MEDIA.matcher(path);
        if (method.equals("POST") && localMedia.matches()) {
            String id = localMedia.group(1);
            if (!provider.plex()) browserProgramme(id);
            JSONObject track = payload == null ? null : payload.optJSONObject("audioSelection");
            DirectProvider.AudioSelection audio = track == null ? null : new DirectProvider.AudioSelection(
                track.optString("language"), track.optString("codec"), track.optInt("channels"),
                track.optString("label"), track.optInt("ordinal", -1));
            return playItem(id, path.endsWith("/720p"), payload == null ? 0 : payload.optInt("profile"), true, audio);
        }
        Matcher localEpisode = LOCAL_EPISODE.matcher(path);
        if (method.equals("POST") && localEpisode.matches()) {
            String id = localEpisode.group(1);
            try (Cursor selected = cache.getReadableDatabase().rawQuery("SELECT body FROM media WHERE id = ?", new String[]{id})) {
                if (!selected.moveToFirst() || new JSONObject(selected.getString(0)).optString("series").isEmpty())
                    throw new DirectProvider.Rejected(404);
            }
            return playItem(id, path.endsWith("/720p"), payload == null ? 0 : payload.optInt("profile"), false);
        }
        Matcher grid = GRID.matcher(path);
        if (grid.matches()) {
            long from = Long.parseLong(grid.group(1)), to = Long.parseLong(grid.group(2));
            return guideWindow(from, to, cache.value("guideCategory", ""),
                Boolean.parseBoolean(cache.value("guideFavourites", "false")));
        }
        Matcher channel = CHANNEL.matcher(path);
        if (channel.matches()) {
            synchronized (this) {
                String id = channel.group(1);
                DirectSchedule.Channel lineup = channels.get(id);
                if (lineup == null) return new JSONArray();
                return guide(id, lineup, Long.parseLong(channel.group(2)), Long.parseLong(channel.group(3)),
                    DirectProvider.array(scheduleRefreshes(), id));
            }
        }
        Matcher entry = ENTRY.matcher(path);
        if (entry.matches()) {
            String id = entry.group(1);
            DirectSchedule.Channel lineup = channels.get(id);
            int index = Integer.parseInt(entry.group(3));
            if (lineup == null || index >= lineup.lineup.size() || !enabled(lineup, preference(id), Boolean.parseBoolean(cache.value("starterChannels", "false"))))
                throw new IllegalStateException("Programme unavailable.");
            long cycle = Long.parseLong(entry.group(2));
            DirectSchedule.Channel rotation = refreshedRotation(lineup, cycle, DirectProvider.array(scheduleRefreshes(), id));
            int shift = rotation == lineup ? rotationShift(lineup, cycle) : 0;
            lineup = rotation;
            if (index >= lineup.lineup.size()) throw new DirectProvider.Rejected(404);
            DirectSchedule.Item item = lineup.programme(index, shift);
            if (entry.group(4).startsWith("details")) {
                JSONObject details = provider.details(item, entry.group(4).endsWith("=2"));
                String summary = details.optString("summary");
                String scores = details.optString("reviewScores");
                if (scores.isEmpty()) details.put("reviewScores", item.reviewScores);
                if ((!summary.isEmpty() && !summary.equals(item.summary)) ||
                        (!scores.isEmpty() && !details.optBoolean("seriesScores") && !scores.equals(item.reviewScores))) {
                    if (!summary.isEmpty()) item.summary = summary;
                    if (!scores.isEmpty() && !details.optBoolean("seriesScores")) item.reviewScores = scores;
                    ContentValues values = new ContentValues();
                    values.put("body", mediaBody(item));
                    cache.getWritableDatabase().update("media", values, "id = ?", new String[]{item.id});
                }
                return details;
            }
            if (method.equals("POST")) {
                long start = anchor + cycle * lineup.duration() + lineup.start(index, shift);
                if (Math.abs(System.currentTimeMillis() - start) > 8 * DirectSchedule.DAY)
                    throw new IllegalStateException("Programme outside the viewing window.");
                return playItem(item.id, path.endsWith("/720p"), payload == null ? 0 : payload.optInt("profile"), false);
            }
        }
        if (path.equals("/session") && method.equals("DELETE")) {
            stopPlayback();
        } else if (path.equals("/session/progress") && payload != null) {
            String item = payload.optString("playbackId");
            long position = payload.optLong("positionMs");
            if (trackViewing && playing != null && item.equals(playing.item)) {
                cache.progress(item, position);
                playbackPosition = position;
                report(playing, position, payload.optBoolean("isPaused") ? "paused" : "progress");
            }
        } else if (path.equals("/session/keepalive") && playing != null) {
            if (trackViewing) {
                if (payload != null) playbackPosition = payload.optLong("positionMs", playbackPosition);
                report(playing, playbackPosition, payload != null && payload.optBoolean("isPaused") ? "paused" : "progress");
            }
            DirectProvider owner = playingProvider == null ? provider : playingProvider;
            if (!trackViewing || owner.plex()) {
                try { owner.keepEncodingAlive(playing); }
                catch (Exception ignored) { }
            }
        }
        return new JSONObject();
    }

    JSONObject playItem(String id, boolean converted, int profile, boolean track) throws Exception {
        return playItem(id, converted, profile, track, null);
    }

    JSONObject playItem(String id, boolean converted, int profile, boolean track, DirectProvider.AudioSelection audio) throws Exception {
        stopPlayback();
        DirectProvider.Playback next;
        try {
            next = provider.play(id, converted, profile, audio);
        } catch (IllegalStateException failure) {
            if (provider.plex() || converted || failure instanceof DirectProvider.Rejected) throw failure;
            next = provider.play(id, true);
        }
        playing = next;
        playingProvider = provider;
        trackViewing = track;
        playbackPosition = 0;
        if (trackViewing) report(next, 0, "start");
        return DirectProvider.json("path", next.path, "playbackId", id, "conversion", next.conversion, "resumeMs", cache.resume(id));
    }

    void useAudioOnly(DirectProvider.Playback next, long position, DirectProvider owner, boolean track) {
        stopPlayback();
        playing = next;
        playingProvider = owner;
        trackViewing = track;
        playbackPosition = Math.max(0, position);
        if (trackViewing) report(next, playbackPosition, "start");
    }

    private void stopPlayback() {
        DirectProvider.Playback session = playing;
        if (session == null) return;
        playing = null;
        if (trackViewing) report(session, playbackPosition, "stop");
        else try { (playingProvider == null ? provider : playingProvider).stopEncoding(session); }
        catch (Exception ignored) { }
        trackViewing = false;
        playingProvider = null;
    }

    private void report(DirectProvider.Playback play, long position, String event) {
        try { (playingProvider == null ? provider : playingProvider).report(play, position, event); }
        catch (Exception ignored) { }
    }
}
