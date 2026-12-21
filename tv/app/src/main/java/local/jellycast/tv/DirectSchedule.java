package local.jellycast.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

final class DirectSchedule {
    static final int RULE_VERSION = 5;
    static final long DAY = 86400000L;
    static final String LIVE_CHANNELS = "Live Channels";
    static final String SMART_CHANNELS_LABEL = "Smart Channels";
    interface Match { boolean includes(Item item); }

    static final class Item {
        final String id, title, series, seriesTitle, genres, studio, country, rating;
        final long duration, added;
        final int year, season, episode;
        volatile String summary = "";
        volatile String reviewScores = "";
        String resolution = "";
        String tmdbId = "";
        final Set<String> libraryIds = new HashSet<>();
        Item(String id, String title, String series, String seriesTitle, String genres, String studio,
             String country, String rating, long duration, long added, int year, int season, int episode) {
            this.id = id; this.title = title; this.series = series; this.seriesTitle = seriesTitle;
            this.genres = genres; this.studio = studio; this.country = country; this.rating = rating;
            this.duration = duration; this.added = added; this.year = year; this.season = season; this.episode = episode;
        }
        boolean tv() { return !series.isEmpty(); }
        boolean playable() { return duration >= 10000 && duration <= DAY && !title.isEmpty(); }
        boolean tag(String tags) {
            for (String tag : tags.split("\\|"))
                if (genres.contains("|" + tag + "|")) return true;
            return false;
        }
    }

    static final class Settings {
        int series = 4, films = 10, playlistFilms = 4;
        boolean singleSeries, playlists = true, collections = true, starterChannels;
        String order = "shuffle";
    }

    static final class Rule {
        final String key, title, category;
        final boolean tv;
        final Match match;
        Rule(String key, String title, String category, boolean tv, Match match) {
            this.key = key; this.title = title; this.category = category; this.tv = tv; this.match = match;
        }
    }

    static final class Group {
        final String key, name, type;
        final List<Item> items;
        Group(String key, String name, String type, List<Item> items) {
            this.key = key; this.name = name; this.type = type; this.items = items;
        }
    }

    static final class Channel {
        final String key, name, category;
        final List<Item> lineup;
        final long[] offsets;
        final int shiftStep;
        final boolean defaultStarter;
        Channel(String key, String name, String category, List<Item> lineup) {
            this.key = key; this.name = name; this.category = category;
            this.lineup = Collections.unmodifiableList(new ArrayList<>(lineup));
            Set<String> films = new HashSet<>();
            if (category.equals("Movie genres"))
                for (Item item : lineup) films.add(item.title.trim().toLowerCase(Locale.ROOT) + "/" + item.year);
            defaultStarter = category.startsWith("Seasonal:") || category.equals("Playlist") || category.equals("TV genres") || films.size() >= 10;
            offsets = new long[lineup.size() + 1];
            for (int i = 0; i < lineup.size(); i++) offsets[i + 1] = offsets[i] + lineup.get(i).duration;
            if (lineup.get(0).tv()) {
                Set<String> series = new HashSet<>();
                for (Item item : lineup) if (!series.add(item.series)) break;
                shiftStep = series.size();
            } else shiftStep = lineup.size() >= 4 ? 2 : 0;
        }
        long duration() { return offsets[offsets.length - 1]; }
        int shift(long cycle, boolean vary) {
            return vary ? (int)((cycle % lineup.size()) * shiftStep % lineup.size()) : 0;
        }
        Item programme(int index, int shift) { return lineup.get((index + shift) % lineup.size()); }
        long start(int index, int shift) {
            int original = index + shift;
            return original < lineup.size() ? offsets[original] - offsets[shift] :
                duration() - offsets[shift] + offsets[original - lineup.size()];
        }
        int at(long position, int shift) {
            long original = position + offsets[shift];
            if (original >= duration()) original -= duration();
            int index = at(original) - shift;
            return index < 0 ? index + lineup.size() : index;
        }
        int at(long position) {
            int low = 0, high = lineup.size();
            while (low + 1 < high) {
                int mid = (low + high) / 2;
                if (offsets[mid] <= position) low = mid;
                else high = mid;
            }
            return low;
        }
    }

