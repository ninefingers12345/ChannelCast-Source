package local.jellycast.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class DirectScheduleCheck {
    private static void check(boolean value, String failure) {
        if (!value) throw new AssertionError(failure);
    }
    private static DirectSchedule.Item item(String id, String series, String genres, long duration) {
        return new DirectSchedule.Item(id,id,series,series,genres,"","","",duration,0,1994,1,1);
    }
    private static DirectSchedule.Channel named(List<DirectSchedule.Channel> rows, String title) {
        for (DirectSchedule.Channel row : rows) if (row.name.equals(title)) return row;
        return null;
    }
    private static List<String> ids(DirectSchedule.Channel row) {
        List<String> ids = new ArrayList<>();
        for (DirectSchedule.Item item : row.lineup) ids.add(item.id);
        return ids;
    }
    public static void main(String[] args) {
        List<DirectSchedule.Item> shufflePool = new ArrayList<>();
        for (String series : Arrays.asList("large", "short-a", "short-b")) {
            int count = series.equals("large") ? 400 : 100;
            for (int i = 1; i <= count; i++) shufflePool.add(new DirectSchedule.Item(series + i,
                series + i, series, series, "", "", "", "", 1800000, 0, 2020, 1, i));
        }
        shufflePool.add(new DirectSchedule.Item("duplicate-edition", "Duplicate", "large", "large",
            "", "", "", "", 1800000, 0, 2020, 1, 1));
        List<DirectSchedule.Item> shuffled = DirectSchedule.rotate(shufflePool, true, "unique", 42);
        check(shuffled.size() == 600, "Unique shuffle keeps all distinct episodes and drops duplicate copies");
        boolean consecutive = false;
        for (int i = 1; i < shuffled.size(); i++) consecutive |= shuffled.get(i).series.equals(shuffled.get(i - 1).series);
        check(consecutive, "Unique shuffle must not force a round-robin across shows");
        List<DirectSchedule.Item> unevenEpisodes = new ArrayList<>();
        for (int i = 0; i < 1100; i++) unevenEpisodes.add(item("long-" + i, "long", "", 1700000 + i));
        for (int i = 0; i < 4; i++) unevenEpisodes.add(item("short-" + i, "short", "", 1600000 + i));
        long duration = unevenEpisodes.stream().mapToLong(row -> row.duration).sum();
        for (String order : Arrays.asList("shuffle", "sequential", "chronological", "source", "random")) {
            List<DirectSchedule.Item> complete = DirectSchedule.rotateFullSchedule(new ArrayList<>(unevenEpisodes), true, order, 42);
            check(complete.size() == unevenEpisodes.size() && new java.util.HashSet<>(complete).containsAll(unevenEpisodes) &&
                complete.stream().mapToLong(row -> row.duration).sum() == duration,
                "Refreshing a saved schedule must retain every occurrence and its duration for " + order);
        }
        check(DirectSchedule.rotate(new ArrayList<>(unevenEpisodes), true, "shuffle", 42).size() != unevenEpisodes.size(),
            "Reproduce the old sampler changing the length of an uneven saved lineup.");
        List<DirectSchedule.Item> expanded = List.of(unevenEpisodes.get(0), unevenEpisodes.get(1100), unevenEpisodes.get(1101));
        check(DirectSchedule.rotate(new ArrayList<>(expanded), true, "shuffle", 42).size() > expanded.size(),
            "Reproduce the old sampler expanding a suffix and overrunning its bounds.");
        check(DirectSchedule.rotateFullSchedule(new ArrayList<>(expanded), true, "shuffle", 42).size() == expanded.size(),
            "Refresh keeps the existing suffix length.");
        long now = 200 * DirectSchedule.DAY;
        DirectSchedule.Settings defaults = new DirectSchedule.Settings();
        List<DirectSchedule.Item> series = new ArrayList<>();
        for (int i = 0; i < 12; i++) series.add(item("one-" + i, "one", "|comedy|", 1800000));
        series.add(item("two-0","two","|comedy|",1800000));
        series.add(item("three-0","three","|comedy|",1800000));
        check(named(DirectSchedule.generate(series,Collections.emptyList(),defaults,42,now),"Comedy TV") == null,
            "Three series must not pass even with many episodes.");
        series.add(item("four-0","four","|comedy|",1800000));
        List<DirectSchedule.Item> films = new ArrayList<>();
        for (int i = 0; i < 9; i++) films.add(item("film-" + i,"","|action|",5400000));
        List<DirectSchedule.Item> all = new ArrayList<>(series);
        all.addAll(films);
        check(named(DirectSchedule.generate(all,Collections.emptyList(),defaults,42,now),"Action Movies") == null,
            "Nine films must not meet the default ten-film threshold.");
        DirectSchedule.Item tenth = item("film-9","","|action|",5400000);
        films.add(tenth);
        all.add(tenth);
        List<DirectSchedule.Group> playlists = Arrays.asList(new DirectSchedule.Group("playlist:films","My Films","Playlist",films.subList(0,4)),
            new DirectSchedule.Group("playlist:music","Music","Playlist",Collections.emptyList()));
        List<DirectSchedule.Channel> guide = DirectSchedule.generate(all,playlists,defaults,42,now);
        DirectSchedule.Channel comedy = named(guide,"Comedy TV"), action = named(guide,"Action Movies");
        check(comedy != null && action != null && named(guide,"My Films") != null && named(guide,"Music") == null,
            "Eligible stations and playlists must be generated.");
        Map<String,Integer> counts = new HashMap<>();
        for (int i = 0; i < comedy.lineup.size(); i++) {
            DirectSchedule.Item episode = comedy.lineup.get(i);
            counts.merge(episode.series,1,Integer::sum);
            check(!episode.series.equals(comedy.lineup.get((i+1)%comedy.lineup.size()).series),
                "Neighbours must come from different series.");
        }
        check(Collections.min(counts.values()).equals(Collections.max(counts.values())), "One series dominated.");
        check(new java.util.HashSet<>(ids(action)).size() == 10, "Movies repeated within one rotation.");
        check(ids(comedy).equals(ids(named(DirectSchedule.generate(all,playlists,defaults,42,now),"Comedy TV"))),
            "Schedules changed for the same catalogue and seed.");
        check(action.at(action.offsets[1] - 1) == 0 && action.at(action.offsets[1]) == 1, "Boundary is incorrect.");
        check(!action.programme(0, action.shift(0,true)).id.equals(action.programme(0, action.shift(1,true)).id),
            "Successive shuffled rotations should start at different films.");
        List<DirectSchedule.Item> variable = Arrays.asList(item("a","","|action|",10000), item("b","","|action|",30000),
            item("c","","|action|",20000), item("d","","|action|",50000), item("e","","|action|",60000));
        DirectSchedule.Channel uneven = new DirectSchedule.Channel("variable","Variable","Films",variable);
        for (long cycle = 0; cycle < 20; cycle++) {
            int shift = uneven.shift(cycle,true);
            long end = 0;
            for (int index = 0; index < uneven.lineup.size(); index++) {
                long start = uneven.start(index,shift);
                check(start == end && uneven.at(start,shift) == index,"Rotated programmes must stay contiguous.");
                end = start + uneven.programme(index,shift).duration;
                check(uneven.at(end - 1,shift) == index,"Rotated lookup returned the wrong programme.");
            }
            check(end == uneven.duration(),"A rotated cycle changed duration.");
        }
        DirectSchedule.Item recentFilm = new DirectSchedule.Item("new-film", "New film", "", "", "|action|", "", "", "",
            1800000, now - DirectSchedule.DAY, 2026, 0, 0);
        DirectSchedule.Item oldFilm = new DirectSchedule.Item("old-film", "Old film", "", "", "|action|", "", "", "",
            1800000, now - 91 * DirectSchedule.DAY, 2026, 0, 0);
        DirectSchedule.Item recentEpisode = new DirectSchedule.Item("new-episode", "New episode", "one", "One", "|comedy|", "", "", "",
            1800000, now - DirectSchedule.DAY, 2026, 1, 1);
        DirectSchedule.Settings starter = new DirectSchedule.Settings();
        starter.starterChannels = true;
        List<DirectSchedule.Channel> live = DirectSchedule.generate(Arrays.asList(oldFilm, recentFilm, recentEpisode),
            Collections.emptyList(), starter, 42, now);
        check(named(live, "Recently Added Films") == null && named(live, "Recently Added TV") == null,
            "Recently Added must be available by manual creation only.");
        List<DirectSchedule.Item> holiday = new ArrayList<>();
        for (int i = 0; i < 4; i++) holiday.add(item("holiday-" + i, "", "|christmas|", 1800000));
        List<DirectSchedule.Channel> seasonal = DirectSchedule.generate(holiday,
            Collections.singletonList(new DirectSchedule.Group("collection:christmas", "Christmas Movies", "Collection", holiday)),
            starter, 42, now);
        DirectSchedule.Channel christmas = named(seasonal, "Christmas Movies");
        check(christmas != null && christmas.lineup.size() == 4 && christmas.defaultStarter, "Christmas metadata and collection should yield one station.");
        check(seasonal.stream().filter(channel -> channel.name.equals("Christmas Movies")).count() == 1, "Duplicate seasonal station.");
        java.util.Calendar date = new java.util.GregorianCalendar(2026, java.util.Calendar.DECEMBER, 14);
        check(DirectSchedule.activeSeason(christmas.category, date), "Christmas should be highlighted in December.");
        date.set(java.util.Calendar.MONTH, java.util.Calendar.JULY);
        check(!DirectSchedule.activeSeason(christmas.category, date), "Christmas should not be highlighted in July.");
        DirectSchedule.Channel starterComedy = named(DirectSchedule.generate(all, playlists, starter, 42, now), "Comedy TV");
        check(starterComedy != null && starterComedy.defaultStarter, "TV genres must default to selected.");
        recentFilm.tmdbId = "30";
        oldFilm.tmdbId = "40";
        recentEpisode.tmdbId = "99";
        DirectSchedule.Group ranked = DirectSchedule.trendingFilms(Arrays.asList(recentFilm, oldFilm, recentEpisode),
            Arrays.asList("40", "999", "30", "40", "99"));
        List<DirectSchedule.Channel> rankedGuide = DirectSchedule.generate(Arrays.asList(recentFilm, oldFilm, recentEpisode),
            Collections.singletonList(ranked), starter, 42, now);
        DirectSchedule.Channel trending = named(rankedGuide, "Trending Films");
        check(trending != null && !trending.defaultStarter && ids(trending).equals(Arrays.asList("old-film", "new-film")),
            "Trending Films must preserve feed rank, skip gaps and remain optional.");
        List<DirectSchedule.Item> large = new ArrayList<>();
        for (int i = 0; i < 10000; i++) large.add(item("large-film-" + i,"","|action|",3600000));
        for (int i = 0; i < 50000; i++) large.add(item("large-episode-" + i,"series-" + (i%500),"|comedy|",1800000));
        List<DirectSchedule.Group> groups = new ArrayList<>();
        for (int i = 0; i < 498; i++) groups.add(new DirectSchedule.Group("list:" + i,"List " + i,"Playlist",
            large.subList(i * 5, i * 5 + 5)));
        long started = System.nanoTime();
        List<DirectSchedule.Channel> scale = DirectSchedule.generate(large,groups,defaults,71,now);
        check(scale.size() == 500, "Expected 500 channels.");
        long positions = 0;
        for (DirectSchedule.Channel row : scale)
            for (long time = 0; time < 7 * DirectSchedule.DAY; time += 1800000)
                positions += row.at(time % row.duration());
        check(positions > 0, "No rolling guide positions.");
        System.out.printf("Checked 10,000 films, 50,000 episodes, 500 channels and seven-day lookups in %.1f ms.%n",
            (System.nanoTime()-started)/1000000.0);
    }
}
