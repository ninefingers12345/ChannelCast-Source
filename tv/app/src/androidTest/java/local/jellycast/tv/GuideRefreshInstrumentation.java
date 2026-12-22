package local.jellycast.tv;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class GuideRefreshInstrumentation extends Instrumentation {
    private String fixturePort;
    private boolean longCarousel;
    private boolean captureUi;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        fixturePort = arguments.getString("fixturePort", "");
        longCarousel = "true".equals(arguments.getString("longCarousel"));
        captureUi = "true".equals(arguments.getString("captureUi"));
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            verifyRemoteControls();
            require(!MainActivity.automaticCaptions("eng", "eng", "inherit", false, true), "English defaults to no captions.");
            require(MainActivity.automaticCaptions("fra", "eng", "inherit", false, true), "Foreign audio enables captions.");
            require(!MainActivity.automaticCaptions("", "eng", "inherit", false, true), "Unknown audio defaults to no captions.");
            require(MainActivity.automaticCaptions("eng", "eng", "on", false, true), "Server can enable captions.");
            require(!MainActivity.automaticCaptions("fra", "eng", "off", false, true), "Server can disable captions.");
            require(WhatsOnPage.programmeTitle(new JSONObject().put("series", "Friends").put("season", 2)
                .put("episode", 13)).equals("Friends | S02 E13"), "Episode display format.");
            require(WhatsOnPage.programmeTitle(new JSONObject().put("title", "Jurassic Park").put("year", 1993))
                .equals("Jurassic Park (1993)"), "Film display format.");
            verifyWhatsOnViewport();
            verifyMiniGuideBeforeEpg();
            verifyPlexSignOut();
            verify("plex");
            verify("jellyfin");
            if (!fixturePort.isEmpty()) {
                require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
                verifyCatalogue("plex");
                verifyCatalogue("jellyfin");
            }
            report.putString("stream", "Guide refresh passed on Android for Plex and Jellyfin cached schedules" +
                (fixturePort.isEmpty() ? "." : ", including failed catalogue authentication and empty catalogue responses."));
            finish(Activity.RESULT_OK, report);
        } catch (Exception | AssertionError failure) {
            report.putString("stream", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void verifyWhatsOnViewport() throws Exception {
        long now = System.currentTimeMillis();
        JSONObject programme = new JSONObject().put("id", "programme").put("title", "Fixture programme")
            .put("startsAt", now - 1000).put("endsAt", now + 60000)
            .put("reviewScores", "IMDb 8.2/10 | Rotten Tomatoes 93%");
        JSONArray channels = new JSONArray().put(new JSONObject().put("id", "channel").put("name", "Fixture TV")
            .put("programmes", new JSONArray().put(programme)));
        android.content.Intent intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        Activity host = startActivitySync(intent);
        WhatsOnPage[] page = new WhatsOnPage[1];
        android.widget.Button[] shortcut = new android.widget.Button[1];
        try {
            runOnMainSync(() -> {
                page[0] = new WhatsOnPage(host, channels, now, "channel", (channel, entry) -> {},
                    (channel, entry, callback) -> {}, () -> {}, Map.of("Fixture shortcut", () -> {}));
                page[0].show();
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                android.view.View decor = page[0].getWindow().getDecorView();
                ArrayList<android.view.View> matches = new ArrayList<>();
                decor.findViewsWithText(matches, "Fixture shortcut", android.view.View.FIND_VIEWS_WITH_TEXT);
                if (!matches.isEmpty() && matches.get(0) instanceof android.widget.Button button)
                    shortcut[0] = button;
            });
            require(shortcut[0] != null, "The application shortcut must remain available.");
            boolean[] visible = new boolean[2];
            runOnMainSync(() -> visible[0] = shortcut[0].getGlobalVisibleRect(new android.graphics.Rect()));
            android.view.View[] initial = new android.view.View[1];
            runOnMainSync(() -> initial[0] = page[0].getCurrentFocus());
            require(initial[0] != null && initial[0].getContentDescription() != null &&
                initial[0].getContentDescription().toString().contains("Fixture programme"),
                "On Now card must have initial focus: " + initial[0]);
            runOnMainSync(() -> page[0].dispatchKeyEvent(new android.view.KeyEvent(
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN)));
            waitForIdleSync();
            runOnMainSync(() -> visible[1] = shortcut[0].hasFocus());
            require(!visible[0], "Application shortcuts must start below the opening viewport.");
            require(visible[1], "Moving down from On Now must focus the Application shortcut.");
            int[] expanded = {0};
            runOnMainSync(() -> {
                page[0].setDetailsLoader((entry, full, callback) -> { if (full) expanded[0]++; });
                page[0].dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_DPAD_UP));
            });
            require(expanded[0] == 0, "First Up from Application must return to the banner.");
            runOnMainSync(() -> page[0].dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                android.view.KeyEvent.KEYCODE_DPAD_UP)));
            require(expanded[0] == 1, "Second Up must expand the banner details.");
            ArrayList<android.view.View> imdb = new ArrayList<>(), tomatoes = new ArrayList<>();
            runOnMainSync(() -> {
                android.view.View decor = page[0].getWindow().getDecorView();
                decor.findViewsWithText(imdb, "IMDb 8.2/10", android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                decor.findViewsWithText(tomatoes, "Rotten Tomatoes 93%", android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            });
            require(imdb.size() == 1 && tomatoes.size() == 1, "Show both attributed review badges.");
            runOnMainSync(() -> {
                page[0].dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN));
                page[0].dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN));
            });
            require(page[0].isShowing() && initial[0].hasFocus(),
                "Down must collapse the banner and return focus to the original card.");
        } finally {
            runOnMainSync(() -> {
                if (page[0] != null) page[0].dismiss();
                host.finish();
            });
        }
    }

    private void verifyMiniGuideBeforeEpg() throws Exception {
        android.content.Intent intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity) startActivitySync(intent);
        java.lang.reflect.Method start = MainActivity.class.getDeclaredMethod("startPlayback", String.class,
            long.class, JSONObject.class, boolean.class, boolean.class, long.class, long.class,
            String.class, DirectProvider.class);
        start.setAccessible(true);
        java.lang.reflect.Field player = MainActivity.class.getDeclaredField("player");
        java.lang.reflect.Field mini = MainActivity.class.getDeclaredField("miniGuide");
        java.lang.reflect.Field activePlayback = MainActivity.class.getDeclaredField("active");
        activePlayback.setAccessible(true);
        java.lang.reflect.Field channel = MainActivity.class.getDeclaredField("channelId");
        player.setAccessible(true);
        mini.setAccessible(true);
        channel.setAccessible(true);
        JSONObject programme = new JSONObject().put("title", "Mini guide fixture");
        DirectProvider endpoint = new DirectProvider("jellyfin", "http://127.0.0.1:38479",
            "Fixture", "", "", "fixture", true);
        boolean[] outcome = new boolean[2];
        Exception[] issue = new Exception[1];
        try {
            runOnMainSync(() -> {
                try {
                    channel.set(host, "fixture");
                    activePlayback.setBoolean(host, true);
                    start.invoke(host, "/fixture.mp4", 0L, programme, false, false, 0L,
                        android.os.SystemClock.elapsedRealtime(), "fixture", endpoint);
                    Object active = player.get(host);
                    host.dispatchKeyEvent(new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
                    outcome[0] = mini.get(host) != null;
                    host.dispatchKeyEvent(new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
                    host.dispatchKeyEvent(new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK));
                    host.dispatchKeyEvent(new android.view.KeyEvent(
                        android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK));
                    outcome[1] = active != null && active == player.get(host) && mini.get(host) == null;
                } catch (Exception error) { issue[0] = error; }
            });
            if (issue[0] != null) throw issue[0];
            require(outcome[0], "Opening the mini guide must work before visiting the full EPG.");
            require(outcome[1], "Closing the mini guide must retain the same player.");
        } finally { runOnMainSync(host::finish); }
    }

    private void verifyPlexSignOut() throws Exception {
        Context context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        android.content.Intent intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity host = (MainActivity)startActivitySync(new android.content.Intent(intent).putExtra("jellycast.setup", true));
        android.content.SharedPreferences preferences = host.getPreferences(Context.MODE_PRIVATE);
        String previousGateway = preferences.getString("gateway", null);
        boolean previousChooser = preferences.getBoolean("chooseConnectionOnLaunch", false);
        android.content.SharedPreferences connections = context.getSharedPreferences("jellycast-connections", Context.MODE_PRIVATE);
        String previousConnection = connections.getString("active", null);
        java.lang.reflect.Field direct = MainActivity.class.getDeclaredField("direct");
        direct.setAccessible(true);
        DirectProvider plex = new DirectProvider("plex", "https://plex.example", "Fixture", "fixture", "fixture", "fixture", true);
        try {
            direct.set(host, new DirectGuide(context, connection, plex));
            preferences.edit().putString("gateway", "https://server.example").commit();
            connections.edit().putString("active", connection).commit();
            try {
                runOnMainSync(() -> {
                    host.signOut();
                    require(hasText(host.getWindow().getDecorView(), "Connect to Jellyfin"), "Sign-out must show the connection chooser.");
                });
            } finally { runOnMainSync(host::finish); }
            require(!connections.contains("active"), "Sign-out must clear the active direct connection.");
            MainActivity restarted = (MainActivity)startActivitySync(intent);
            try {
                runOnMainSync(() -> require(hasText(restarted.getWindow().getDecorView(), "Connect to ChannelCast Server"),
                    "Relaunch after Plex sign-out must show the chooser even with a saved server address."));
            } finally { runOnMainSync(restarted::finish); }
        } finally {
            preferences.edit().putString("gateway", previousGateway).putBoolean("chooseConnectionOnLaunch", previousChooser).commit();
            connections.edit().putString("active", previousConnection).commit();
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
    }

    private static boolean hasText(android.view.View view, String label) {
        return findLabel(view, label) != null;
    }

    private void verifyRemoteControls() {
        android.content.SharedPreferences settings = getTargetContext().getSharedPreferences(
            "remote-test-" + UUID.randomUUID(), Context.MODE_PRIVATE);
        try {
            RemoteControls.Button up = java.util.Arrays.stream(RemoteControls.BUTTONS)
                .filter(button -> button.code() == android.view.KeyEvent.KEYCODE_DPAD_UP).findFirst().orElseThrow();
            RemoteControls.set(settings, up, RemoteControls.Action.TOGGLE_PLAY);
            require(RemoteControls.override(settings, up.code(), false) == RemoteControls.Action.TOGGLE_PLAY,
                "Custom playback action was not persisted.");
            require(RemoteControls.override(settings, up.code(), true) == RemoteControls.Action.DEFAULT,
                "Custom arrow action interfered with navigation.");
            require(RemoteControls.override(settings, android.view.KeyEvent.KEYCODE_BACK, false) == RemoteControls.Action.DEFAULT,
                "Back must keep its standard navigation behaviour.");
            RemoteControls.reset(settings);
            require(RemoteControls.assigned(settings, up) == RemoteControls.Action.DEFAULT, "Reset did not restore defaults.");
        } finally { settings.edit().clear().apply(); }
    }

    private void verify(String providerKind) throws Exception {
        Context context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        String channel = UUID.randomUUID().toString();
        String other = UUID.randomUUID().toString();
        List<DirectSchedule.Item> episodes = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            String series = i < 21 ? "100" : "200";
            episodes.add(new DirectSchedule.Item(Integer.toString(i + 1), "Episode " + i,
                series, "Show " + series, "|comedy|", "", "", "", 30000 + i * 1000, 0, 2020, 1, i + 1));
        }
        for (int i = 0; i < episodes.size(); i++) episodes.get(i).libraryIds.add(i < 10 ? "library-a" : "library-b");
        Map<String, DirectSchedule.Channel> channels = new LinkedHashMap<>();
        channels.put(channel, new DirectSchedule.Channel(channel, "Mixed episodes", "TV genres", episodes));
        channels.put(other, new DirectSchedule.Channel(other, "Second channel", "TV genres", episodes));
        long now = System.currentTimeMillis();
        long anchor = now - 1000;
        long cycleDuration = channels.get(channel).duration();
        DirectProvider provider = new DirectProvider(providerKind, "http://127.0.0.1:38479", "Fixture", "", "", "fixture", true);
        try {
            // There is no media server at this origin. Refresh must use the saved occurrences.
            try (DirectGuide.Cache cache = new DirectGuide.Cache(context, connection)) {
                List<DirectSchedule.Item> catalogue = new ArrayList<>(episodes);
                if ("jellyfin".equals(providerKind)) {
                    // Restore sparse lineups through the indexed query as well as the dense Plex fixture.
                    for (int i = 0; i < 300; i++) {
                        catalogue.add(new DirectSchedule.Item("unused-" + i, "Unused title " + i,
                            "", "", "", "", "", "", 60000, 0, 2020, 0, 0));
                    }
                }
                cache.replace(catalogue, channels, anchor, false, "fixture", new JSONObject());
                cache.set("order:" + channel, "sequential");
                cache.set("channel:" + channel, new JSONObject().put("favourite", true).toString());
            }
            DirectGuide guide = new DirectGuide(context, connection, provider);
            try (DirectGuide.Cache cache = guide.cache) {
                JSONObject filtered = guide.stationPreview(DirectProvider.json("mode", "filter",
                    "libraries", new JSONArray(List.of("library-a"))));
                require(filtered.optInt("episodes") == 10, "Metadata filter must respect the selected library.");
                JSONArray before = guide.discoveryWindow(anchor, anchor + cycleDuration);
                DirectGuide.ScheduleRefresh all = guide.refreshSchedules(null, null, (stage, done, total) -> {});
                require(all.updated() == 2 && all.failed() == 0, "All channels must regenerate.");
                JSONArray after = guide.discoveryWindow(anchor, anchor + cycleDuration);
                verifyWindow(before, after, episodes.size(), anchor, cycleDuration);
                require(guide.refreshSchedules(channel, "shuffle") == 1, "Single channel must regenerate.");
                require(guide.refreshSchedules(channel, "sequential") == 1, "Repeated refresh must succeed.");
                JSONArray saved = guide.discoveryWindow(anchor, anchor + cycleDuration);
                verifyWindow(before, saved, episodes.size(), anchor, cycleDuration);
                String history = cache.value("scheduleRefreshes", "");
                cache.getWritableDatabase().execSQL("CREATE TRIGGER reject_refresh BEFORE INSERT ON settings " +
                    "WHEN NEW.name = 'scheduleRefreshes' BEGIN SELECT RAISE(ABORT,'fixture failure'); END");
                try {
                    guide.refreshSchedules(channel, "shuffle");
                    throw new AssertionError("Expected simulated SQLite write failure.");
                } catch (SQLiteException expected) {
                    require(history.equals(cache.value("scheduleRefreshes", "")), "Failed transaction changed saved rotations.");
                    require("sequential".equals(guide.channelOrder(channel)), "Failed transaction changed channel rules.");
                    verifyWindow(saved, guide.discoveryWindow(anchor, anchor + cycleDuration), episodes.size(), anchor, cycleDuration);
                }
            }
            DirectGuide reopened = new DirectGuide(context, connection, provider);
            try (DirectGuide.Cache cache = reopened.cache) {
                require(reopened.ready(), "Saved guide must reopen.");
                require(reopened.directory().getJSONObject(0).getBoolean("favourite"), "Favourite state must survive refresh.");
                require("sequential".equals(reopened.channelOrder(channel)), "Channel order must survive refresh.");
            }
        } finally { context.deleteDatabase("jellycast-direct-" + connection + ".sqlite"); }
    }

    private void verifyCatalogue(String kind) throws Exception {
        Context context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        String origin = "http://127.0.0.1:" + fixturePort;
        String user = "0000000000000000000000000000005a";
        String token = kind.equals("plex") ? "fixture-plex-server" : "fixture-jellyfin-viewer-token";
        DirectProvider provider = new DirectProvider(kind, origin, "Fixture", user, "guide-refresh-test", token, true);
        JSONArray libraries = provider.libraries();
        DirectSchedule.Settings settings = new DirectSchedule.Settings();
        DirectGuide guide = new DirectGuide(context, connection, provider);
        try (DirectGuide.Cache cache = guide.cache) {
            setScanFault(origin, "temporary");
            guide.refresh(libraries, settings);
            require(guide.ready(), "Fixture catalogue did not generate schedules after a temporary HTTP failure.");
            require(new JSONObject(cache.value("libraryCounts", "{}")).keys().hasNext(), "Expected scanned counts.");
            JSONObject counts = new JSONObject(cache.value("libraryCounts", "{}"));
            int largestLibrary = 0;
            for (java.util.Iterator<String> ids = counts.keys(); ids.hasNext(); )
                largestLibrary = Math.max(largestLibrary, counts.getInt(ids.next()));
            require(largestLibrary >= 10, "Short upstream pages truncated the library.");
            cache.set("libraries", libraries.toString());
            verifyMediaBrowser(guide);
            verifyGuideDoesNotReportViewing(guide);
            require(guide.refreshSchedules(null, null) > 0, "Generated schedules could not be refreshed.");
            long now = System.currentTimeMillis();
            String guideBefore = guide.discoveryWindow(now, now + 1).toString();
            String signature = cache.value("catalogueSignature", "");
            for (String mode : List.of("unauthorised", "empty")) {
                setScanFault(origin, mode);
                try {
                    guide.refresh(libraries, settings);
                    throw new AssertionError("Faulty fixture catalogue was accepted.");
                } catch (DirectProvider.Rejected failure) {
                    require(mode.equals("unauthorised") && failure.status == 401, "Expected an HTTP 401.");
                } catch (IllegalStateException failure) {
                    require(mode.equals("empty") && failure.getMessage().contains("no playable titles"), "Expected an empty catalogue failure.");
                } finally { setScanFault(origin, ""); }
                require(signature.equals(cache.value("catalogueSignature", "")) &&
                    guideBefore.equals(guide.discoveryWindow(now, now + 1).toString()), "Failed sync replaced the saved guide.");
            }
            long nextWeek = now + 8 * DirectSchedule.DAY;
            require(GuideWindowCheck.hasPlayable(guide.discoveryWindow(nextWeek, nextWeek + 1)),
                "Guide stopped producing schedules after a week.");
        } finally { context.deleteDatabase("jellycast-direct-" + connection + ".sqlite"); }
    }

    private void verifyMediaBrowser(DirectGuide guide) throws Exception {
        android.content.Intent intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        java.lang.reflect.Field direct = MainActivity.class.getDeclaredField("direct");
        java.lang.reflect.Field base = MainActivity.class.getDeclaredField("base");
        java.lang.reflect.Field whatsOn = MainActivity.class.getDeclaredField("whatsOnPage");
        java.lang.reflect.Field player = MainActivity.class.getDeclaredField("player");
        java.lang.reflect.Method home = MainActivity.class.getDeclaredMethod("openWhatsOn", JSONArray.class);
        direct.setAccessible(true);
        base.setAccessible(true);
        whatsOn.setAccessible(true);
        player.setAccessible(true);
        home.setAccessible(true);
        Exception[] failure = new Exception[1];
        try {
            runOnMainSync(() -> {
                try {
                    direct.set(host, guide);
                    base.set(host, guide.provider.origin);
                    home.invoke(host, new JSONArray());
                    android.app.Dialog dialog = (android.app.Dialog)whatsOn.get(host);
                    android.view.View tile = findLabel(dialog.getWindow().getDecorView(), "Media Browser");
                    require(tile != null && ((android.view.ViewGroup)tile.getParent()).getChildAt(0) == tile,
                        "Media Browser must be the first Application tile.");
                    tile.performClick();
                } catch (Exception error) { failure[0] = error; }
            });
            if (failure[0] != null) throw failure[0];
            awaitLabel(host, "Continue Watching");
            verifyCarouselNavigation(host, guide.provider.plex());
            if (guide.provider.plex()) capture("library-home");
            verifyContinueWatchingOffset(host, player);
            pressLabel(host, "Library");
            pressLabel(host, "Films");
            awaitLabel(host, guide.provider.plex() ? "Recently Released Movies" : "Recently Added");
            if (guide.provider.plex() && longCarousel) verifyFilmCatalogue(host);
            runOnMainSync(host::onBackPressed);
            awaitLabel(host, "Libraries");
            pressLabel(host, "TV Programmes");
            awaitLabel(host, guide.provider.plex() ? "Recently Added TV" : "Recently Added");
            if (guide.provider.plex()) {
                runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
                awaitLabel(host, "Recommended TV");
                Thread.sleep(240);
                runOnMainSync(() -> {
                    android.view.View tabs = host.getWindow().getDecorView().findViewWithTag("media.library.tabs");
                    require(tabs != null && !tabs.isShown(), "Library tabs remained visible on a lower shelf.");
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                });
                Thread.sleep(240);
                runOnMainSync(() -> {
                    android.view.View tabs = host.getWindow().getDecorView().findViewWithTag("media.library.tabs");
                    require(tabs.isShown(), "Returning to the top did not restore library tabs.");
                });
            }
            pressLabel(host, "Library");
            pressLabel(host, "Comedy series 1");
            awaitLabel(host, "Comedy series 1 | S01 E01");
            runOnMainSync(() -> {
                android.view.View root = host.getWindow().getDecorView();
                require(findLabel(root, "Show") == null, "Obsolete Show tab remains.");
                android.view.View episode = host.getCurrentFocus();
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                require(host.getCurrentFocus() == findLabel(root, "Season 1"), "Up did not focus the active season.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require(host.getCurrentFocus() == episode, "Down did not restore episode focus.");
            });
            if (guide.provider.plex() && longCarousel) {
                runOnMainSync(() -> {
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                    require("Season 2".contentEquals(((android.widget.TextView)host.getCurrentFocus()).getText()),
                        "Right did not move between season tabs.");
                    host.getCurrentFocus().performClick();
                });
                awaitLabel(host, "Comedy series 1 | S02 E01");
                pressLabel(host, "Season 1");
                awaitLabel(host, "Comedy series 1 | S01 E01");
            }
            if (guide.provider.plex()) capture("library-season");
            pressLabel(host, "Play");
            boolean[] playing = {false};
            for (int attempt = 0; attempt < 40 && !playing[0]; attempt++) {
                runOnMainSync(() -> {
                    try {
                        androidx.media3.common.Player current = (androidx.media3.common.Player)player.get(host);
                        playing[0] = current != null && current.isPlaying();
                    } catch (Exception error) { failure[0] = error; }
                });
                if (failure[0] != null) throw failure[0];
                if (!playing[0]) Thread.sleep(200);
            }
            require(playing[0], "Media Browser episode did not start playing.");
            Thread.sleep(1500);
            runOnMainSync(() -> {
                host.onBackPressed();
                try {
                    if (player.get(host) != null) host.onBackPressed();
                } catch (Exception error) { failure[0] = error; }
            });
            if (failure[0] != null) throw failure[0];
            awaitLabel(host, "Comedy series 1 | S01 E01");
            runOnMainSync(host::onBackPressed);
            awaitLabel(host, "Comedy series 1");
            awaitBrowserSessionReports(guide.provider);
        } finally { runOnMainSync(host::finish); }
    }

    private void verifyFilmCatalogue(MainActivity host) throws Exception {
        pressLabel(host, "Collections");
        awaitLabel(host, "Fixture Collection");
        capture("library-collections");
        pressLabel(host, "Fixture Collection");
        awaitLabel(host, "Action film 1");
        runOnMainSync(host::onBackPressed);
        awaitLabel(host, "Fixture Collection");
        pressLabel(host, "Library");
        awaitLabel(host, "Action film 1");
        runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_MENU));
        waitForIdleSync();
        android.view.accessibility.AccessibilityNodeInfo dialog = getUiAutomation().getRootInActiveWindow();
        require(dialog != null && !dialog.findAccessibilityNodeInfosByText("Jump to title").isEmpty(),
            "The alphabet index did not open from the remote.");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        waitForIdleSync();
        int[] position = {-1};
        for (int attempt = 0; attempt < 23; attempt++) {
            runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
            Thread.sleep(85);
        }
        runOnMainSync(() -> {
            android.widget.GridView grid = host.getWindow().getDecorView().findViewWithTag("media.catalogue");
            require(grid != null && grid.getCount() == 48, "Continuous library did not load the next provider page.");
            position[0] = grid.getSelectedItemPosition();
            require(position[0] >= 36, "D-pad could not reach library titles from the next provider page.");
            require(findLabel(host.getWindow().getDecorView(), "Next page") == null, "Library exposes page buttons.");
            require(grid.performItemClick(grid.getSelectedView(), position[0], position[0]), "Could not open a film.");
        });
        awaitLabel(host, "\u25b6  Play");
        runOnMainSync(host::onBackPressed);
        waitForIdleSync();
        Thread.sleep(300);
        runOnMainSync(() -> {
            android.widget.GridView grid = host.getWindow().getDecorView().findViewWithTag("media.catalogue");
            require(grid != null && grid.getSelectedItemPosition() == position[0], "Library selection was lost after Back.");
            android.view.View focused = grid.getSelectedView();
            android.graphics.Rect bounds = new android.graphics.Rect();
            require(focused != null && focused.getGlobalVisibleRect(bounds) && bounds.height() >= focused.getHeight() - 2,
                "The catalogue viewport clips the restored poster or its title: viewport=" + grid.getHeight() +
                    " item=" + (focused == null ? -1 : focused.getHeight()) + " visible=" + bounds.height());
        });
        capture("library-catalogue");
        runOnMainSync(host::onBackPressed);
        awaitLabel(host, "Recently Released Movies");
    }

    private void verifyCarouselNavigation(MainActivity host, boolean plex) throws Exception {
        android.view.View[] first = new android.view.View[1];
        android.graphics.Rect original = new android.graphics.Rect();
        runOnMainSync(() -> {
            android.view.View root = host.getWindow().getDecorView();
            android.view.View hero = root.findViewWithTag("media.hero");
            require(hero.getGlobalVisibleRect(original), "Hero is not visible.");
            android.view.ViewGroup carousel = root.findViewWithTag("media.carousel");
            require(visibleRows(carousel) == 1, "Home must show exactly one carousel.");
            android.widget.ProgressBar progress = root.findViewWithTag("media.progress");
            require(progress != null && progress.getProgress() == 75, "Continue Watching must use the provider’s real 7.5% progress.");
            require(findLabel(root, "Recommended Channels") == null, "A live-channel shelf appeared.");
            first[0] = host.getCurrentFocus();
            require(first[0] != null, "Home did not focus a title.");
            android.view.View art = ((android.view.ViewGroup)first[0]).getChildAt(0);
            require(Math.abs(art.getWidth() * 3 - art.getHeight() * 2) < 6, "Continue Watching must use portrait artwork.");
        });
        if (plex) {
            boolean[] logo = {false};
            for (int attempt = 0; attempt < 25 && !logo[0]; attempt++) {
                runOnMainSync(() -> {
                    android.widget.ImageView target = host.getWindow().getDecorView().findViewWithTag("media.hero.logo");
                    logo[0] = target.isShown() && target.getDrawable() != null;
                });
                if (!logo[0]) Thread.sleep(120);
            }
            require(logo[0], "Plex transparent title artwork was not displayed.");
            runOnMainSync(() -> {
                android.widget.ImageView image = host.getWindow().getDecorView().findViewWithTag("media.hero.background");
                require(image != null && image.getDrawable() != null, "Hero artwork did not load.");
                android.graphics.RectF bounds = new android.graphics.RectF(0, 0,
                    image.getDrawable().getIntrinsicWidth(), image.getDrawable().getIntrinsicHeight());
                image.getImageMatrix().mapRect(bounds);
                require(Math.abs(bounds.top) < 1f && Math.abs(bounds.right - image.getWidth()) < 1f,
                    "Hero artwork was not aligned at the top right.");
                android.view.ViewGroup.MarginLayoutParams gap =
                    (android.view.ViewGroup.MarginLayoutParams)first[0].getLayoutParams();
                int expectedGap = Math.round(13 * 1.7f * host.getResources().getDisplayMetrics().density);
                require(gap.getMarginEnd() == expectedGap, "Carousel spacing is not 70% larger.");
            });
        }
        runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        waitForIdleSync();
        runOnMainSync(() -> {
            android.view.View root = host.getWindow().getDecorView();
            android.view.ViewGroup carousel = root.findViewWithTag("media.carousel");
            android.graphics.Rect moved = new android.graphics.Rect();
            root.findViewWithTag("media.hero").getGlobalVisibleRect(moved);
            require(moved.equals(original) && visibleRows(carousel) == 1, "Switching rows moved the hero or showed two rows.");
            require(findLabel(root, plex ? "Plex Film Picks" : "Recently Added") != null, "The next shelf did not render.");
            android.view.View current = host.getCurrentFocus();
            require(current != null && current != first[0], "Down did not change rows.");
            android.view.View poster = ((android.view.ViewGroup)current).getChildAt(0);
            require(poster.getWidth() > 0 && Math.abs(poster.getWidth() * 3 - poster.getHeight() * 2) < 6, "Film posters must be 2:3.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
        });
        waitForIdleSync();
        runOnMainSync(() -> {
            require(host.getCurrentFocus() == first[0], "Up did not restore the previous item.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
        });
        awaitSidebarWidth(host, 190, true);
        if (plex) capture("library-sidebar");
        runOnMainSync(() -> {
            android.view.View root = host.getWindow().getDecorView();
            android.graphics.Rect expanded = new android.graphics.Rect();
            root.findViewWithTag("media.hero").getGlobalVisibleRect(expanded);
            require(expanded.equals(original), "Expanding the sidebar moved the hero.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
            require(host.getCurrentFocus() == first[0], "Right did not return to the selected poster.");
        });
        awaitSidebarWidth(host, 62, false);
        if (plex && longCarousel) {
            runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
            for (int i = 0; i < 52; i++) {
                runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
                Thread.sleep(65);
            }
            Thread.sleep(400);
            runOnMainSync(() -> {
                android.view.View current = host.getCurrentFocus();
                require(current != null && current.getContentDescription().toString().contains("48"),
                    "The final item in the paginated shelf was not reachable.");
                android.graphics.Rect visible = new android.graphics.Rect();
                require(current.getGlobalVisibleRect(visible) && visible.width() == current.getWidth(),
                    "The final poster is clipped.");
            });
            capture("library-posters");
            runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP));
        }

    }

    private void capture(String name) throws Exception {
        if (!captureUi) return;
        waitForIdleSync();
        Thread.sleep(400);
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        require(screenshot != null, "Could not capture rendered TV UI.");
        java.io.File path = new java.io.File(getTargetContext().getCacheDir(), name + ".jpg");
        try (java.io.OutputStream output = new java.io.FileOutputStream(path)) {
            require(screenshot.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, output), "Screenshot compression failed.");
        } finally { screenshot.recycle(); }
    }

    private void awaitSidebarWidth(MainActivity host, int widthDp, boolean focused) throws InterruptedException {
        int expected = Math.round(widthDp * host.getResources().getDisplayMetrics().density);
        int[] width = {0};
        boolean[] complete = {false};
        for (int attempt = 0; attempt < 30 && !complete[0]; attempt++) {
            runOnMainSync(() -> {
                android.view.View sidebar = host.getWindow().getDecorView().findViewWithTag("media.sidebar");
                width[0] = sidebar.getWidth();
                android.view.View label = sidebar.findViewWithTag("media.sidebar.label");
                complete[0] = width[0] == expected && sidebar.hasFocus() == focused &&
                    label != null && label.isShown() == focused;
            });
            if (!complete[0]) Thread.sleep(100);
        }
        require(complete[0], "Sidebar width " + width[0] + " did not settle at " + expected + " pixels.");
    }

    private void verifyContinueWatchingOffset(MainActivity host, java.lang.reflect.Field player) throws Exception {
        runOnMainSync(() -> host.getCurrentFocus().performClick());
        long[] position = {-1};
        for (int attempt = 0; attempt < 35 && position[0] < 0; attempt++) {
            runOnMainSync(() -> {
                try {
                    androidx.media3.common.Player active = (androidx.media3.common.Player)player.get(host);
                    if (active != null && active.isPlaying()) position[0] = active.getCurrentPosition();
                } catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            if (position[0] < 0) Thread.sleep(180);
        }
        require(position[0] >= 45_000 && position[0] < 52_000, "Continue Watching resumed at " + position[0] + " ms.");
        runOnMainSync(() -> {
            host.onBackPressed();
            try { if (player.get(host) != null) host.onBackPressed(); }
            catch (IllegalAccessException error) { throw new AssertionError(error); }
        });
        awaitLabel(host, "Continue Watching");
    }

    private int visibleRows(android.view.ViewGroup carousel) {
        int visible = 0;
        for (int i = 0; i < carousel.getChildCount(); i++)
            if (carousel.getChildAt(i).isShown()) visible++;
        return visible;
    }

    private void sendDirectionalKey(MainActivity host, int key) {
        android.view.View focus = host.getCurrentFocus();
        require(focus != null, "The media browser lost focus.");
        focus.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
    }

    private void verifyGuideDoesNotReportViewing(DirectGuide guide) throws Exception {
        int before = watchEventCount(guide.provider);
        long now = System.currentTimeMillis();
        JSONArray channels = guide.discoveryWindow(now, now + 1);
        JSONObject programme = null;
        for (int index = 0; index < channels.length() && programme == null; index++)
            programme = DirectProvider.array(channels.getJSONObject(index), "programmes").optJSONObject(0);
        require(programme != null, "No fixture programme was scheduled.");
        String identifier = programme.getString("id");
        int separator = identifier.indexOf('/');
        String path = "/channels/" + identifier.substring(0, separator) + "/programmes" + identifier.substring(separator) + "/play";
        JSONObject stream = (JSONObject)guide.request("POST", path, null);
        String mediaId = stream.getString("playbackId");
        long resume = guide.cache.resume(mediaId);
        guide.request("POST", "/session/keepalive", DirectProvider.json("positionMs", 600000));
        guide.request("POST", "/session/progress", DirectProvider.json("playbackId", mediaId, "positionMs", 600000));
        guide.request("DELETE", "/session", null);
        require(guide.cache.resume(mediaId) == resume, "Guide playback changed the local resume position.");
        require(watchEventCount(guide.provider) == before, "Guide playback updated provider watch history.");
    }

    private int watchEventCount(DirectProvider provider) throws Exception {
        java.net.URL url = new java.net.URL(provider.origin + "/events");
        try (java.io.InputStream body = url.openStream()) {
            java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int count; (count = body.read(buffer)) != -1;) data.write(buffer, 0, count);
            JSONArray events = new JSONArray(data.toString("UTF-8"));
            int matches = 0;
            for (int i = 0; i < events.length(); i++) {
                String value = events.optString(i);
                if (value.startsWith("jellyfin-session:") || value.startsWith("plex-timeline:")) matches++;
            }
            return matches;
        }
    }

    private void awaitBrowserSessionReports(DirectProvider provider) throws Exception {
        String start = provider.plex() ? "plex-timeline:playing:" : "jellyfin-session:Start:";
        String stop = provider.plex() ? "plex-timeline:stopped:" : "jellyfin-session:Stopped:";
        for (int attempt = 0; attempt < 24; attempt++) {
            java.net.URL url = new java.net.URL(provider.origin + "/events");
            try (java.io.InputStream body = url.openStream()) {
                java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count = body.read(buffer)) != -1;) data.write(buffer, 0, count);
                JSONArray events = new JSONArray(data.toString("UTF-8"));
                boolean started = false, stopped = false;
                for (int i = 0; i < events.length(); i++) {
                    String event = events.optString(i);
                    started |= event.startsWith(start);
                    if (event.startsWith(stop))
                        stopped |= Long.parseLong(event.substring(stop.length())) > 0;
                }
                if (started && stopped) return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("Missing playback start or final position report for " + provider.kind);
    }

    private void awaitLabel(MainActivity host, String label) throws InterruptedException {
        boolean[] found = {false};
        for (int attempt = 0; attempt < 40 && !found[0]; attempt++) {
            runOnMainSync(() -> found[0] = findLabel(host.getWindow().getDecorView(), label) != null);
            if (!found[0]) Thread.sleep(150);
        }
        require(found[0], "Media Browser label not found: " + label);
    }

    private void pressLabel(MainActivity host, String label) throws InterruptedException {
        awaitLabel(host, label);
        runOnMainSync(() -> {
            android.view.View view = findLabel(host.getWindow().getDecorView(), label);
            while (view != null && !view.isClickable()) {
                if (view.getParent() instanceof android.widget.GridView grid) {
                    int position = grid.getPositionForView(view);
                    require(grid.performItemClick(view, position, grid.getItemIdAtPosition(position)), "Could not select " + label);
                    return;
                }
                view = view.getParent() instanceof android.view.View ? (android.view.View)view.getParent() : null;
            }
            require(view != null && view.performClick(), "Could not select " + label);
        });
    }

    private static android.view.View findLabel(android.view.View view, String label) {
        if (view.getContentDescription() != null && label.contentEquals(view.getContentDescription())) return view;
        if (view instanceof android.widget.TextView && label.contentEquals(((android.widget.TextView)view).getText())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)view;
            for (int index = 0; index < group.getChildCount(); index++) {
                android.view.View found = findLabel(group.getChildAt(index), label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void setScanFault(String origin, String mode) throws Exception {
        java.net.HttpURLConnection request = (java.net.HttpURLConnection)new java.net.URL(
            origin + "/fixture-scan-fault?mode=" + mode).openConnection();
        try {
            request.setRequestMethod("POST");
            request.setConnectTimeout(5000);
            request.setReadTimeout(5000);
            require(request.getResponseCode() == 200, "Could not configure the fixture.");
        } finally { request.disconnect(); }
    }

    private static void verifyWindow(JSONArray before, JSONArray after, int expected, long start, long duration) throws Exception {
        require(before.length() == 2 && after.length() == 2, "Expected two channels.");
        for (int channel = 0; channel < after.length(); channel++) {
            JSONArray oldLineup = before.getJSONObject(channel).getJSONArray("programmes");
            JSONArray lineup = after.getJSONObject(channel).getJSONArray("programmes");
            require(lineup.length() == expected, "Refresh changed the number of occurrences.");
            require(lineup.getJSONObject(0).getString("itemId").equals(oldLineup.getJSONObject(0).getString("itemId")),
                "Refresh changed the on-air programme.");
            long previousEnd = start;
            java.util.Set<String> items = new java.util.HashSet<>();
            for (int i = 0; i < lineup.length(); i++) {
                JSONObject airing = lineup.getJSONObject(i);
                require(airing.getLong("startsAt") == previousEnd, "Refresh introduced a gap or overlap.");
                previousEnd = airing.getLong("endsAt");
                items.add(airing.getString("itemId"));
            }
            require(items.size() == expected && previousEnd == start + duration, "Refresh lost episodes or changed duration.");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