    static List<Rule> rules(boolean starterChannels) {
        List<Rule> rules = new ArrayList<>();
        genreRules(rules, true, new String[][] {
            {"Comedy TV","comedy"}, {"Sitcom TV","sitcom"}, {"Drama TV","drama"}, {"Crime TV","crime"},
            {"Detective TV","detective|mystery"}, {"Sci-Fi TV","science fiction|sci-fi"}, {"Fantasy TV","fantasy"},
            {"Action TV","action|adventure"}, {"Horror TV","horror"}, {"Thriller TV","thriller"},
            {"Documentary TV","documentary"}, {"History TV","history"}, {"Nature TV","nature|wildlife"},
            {"Science TV","science|technology"}, {"Reality TV","reality|reality tv"}, {"Cooking TV","cooking|food"},
            {"Travel TV","travel"}, {"Kids TV","children|kids"}, {"Cartoon TV","animation"},
            {"Superhero TV","superhero"}
        });
        if (!starterChannels) genreRules(rules, false, new String[][] {
            {"Action Movies","action"}, {"Adventure Movies","adventure"}, {"Comedy Movies","comedy"},
            {"Drama Movies","drama"}, {"Horror Movies","horror"}, {"Sci-Fi Movies","science fiction|sci-fi"},
            {"Fantasy Movies","fantasy"}, {"Thriller Movies","thriller"}, {"Crime Movies","crime"},
            {"Mystery Movies","mystery"}, {"Romance Movies","romance"}, {"Family Movies","family"},
            {"Animated Movies","animation"}, {"Documentary Movies","documentary"}, {"War Movies","war"},
            {"Western Movies","western"}, {"Musical Movies","musical"}, {"Historical Movies","history"},

        });
        rules.add(new Rule("british", "British TV", "TV", true, i -> country(i, "united kingdom|uk|great britain")));
        rules.add(new Rule("american", "American TV", "TV", true, i -> country(i, "united states|usa|united states of america")));
        rules.add(new Rule("anime", "Anime TV", "TV", true, i -> i.tag("anime") || (i.tag("animation") && country(i, "japan"))));
        rules.add(new Rule("adult-animation", "Adult Animation", "TV", true, i -> i.tag("animation") &&
            i.rating.matches("(?i)(TV-MA|18|R|NC-17)")));
        rules.add(new Rule("classic-tv", "Classic TV", "TV", true, i -> i.year >= 1920 && i.year < 1980));
        rules.add(new Rule("modern-tv", "Modern TV", "TV", true, i -> i.year >= currentYear() - 5));
        rules.add(new Rule("classic-cinema", "Classic Cinema", "Films", false, i -> i.year >= 1888 && i.year < 1970));
        for (int decade = 1970; decade <= 2020; decade += 10) {
            final int start = decade;
            rules.add(new Rule("tv-" + start, start + "s TV", "TV", true, i -> i.year >= start && i.year < start + 10));
            rules.add(new Rule("film-" + start, start + "s Movies", "Films", false, i -> i.year >= start && i.year < start + 10));
        }
        rules.add(new Rule("entertainment", "General Entertainment", "TV", true, i -> true));
        rules.add(new Rule("random-tv", "Random TV", "TV", true, i -> true));
        rules.add(new Rule("random-films", "Random Movies", "Films", false, i -> true));
        return rules;
    }

    private static int currentYear() { return java.util.Calendar.getInstance().get(java.util.Calendar.YEAR); }

    private static boolean country(Item item, String values) {
        for (String value : values.split("\\|"))
            if (item.country.contains("|" + value + "|")) return true;
        return false;
    }

    private static void genreRules(List<Rule> rules, boolean tv, String[][] entries) {
        for (String[] entry : entries) {
            String key = entry[0].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
            rules.add(new Rule(key, entry[0], tv ? "TV" : "Films", tv, i -> i.tag(entry[1])));
        }
    }

