package local.jellycast.tv;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

final class StationRecommendations {
    private static final String LIBRARY = "Based on your library";
    private static final String TELEVISION = "Based on your television series";
    private static final String COLLECTION = "Based on your collections";
    private static final String SMART = "Dynamic recommendations";
    private static final String FRANCHISE = "Film series";
    private static final String CATEGORY = "Top categories";
    private static final int LIMIT = 180;

    private static final class Candidate {
        final String id, group, name, reason, mode;
        final JSONObject rule;
        final BitSet items = new BitSet(), series = new BitSet();
        JSONArray sourceOrder;
        int films, episodes;
        long duration;
        String art;

        Candidate(String id, String group, String name, String reason, String mode, JSONObject rule) {
            this.id = id; this.group = group; this.name = name; this.reason = reason; this.mode = mode; this.rule = rule;
        }

        void add(DirectSchedule.Item title, int index, Integer family) {
            if (items.get(index)) return;
            items.set(index);
            if (family == null) films++;
            else { series.set(family); episodes++; }
            duration += title.duration;
            if (art == null) art = title.tv() ? title.series : title.id;
        }

        boolean enough() {
            if (group.equals(FRANCHISE)) return films >= 3 && duration >= 240 * 60000L;
            return (films >= 5 || series.cardinality() >= 4) && duration >= 60 * 60000L;
        }

        double score() {
            return Math.log1p(films + series.cardinality() * 3) * 4 +
                Math.log1p(duration / 3600000.0) + (group.equals(FRANCHISE) ? 3 : mode.equals("playlist") ? 2 : 0);
        }
    }