    static List<Channel> generate(List<Item> media, List<Group> groups, Settings settings, long seed, long now) {
        List<Channel> channels = new ArrayList<>();
        Set<Set<String>> signatures = new HashSet<>();
        Set<Integer> seasonal = addSeasonal(channels, media, groups, settings, seed);
        for (Group group : groups) {
            int season = group.type.equals("Collection") ? seasonalCollection(group.name) : -1;
            if (season >= 0 && seasonal.contains(season)) continue;
            if (group.type.equals(LIVE_CHANNELS)) {
                if (!group.items.isEmpty() && channels.size() < 500)
                    channels.add(new Channel(group.key, group.name, LIVE_CHANNELS, group.items));
                continue;
            }
            if (group.type.equals("Playlist") ? !settings.playlists : !settings.collections) continue;
            if (settings.starterChannels) {
                addStarterGroup(channels, group);
                continue;
            }
            List<Item> films = new ArrayList<>(), television = new ArrayList<>();
            for (Item item : group.items) (item.tv() ? television : films).add(item);
            add(channels, signatures, group.key + "-films", group.name, group.type, films,
                group.type.equals("Playlist") ? settings.playlistFilms : settings.films, false, settings, seed);
            add(channels, signatures, group.key + "-tv", films.size() >= settings.playlistFilms ? group.name + " TV" : group.name,
                group.type, television, settings.series, true, settings, seed);
        }
        if (settings.starterChannels) addMovieGenres(channels, media, settings, seed);
        for (Rule rule : rules(settings.starterChannels)) {
            List<Item> matches = new ArrayList<>();
            for (Item item : media) if (item.tv() == rule.tv && rule.match.includes(item)) matches.add(item);
            String category = !settings.starterChannels ? rule.category : rule.tv && rule.key.endsWith("-tv") &&
                !rule.key.equals("random-tv") ? "TV genres" : "Categories";
            add(channels, signatures, rule.key, rule.title, category, matches,
                rule.tv ? settings.series : settings.films, rule.tv, settings, seed);
        }
        Map<String,List<Item>> series = new LinkedHashMap<>(), networks = new LinkedHashMap<>();
        for (Item item : media) if (item.tv()) {
            if (settings.singleSeries) group(series,item.series,item);
            if (!item.studio.isEmpty()) group(networks,item.studio,item);
        }
        for (Map.Entry<String,List<Item>> row : networks.entrySet())
            add(channels, signatures, "network:" + row.getKey(), row.getKey(), "Networks", row.getValue(), settings.series, true, settings, seed);
        for (Map.Entry<String,List<Item>> row : series.entrySet())
            add(channels, signatures, "series:" + row.getKey(), row.getValue().get(0).seriesTitle,
                "Series", row.getValue(), 1, true, settings, seed);
        return channels;
    }

    private static final String[] SEASONS = {"Christmas", "Halloween", "Valentine's", "Easter", "Summer"};
    private static final String[] SEASON_TAGS = {"christmas", "halloween", "valentine|valentine's day|valentines",
        "easter", "summer|summer vacation"};

    static int seasonalTag(String tag) {
        for (int i = 0; i < SEASON_TAGS.length; i++)
            for (String alias : SEASON_TAGS[i].split("\\|")) if (alias.equals(tag)) return i;
        return -1;
    }

    private static int seasonalCollection(String name) {
        String label = name.trim().toLowerCase(Locale.ROOT)
            .replaceFirst(" (movies|films|collection)$", "");
        if (label.equals("valentine's")) return 2;
        return seasonalTag(label);
    }

    private static Set<Integer> addSeasonal(List<Channel> channels, List<Item> media, List<Group> groups, Settings settings, long seed) {
        Set<Integer> added = new HashSet<>();
        for (int i = 0; i < SEASONS.length; i++) {
            Map<String,Item> films = new LinkedHashMap<>();
            for (Item item : media) if (!item.tv() && item.playable() && item.tag(SEASON_TAGS[i])) films.put(item.id, item);
            for (Group group : groups) if (group.type.equals("Collection") && seasonalCollection(group.name) == i)
                for (Item item : group.items) if (!item.tv() && item.playable()) films.put(item.id, item);
            Set<String> different = new HashSet<>();
            for (Item item : films.values()) different.add(item.title.toLowerCase(Locale.ROOT).trim() + "/" + item.year);
            if (different.size() < 4) continue;
            added.add(i);
            String key = i == 0 ? "christmas-movies" : "seasonal-" + i;
            channels.add(new Channel(key, SEASONS[i] + " Movies", "Seasonal:" + i,
                rotate(new ArrayList<>(films.values()), false, settings.order, seed ^ key.hashCode())));
        }
        return added;
    }

    static boolean activeSeason(String category, java.util.Calendar date) {
        if (!category.startsWith("Seasonal:")) return false;
        int month = date.get(java.util.Calendar.MONTH) + 1, day = date.get(java.util.Calendar.DAY_OF_MONTH);
        switch (category) {
            case "Seasonal:0": return month == 12 || month == 11 && day >= 25;
            case "Seasonal:1": return month == 10;
            case "Seasonal:2": return month == 2 && day <= 14;
            case "Seasonal:3": return month == 3 && day >= 20 || month == 4;
            case "Seasonal:4": return month >= 6 && month <= 8;
            default: return false;
        }
    }

    static Group trendingFilms(List<Item> media, List<String> ranking) {
        Map<String,Item> byId = new java.util.HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        for (Item item : media) {
            if (item.tv() || !item.playable() || item.tmdbId.isEmpty()) continue;
            Item previous = byId.put(item.tmdbId, item);
            if (previous != null && !previous.id.equals(item.id)) ambiguous.add(item.tmdbId);
        }
        List<Item> matches = new ArrayList<>();
        for (String id : new java.util.LinkedHashSet<>(ranking)) {
            Item item = byId.get(id);
            if (item != null && !ambiguous.contains(id)) matches.add(item);
        }
        return new Group("trending-films", "Trending Films", LIVE_CHANNELS, matches);
    }

    private static void addStarterGroup(List<Channel> channels, Group group) {
        Map<String,Item> unique = new LinkedHashMap<>();
        for (Item item : group.items) if (item.playable() && !unique.containsKey(item.id)) unique.put(item.id, item);
        if (channels.size() >= 500 || unique.isEmpty()) return;
        boolean hasMovies = false, hasEpisodes = false;
        for (Item item : unique.values()) {
            if (item.tv()) hasEpisodes = true;
            else hasMovies = true;
        }
        String suffix = hasMovies && hasEpisodes ? "-mixed" : hasMovies ? "-films" : "-tv";
        channels.add(new Channel(group.key + suffix, group.name, group.type, new ArrayList<>(unique.values())));
    }