    static JSONArray build(List<DirectSchedule.Item> catalogue, Map<String,DirectSchedule.Channel> channels,
                           Set<String> enabled, Set<String> hiddenSuggestions, long now) throws org.json.JSONException {
        Map<String,Candidate> choices = new LinkedHashMap<>();
        Map<String,Integer> index = new HashMap<>(), families = new HashMap<>();
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(now);
        int year = date.get(Calendar.YEAR);
        for (int i = 0; i < catalogue.size(); i++) {
            DirectSchedule.Item item = catalogue.get(i);
            index.put(item.id, i);
            Integer family = null;
            if (item.tv()) {
                family = families.get(item.series);
                if (family == null) { family = families.size(); families.put(item.series, family); }
            }
            String section = item.tv() ? TELEVISION : LIBRARY;
            String[] genres = item.genres.split("[|]");
            int genreCount = 0;
            for (String genre : genres) {
                if (genre.isEmpty() || ++genreCount > 5) continue;
                String media = item.tv() ? " TV" : " Movies";
                String country = firstTag(item.country);
                offer(choices, section, label(genre) + media, "Matches the " + label(genre) + " genre in your library.",
                    "filter", genre, "", "", 0, item, i, family);
                if (item.tv() && !country.isEmpty())
                    offer(choices, section, label(country) + " " + label(genre) + " TV",
                        "Series share a genre and a production country.", "filter", genre, country, "", 0, item, i, family);
                if (!item.tv() && item.year >= 1920)
                    offer(choices, COLLECTION, (item.year / 10 * 10) + "s " + label(genre),
                        "Movies in the same genre and decade.", "filter", genre, "", "", item.year / 10 * 10, item, i, family);
            }
            if (item.tv() && !item.studio.isEmpty())
                offer(choices, COLLECTION, item.studio + " TV", "Series share this network or studio.",
                    "filter", "", "", item.studio.toLowerCase(Locale.ROOT), 0, item, i, family);
            if (!item.tv()) {
                int colon = item.title.indexOf(':');
                if (colon >= 5 && colon <= 45) {
                    String prefix = item.title.substring(0, colon).trim();
                    String key = "series:" + prefix.toLowerCase(Locale.ROOT);
                    Candidate matched = choices.get(key);
                    if (matched == null && choices.size() < LIMIT) {
                        matched = new Candidate(key, FRANCHISE, prefix, "Films with a shared series title in your library.",
                            "manual", DirectProvider.json("mode", "manual", "order", "random"));
                        matched.sourceOrder = new JSONArray();
                        choices.put(key, matched);
                    }
                    if (matched != null) {
                        matched.add(item, i, null);
                        matched.sourceOrder.put(item.id);
                    }
                }
            }
            if (!item.tv() && !item.studio.isEmpty())
                offer(choices, COLLECTION, item.studio + " Cinema", "Films share this production studio.",
                    "filter", "", "", item.studio.toLowerCase(Locale.ROOT), 0, item, i, family);
            if (item.year >= 1920) {
                int decade = item.year / 10 * 10;
                offer(choices, section, decade + (item.tv() ? "s Television" : "s Cinema"),
                    "Programmes from the same decade in your library.", "filter", "", "", "", decade, item, i, family);
            }
            if (item.added >= now - 45 * DirectSchedule.DAY)
                offer(choices, SMART, item.tv() ? "Recently Added TV" : "Recently Added Movies",
                    "Added to your library during the last 45 days.", item.tv() ? "recentTV" : "recentFilms",
                    "", "", "", 0, item, i, family);
            if (!item.tv() && item.year >= year - 1 && item.year <= year)
                offer(choices, SMART, "Recent Movie Releases", "Movies from this year and last year in your library.",
                    "recentReleases", "", "", "", 0, item, i, family);
        }
        List<BitSet> existing = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Map.Entry<String, DirectSchedule.Channel> row : channels.entrySet()) {
            DirectSchedule.Channel channel = row.getValue();
            if (enabled.contains(row.getKey())) {
                names.add(channel.name.toLowerCase(Locale.ROOT));
                BitSet lineup = new BitSet();
                for (DirectSchedule.Item item : channel.lineup) {
                    Integer i = index.get(item.id);
                    if (i != null) lineup.set(i);
                }
                existing.add(lineup);
                continue;
            }
            boolean seasonal = DirectSchedule.activeSeason(channel.category, date);
            boolean category = "Categories".equals(channel.category);
            if (!category && !seasonal && !channel.category.equals("Playlist") && !channel.category.equals("Collection")) continue;
            String id = "source:" + row.getKey();
            String group = category ? CATEGORY : seasonal ? SMART : COLLECTION;
            String reason = category ? "Uses titles in this generated category." : seasonal ?
                "Seasonal programmes already available in your library." : "Uses an existing playlist or collection.";
            Candidate candidate = new Candidate(id, group, channel.name, reason,
                "playlist", DirectProvider.json("mode", "playlist", "order", "source"));
            candidate.sourceOrder = new JSONArray();
            for (DirectSchedule.Item item : channel.lineup) {
                Integer i = index.get(item.id);
                if (i != null && !candidate.items.get(i)) {
                    candidate.add(item, i, families.get(item.series));
                    candidate.sourceOrder.put(item.id);
                }
            }
            choices.put(id, candidate);
        }
        List<Candidate> ranked = new ArrayList<>(choices.values());
        Collections.sort(ranked, (left, right) -> {
            if (CATEGORY.equals(left.group) != CATEGORY.equals(right.group))
                return CATEGORY.equals(left.group) ? -1 : 1;
            if (CATEGORY.equals(left.group)) {
                int breadth = Integer.compare(right.films + right.series.cardinality(), left.films + left.series.cardinality());
                if (breadth != 0) return breadth;
                int runtime = Long.compare(right.duration, left.duration);
                if (runtime != 0) return runtime;
                return String.CASE_INSENSITIVE_ORDER.compare(left.name, right.name);
            }
            return Double.compare(right.score(), left.score());
        });
        JSONArray result = new JSONArray();
        for (String group : new String[]{CATEGORY, FRANCHISE, LIBRARY, TELEVISION, COLLECTION, SMART}) {
            int count = 0;
            for (Candidate item : ranked) {
                if (!item.group.equals(group) || !item.enough() || hiddenSuggestions.contains(item.id) ||
                    names.contains(item.name.toLowerCase(Locale.ROOT)) || resembles(item.items, existing)) continue;
                JSONObject info = item.rule;
                if (item.sourceOrder != null) info.put("selected", item.sourceOrder);
                info.put("name", item.name).put("recommendationId", item.id).put("group", item.group)
                    .put("reason", item.reason).put("movies", item.films).put("series", item.series.cardinality())
                    .put("episodes", item.episodes).put("duration", item.duration).put("artId", item.art)
                    .put("automatic", !item.mode.equals("playlist") && !item.mode.equals("manual"));
                result.put(info);
                existing.add(item.items);
                names.add(item.name.toLowerCase(Locale.ROOT));
                if (++count == 5) break;
            }
        }
        return result;
    }

    private static void offer(Map<String,Candidate> candidates, String group, String name, String reason,
                              String mode, String genre, String country, String studio, int decade,
                              DirectSchedule.Item item, int index, Integer family) {
        String id = group + ":" + name.toLowerCase(Locale.ROOT);
        Candidate candidate = candidates.get(id);
        if (candidate == null) {
            if (candidates.size() >= LIMIT) return;
            candidate = new Candidate(id, group, name, reason, mode, DirectProvider.json("mode", mode,
                "genre", genre, "country", country, "studio", studio, "decade", decade,
                "tvOnly", item.tv(), "filmsOnly", !item.tv(), "days", 45));
            candidates.put(id, candidate);
        }
        candidate.add(item, index, family);
    }

    private static boolean resembles(BitSet items, List<BitSet> existing) {
        int size = items.cardinality();
        for (BitSet lineup : existing) {
            int other = lineup.cardinality();
            if (Math.min(size, other) < 0.82 * Math.max(size, other) || !items.intersects(lineup)) continue;
            BitSet shared = (BitSet)items.clone();
            shared.and(lineup);
            int common = shared.cardinality();
            if (common >= 0.82 * (size + other - common)) return true;
        }
        return false;
    }

    private static String firstTag(String tags) {
        for (String tag : tags.split("[|]")) if (!tag.isEmpty()) return tag;
        return "";
    }

    private static String label(String raw) {
        StringBuilder name = new StringBuilder();
        for (String word : raw.split(" +")) {
            if (word.isEmpty()) continue;
            if (name.length() > 0) name.append(' ');
            name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return name.toString();
    }

    private StationRecommendations() {}
}