    private static void addMovieGenres(List<Channel> channels, List<Item> media, Settings settings, long seed) {
        Map<String,List<Item>> genres = new java.util.TreeMap<>();
        for (Item item : media) {
            if (item.tv() || !item.playable()) continue;
            Set<String> tags = new HashSet<>();
            for (String raw : item.genres.split("\\|")) {
                String tag = raw.trim();
                if (!tag.isEmpty() && seasonalTag(tag) < 0 && tags.add(tag)) group(genres, tag, item);
            }
        }
        for (Map.Entry<String,List<Item>> genre : genres.entrySet()) {
            if (channels.size() >= 500) return;
            String key = "movie-genre:" + genre.getKey();
            StringBuilder name = new StringBuilder();
            for (String word : genre.getKey().split("\\s+")) {
                if (name.length() > 0) name.append(' ');
                name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
            List<Item> lineup = rotate(genre.getValue(), false, settings.order, seed ^ key.hashCode());
            channels.add(new Channel(key, name + " Movies", "Movie genres", lineup));
        }
    }

    private static void add(List<Channel> channels, Set<Set<String>> signatures, String key, String name, String category,
                            List<Item> candidates, int minimum, boolean tv, Settings settings, long seed) {
        Map<String,Item> unique = new LinkedHashMap<>();
        Set<String> series = new HashSet<>();
        long runtime = 0;
        for (Item item : candidates) {
            if (!item.playable() || unique.containsKey(item.id)) continue;
            unique.put(item.id,item);
            if (tv) series.add(item.series);
            runtime += item.duration;
        }
        if (channels.size() >= 500 || (tv ? series.size() : unique.size()) < minimum ||
            (!settings.starterChannels && (runtime < (tv ? 3600000 : 7200000) || !signatures.add(unique.keySet())))) return;
        List<Item> rotation = rotate(new ArrayList<>(unique.values()), tv, settings.order, seed ^ key.hashCode());
        channels.add(new Channel(key, name, category, rotation));
    }

    private static void group(Map<String,List<Item>> groups, String id, Item item) {
        List<Item> entries = groups.get(id);
        if (entries == null) {
            entries = new ArrayList<>();
            groups.put(id, entries);
        }
        entries.add(item);
    }

    private static int compareEpisodes(Item left, Item right) {
        int season = Integer.compare(left.season, right.season);
        return season == 0 ? Integer.compare(left.episode, right.episode) : season;
    }

    static List<Item> rotate(List<Item> items, boolean tv, String order, long seed) {
        return rotate(items, tv, order, seed, false);
    }

    static List<Item> rotateFullSchedule(List<Item> items, boolean tv, String order, long seed) {
        return rotate(items, tv, order, seed, true);
    }

    private static List<Item> rotate(List<Item> items, boolean tv, String order, long seed, boolean complete) {
        if (items.isEmpty()) return items;
        Random random = new Random(seed);
        if (order.equals("source")) return items;
        if (order.equals("unique")) {
            Map<String, Item> distinct = new LinkedHashMap<>();
            for (Item item : items) {
                String key = item.tv() && item.episode > 0 && item.season >= 0
                    ? "episode:" + item.series + ":" + item.season + ":" + item.episode : "item:" + item.id;
                distinct.putIfAbsent(key, item);
            }
            List<Item> shuffled = new ArrayList<>(distinct.values());
            Collections.shuffle(shuffled, random);
            return shuffled;
        }
        if (order.equals("chronological")) {
            Collections.sort(items, (left, right) -> {
                int year = Integer.compare(left.year, right.year);
                if (year != 0) return year;
                int series = left.series.compareTo(right.series);
                if (series != 0) return series;
                int episode = compareEpisodes(left,right);
                return episode == 0 ? left.id.compareTo(right.id) : episode;
            });
            return items;
        }
        Collections.sort(items, (left,right) -> left.id.compareTo(right.id));
        if (!tv || order.equals("random")) {
            Collections.shuffle(items, random);
            return items;
        }
        Map<String,List<Item>> series = new LinkedHashMap<>();
        for (Item item : items) group(series,item.series,item);
        List<List<Item>> queues = new ArrayList<>(series.values());
        Collections.shuffle(queues, random);
        List<Integer> sizes = new ArrayList<>();
        for (List<Item> queue : queues) sizes.add(queue.size());
        Collections.sort(sizes);
        int rounds = Math.max(1, Math.min(250, sizes.get(sizes.size() / 2)));
        for (List<Item> queue : queues) {
            if (order.equals("sequential")) Collections.sort(queue, DirectSchedule::compareEpisodes);
            else Collections.shuffle(queue, random);
        }
        List<Item> result = new ArrayList<>(complete ? items.size() : rounds * queues.size());
        if (complete) {
            java.util.ArrayDeque<java.util.Iterator<Item>> active = new java.util.ArrayDeque<>();
            for (List<Item> queue : queues) active.addLast(queue.iterator());
            while (!active.isEmpty()) {
                java.util.Iterator<Item> queue = active.removeFirst();
                result.add(queue.next());
                if (queue.hasNext()) active.addLast(queue);
            }
            return result;
        }
        for (int round = 0; round < rounds; round++)
            for (List<Item> queue : queues) result.add(queue.get(round % queue.size()));
        return result;
    }
}
