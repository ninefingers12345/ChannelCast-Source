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
    private boolean establishedOutage;
    private boolean missingPlexMedia;
    private int recoveryCycles;
    private String fixturePort;
    private boolean memoryRecoveryOnly;
    private boolean browserTruncationOnly;
    private String fixtureHost;
    private String upgradePreferenceStage;
    private long upgradeBaselineVersion, upgradeTargetVersion;
    private boolean jellyfinQueueFixture, jellyfinWatchlistFixture;
    private boolean largeCrew;
    private boolean startupOnly;
    private boolean directPlayOnly;
    private boolean endpointRecoveryOnly, programmeHandoffOnly, manualTakeover, interruptedRecovery, browserWatchedFixture;
    private boolean longCarousel, betaLibraryValidation;
    private boolean captureUi;
    private boolean audioOnly, audioPlaybackFixture;
    private String nativeFixtureCodec;
    private boolean mpvFallback, mpvNativeOnly;
    private String endpointStatus;
    private boolean sessionTimeout, retryExhaustion;
    private boolean providerSearchOnly;
    private boolean rangeTimeoutOnly;
    private boolean accountSwitchOnly;
    private boolean cachedGuideBenchmark;
    private boolean guideScreenBenchmark;
    private boolean plexHomeOnly;
    private int modeSwitchCycles;
    private boolean liveControls, liveGeometry;
    private int onDemandEnduranceMinutes;
    private boolean enduranceReference, enduranceMpv, referenceSoftware, referenceWithoutSurfaceRate;
    private String enduranceProvider, enduranceAudioLanguage;
    private boolean enduranceAudioOnly, referenceChannelCastBuffer;
    private boolean enduranceBoundedRanges;
    private boolean diagnosticsOnly;
    private boolean skipIntroOnly;
    private boolean plexWatchlistPageOnly;
    private boolean watchedProfileRaceOnly;
    private boolean librarySortOnly;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        fixturePort = arguments.getString("fixturePort", "");
        memoryRecoveryOnly = "true".equals(arguments.getString("memoryRecoveryOnly"));
        browserTruncationOnly = "true".equals(arguments.getString("browserTruncationOnly"));
        fixtureHost = "10.0.2.2".equals(arguments.getString("fixtureHost")) ? "10.0.2.2" : "127.0.0.1";
        endpointStatus = arguments.getString("endpointStatus", "503");
        sessionTimeout = "true".equals(arguments.getString("sessionTimeout"));
        retryExhaustion = "true".equals(arguments.getString("retryExhaustion"));
        providerSearchOnly = "true".equals(arguments.getString("providerSearchOnly"));
        rangeTimeoutOnly = "true".equals(arguments.getString("rangeTimeoutOnly"));
        accountSwitchOnly = "true".equals(arguments.getString("accountSwitchOnly"));
        cachedGuideBenchmark = "true".equals(arguments.getString("cachedGuideBenchmark"));
        guideScreenBenchmark = "true".equals(arguments.getString("guideScreenBenchmark"));
        plexHomeOnly = "true".equals(arguments.getString("plexHomeOnly"));
        enduranceReference = "true".equals(arguments.getString("enduranceReference"));
        enduranceProvider = arguments.getString("enduranceProvider", "plex");
        enduranceAudioLanguage = arguments.getString("enduranceAudioLanguage", "");
        enduranceAudioOnly = "true".equals(arguments.getString("enduranceAudioOnly"));
        enduranceBoundedRanges = "true".equals(arguments.getString("enduranceBoundedRanges"));
        referenceChannelCastBuffer = "true".equals(arguments.getString("referenceChannelCastBuffer"));
        enduranceMpv = "true".equals(arguments.getString("enduranceMpv"));
        referenceSoftware = "true".equals(arguments.getString("referenceSoftware"));
        referenceWithoutSurfaceRate = "true".equals(arguments.getString("referenceWithoutSurfaceRate"));
        onDemandEnduranceMinutes = Integer.parseInt(arguments.getString("onDemandEnduranceMinutes", "0"));
        liveControls = "true".equals(arguments.getString("liveControls"));
        liveGeometry = "true".equals(arguments.getString("liveGeometry"));
        modeSwitchCycles = Integer.parseInt(arguments.getString("modeSwitchCycles", "0"));
        diagnosticsOnly = "true".equals(arguments.getString("diagnosticsOnly"));
        skipIntroOnly = "true".equals(arguments.getString("skipIntroOnly"));
        plexWatchlistPageOnly = "true".equals(arguments.getString("plexWatchlistPageOnly"));
        watchedProfileRaceOnly = "true".equals(arguments.getString("watchedProfileRaceOnly"));
        librarySortOnly = "true".equals(arguments.getString("librarySortOnly"));
        upgradePreferenceStage = arguments.getString("upgradePreferenceStage", "");
        upgradeBaselineVersion = Long.parseLong(arguments.getString("upgradeBaselineVersion", "92"));
        upgradeTargetVersion = Long.parseLong(arguments.getString("upgradeTargetVersion", "93"));
        jellyfinQueueFixture = "true".equals(arguments.getString("jellyfinQueueFixture"));
        largeCrew = "true".equals(arguments.getString("largeCrew"));
        startupOnly = "true".equals(arguments.getString("startupOnly"));
        programmeHandoffOnly = "true".equals(arguments.getString("programmeHandoffOnly"));
        interruptedRecovery = "true".equals(arguments.getString("interruptedRecovery"));
        establishedOutage = "true".equals(arguments.getString("establishedOutage"));
        missingPlexMedia = "true".equals(arguments.getString("missingPlexMedia"));
        recoveryCycles = Integer.parseInt(arguments.getString("recoveryCycles", "1"));
        browserWatchedFixture = "true".equals(arguments.getString("browserWatchedFixture"));
        manualTakeover = "true".equals(arguments.getString("manualTakeover"));
        endpointRecoveryOnly = "true".equals(arguments.getString("endpointRecoveryOnly"));
        directPlayOnly = "true".equals(arguments.getString("directPlayOnly"));
        betaLibraryValidation = "true".equals(arguments.getString("betaLibraryValidation"));
        longCarousel = "true".equals(arguments.getString("longCarousel"));
        captureUi = "true".equals(arguments.getString("captureUi"));
        audioPlaybackFixture = "true".equals(arguments.getString("audioPlaybackFixture"));
        audioOnly = "true".equals(arguments.getString("audioOnly"));
        mpvNativeOnly = "true".equals(arguments.getString("mpvNativeOnly"));
        mpvFallback = mpvNativeOnly || "true".equals(arguments.getString("mpvFallback"));
        nativeFixtureCodec = arguments.getString("nativeFixtureCodec", "dts");
        jellyfinWatchlistFixture = "true".equals(arguments.getString("jellyfinWatchlistFixture"));
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            if (browserTruncationOnly) {
                verifyBrowserTruncation();
                report.putString("stream", "Interrupted original-quality on-demand HTTP recovered the same title and advanced.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (memoryRecoveryOnly) {
                verifyMemoryRecovery();
                report.putString("stream", "Allocator policy and Media3 memory-failure release, one resume and bounded stop passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (librarySortOnly) {
                verifyLibrarySort("plex");
                verifyLibrarySort("jellyfin");
                report.putString("stream", "Plex and Jellyfin server sorting preserved all 48 titles in both directions across page boundaries.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (watchedProfileRaceOnly) {
                verifyWatchedProfileRace("plex");
                verifyWatchedProfileRace("jellyfin");
                report.putString("stream", "Plex and Jellyfin delayed episode mutations stayed isolated across profile changes.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (plexWatchlistPageOnly) {
                verifyPlexWatchlistPages();
                report.putString("stream", "Plex Watchlist requested 12 entries first and preserved unmatched entries across three pages.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (skipIntroOnly) {
                verifySkipIntroPlayback("plex");
                verifySkipIntroPlayback("jellyfin");
                report.putString("stream", "Plex and Jellyfin Media3 Skip Intro control accepted DPAD and sought to the marker end.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (diagnosticsOnly) {
                verifyBetaDiagnostics(getTargetContext());
                report.putString("stream", "Diagnostics clear and export passed. " + verifyCompactHomeSnapshot());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (onDemandEnduranceMinutes > 0) {
                report.putString("stream", enduranceMpv ? verifyMpvEndurance() : verifyOnDemandEndurance());
                finish(android.app.Activity.RESULT_OK, report);
                return;
            }
            if (modeSwitchCycles > 0) {
                report.putString("stream", verifyPlaybackModeSwitches());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (plexHomeOnly) {
                verifyPlexHomeSwitch();
                report.putString("stream", "Plex Home roster, managed profile PIN, account identity and server access passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (guideScreenBenchmark) {
                report.putString("stream", benchmarkGuideScreen());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (cachedGuideBenchmark) {
                report.putString("stream", benchmarkCachedGuide());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (accountSwitchOnly) {
                verifyBrowserAccountSwitch();
                report.putString("stream", "Hero account button switched saved Jellyfin users, confirmed sign-out, and exposed Plex Home switching.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (rangeTimeoutOnly) {
                verifyRangeSocketTimeout();
                report.putString("stream", "Plex socket timeout propagated without cancellation and the next range succeeded.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (providerSearchOnly) {
                verifyProviderSearch();
                verifySearchWorkerIsolation();
                report.putString("stream", "Plex native search and Jellyfin native search pagination passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (!upgradePreferenceStage.isEmpty()) {
                report.putString("stream", verifyUpgradePreferences());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (jellyfinWatchlistFixture) {
                verifyJellyfinWatchlist();
                report.putString("stream", "Jellyfin Watchlist pagination, playlist create, add, duplicate prevention and remove passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (betaLibraryValidation) {
                report.putString("stream", verifyBrowserWatchedAndEntry());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (browserWatchedFixture) {
                report.putString("stream", verifyBrowserWatchedAndEntry());
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (programmeHandoffOnly) {
                verifyProgrammeHandoff();
                report.putString("stream", (jellyfinQueueFixture ? "Jellyfin" : "Plex") +
                    " scheduled handoff, single queued episode, unchanged guide and Return to Live passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (endpointRecoveryOnly) {
                verifySettingsFocusBoundaries();
                require(recoveryCycles >= 1 && recoveryCycles <= 10, "Use between one and ten recovery cycles.");
                var samples = new StringBuilder();
                for (int cycle = 1; cycle <= recoveryCycles; cycle++) {
                    verifyEndpointOutage();
                    waitForIdleSync();
                    if (recoveryCycles == 1) continue;
                    var snapshot = new android.os.Debug.MemoryInfo();
                    android.os.Debug.getMemoryInfo(snapshot);
                    Runtime heap = Runtime.getRuntime();
                    String sample = "recovery_cycle=" + cycle + " pss_kib=" + snapshot.getTotalPss() +
                        " java_used_bytes=" + (heap.totalMemory() - heap.freeMemory()) +
                        " java_committed_bytes=" + heap.totalMemory() + " java_max_bytes=" + heap.maxMemory() +
                        " native_heap_bytes=" + android.os.Debug.getNativeHeapAllocatedSize() +
                        " gc_count=" + android.os.Debug.getRuntimeStat("art.gc.gc-count");
                    samples.append('\n').append(sample);
                    android.util.Log.i("ChannelCastEndurance", sample);
                }
                report.putString("stream", missingPlexMedia ?
                    "Missing Plex media stayed isolated and an unaffected Live TV channel played." :
                    "Plex Live TV endpoint outage, backoff and automatic recovery passed." + samples);
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (directPlayOnly) {
                verifyDisplayCadence();
                require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
                report.putString("stream", verifyDirectPlaySample("plex") + "\n" + verifyDirectPlaySample("jellyfin"));
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (startupOnly) {
                verifyStartupDestinations();
                report.putString("stream", "All four standalone startup destinations passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (mpvFallback) {
                verifyMpvFallback();
                report.putString("stream", mpvNativeOnly ? "Native mpv played, skipped the intro, sought, paused, resumed and fell back to Media3." :
                    "Experimental mpv failure recovered in Media3 on the same title.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (audioPlaybackFixture) {
                verifyAudioOnly();
                verifyAudioPlaybackFixture(true);
                if (!BuildConfig.FFMPEG_AUDIO || "dts".equals(nativeFixtureCodec)) {
                    verifyAudioPlaybackFixture(false);
                    if (BuildConfig.FFMPEG_AUDIO) verifyAudioPlaybackFixture(true, false);
                }
                report.putString("stream", BuildConfig.FFMPEG_AUDIO
                    ? "Plex fixture local FFmpeg " + nativeFixtureCodec + " direct audio and seeking passed."
                    : "Plex fixture audio-only automatic and manual HLS playback and seeking passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            if (audioOnly) {
                require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
                verifyIntroWindow();
                verifyAudioOnly();
                verifyContinueWatchingProviders();
                report.putString("stream", "Plex and Jellyfin audio-only and Continue Watching fixture checks passed.");
                finish(Activity.RESULT_OK, report);
                return;
            }
            require(MediaBrowser.remainingMovieTime(300000, 280000).contains("Less than 1") &&
                MediaBrowser.remainingMovieTime(300000, 120000).contains("3 min") &&
                MediaBrowser.remainingMovieTime(300000, 300000).isEmpty(), "Movie resume duration boundaries failed.");
            verifyRemoteControls();
            verifyDisplayCadence();
            require(MainActivity.HomeScreen.saved(null) == MainActivity.HomeScreen.WHATS_ON &&
                MainActivity.HomeScreen.saved("invalid") == MainActivity.HomeScreen.WHATS_ON, "What’s On must be the startup default.");
            for (MainActivity.HomeScreen choice : MainActivity.HomeScreen.values())
                require(MainActivity.HomeScreen.saved(choice.name()) == choice, "Startup choice did not round-trip.");
            require(TvTheme.saved(null) == TvTheme.Preset.BLACK && TvTheme.saved("ORIGINAL") == TvTheme.Preset.ORIGINAL,
                "Black must be the fallback and an explicit theme must be preserved.");
            require(MediaBrowser.artworkDay(86_399_999L) == 0 && MediaBrowser.artworkDay(86_400_000L) == 1,
                "Artwork cache keys did not turn over daily.");
            require(PlaybackRecovery.timelineStep(0, 0) == 60000 &&
                PlaybackRecovery.timelineStep(6, 2300) == 120000 &&
                PlaybackRecovery.timelineStep(12, 5000) == 180000, "Timeline steps must accelerate from 60 seconds.");
            JSONObject failed = DirectProvider.json("id", "channel/1/0", "startsAt", 10, "endsAt", 20);
            JSONObject next = DirectProvider.json("id", "channel/1/1", "startsAt", 20, "endsAt", 30);
            require(PlaybackRecovery.isLaterProgramme(failed, next, "channel") &&
                !PlaybackRecovery.isLaterProgramme(failed, failed, "channel") &&
                !PlaybackRecovery.isLaterProgramme(failed, next, "other"),
                "Recovery must advance to a distinct later occurrence on the tuned channel.");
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
                verifyAudioOnly();
                verifyContinueWatchingProviders();
            }
            report.putString("stream", "Guide refresh passed on Android for Plex and Jellyfin cached schedules" +
                (fixturePort.isEmpty() ? "." : ", including failed catalogue authentication and empty catalogue responses."));
            finish(Activity.RESULT_OK, report);
        } catch (Exception | AssertionError failure) {
            report.putString("stream", android.util.Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void verifyDisplayCadence() {
        DisplayCadence.Mode sixty = new DisplayCadence.Mode(1, 1920, 1080, 60f);
        DisplayCadence.Mode film = new DisplayCadence.Mode(2, 1920, 1080, 23.976f);
        DisplayCadence.Mode wrongSize = new DisplayCadence.Mode(3, 1280, 720, 23.976f);
        require(DisplayCadence.match(sixty, new DisplayCadence.Mode[]{sixty, film, wrongSize}, 23.976f) == film &&
            DisplayCadence.match(sixty, new DisplayCadence.Mode[]{sixty, film}, 30f) == sixty &&
            DisplayCadence.match(sixty, new DisplayCadence.Mode[]{sixty, wrongSize}, 23.976f) == sixty &&
            DisplayCadence.match(sixty, new DisplayCadence.Mode[]{sixty, film}, -1f) == sixty,
            "Display cadence matching did not preserve resolution or choose compatible timings.");
    }

    private String verifyDirectPlaySample(String kind) throws Exception {
        boolean plex = "plex".equals(kind);
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        var provider = new DirectProvider(kind, "http://" + fixtureHost + ":" + fixturePort, "Playback fixture",
            "0000000000000000000000000000005a", "direct-play-test",
            plex ? "fixture-plex-server" : "fixture-jellyfin-viewer-token", true);
        var guide = new DirectGuide(context, connection, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        var preferences = host.getPreferences(Context.MODE_PRIVATE);
        boolean hadMatch = preferences.contains("browserMatchRefresh");
        boolean originalMatch = preferences.getBoolean("browserMatchRefresh", false);
        preferences.edit().putBoolean("browserMatchRefresh", plex).apply();
        var cadence = MainActivity.class.getDeclaredField("cadenceRevision");
        cadence.setAccessible(true);
        var unavailableCadence = MainActivity.class.getDeclaredField("cadenceUnavailableRevision");
        unavailableCadence.setAccessible(true);
        var revision = MainActivity.class.getDeclaredField("tuneRevision");
        revision.setAccessible(true);
        String[] cadenceResult = {""};
        var sourceField = MainActivity.class.getDeclaredField("direct");
        var originField = MainActivity.class.getDeclaredField("base");
        originField.setAccessible(true);
        var playerField = MainActivity.class.getDeclaredField("player");
        var convertedField = MainActivity.class.getDeclaredField("playingConverted");
        sourceField.setAccessible(true);
        playerField.setAccessible(true);
        convertedField.setAccessible(true);
        try (var cache = guide.cache) {
            guide.refresh(provider.libraries(), new DirectSchedule.Settings());
            JSONObject film = guide.browserProgramme(plex ? "300" : "0000000000000000000000000000012c");
            long[] sample = {-1, -1, 0};
            int[] counters = {0, 0};
            int[] decoderCounts = new int[4];
            var videoCounters = new androidx.media3.exoplayer.DecoderCounters[1];
            String[] videoFormat = {""};
            boolean[] returned = {false};
            runOnMainSync(() -> {
                try { sourceField.set(host, guide); originField.set(host, provider.origin); }
                catch (IllegalAccessException error) { throw new AssertionError(error); }
                host.playBrowserMedia(guide, film, true, () -> returned[0] = true);
            });
            long deadline = android.os.SystemClock.elapsedRealtime() + 40_000;
            while (sample[0] < 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
                runOnMainSync(() -> {
                    try {
                        if (!(playerField.get(host) instanceof androidx.media3.exoplayer.ExoPlayer player) || !player.isPlaying()) return;
                        require(!convertedField.getBoolean(host), kind + " unexpectedly transcoded.");
                        sample[0] = player.getCurrentPosition();
                        var stats = player.getVideoDecoderCounters();
                        if (stats != null) {
                            stats.ensureUpdated();
                            videoCounters[0] = stats;
                            decoderCounts[0] = stats.renderedOutputBufferCount;
                            decoderCounts[1] = stats.droppedBufferCount;
                        }
                        player.addListener(new androidx.media3.common.Player.Listener() {
                            @Override public void onPlaybackStateChanged(int state) {
                                if (state == androidx.media3.common.Player.STATE_BUFFERING) counters[0]++;
                            }
                        });
                        player.addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener() {
                            @Override public void onDroppedVideoFrames(EventTime eventTime, int count, long elapsedMs) {
                                counters[1] += count;
                            }
                        });
                    } catch (IllegalAccessException error) { throw new AssertionError(error); }
                });
                if (sample[0] < 0) Thread.sleep(200);
            }
            require(sample[0] >= 0, kind + " direct playback did not start.");
            long started = android.os.SystemClock.elapsedRealtime();
            Thread.sleep(30_000);
            runOnMainSync(() -> {
                try {
                    var player = (androidx.media3.common.Player)playerField.get(host);
                    require(player != null && player.isPlaying() && !convertedField.getBoolean(host),
                        kind + " did not remain in direct playback.");
                    if (plex && player instanceof androidx.media3.exoplayer.ExoPlayer media3) {
                        var video = media3.getVideoFormat();
                        float fps = video == null ? -1f : video.frameRate;
                        long activeRevision = revision.getLong(host);
                        boolean validFps = Float.isFinite(fps) && fps >= 20 && fps <= 120;
                        boolean evaluated = validFps ? cadence.getLong(host) == activeRevision :
                            unavailableCadence.getLong(host) == activeRevision;
                        if (evaluated) cadenceResult[0] = validFps ? "matched" : "frame rate unavailable";
                    }
                    sample[1] = player.getCurrentPosition();
                    sample[2] = android.os.SystemClock.elapsedRealtime() - started;
                    var media3 = (androidx.media3.exoplayer.ExoPlayer) player;
                    var stats = media3.getVideoDecoderCounters();
                    if (stats != null && stats == videoCounters[0]) {
                        stats.ensureUpdated();
                        decoderCounts[2] = stats.renderedOutputBufferCount - decoderCounts[0];
                        decoderCounts[3] = stats.droppedBufferCount - decoderCounts[1];
                    }
                    var format = media3.getVideoFormat();
                    if (format != null) videoFormat[0] = format.sampleMimeType + " " + format.width + "x" +
                        format.height + " reported_fps=" + format.frameRate;
                } catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            require(!plex || !cadenceResult[0].isEmpty(), "Plex cadence decision missing for the rendered source.");
            require(sample[1] - sample[0] >= 27_000, kind + " direct playback advanced too slowly.");
            require(decoderCounts[2] > 0, kind + " had no verified video output for the sampled decoder.");
            var viewField = MainActivity.class.getDeclaredField("playerView");
            viewField.setAccessible(true);
            runOnMainSync(() -> {
                try {
                    var view = (androidx.media3.ui.PlayerView)viewField.get(host);
                    for (int direction : new int[]{android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN}) {
                        view.hideController();
                        sendPlaybackKey(host, direction);
                        require(view.isControllerFullyVisible(), "D-pad did not reveal on-demand controls.");
                    }
                    for (int key : new int[]{android.view.KeyEvent.KEYCODE_GUIDE, android.view.KeyEvent.KEYCODE_CHANNEL_UP,
                        android.view.KeyEvent.KEYCODE_LAST_CHANNEL, android.view.KeyEvent.KEYCODE_1}) sendPlaybackKey(host, key);
                    require(viewField.get(host) == view && view.isControllerFullyVisible() && !returned[0],
                        "A Live TV key interrupted on-demand playback.");
                    sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_BACK);
                    require(!returned[0], "Back exited playback with controls visible.");
                } catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            Thread.sleep(400);
            runOnMainSync(() -> {
                sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_BACK);
                require(returned[0], "Back did not restore the originating page.");
            });
            return kind + " direct playback: elapsed_ms=" + sample[2] + ", advance_ms=" + (sample[1] - sample[0]) +
                ", rebuffers=" + counters[0] + ", reported_dropped_frames=" + counters[1] +
                ", decoder_rendered=" + decoderCounts[2] + ", decoder_dropped=" + decoderCounts[3] +
                ", video=" + videoFormat[0] +
                (plex ? ", cadence=" + cadenceResult[0] : "");
        } finally {
            if (hadMatch) preferences.edit().putBoolean("browserMatchRefresh", originalMatch).apply();
            else preferences.edit().remove("browserMatchRefresh").apply();
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
    }

    private static void sendPlaybackKey(MainActivity activity, int key) {
        activity.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
        activity.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
    }

    private void verifyBrowserTruncation() throws Exception {
        var context = getTargetContext();
        String id = UUID.randomUUID().toString();
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        var provider = new DirectProvider("plex", origin, "Truncation fixture", "fixture-plex",
            "browser-truncation-test", "fixture-plex-server", true);
        var guide = new DirectGuide(context, id, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var player = MainActivity.class.getDeclaredField("player");
        var revision = MainActivity.class.getDeclaredField("tuneRevision");
        var current = MainActivity.class.getDeclaredField("playingProgramme");
        for (var field : List.of(player, revision, current)) field.setAccessible(true);
        var preferences = host.getPreferences(android.content.Context.MODE_PRIVATE);
        var priorPrefetch = preferences.getAll().get("browserPlexPrefetch");
        try (var cache = guide.cache) {
            preferences.edit().putBoolean("browserPlexPrefetch", false).commit();
            JSONObject film = guide.browserProgramme("300");
            setMediaFault(origin, "interrupt");
            long[] firstRevision = new long[1];
            runOnMainSync(() -> {
                host.connectBrowserAccount(guide);
                host.playBrowserMedia(guide, film, true, () -> {});
                try { firstRevision[0] = revision.getLong(host); }
                catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
            });
            awaitHandoffState(() -> revision.getLong(host) > firstRevision[0] &&
                player.get(host) instanceof androidx.media3.common.Player active &&
                active.isPlaying() && active.getCurrentPosition() > 1_000 &&
                current.get(host) instanceof JSONObject item && film.optString("id").equals(item.optString("id")),
                "Truncated HTTP did not recover the same on-demand movie.");
        } finally {
            if (priorPrefetch instanceof Boolean setting) preferences.edit().putBoolean("browserPlexPrefetch", setting).commit();
            else preferences.edit().remove("browserPlexPrefetch").commit();
            runOnMainSync(host::finish);
            setMediaFault(origin, "");
            context.deleteDatabase("jellycast-direct-" + id + ".sqlite");
        }
    }

    private void verifyMemoryRecovery() throws Exception {
        int mib = PlaybackMemoryPolicy.MIB;
        require(PlaybackMemoryPolicy.select(192, 192L * mib, 143L * mib, false, false).targetBytes() <= 13 * mib,
            "AFTMM-like heap pressure must reduce the forward loading target.");
        require(PlaybackMemoryPolicy.select(384, 384L * mib, 128L * mib, false, false).targetBytes() == 48 * mib,
            "A healthy larger heap must retain the existing loading target.");
        require(PlaybackMemoryPolicy.select(384, 384L * mib, 128L * mib, false, true).targetBytes() == 8 * mib,
            "A retry must retain the smaller budget even on a larger heap.");
        var context = getTargetContext();
        String id = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Memory fixture",
            "fixture-plex", "memory-recovery-test", "fixture-plex-server", true);
        var guide = new DirectGuide(context, id, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var player = MainActivity.class.getDeclaredField("player");
        var listener = MainActivity.class.getDeclaredField("playbackListener");
        var policy = MainActivity.class.getDeclaredField("playbackMemoryPolicy");
        var allocator = MainActivity.class.getDeclaredField("playbackAllocator");
        for (var field : List.of(player, listener, policy, allocator)) field.setAccessible(true);
        var oom = new androidx.media3.common.PlaybackException("Synthetic allocator failure",
            new java.io.IOException(new OutOfMemoryError("Synthetic fixture")),
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        boolean[] returned = {false};
        try (var cache = guide.cache) {
            JSONObject film = guide.browserProgramme("300");
            runOnMainSync(() -> {
                host.connectBrowserAccount(guide);
                host.playBrowserMedia(guide, film, true, () -> returned[0] = true);
            });
            awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player active &&
                active.isPlaying() && active.getCurrentPosition() >= 1_000, "Initial movie did not advance.");
            Object[] previous = new Object[1];
            var retired = new androidx.media3.exoplayer.upstream.DefaultAllocator[1];
            long[] position = new long[1];
            runOnMainSync(() -> {
                try {
                    var active = (androidx.media3.common.Player)player.get(host);
                    previous[0] = active;
                    retired[0] = (androidx.media3.exoplayer.upstream.DefaultAllocator)allocator.get(host);
                    position[0] = active.getCurrentPosition();
                    ((androidx.media3.common.Player.Listener)listener.get(host)).onPlayerError(oom);
                } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            });
            awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player active &&
                active != previous[0] && active.isPlaying() && active.getCurrentPosition() >= position[0] - 250 &&
                ((PlaybackMemoryPolicy)policy.get(host)).targetBytes() <= 8 * mib,
                "Allocation failure did not release and resume at the saved position with a reduced target.");
            require(retired[0].getTotalBytesAllocated() == 0 && retired[0].getUnusedBytesAllocated() == 0,
                "Released Media3 kept allocator segments after replacement.");
            runOnMainSync(() -> {
                try { ((androidx.media3.common.Player.Listener)listener.get(host)).onPlayerError(oom); }
                catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            });
            awaitHandoffState(() -> returned[0] && player.get(host) == null && allocator.get(host) == null,
                "Second allocation failure must stop, return to the browser and release the allocator.");
        } finally {
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + id + ".sqlite");
        }
    }

    private String verifyUpgradePreferences() throws Exception {
        var context = getTargetContext();
        long version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
        var ui = context.getSharedPreferences("MainActivity", android.content.Context.MODE_PRIVATE);
        var library = context.getSharedPreferences("media-browser-library-order", android.content.Context.MODE_PRIVATE);
        String scope = "jellyfin:http://127.0.0.1:38479:0000000000000000000000000000005a";
        String order = "[\"91\",\"92\"]";
        String pins = "[{\"id\":\"91\",\"name\":\"TV Programmes\",\"tv\":true}]";
        if ("seed".equals(upgradePreferenceStage)) {
            require(version == upgradeBaselineVersion, "Seed only the requested published baseline in the disposable upgrade guest.");
            require(ui.edit().putString("appearanceTheme", "BLACK").putString("homeScreen", "MEDIA_BROWSER")
                .putFloat("browserSpeed", 1.25f).putBoolean("browserResume", false).commit(),
                "Playback and appearance preferences were not written.");
            require(library.edit().putString(scope, order).putString(scope + ":sidebar-pins", pins)
                .putString(scope + ":jellyfin-watchlist-playlist", "0000000000000000000000000000005d").commit(),
                "Library and playlist preferences were not written.");
            return "Seeded representative baseline preferences, version code " + version + ".";
        }
        require("verify".equals(upgradePreferenceStage) && version == upgradeTargetVersion, "Wrong candidate version installed.");
        require("BLACK".equals(ui.getString("appearanceTheme", "")) &&
            "MEDIA_BROWSER".equals(ui.getString("homeScreen", "")) &&
            ui.getFloat("browserSpeed", 0f) == 1.25f && !ui.getBoolean("browserResume", true) &&
            order.equals(library.getString(scope, "")) && pins.equals(library.getString(scope + ":sidebar-pins", "")) &&
            "0000000000000000000000000000005d".equals(library.getString(scope + ":jellyfin-watchlist-playlist", "")),
            "The update must retain representative settings and playlist configuration.");
        return "Retained seeded appearance, startup, playback, library order, sidebar pin and Watchlist preferences on version code " + version + ".";
    }
    private void verifySkipIntroPlayback(String kind) throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        boolean plex = "plex".equals(kind);
        var context = getTargetContext();
        String id = UUID.randomUUID().toString();
        var provider = new DirectProvider(kind, "http://" + fixtureHost + ":" + fixturePort, "Intro fixture",
            plex ? "fixture-plex" : "0000000000000000000000000000005a", "skip-intro-ui-test",
            plex ? "fixture-plex-server" : "fixture-jellyfin-viewer-token", true);
        var guide = new DirectGuide(context, id, provider);
        JSONObject episode = guide.browserProgramme(plex ? "200" : "000000000000000000000000000000c8");
        require("episode".equals(episode.optString("mediaType")), "The Skip Intro fixture must use an episode.");
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var player = MainActivity.class.getDeclaredField("player");
        var view = MainActivity.class.getDeclaredField("playerView");
        var button = MainActivity.class.getDeclaredField("skipIntroButton");
        for (var field : List.of(player, view, button)) field.setAccessible(true);
        try (var cache = guide.cache) {
            runOnMainSync(() -> {
                host.connectBrowserAccount(guide);
                host.playBrowserMedia(guide, episode, true, () -> {});
            });
            awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player media && media.isPlaying(),
                kind + " on-demand episode did not start.");
            runOnMainSync(() -> {
                try {
                    var active = (androidx.media3.common.Player)player.get(host);
                    active.pause();
                    active.seekTo(2000);
                    ((androidx.media3.ui.PlayerView)view.get(host)).showController();
                } catch (IllegalAccessException failure) { throw new AssertionError(failure); }
            });
            awaitHandoffState(() -> button.get(host) instanceof android.view.View skip && skip.isShown(),
                kind + " Skip Intro did not appear with playback controls visible.");
            runOnMainSync(() -> {
                try { ((androidx.media3.ui.PlayerView)view.get(host)).hideController(); }
                catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
            });
            runOnMainSync(() -> {
                sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_CENTER);
            });
            awaitHandoffState(() -> {
                if (!(player.get(host) instanceof androidx.media3.common.Player active) ||
                    !(button.get(host) instanceof android.view.View skip)) return false;
                return active.getCurrentPosition() >= 5000 && active.getCurrentPosition() < 5700 && !skip.isShown();
            }, kind + " Skip Intro did not seek to the 5000 ms marker end.");
            verifyOnDemandScrubbing(host, player, view);
        } finally {
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + id + ".sqlite");
        }
    }
    private void verifyOnDemandScrubbing(MainActivity host, java.lang.reflect.Field player,
                                        java.lang.reflect.Field playerView) throws Exception {
        var pending = MainActivity.class.getDeclaredField("pendingSeek");
        pending.setAccessible(true);
        long[] origin = new long[1], target = new long[1];
        runOnMainSync(() -> {
            try {
                var active = (androidx.media3.common.Player)player.get(host);
                origin[0] = active.getCurrentPosition();
                target[0] = Math.min(active.getDuration() - 1, origin[0] + 30_000);
                sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        });
        awaitHandoffState(() -> ((androidx.media3.common.Player)player.get(host)).getCurrentPosition() == target[0],
            "An on-demand right tap did not skip 30 seconds, capped at the end.");
        boolean[] previewOnly = {false};
        runOnMainSync(() -> {
            try {
                var active = (androidx.media3.common.Player)player.get(host);
                var controls = (androidx.media3.ui.PlayerView)playerView.get(host);
                controls.showController();
                var timeline = controls.findViewById(androidx.media3.ui.R.id.exo_progress);
                if (!timeline.requestFocus()) return;
                long at = android.os.SystemClock.uptimeMillis();
                int left = android.view.KeyEvent.KEYCODE_DPAD_LEFT;
                long before = active.getCurrentPosition();
                host.dispatchKeyEvent(new android.view.KeyEvent(at, at, android.view.KeyEvent.ACTION_DOWN, left, 0));
                long tap = pending.getLong(host);
                host.dispatchKeyEvent(new android.view.KeyEvent(at, at + 500, android.view.KeyEvent.ACTION_DOWN, left, 1));
                long held = pending.getLong(host);
                previewOnly[0] = tap == Math.max(0, before - 10_000) && held == Math.max(0, tap - 60_000) &&
                    before == active.getCurrentPosition();
                target[0] = held;
                host.dispatchKeyEvent(new android.view.KeyEvent(at, at + 600, android.view.KeyEvent.ACTION_UP, left, 0));
            } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
        });
        require(previewOnly[0], "Holding the timeline did not move the preview independently of playback.");
        awaitHandoffState(() -> ((androidx.media3.common.Player)player.get(host)).getCurrentPosition() == target[0],
            "Releasing the D-pad did not seek to the preview position.");
    }

    private void verifyIntroWindow() throws Exception {
        var matcher = MainActivity.class.getDeclaredMethod("introAt", java.util.List.class, long.class);
        matcher.setAccessible(true);
        var intro = new DirectProvider.PlaybackMarker("intro", 1000, 5000);
        var credits = new DirectProvider.PlaybackMarker("credits", 6000, 7000);
        var markers = java.util.List.of(intro, credits);
        require(matcher.invoke(null, markers, 999L) == null &&
            matcher.invoke(null, markers, 1000L) == intro &&
            matcher.invoke(null, markers, 4999L) == intro &&
            matcher.invoke(null, markers, 5000L) == null &&
            matcher.invoke(null, markers, 6500L) == null &&
            matcher.invoke(null, java.util.List.of(), 1000L) == null,
            "Shared intro matching must stay within the marker boundaries and ignore credits.");
    }
    private void verifyPlexWatchlistPages() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        String origin = "http://127.0.0.1:" + fixturePort;
        var provider = new DirectProvider("plex", origin, "Watchlist fixture", "fixture-plex",
            "plex-watchlist-pages", "fixture-plex-server", true);
        String account = "fixture-plex-account";
        var first = provider.plexWatchlistPage(account, 0, 12, origin);
        require(first.items.size() == 12 && first.next == 12 &&
            "300".equals(first.items.get(0).optString("itemId")) &&
            first.items.get(1).optBoolean("watchlistUnavailable"), "Unexpected first Plex Watchlist page.");
        var second = provider.plexWatchlistPage(account, first.next, 12, origin);
        var last = provider.plexWatchlistPage(account, second.next, 12, origin);
        require(second.items.size() == 12 && second.next == 24 && last.items.size() == 1 && last.next == -1 &&
            !first.items.get(0).optString("watchlistKey").equals(last.items.get(0).optString("watchlistKey")),
            "Plex Watchlist pagination did not terminate on the final entry.");
    }
    private void verifyJellyfinWatchlist() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
        var provider = new DirectProvider("jellyfin", "http://" + fixtureHost + ":" + fixturePort, "Watchlist fixture",
            "0000000000000000000000000000005a", "watchlist-fixture", "fixture-jellyfin-viewer-token", true);
        String list = provider.createJellyfinWatchlist();
        String movie = "0000000000000000000000000000012c";
        require(provider.jellyfinWatchlist(list).length() == 0, "New playlist must be empty.");
        provider.setJellyfinWatchlist(list, movie, true);
        provider.setJellyfinWatchlist(list, movie, true);
        require(provider.videoPlaylistItems(list).contains(movie) &&
            provider.jellyfinWatchlist(list).length() == 1, "The server playlist must contain the movie once.");
        provider.setJellyfinWatchlist(list, movie, false);
        provider.setJellyfinWatchlist(list, movie, false);
        require(provider.jellyfinWatchlist(list).length() == 0, "The movie must be removed by playlist entry ID.");
        String second = "0000000000000000000000000000012d";
        provider.setJellyfinWatchlist(list, movie, true);
        provider.setJellyfinWatchlist(list, second, true);
        try {
            var firstPage = provider.jellyfinWatchlistPage(list, 0, 1);
            require(firstPage.items.size() == 1 && firstPage.next == 1 &&
                movie.equals(firstPage.items.get(0).optString("itemId")), "The first Watchlist page did not preserve playlist order.");
            var secondPage = provider.jellyfinWatchlistPage(list, firstPage.next, 1);
            require(secondPage.items.size() == 1 && secondPage.next == -1 &&
                second.equals(secondPage.items.get(0).optString("itemId")), "The last Watchlist page did not terminate correctly.");
        } finally {
            provider.setJellyfinWatchlist(list, movie, false);
            provider.setJellyfinWatchlist(list, second, false);
        }
    }
    private void verifyProgrammeHandoff() throws Exception {
        JSONObject scheduled = new JSONObject().put("id", "channel/0/1").put("startsAt", 10).put("endsAt", 20);
        require(ProgrammeLifecycle.scheduledForChannel(scheduled, "channel") &&
            !ProgrammeLifecycle.scheduledForChannel(scheduled, "other") &&
            !ProgrammeLifecycle.scheduledForChannel(new JSONObject().put("id", "media/123"), "channel"),
            "Only a scheduled item on the selected channel can hand off.");
        var completion = new ProgrammeLifecycle.Completion();
        require(!completion.claim(6, 7) && completion.claim(7, 7) && !completion.claim(7, 7),
            "Only the first completion for the current revision may advance.");
        require(ProgrammeLifecycle.handoffTime(false, 20, 30) == 30 &&
            ProgrammeLifecycle.handoffTime(false, 20, 15) == 20 &&
            ProgrammeLifecycle.handoffTime(true, 20, 30) == 20 &&
            ProgrammeLifecycle.boundaryWait(true, 20, 15) == 5 &&
            ProgrammeLifecycle.boundaryWait(false, 20, 15) == 0, "Incorrect schedule-boundary handling.");
        require(ProgrammeLifecycle.reachedMediaEnd(60_000, 59_700) &&
            !ProgrammeLifecycle.reachedMediaEnd(60_000, 48_000),
            "A complete file must be distinguished from a genuinely premature end.");
        require(!PlaybackRecovery.isProgrammeFailure(PlaybackRecovery.httpCategory(503)) &&
            PlaybackRecovery.isProgrammeFailure(PlaybackRecovery.httpCategory(404)), "Endpoint failure must not skip programmes.");

        require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        var provider = new DirectProvider(jellyfinQueueFixture ? "jellyfin" : "plex", "http://" + fixtureHost + ":" + fixturePort,
            "Handoff fixture", jellyfinQueueFixture ? "0000000000000000000000000000005a" : "fixture-handoff",
            "programme-handoff-test", jellyfinQueueFixture ? "fixture-jellyfin-viewer-token" : "fixture-plex-server", true);
        var guide = new DirectGuide(context, connection, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        try (var cache = guide.cache) {
            var fixtureSettings = new DirectSchedule.Settings();
            fixtureSettings.starterChannels = jellyfinQueueFixture;
            guide.refresh(provider.libraries(), fixtureSettings);
            JSONObject station = guide.directory().optJSONObject(0);
            require(station != null, "Handoff requires a fixture station.");
            String channel = station.optString("id");
            String route = "/channels/" + channel + "/guide?from=";
            long now = System.currentTimeMillis();
            JSONObject current = ((JSONArray)guide.request("GET", route + now + "&to=" + (now + 1), null)).optJSONObject(0);
            require(current != null, "Handoff requires a current scheduled programme.");
            long boundary = current.optLong("endsAt");
            JSONObject next = ((JSONArray)guide.request("GET", route + boundary + "&to=" + (boundary + 1), null)).optJSONObject(0);
            require(next != null && !current.optString("id").equals(next.optString("id")), "Handoff requires a distinct next programme.");
            var direct = MainActivity.class.getDeclaredField("direct");
            var base = MainActivity.class.getDeclaredField("base");
            var channelId = MainActivity.class.getDeclaredField("channelId");
            var player = MainActivity.class.getDeclaredField("player");
            var broadcastPosition = MainActivity.class.getDeclaredField("playingLive");
            var occurrence = MainActivity.class.getDeclaredField("playingProgramme");
            var revision = MainActivity.class.getDeclaredField("tuneRevision");
            var ranged = MainActivity.class.getDeclaredField("playingPlexRanges");
            for (var f : new java.lang.reflect.Field[]{direct, base, channelId, player, broadcastPosition,
                    occurrence, revision, ranged}) f.setAccessible(true);
            var request = MainActivity.class.getDeclaredMethod("requestPlayback", JSONObject.class,
                boolean.class, boolean.class, long.class);
            request.setAccessible(true);
            var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
            runOnMainSync(() -> {
                try {
                    direct.set(host, guide);
                    base.set(host, provider.origin);
                    channelId.set(host, channel);
                    request.invoke(host, current, false, false, 0L);
                } catch (Exception error) { failure.set(error); }
            });
            if (failure.get() != null) throw new AssertionError(failure.get());
            long[] firstRevision = {-1};
            Object[] firstPlayer = {null};
            awaitHandoffState(() -> {
                if (!(player.get(host) instanceof androidx.media3.common.Player media) ||
                        !media.isPlaying() || !media.isCurrentMediaItemSeekable() || media.getDuration() < 1500) return false;
                require(!broadcastPosition.getBoolean(host) && !media.isCurrentMediaItemLive(),
                    "The scheduled original must be a finite file opened outside live-edge mode.");
                firstRevision[0] = revision.getLong(host);
                firstPlayer[0] = media;
                media.seekTo(media.getDuration() - 700);
                return true;
            }, "Initial finite programme did not start.");
            awaitHandoffState(() -> {
                if (!(player.get(host) instanceof androidx.media3.common.Player media) ||
                        !media.isPlaying() || revision.getLong(host) == firstRevision[0]) return false;
                require(revision.getLong(host) == firstRevision[0] + 1 && firstPlayer[0] == media &&
                    channel.equals(channelId.get(host)) && (jellyfinQueueFixture || ranged.getBoolean(host)) &&
                    next.optString("id").equals(((JSONObject)occurrence.get(host)).optString("id")),
                    "Natural completion did not reuse the player, preserve ranges and tune the next item exactly once.");
                return true;
            }, "Natural completion did not start the next programme.");
            var queued = MainActivity.class.getDeclaredField("queuedEpisode");
            queued.setAccessible(true);
            var episodes = guide.seriesEpisodes(jellyfinQueueFixture ? "00000000000000000000000000000064" : "100");
            require(!episodes.isEmpty(), "Queue fixture needs an episode.");
            JSONObject sequential = episodes.get(0);
            awaitHandoffState(() -> {
                if (!(player.get(host) instanceof androidx.media3.common.Player media) || !media.isPlaying() ||
                    !media.isCurrentMediaItemSeekable() || media.getDuration() < 1500) return false;
                queued.set(host, sequential);
                media.seekTo(media.getDuration() - 700);
                return true;
            }, "The next scheduled programme was unavailable for queue testing.");
            awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player media && media.isPlaying() &&
                occurrence.get(host) instanceof JSONObject playing && playing.optBoolean("temporarySequentialEpisode") &&
                sequential.optString("itemId").equals(playing.optString("itemId")) && queued.get(host) == null,
                "The queued episode did not play once as a temporary override.");
            JSONObject afterQueue = ((JSONArray)guide.request("GET", route + now + "&to=" + (now + 1), null)).optJSONObject(0);
            require(afterQueue != null && current.optString("id").equals(afterQueue.optString("id")),
                "The temporary episode must not replace the scheduled guide entry.");
            var returnLive = MainActivity.class.getDeclaredField("returnToLive");
            returnLive.setAccessible(true);
            runOnMainSync(() -> {
                try { ((Runnable)returnLive.get(host)).run(); }
                catch (IllegalAccessException error) { failure.set(error); }
            });
            if (failure.get() != null) throw new AssertionError(failure.get());
            awaitHandoffState(() -> {
                if (!(player.get(host) instanceof androidx.media3.common.Player media) || !media.isPlaying() ||
                        !(occurrence.get(host) instanceof JSONObject playing)) return false;
                long clock = System.currentTimeMillis();
                return ProgrammeLifecycle.scheduledForChannel(playing, channel) && !playing.optBoolean("temporarySequentialEpisode") &&
                    playing.optLong("startsAt") <= clock && playing.optLong("endsAt") > clock && queued.get(host) == null;
            }, "Return to Live did not restore the current programme on the original channel.");
        } finally {
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
    }

    private void awaitHandoffState(java.util.concurrent.Callable<Boolean> check, String message) throws Exception {
        boolean[] ready = {false};
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        long deadline = android.os.SystemClock.elapsedRealtime() + 45000;
        while (!ready[0] && android.os.SystemClock.elapsedRealtime() < deadline) {
            runOnMainSync(() -> {
                try { ready[0] = check.call(); }
                catch (Exception | AssertionError error) { failure.set(error); }
            });
            if (failure.get() != null) throw new AssertionError(failure.get());
            if (!ready[0]) Thread.sleep(150);
        }
        require(ready[0], message);
    }

    private void verifySettingsFocusBoundaries() throws Exception {
        var intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        var issue = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        try {
            runOnMainSync(() -> {
                MainActivity.SettingsPanels settings = host.new SettingsPanels(null, 8);
                try {
                    settings.show();
                    var detailsField = settings.getClass().getDeclaredField("details");
                    var navigation = settings.getClass().getDeclaredField("categoryButtons");
                    detailsField.setAccessible(true);
                    navigation.setAccessible(true);
                    var details = (android.widget.LinearLayout)detailsField.get(settings);
                    var categories = (android.widget.Button[])navigation.get(settings);
                    settings.open("Diagnostics focus fixture", () -> {
                        for (int i = 0; i < 20; i++) settings.row("Diagnostic row " + i, () -> {});
                    });
                    android.view.View first = details.getChildAt(1);
                    android.view.View last = details.getChildAt(details.getChildCount() - 1);
                    first.requestFocus();
                    settings.dispatchKeyEvent(new android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_DPAD_UP));
                    require(settings.getCurrentFocus() == first, "Up escaped the first Settings row.");
                    last.requestFocus();
                    settings.dispatchKeyEvent(new android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
                    require(settings.getCurrentFocus() == last, "Down escaped the last Settings row.");
                    settings.dispatchKeyEvent(new android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_DPAD_LEFT));
                    require(categories[8].hasFocus(), "Left did not restore focus to the open category.");
                } catch (Exception | AssertionError failure) { issue.set(failure); }
                finally { settings.dismiss(); }
            });
            if (issue.get() != null) throw new AssertionError(issue.get());
        } finally { runOnMainSync(host::finish); }
    }

    private void verifyLibrarySort(String kind) throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        boolean plex = "plex".equals(kind);
        String library = plex ? "92" : "0000000000000000000000000000005c";
        String field = plex ? "titleSort" : "SortName";
        var provider = new DirectProvider(kind, "http://" + fixtureHost + ":" + fixturePort, "Sorting fixture",
            plex ? "fixture-plex" : "0000000000000000000000000000005a", "library-sort-fixture",
            plex ? "fixture-plex-server" : "fixture-jellyfin-viewer-token", true);
        var options = provider.librarySorts(library, false);
        require(options.stream().anyMatch(option -> field.equals(option.key())) &&
            options.stream().noneMatch(option -> "random".equalsIgnoreCase(option.key())),
            "Sorting must expose the provider title option and exclude unstable random pagination.");
        if (plex) require(options.stream().anyMatch(option -> "criticRating".equals(option.key())),
            "Plex did not expose the advertised critic rating sort.");
        String bitrate = plex ? "media.bitrate" : "VideoBitRate";
        String critic = plex ? "criticRating" : "CriticRating";
        String date = plex ? "originallyAvailableAt" : "PremiereDate";
        for (String option : List.of(bitrate, critic, date))
            require(options.stream().anyMatch(sort -> option.equals(sort.key())), "Missing sort option " + option);
        for (String numeric : List.of(bitrate, critic)) {
            List<String> ordered = sortedFixtureLabels(provider, library, numeric, false);
            int multiplier = numeric.equals(bitrate) ? 13 : 17;
            List<Integer> expected = new ArrayList<>();
            for (int film = 1; film <= 48; film++) expected.add(film);
            expected.sort(java.util.Comparator.comparingInt(film -> (film - 1) * multiplier % 49));
            require(ordered.equals(expected.stream().map(film -> "Action film " + film).toList()),
                "Numeric sort did not apply across the full library.");
            java.util.Collections.reverse(expected);
            require(sortedFixtureLabels(provider, library, numeric, true)
                .equals(expected.stream().map(film -> "Action film " + film).toList()), "Numeric descending sort was incorrect.");
        }
        List<String> ascending = sortedFixtureLabels(provider, library, field, false);
        List<String> descending = sortedFixtureLabels(provider, library, field, true);
        List<String> sorted = new ArrayList<>(ascending);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        require(ascending.equals(sorted), "Ascending order was applied only within pages.");
        java.util.Collections.reverse(sorted);
        require(descending.equals(sorted), "Descending order was applied only within pages.");
    }

    private static List<String> sortedFixtureLabels(DirectProvider provider, String library, String field,
                                                     boolean descending) throws Exception {
        List<String> titles = new ArrayList<>();
        java.util.Set<String> ids = new java.util.HashSet<>();
        int offset = 0;
        for (int fetched = 0; offset >= 0 && fetched < 30; fetched++) {
            var page = provider.browserSortedLibraryPage(library, false, "", offset, 7, field, descending);
            for (var item : page.items) {
                require(ids.add(item.optString("itemId")), "A sorted page returned a duplicate title.");
                titles.add(item.optString("label"));
            }
            offset = page.next;
        }
        require(offset == -1 && titles.size() == 48, "Paging did not return the entire 48-title library.");
        return titles;
    }
    private void verifyWatchedProfileRace(String kind) throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        boolean plex = "plex".equals(kind);
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        String episodeId = plex ? "200" : "000000000000000000000000000000c8";
        String token = plex ? "fixture-plex-server" : "fixture-jellyfin-viewer-token";
        String firstId = UUID.randomUUID().toString(), nextId = UUID.randomUUID().toString();
        String user = plex ? "fixture-plex" : "0000000000000000000000000000005a";
        var context = getTargetContext();
        var provider = new DirectProvider(kind, origin, "First watched fixture", user, "watched-race-test", token, true);
        var secondProvider = new DirectProvider(kind, origin, "Second watched fixture", user, "watched-race-test", token, true);
        var first = new DirectGuide(context, firstId, provider);
        var second = new DirectGuide(context, nextId, secondProvider);
        var intent = new android.content.Intent(context, MainActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        var browser = MainActivity.class.getDeclaredField("mediaBrowser");
        var direct = MainActivity.class.getDeclaredField("direct");
        var edits = MediaBrowser.class.getDeclaredField("watchedEdits");
        var mutate = MediaBrowser.class.getDeclaredMethod("setWatched", JSONObject.class, boolean.class);
        for (var field : List.of(browser, direct, edits)) field.setAccessible(true);
        mutate.setAccessible(true);
        try (var firstCache = first.cache; var secondCache = second.cache) {
            for (boolean desired : new boolean[]{true, false}) {
                JSONObject episode = first.browserProgramme(episodeId);
                int firstEvent = fixtureEvents(origin).length();
                java.util.concurrent.atomic.AtomicReference<Object> old = new java.util.concurrent.atomic.AtomicReference<>();
                runOnMainSync(() -> {
                    host.connectBrowserAccount(first);
                    try {
                        old.set(browser.get(host));
                        mutate.invoke(old.get(), episode, desired);
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                });
                boolean pending = false;
                for (int sample = 0; sample < 100 && !pending; sample++) {
                    JSONArray events = fixtureEvents(origin);
                    for (int event = firstEvent; event < events.length(); event++)
                        if (("watched-pending:" + kind + ":" + episodeId).equals(events.optString(event))) pending = true;
                    if (!pending) Thread.sleep(25);
                }
                require(pending, "The fixture did not delay the watched mutation.");
                runOnMainSync(() -> host.connectBrowserAccount(second));
                awaitHandoffState(() -> {
                    if (direct.get(host) != second) return false;
                    Object current = browser.get(host);
                    return current != old.get() &&
                        ((android.util.LruCache<?, ?>)edits.get(old.get())).size() == 1 &&
                        ((android.util.LruCache<?, ?>)edits.get(current)).size() == 0;
                }, kind + " watched result did not stay within its original browser.");
                require(first.browserProgramme(episodeId).optBoolean("watched") == desired &&
                    "[]".equals(firstCache.value("browserHomeSnapshot", "missing")),
                    kind + " watched mutation did not reach the provider and invalidate its old Home snapshot.");
            }
        } finally {
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + firstId + ".sqlite");
            context.deleteDatabase("jellycast-direct-" + nextId + ".sqlite");
        }
    }
    private String verifyBrowserWatchedAndEntry() throws Exception {
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        var provider = new DirectProvider("plex", origin, "Browser fixture",
            "fixture-browser", "browser-test", "fixture-plex-server", true);
        var guide = new DirectGuide(context, connection, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        try (var cache = guide.cache) {
            guide.refresh(provider.libraries(), new DirectSchedule.Settings());
            int startEvents = fixtureEvents(origin).length();
            provider.setBrowserWatched("300", true);
            provider.setBrowserWatched("300", true);
            provider.setBrowserWatched("300", false);
            provider.setBrowserWatched("300", false);
            JSONArray events = fixtureEvents(origin);
            int watched = 0, unwatched = 0;
            for (int i = startEvents; i < events.length(); i++) {
                if ("plex-watched:300:true".equals(events.optString(i))) watched++;
                if ("plex-watched:300:false".equals(events.optString(i))) unwatched++;
            }
            require(watched == 1 && unwatched == 1 && !provider.plexBrowserProgramme("300").optBoolean("watched"),
                "Watched and unwatched must synchronise without duplicate mutations.");
            var source = MainActivity.class.getDeclaredField("direct");
            source.setAccessible(true);
            var show = MainActivity.class.getDeclaredMethod("showMediaBrowser");
            show.setAccessible(true);
            long[] timings = new long[2];
            var problem = new java.util.concurrent.atomic.AtomicReference<Throwable>();
            runOnMainSync(() -> {
                try {
                    source.set(host, guide);
                    long start = android.os.SystemClock.elapsedRealtime();
                    show.invoke(host);
                    require(host.getWindow().getDecorView().findViewWithTag("media.sidebar") != null,
                        "Media Browser must attach its sidebar synchronously.");
                    timings[0] = android.os.SystemClock.elapsedRealtime() - start;
                    timings[1] = start;
                } catch (Exception | AssertionError failure) { problem.set(failure); }
            });
            if (problem.get() != null) throw new AssertionError(problem.get());
            awaitHandoffState(() -> host.getWindow().getDecorView().findViewWithTag("media.carousel") != null,
                "Browser did not render a shelf from the fixture.");
            long cold = android.os.SystemClock.elapsedRealtime() - timings[1];
            if (betaLibraryValidation) {
                verifyHomeAvatarAndMovieRuntime(host);
                verifyBetaDiagnostics(context);
                var select = MainActivity.SettingsPanels.class.getDeclaredMethod("select", int.class);
                select.setAccessible(true);
                runOnMainSync(() -> {
                    MainActivity.SettingsPanels settings = (MainActivity.SettingsPanels)host.showMediaBrowserSettings();
                    try {
                        var root = settings.getWindow().getDecorView();
                        select.invoke(settings, 7);
                        var diagnostics = findLabel(root, "Diagnostics");
                        require(diagnostics != null && diagnostics.performClick(), "About must contain Diagnostics.");
                        settings.onBackPressed();
                        require(settings.isShowing() && findLabel(root, "Diagnostics") != null,
                            "Back from Diagnostics must return to About.");
                        settings.onBackPressed();
                        require(!settings.isShowing(), "Back from About must return to the browser.");
                        settings = (MainActivity.SettingsPanels)host.showMediaBrowserSettings();
                        select.invoke(settings, 3);
                        var sidebarSettings = settings.getWindow().getDecorView();
                        require(findLabel(sidebarSettings, "Restore Defaults") != null &&
                            findLabel(sidebarSettings, "Settings · Always visible") != null,
                            "Sidebar settings must protect access to Settings and Restore Defaults.");
                        settings.dismiss();
                    } catch (Exception | AssertionError failure) { problem.set(failure); }
                });
                if (problem.get() != null) throw new AssertionError(problem.get());
                var browserField = MainActivity.class.getDeclaredField("mediaBrowser");
                browserField.setAccessible(true);
                Object browser = browserField.get(host);
                verifyEpisodeWatchedScreenIsolation(host, browser, provider);
                var open = MediaBrowser.class.getDeclaredMethod("openLibrary");
                var home = MediaBrowser.class.getDeclaredMethod("home");
                open.setAccessible(true);
                home.setAccessible(true);
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_LEFT);
                runOnMainSync(() -> invoke(open, browser));
                awaitHandoffState(() -> host.getWindow().getDecorView().findViewWithTag("media.library.directory") != null,
                    "Library carousel did not render.");
                awaitHandoffState(() -> {
                    android.view.View view = host.getWindow().getDecorView().findViewWithTag("media.library.trending");
                    return view instanceof android.view.ViewGroup strip && strip.getChildCount() > 0;
                }, "Selected library did not render its recommendation posters.");
                awaitHandoffState(() -> {
                    android.view.View layout = host.getWindow().getDecorView().findViewWithTag("media.library.directory");
                    return host.getCurrentFocus() != null && host.getCurrentFocus().getParent() == layout;
                }, "Library carousel did not receive initial focus.");
                awaitHandoffState(() -> {
                    android.view.ViewGroup layout = (android.view.ViewGroup)host.getWindow().getDecorView().findViewWithTag("media.library.trending");
                    return layout.getChildCount() > 0 && layout.getChildAt(0).getWidth() > 0 && layout.getChildAt(0).getHeight() > 0;
                }, "Library recommendation cards were not laid out.");
                runOnMainSync(() -> host.dispatchKeyEvent(new android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_DPAD_DOWN)));
                awaitHandoffState(() -> {
                    android.view.View layout = host.getWindow().getDecorView().findViewWithTag("media.library.trending");
                    return host.getCurrentFocus() != null && host.getCurrentFocus().getParent() == layout;
                }, "Down did not enter the library recommendations.");
                runOnMainSync(() -> host.dispatchKeyEvent(new android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_DPAD_UP)));
                awaitHandoffState(() -> {
                    android.view.View layout = host.getWindow().getDecorView().findViewWithTag("media.library.directory");
                    return host.getCurrentFocus() != null && host.getCurrentFocus().getParent() == layout;
                }, "Up did not return to the library carousel.");
                runOnMainSync(() -> {
                    long before = android.os.SystemClock.elapsedRealtime();
                    invoke(home, browser);
                    if (host.getWindow().getDecorView().findViewWithTag("media.carousel") == null)
                        problem.set(new AssertionError("Warm Home shelf was not attached immediately."));
                    timings[0] = android.os.SystemClock.elapsedRealtime() - before;
                });
                if (problem.get() != null) throw new AssertionError(problem.get());
                JSONArray libraries = provider.libraries();
                JSONObject films = null;
                for (int i = 0; i < libraries.length(); i++) {
                    JSONObject entry = libraries.getJSONObject(i);
                    if ("Films".equals(entry.optString("name"))) films = entry;
                }
                JSONObject pin = films;
                require(pin != null, "Pin fixture needs an accessible library.");
                var save = MediaBrowser.class.getDeclaredMethod("saveSidebarPreference", String.class, JSONArray.class);
                save.setAccessible(true);
                String pinTag = "media.sidebar.entry.pin:" + pin.optString("id");
                runOnMainSync(() -> {
                    try {
                        save.invoke(browser, "sidebar-pins", new JSONArray().put(pin));
                        save.invoke(browser, "sidebar-order", new JSONArray().put(pinTag.substring("media.sidebar.entry.".length())).put("Home"));
                        invoke(home, browser);
                        android.view.View pinView = host.getWindow().getDecorView().findViewWithTag(pinTag);
                        if (pinView == null || !(pinView.getParent() instanceof android.view.ViewGroup rail) ||
                            rail.indexOfChild(pinView) != 1 || !pinView.performClick())
                            throw new AssertionError("Saved library pin did not appear in the configured order.");
                    } catch (Exception | AssertionError failure) { problem.set(failure); }
                });
                if (problem.get() != null) throw new AssertionError(problem.get());
                awaitHandoffState(() -> host.getWindow().getDecorView().findViewWithTag("media.library.tabs") != null,
                    "The pinned library did not open directly.");
                verifyLibraryTiles(host);
                runOnMainSync(() -> {
                    try {
                        save.invoke(browser, "sidebar-pins", new JSONArray());
                        save.invoke(browser, "sidebar-order", new JSONArray());
                    } catch (ReflectiveOperationException failure) { problem.set(failure); }
                });
                if (problem.get() != null) throw new AssertionError(problem.get());
                return "Pinned library ordering and direct open passed. Cold Home " + cold + " ms; warm Home " + timings[0] +
                    " ms; library recommendations and D-pad focus; diagnostics clear and continued recording passed.";
            }
            return "Plex watched and unwatched idempotency passed; browser_shell_ms=" + timings[0] +
                "; first_shelf_ms=" + (android.os.SystemClock.elapsedRealtime() - timings[1]);
        } finally {
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
    }

    private static void invoke(java.lang.reflect.Method method, Object receiver, Object... arguments) {
        try { method.invoke(receiver, arguments); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }


    private void verifyEpisodeWatchedScreenIsolation(MainActivity host, Object browser, DirectProvider provider)
            throws Exception {
        JSONObject series = provider.plexLibraryPage("91", true, "", 0, 24, 0).items.stream()
            .filter(item -> "100".equals(item.optString("itemId"))).findFirst().orElse(null);
        require(series != null, "Missing fixture series.");
        var episodes = provider.plexBrowserEpisodes("100");
        require(!episodes.isEmpty(), "Missing fixture episode.");
        JSONObject episode = episodes.get(0);
        String id = episode.optString("itemId");
        provider.setBrowserWatched(id, true);
        episode.put("watched", true);
        var open = MediaBrowser.class.getDeclaredMethod("series", JSONObject.class, Runnable.class);
        var setWatched = MediaBrowser.class.getDeclaredMethod("setWatched", JSONObject.class, boolean.class);
        var home = MediaBrowser.class.getDeclaredMethod("home");
        open.setAccessible(true);
        setWatched.setAccessible(true);
        home.setAccessible(true);
        runOnMainSync(() -> invoke(open, browser, series, (Runnable)() -> invoke(home, browser)));
        awaitHandoffState(() -> findLabel(host.getWindow().getDecorView(), "Episodes") != null, "Missing Episodes row.");
        var root = host.getWindow().getDecorView();
        var hero = root.findViewWithTag("media.hero");
        awaitHandoffState(() -> findLabel(root, "Crew") != null, "Missing Crew row.");
        var crew = findLabel(root, "Crew");
        var episodeTick = new java.util.concurrent.atomic.AtomicReference<android.widget.TextView>();
        String watchedDescription = episode.optString("label", episode.optString("title")) + " · Watched";
        awaitHandoffState(() -> {
            var matches = new ArrayList<android.view.View>();
            root.findViewsWithText(matches, watchedDescription, android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            for (var candidate : matches) {
                if (!watchedDescription.contentEquals(candidate.getContentDescription())) continue;
                android.widget.TextView tick = candidate.findViewWithTag("media.watched");
                if (tick != null && tick.isShown()) {
                    episodeTick.set(tick);
                    return "\u2713".contentEquals(tick.getText()) &&
                        tick.getCurrentTextColor() == android.graphics.Color.WHITE;
                }
            }
            return false;
        }, "Watched episode did not show a white tick.");
        var focus = host.getCurrentFocus();
        runOnMainSync(() -> invoke(setWatched, browser, episode, false));
        long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
        while (episode.optBoolean("watched", true) && android.os.SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(100);
        Thread.sleep(500);
        runOnMainSync(() -> {
            require(!episode.optBoolean("watched", true), "Episode watched edit never completed.");
            require(!episodeTick.get().isShown(), "The tick remained after marking the episode unwatched.");
            require(root.findViewWithTag("media.hero") == hero &&
                root.findViewWithTag("media.carousel") == null && findLabel(root, "Crew") == crew,
                "Home shelves were inserted into the episode screen.");
            require(focus == null || host.getCurrentFocus() == focus, "Episode action lost originating focus.");
        });
        runOnMainSync(() -> invoke(home, browser));
    }
    private String verifyCompactHomeSnapshot() throws Exception {
        JSONArray recent = new JSONArray(), watching = new JSONArray(), paged = new JSONArray();
        for (int i = 0; i < 1000; i++) {
            JSONObject card = DirectProvider.json("itemId", "item-" + i, "label", "Fixture media " + i, "year", 2026);
            recent.put(card);
            if (i < 48) watching.put(card);
            if (i < 64) paged.put(card);
        }
        JSONArray rows = new JSONArray()
            .put(DirectProvider.json("title", "Continue Watching", "items", watching))
            .put(DirectProvider.json("title", "Recently Added", "items", recent))
            .put(DirectProvider.json("title", "Provider shelf", "route", "/hubs/fixture", "offset", 64, "items", paged));
        JSONArray compact = MediaBrowser.compactHomeSnapshot(rows);
        require(DirectProvider.array(compact.getJSONObject(0), "items").length() == 48 &&
            DirectProvider.array(compact.getJSONObject(1), "items").length() == 36 &&
            DirectProvider.array(compact.getJSONObject(2), "items").length() == 64 &&
            compact.getJSONObject(2).optInt("offset") == 64 && recent.length() == 1000,
            "Home snapshot must cap preview rows without modifying live data or provider offsets.");
        return "Home snapshot fixture bytes before=" + rows.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length +
            " after=" + compact.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }
    private void verifyBetaDiagnostics(Context context) throws Exception {
        DiagnosticStore store = DiagnosticStore.open(context, context.getSharedPreferences("MainActivity", 0));
        store.record("fixture diagnostic before clear");
        var result = new java.util.concurrent.CompletableFuture<Boolean>();
        DirectProvider.plexDiagnostic("fixture connection diagnostic");
        store.clear(result::complete);
        require(result.get(8, java.util.concurrent.TimeUnit.SECONDS), "Diagnostic clear failed.");
        store.record("fixture diagnostic after clear");
        var events = new java.util.concurrent.CompletableFuture<String>();
        store.read(events::complete);
        String content = events.get(8, java.util.concurrent.TimeUnit.SECONDS);
        require(!content.contains("fixture diagnostic before clear") && content.contains("Diagnostics cleared") &&
            content.contains("fixture diagnostic after clear") && !DirectProvider.plexDiagnostics().contains("fixture connection diagnostic"),
            "Diagnostic exports or connection records retained deleted events.");
    }

    private String verifyPlaybackModeSwitches() throws Exception {
        require((fixturePort.matches("3847[0-9]") || liveGeometry && fixturePort.equals("38481")) && modeSwitchCycles <= 100, "Invalid playback stress test configuration.");
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Mode switch fixture",
            "fixture-mode-switch", "mode-switch-test", "fixture-plex-server", true);
        var guide = new DirectGuide(context, connection, provider);
        var intent = new android.content.Intent(context, MainActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        StringBuilder samples = new StringBuilder();
        var preferences = host.getPreferences(Context.MODE_PRIVATE);
        Object priorEngine = preferences.getAll().get("plexMpvPlayback");
        preferences.edit().putBoolean("plexMpvPlayback", false).apply();
        try (var cache = guide.cache) {
            guide.refresh(provider.libraries(), new DirectSchedule.Settings());
            JSONArray stations = guide.directory();
            require(stations.length() >= 2, "Mode switch stress needs two fixture stations.");
            if (liveGeometry) {
                var dedicated = new JSONArray();
                for (String item : List.of("300", "301")) {
                    String channel = UUID.randomUUID().toString();
                    guide.saveCustom(channel, DirectProvider.json("name", "Aspect fixture " + item,
                        "mode", "manual", "selected", new JSONArray().put("movie:" + item)));
                    for (int index = 0; index < guide.directory().length(); index++) {
                        JSONObject candidate = guide.directory().getJSONObject(index);
                        if (channel.equals(candidate.optString("id"))) { dedicated.put(candidate); break; }
                    }
                }
                require(dedicated.length() == 2, "Could not find the two aspect fixture channels.");
                stations = dedicated;
            }
            JSONObject station = stations.getJSONObject(0), next = stations.getJSONObject(1);
            String id = station.getString("id");
            var direct = MainActivity.class.getDeclaredField("direct");
            var base = MainActivity.class.getDeclaredField("base");
            var selected = MainActivity.class.getDeclaredField("channelId");
            var player = MainActivity.class.getDeclaredField("player");
            var browser = MainActivity.class.getDeclaredField("mediaBrowserReturn");
            var programme = MainActivity.class.getDeclaredField("playingProgramme");
            var view = MainActivity.class.getDeclaredField("playerView");
            for (var field : List.of(direct, base, selected, player, browser, programme, view)) field.setAccessible(true);
            var request = MainActivity.class.getDeclaredMethod("requestPlayback", JSONObject.class, boolean.class, boolean.class, long.class);
            var tune = MainActivity.class.getDeclaredMethod("tuneChannel", JSONObject.class);
            request.setAccessible(true);
            tune.setAccessible(true);
            JSONObject film = guide.browserProgramme("300");
            for (int i = 0; i < modeSwitchCycles; i++) {
                long now = System.currentTimeMillis();
                JSONObject current = ((JSONArray)guide.request("GET", "/channels/" + id + "/guide?from=" + now + "&to=" + (now + 1), null))
                    .getJSONObject(0);
                runOnMainSync(() -> {
                    try {
                        direct.set(host, guide);
                        base.set(host, provider.origin);
                        selected.set(host, id);
                        request.invoke(host, current, false, false, 0L);
                    } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
                awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player live && live.isPlaying() &&
                    browser.get(host) == null, "Live playback did not start during mode switching.");
                if (liveGeometry && i == 0) verifyLiveAspect(host, player, 16f / 9);
                if (liveControls && i == 0) {
                    var returnToVideo = MainActivity.class.getDeclaredMethod("returnToVideo");
                    var guideVisible = MainActivity.class.getDeclaredField("guideVisible");
                    returnToVideo.setAccessible(true);
                    guideVisible.setAccessible(true);
                    runOnMainSync(() -> {
                        try { if (guideVisible.getBoolean(host)) returnToVideo.invoke(host); }
                        catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                    });
                    verifyLiveActionRow(host, (androidx.media3.ui.PlayerView)view.get(host), true);
                    verifyLiveActionRow(host, (androidx.media3.ui.PlayerView)view.get(host), false);
                }
                runOnMainSync(() -> {
                    try { tune.invoke(host, next); }
                    catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
                awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player live && live.isPlaying() &&
                    programme.get(host) instanceof JSONObject row && row.optString("id").startsWith(next.optString("id") + "/"),
                    "The second live channel did not start.");
                if (liveGeometry && i == 0) verifyLiveAspect(host, player, 4f / 3);
                if ((liveControls || liveGeometry) && i == 0) {
                    var mini = MainActivity.class.getDeclaredField("miniGuide");
                    var cover = MainActivity.class.getDeclaredField("liveVideoCover");
                    mini.setAccessible(true);
                    cover.setAccessible(true);
                    awaitHandoffState(() -> cover.get(host) instanceof android.view.View mask && !mask.isShown(),
                        "The live first-frame cover did not clear on the changed channel.");
                    boolean[] fullscreen = {false};
                    runOnMainSync(() -> {
                        try {
                            fullscreen[0] = mini.get(host) == null &&
                                !((androidx.media3.ui.PlayerView)view.get(host)).isControllerFullyVisible();
                        } catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
                    });
                    require(fullscreen[0], "Manual channel tune opened an unsolicited playback overlay.");
                }
                boolean[] returned = {false};
                runOnMainSync(() -> host.playBrowserMedia(guide, film, true, () -> returned[0] = true));
                awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player vod && vod.isPlaying() &&
                    browser.get(host) != null && programme.get(host) instanceof JSONObject row &&
                    film.optString("id").equals(row.optString("id")), "On-demand playback did not start.");
                runOnMainSync(() -> {
                    try {
                        if (view.get(host) instanceof androidx.media3.ui.PlayerView controller) controller.hideController();
                        host.onBackPressed();
                    } catch (IllegalAccessException failure) { throw new AssertionError(failure); }
                });
                awaitHandoffState(() -> returned[0] && player.get(host) == null && browser.get(host) == null,
                    "Leaving on-demand playback did not dispose its player and return to the browser.");
                int cycle = i + 1;
                if (cycle == 1 || cycle == 10 || cycle == 25 || cycle == 50 || cycle == 75 || cycle == modeSwitchCycles) {
                    var memory = new android.os.Debug.MemoryInfo();
                    android.os.Debug.getMemoryInfo(memory);
                    samples.append(String.format(java.util.Locale.ROOT, " cycle=%d pss_kib=%d java_heap_bytes=%d native_heap_bytes=%d",
                        cycle, memory.getTotalPss(), Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                        android.os.Debug.getNativeHeapAllocatedSize()));
                }
            }
        } finally {
            if (priorEngine instanceof Boolean enabled) preferences.edit().putBoolean("plexMpvPlayback", enabled).apply();
            else preferences.edit().remove("plexMpvPlayback").apply();
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
        return "Live-to-browser playback stress passed cycles=" + modeSwitchCycles + samples;
    }
    private void verifyLiveAspect(MainActivity host, java.lang.reflect.Field player, float expected) throws Exception {
        var cover = MainActivity.class.getDeclaredField("liveVideoCover");
        cover.setAccessible(true);
        awaitHandoffState(() -> {
            if (!(player.get(host) instanceof androidx.media3.common.Player engine) ||
                    !(cover.get(host) instanceof android.view.View mask) || mask.isShown() ||
                    !(mask.getParent() instanceof android.view.View content) || content.getHeight() == 0) return false;
            var size = engine.getVideoSize();
            return size.height > 0 && Math.abs(size.width * size.pixelWidthHeightRatio / size.height - expected) < .03f &&
                Math.abs((float)content.getWidth() / content.getHeight() - expected) < .03f;
        }, "Live video surface did not expose the expected source and layout aspect " + expected);
    }

    private Runnable prepareQualityFixturePlayback(android.content.SharedPreferences preferences, boolean useMpv) {
        var values = Map.of(
            "plexMpvPlayback", useMpv,
            "browserLocalQuality", 1,
            "browserRemoteQuality", 1,
            "browserSpeed", 1f,
            "browserDecoder", 0,
            "browserMatchRefresh", false,
            "browserPlexPrefetch", enduranceBoundedRanges,
            "browserAudioOnly", enduranceAudioOnly || preferences.getBoolean("browserAudioOnly", true));
        var previous = preferences.getAll();
        var editor = preferences.edit();
        values.forEach((key, value) -> putFixturePreference(editor, key, value));
        require(editor.commit(), "Could not set original quality and matching comparison settings.");
        return () -> {
            var restore = preferences.edit();
            values.keySet().forEach(key -> putFixturePreference(restore, key, previous.get(key)));
            restore.apply();
        };
    }

    private static void putFixturePreference(android.content.SharedPreferences.Editor editor, String key, Object value) {
        if (value instanceof Boolean enabled) editor.putBoolean(key, enabled);
        else if (value instanceof Integer number) editor.putInt(key, number);
        else if (value instanceof Float speed) editor.putFloat(key, speed);
        else if (value instanceof String text) editor.putString(key, text);
        else editor.remove(key);
    }

    private String verifyMpvEndurance() throws Exception {
        require(!enduranceReference && "plex".equals(enduranceProvider) && onDemandEnduranceMinutes <= 240 &&
            fixturePort.matches("384(?:7[0-9]|80|82)"), "Invalid native endurance fixture settings.");
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Endurance fixture",
            "fixture-endurance", "endurance-test", "fixture-plex-server", true);
        var guide = new DirectGuide(context, connection, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var preferences = host.getPreferences(Context.MODE_PRIVATE);
        Runnable restorePlayback = prepareQualityFixturePlayback(preferences, true);
        var mpv = MainActivity.class.getDeclaredField("mpvPlayer");
        mpv.setAccessible(true);
        try (var cache = guide.cache) {
            JSONObject film = guide.browserProgramme("300");
            long duration = onDemandEnduranceMinutes * 60_000L;
            require(film.optLong("durationMs") > duration + 10_000L, "The native fixture must outlast the test.");
            runOnMainSync(() -> {
                host.connectBrowserAccount(guide);
                host.playBrowserMedia(guide, film, true, () -> {});
            });
            awaitHandoffState(() -> mpv.get(host) instanceof MpvComparison view && view.fallbackPosition() > 100,
                "Native mpv did not start playback.");
            var view = (MpvComparison)mpv.get(host);
            MpvComparison.QualitySample first = sampleMpvQuality(view);
            long start = android.os.SystemClock.elapsedRealtime();
            long elapsed = 0;
            while (elapsed < duration) {
                Thread.sleep(Math.min(5000L, duration - elapsed));
                awaitHandoffState(() -> mpv.get(host) == view, "Native mpv fell back or its session was replaced.");
                elapsed = android.os.SystemClock.elapsedRealtime() - start;
            }
            MpvComparison.QualitySample last = sampleMpvQuality(view);
            require(last.positionMs() - first.positionMs() >= duration - 15_000L,
                "Native playback position fell more than 15 seconds behind real time.");
            return "Native mpv Plex fixture completed minutes=" + onDemandEnduranceMinutes +
                " sample_start=" + first + " sample_end=" + last;
        } finally {
            restorePlayback.run();
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
    }

    private MpvComparison.QualitySample sampleMpvQuality(MpvComparison view) throws Exception {
        var result = new java.util.concurrent.CompletableFuture<MpvComparison.QualitySample>();
        runOnMainSync(() -> view.sampleQuality(result::complete));
        return result.get(10, java.util.concurrent.TimeUnit.SECONDS);
    }

    private String verifyOnDemandEndurance() throws Exception {
        require(onDemandEnduranceMinutes <= 240 && fixturePort.matches("384(?:7[0-9]|80|82)"), "Invalid endurance fixture settings.");
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        boolean plex = "plex".equals(enduranceProvider);
        require(!enduranceReference || !enduranceAudioOnly, "The bare reference uses original quality.");
        require(plex || "jellyfin".equals(enduranceProvider) && !enduranceReference, "Invalid endurance provider.");
        var provider = new DirectProvider(enduranceProvider, "http://" + fixtureHost + ":" + fixturePort, "Endurance fixture",
            plex ? "fixture-endurance" : "0000000000000000000000000000005a", "endurance-test",
            plex ? "fixture-plex-server" : "fixture-jellyfin-viewer-token", true);
        var guide = new DirectGuide(context, connection, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var pref = host.getPreferences(Context.MODE_PRIVATE);
        Runnable restorePlayback = prepareQualityFixturePlayback(pref, false);
        var player = MainActivity.class.getDeclaredField("player");
        player.setAccessible(true);
        var converted = MainActivity.class.getDeclaredField("playingConverted");
        converted.setAccessible(true);
        var audioOnly = MainActivity.class.getDeclaredField("playingAudioOnly");
        audioOnly.setAccessible(true);
        var trackPreferences = host.getSharedPreferences("media-browser-tracks", Context.MODE_PRIVATE);
        var previousTrackPreferences = trackPreferences.getAll();
        if (!enduranceAudioLanguage.isEmpty()) {
            require(trackPreferences.edit().putBoolean("initialised", true)
                .putString("preferredAudio", enduranceAudioLanguage).commit(), "Could not choose the fixture audio language.");
        }
        var trace = new StringBuilder();
        long[] buffering = {0, 0, -1};
        int[] dropped = {0};
        int[] audioUnderruns = {0};
        long[] lastPosition = {0};
        long[] initialPosition = {0};
        boolean[] replaced = {false};
        var reference = new androidx.media3.exoplayer.ExoPlayer[1];
        String[] referenceDecoder = {"unobserved"};
        try (var cache = guide.cache) {
            JSONObject film = guide.browserProgramme(plex ? "300" : "0000000000000000000000000000012c");
            long duration = onDemandEnduranceMinutes * 60_000L;
            require(film.optLong("durationMs") > duration + 10_000, "The endurance file must outlast the elapsed test.");
            runOnMainSync(() -> {
                if (enduranceReference) {
                    var renderers = new androidx.media3.exoplayer.DefaultRenderersFactory(host);
                    if (referenceSoftware) renderers.setMediaCodecSelector((mime, secure, tunnelling) ->
                        androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                            .getDecoderInfos(mime, secure, tunnelling).stream()
                            .filter(decoder -> mime == null || !mime.startsWith("video/") || decoder.softwareOnly)
                            .collect(java.util.stream.Collectors.toList()));
                    var builder = new androidx.media3.exoplayer.ExoPlayer.Builder(host, renderers);
                    if (referenceChannelCastBuffer) {
                        var memory = host.getSystemService(android.app.ActivityManager.class);
                        int bufferMiB = memory != null && (memory.isLowRamDevice() || memory.getMemoryClass() <= 128) ? 24 : 48;
                        builder.setLoadControl(new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                            .setTargetBufferBytes(bufferMiB * 1024 * 1024)
                            .setPrioritizeTimeOverSizeThresholds(false).setBackBuffer(5000, false).build());
                    }
                    reference[0] = builder.build();
                    if (referenceWithoutSurfaceRate) reference[0].setVideoChangeFrameRateStrategy(
                        androidx.media3.common.C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF);
                    reference[0].addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener() {
                        @Override public void onVideoDecoderInitialized(EventTime event, String decoder, long time, long duration) {
                            referenceDecoder[0] = decoder;
                        }
                    });
                    var referenceView = new androidx.media3.ui.PlayerView(host);
                    referenceView.setUseController(false);
                    referenceView.setKeepScreenOn(true);
                    referenceView.setPlayer(reference[0]);
                    host.setContentView(referenceView);
                    var client = new okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                        .followRedirects(false).followSslRedirects(false).build();
                    var dataSource = new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client)
                        .setDefaultRequestProperties(DirectProvider.headers(provider.kind, provider.device, provider.token));
                    var uri = provider.origin + "/library/parts/300/1/sample.mp4";
                    reference[0].setMediaSource(new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(dataSource)
                        .createMediaSource(androidx.media3.common.MediaItem.fromUri(uri)));
                    reference[0].prepare();
                    reference[0].play();
                } else {
                    host.connectBrowserAccount(guide);
                    host.playBrowserMedia(guide, film, true, () -> {});
                }
            });
            awaitHandoffState(() -> (enduranceReference ? reference[0] : player.get(host))
                instanceof androidx.media3.common.Player media && media.isPlaying(), "The endurance movie did not start.");
            var engine = enduranceReference ? reference[0] : (androidx.media3.exoplayer.ExoPlayer)player.get(host);
            int[] initial = new int[4];
            var counters = new androidx.media3.exoplayer.DecoderCounters[1];
            runOnMainSync(() -> {
                initialPosition[0] = engine.getCurrentPosition();
                counters[0] = engine.getVideoDecoderCounters();
                if (counters[0] != null) {
                    counters[0].ensureUpdated();
                    initial[0] = counters[0].renderedOutputBufferCount;
                    initial[1] = counters[0].droppedBufferCount;
                    initial[2] = counters[0].skippedOutputBufferCount;
                    initial[3] = counters[0].decoderInitCount;
                }
                engine.addListener(new androidx.media3.common.Player.Listener() {
                    @Override public void onPlaybackStateChanged(int state) {
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (state == androidx.media3.common.Player.STATE_BUFFERING) buffering[2] = now;
                        else if (buffering[2] >= 0) {
                            buffering[0]++;
                            buffering[1] += now - buffering[2];
                            buffering[2] = -1;
                        }
                    }
                });
                engine.addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener() {
                    @Override public void onDroppedVideoFrames(EventTime event, int count, long window) {
                        dropped[0] += count;
                    }
                    @Override public void onAudioUnderrun(EventTime event, int size, long bufferMs, long feedMs) {
                        audioUnderruns[0]++;
                    }
                });
            });
            require(counters[0] != null, "The player did not provide video decoder counters.");
            long started = android.os.SystemClock.elapsedRealtime();
            while (true) {
                long elapsed = android.os.SystemClock.elapsedRealtime() - started;
                boolean sample = elapsed >= duration || trace.isEmpty() || elapsed / 60_000 > (elapsed - 5000) / 60_000;
                runOnMainSync(() -> {
                    try {
                        replaced[0] = (!enduranceReference && (player.get(host) != engine ||
                            converted.getBoolean(host) != enduranceAudioOnly || audioOnly.getBoolean(host) != enduranceAudioOnly)) ||
                            engine.getPlayerError() != null || engine.getVideoDecoderCounters() != counters[0];
                    }
                    catch (IllegalAccessException error) { throw new IllegalStateException(error); }
                    lastPosition[0] = engine.getCurrentPosition();
                    if (sample) {
                        var memory = new android.os.Debug.MemoryInfo();
                        android.os.Debug.getMemoryInfo(memory);
                        var stats = counters[0];
                        if (stats != null) stats.ensureUpdated();
                        var format = engine.getVideoFormat();
                        var audio = engine.getAudioFormat();
                        String line = "elapsed_ms=" + elapsed + " position_ms=" + lastPosition[0] +
                            " fps=" + (format == null ? -1 : format.frameRate) +
                            " video_mime=" + (format == null ? "unknown" : format.sampleMimeType) +
                            " audio_mime=" + (audio == null ? "none" : audio.sampleMimeType) +
                            " audio_channels=" + (audio == null ? 0 : audio.channelCount) +
                            " audio_underruns=" + audioUnderruns[0] +
                            " rendered=" + (stats == null ? -1 : stats.renderedOutputBufferCount - initial[0]) +
                            " decoder_dropped=" + (stats == null ? -1 : stats.droppedBufferCount - initial[1]) +
                            " decoder_skipped=" + (stats == null ? -1 : stats.skippedOutputBufferCount - initial[2]) +
                            " decoder_inits=" + (stats == null ? -1 : stats.decoderInitCount - initial[3]) +
                            " max_consecutive_drops_since_decoder_start=" + (stats == null ? -1 : stats.maxConsecutiveDroppedBufferCount) +
                            " buffering_events=" + buffering[0] + " buffering_ms=" + buffering[1] +
                            " dropped_frames=" + dropped[0] + " pss_kib=" + memory.getTotalPss() +
                            " java_heap_bytes=" + (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) +
                            " native_heap_bytes=" + android.os.Debug.getNativeHeapAllocatedSize() +
                            " graphics_kib=" + memory.getMemoryStat("summary.graphics") +
                            " gc_count=" + android.os.Debug.getRuntimeStat("art.gc.gc-count") +
                            " gc_freed_bytes=" + android.os.Debug.getRuntimeStat("art.gc.bytes-freed");
                        trace.append(line).append('\n');
                        android.util.Log.i("ChannelCastEndurance", line);
                    }
                });
                require(!replaced[0], "Playback failed, changed its expected conversion route or replaced its video decoder during endurance. " + trace);
                if (elapsed >= duration) break;
                Thread.sleep(Math.min(5000L, duration - elapsed));
            }
            require(lastPosition[0] - initialPosition[0] >= duration - 15_000L, "Media position fell more than 15 seconds behind real time. " + trace);
            String label = enduranceReference ? "Minimal Media3 reference decoder=" + referenceDecoder[0] +
                " software_only=" + referenceSoftware + " surface_rate_vote_disabled=" + referenceWithoutSurfaceRate +
                " channelcast_buffer=" + referenceChannelCastBuffer :
                "ChannelCast on-demand Media3 route=" + (enduranceAudioOnly ? "audio-only" : "original");
            return label +
                " " + enduranceProvider + " fixture completed minutes=" + onDemandEnduranceMinutes + "\n" + trace;
        } finally {
            restorePlayback.run();
            if (!enduranceAudioLanguage.isEmpty()) {
                var restore = trackPreferences.edit();
                putFixturePreference(restore, "initialised", previousTrackPreferences.get("initialised"));
                putFixturePreference(restore, "preferredAudio", previousTrackPreferences.get("preferredAudio"));
                restore.apply();
            }
            runOnMainSync(() -> {
                if (reference[0] != null) reference[0].release();
                host.finish();
            });
            context.deleteDatabase("jellycast-direct-" + connection + ".sqlite");
        }
    }

    private void verifyLiveActionRow(MainActivity host, androidx.media3.ui.PlayerView playerView,
                                     boolean queueAvailable) throws Exception {
        var availability = MainActivity.class.getDeclaredMethod("setSequentialEpisodeAvailable", boolean.class);
        availability.setAccessible(true);
        var row = (android.widget.LinearLayout)host.getWindow().getDecorView().findViewWithTag("playback.action.row");
        require(row != null && row.getChildCount() == 7, "Live action row is missing controls.");
        int[] order = queueAvailable ? new int[]{0, 1, 2, 3, 4, 5, 6} : new int[]{0, 1, 2, 4, 5, 6};
        StringBuilder path = new StringBuilder();
        setInTouchMode(false);
        runOnMainSync(() -> {
            try { availability.invoke(host, queueAvailable); }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            playerView.showController();
        });
        awaitHandoffState(() -> playerView.isControllerFullyVisible() && row.isShown(),
            "Live action row did not become available after opening controls.");
        runOnMainSync(() -> {
            row.getChildAt(0).requestFocus();
            path.append(row.indexOfChild(host.getCurrentFocus()));
            for (int i = 1; i < order.length; i++) {
                sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                path.append(",").append(row.indexOfChild(host.getCurrentFocus()));
            }
            for (int i = order.length - 2; i >= 0; i--) {
                sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
                path.append(",").append(row.indexOfChild(host.getCurrentFocus()));
            }
            sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
            path.append(",up=").append(playerView.findViewById(androidx.media3.ui.R.id.exo_progress).hasFocus());
            sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
            path.append(",down=").append(row.indexOfChild(host.getCurrentFocus()));
            sendPlaybackKey(host, android.view.KeyEvent.KEYCODE_BACK);
        });
        String expected = queueAvailable ? "0,1,2,3,4,5,6,5,4,3,2,1,0" : "0,1,2,4,5,6,5,4,2,1,0";
        require(path.toString().equals(expected + ",up=true,down=0"),
            "D-pad focus path with queueAvailable=" + queueAvailable + " observed=" + path);
        awaitHandoffState(() -> !playerView.isControllerFullyVisible() && !row.isShown(), "Back did not dismiss the live controls.");
    }

    private void verifyPlexHomeSwitch() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        String origin = "http://127.0.0.1:" + fixturePort;
        String device = "plex-home-fixture";
        String account = "fixture-plex-account";
        var members = DirectProvider.plexHomeMembers(device, account, origin);
        require(members.size() == 3, "Expected three Plex Home profiles.");
        var child = members.stream().filter(member -> "35".equals(member.id())).findFirst().orElseThrow();
        var guest = members.stream().filter(member -> "36".equals(member.id())).findFirst().orElseThrow();
        require(child.managed() && child.protectedPin() && !child.photo().isEmpty() && guest.photo().isEmpty(),
            "Managed, protected and safe photo information must be preserved.");
        try {
            DirectProvider.switchPlexHome(device, account, child, "9999", origin);
            throw new AssertionError("Plex Home accepted an incorrect PIN.");
        } catch (DirectProvider.Rejected expected) { require(expected.status == 403, "Unexpected PIN failure status."); }
        String access = DirectProvider.switchPlexHome(device, account, child, "1234", origin);
        require("35".equals(DirectProvider.plexHomeIdentity(device, access, origin)), "Wrong activated Plex profile.");
        JSONArray servers = DirectProvider.plexServers(device, access, origin);
        require(servers.length() == 1 &&
            DirectProvider.plexConnect(servers.getJSONObject(0), device, origin, false).libraries.length() > 0,
            "The selected profile must use Plex's verified server routes and library access.");
        verifyPlexHomeAccountIsolation(origin, child);
    }
    private void verifyPlexHomeAccountIsolation(String origin, DirectProvider.PlexHomeMember child) throws Exception {
        var context = getTargetContext();
        String root = UUID.randomUUID().toString();
        String childId = UUID.nameUUIDFromBytes(("plex-home:" + root + ":" + child.id())
            .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        String account = "fixture-plex-account", device = "plex-home-state-fixture";
        var server = DirectProvider.plexServers(device, account, origin).getJSONObject(0);
        var current = DirectProvider.plexConnect(server, device, origin, false).provider;
        var guide = new DirectGuide(context, root, current);
        guide.cache.set("home-owner-probe", "owner");
        var prefs = context.getSharedPreferences("jellycast-connections", Context.MODE_PRIVATE);
        String prior = prefs.getString("active", null);
        var ownerAccount = new RememberedSession(context.getSharedPreferences("jellycast-plex-account-" + root, Context.MODE_PRIVATE));
        var childAccount = new RememberedSession(context.getSharedPreferences("jellycast-plex-account-" + childId, Context.MODE_PRIVATE));
        var childMedia = new RememberedSession(context.getSharedPreferences("jellycast-provider-" + childId, Context.MODE_PRIVATE));
        require(ownerAccount.save("https://plex.tv", account), "Could not save the fixture owner session.");
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true)
            .putExtra("jellycast.plexFixture", origin);
        var host = (MainActivity)startActivitySync(intent);
        var setup = MainActivity.class.getDeclaredField("directSetup");
        var direct = MainActivity.class.getDeclaredField("direct");
        var change = DirectSetup.class.getDeclaredMethod("switchPlexProfile", DirectGuide.class, DirectProvider.PlexHomeMember.class, String.class);
        setup.setAccessible(true);
        direct.setAccessible(true);
        change.setAccessible(true);
        try (var cache = guide.cache) {
            runOnMainSync(() -> {
                host.connectBrowserAccount(guide);
                try { change.invoke(setup.get(host), guide, child, "1234"); }
                catch (ReflectiveOperationException failed) { throw new AssertionError(failed); }
            });
            awaitHandoffState(() -> direct.get(host) instanceof DirectGuide active && childId.equals(active.connection) &&
                host.getWindow().getDecorView().findViewWithTag("media.account") != null,
                "The managed profile did not open Media Browser.");
            DirectGuide active = (DirectGuide)direct.get(host);
            require("".equals(active.cache.value("home-owner-probe", "")) && "owner".equals(cache.value("home-owner-probe", "")),
                "The owner cache must be isolated from the managed profile.");
            require(childId.equals(prefs.getString("active", "")) &&
                "35".equals(DirectProvider.plexHomeIdentity(device, childAccount.read("https://plex.tv"), origin)) &&
                childMedia.read(active.provider.origin) != null && !host.browserProfileScope(active).isEmpty(),
                "The selected profile must persist its own authorisation and browser settings scope.");
        } finally {
            runOnMainSync(host::finish);
            ownerAccount.clear();
            childAccount.clear();
            childMedia.clear();
            prefs.edit().remove("connection:" + childId).remove("plexHomeMember:" + root)
                .remove("plexHomeGroup:" + childId).remove("plexHomeLabel:" + childId).remove("plexHomePhoto:" + childId)
                .putString("active", prior).commit();
            context.deleteDatabase("jellycast-direct-" + root + ".sqlite");
            context.deleteDatabase("jellycast-direct-" + childId + ".sqlite");
        }
    }
    private String benchmarkGuideScreen() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        var context = getTargetContext();
        String id = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Guide benchmark",
            "fixture-guide-benchmark", "guide-screen-benchmark", "fixture-plex-server", true);
        var seed = new DirectGuide(context, id, provider);
        StringBuilder results = new StringBuilder();
        try (var cache = seed.cache) {
            seed.refresh(provider.libraries(), new DirectSchedule.Settings());
            int extra = 0;
            for (int size : new int[]{0, 14, 46}) {
                while (extra < size) {
                    seed.saveCustom(UUID.randomUUID().toString(), DirectProvider.json(
                        "name", "Benchmark fixture " + extra++, "mode", "filter", "filmsOnly", true));
                }
                long[] samples = new long[10];
                for (int sample = -2; sample < samples.length; sample++) {
                    long persistedStarted = android.os.SystemClock.elapsedRealtimeNanos();
                    var restored = new DirectGuide(context, id, provider);
                    long persistedElapsed = android.os.SystemClock.elapsedRealtimeNanos() - persistedStarted;
                    try (var restoredCache = restored.cache) {
                        long elapsed = persistedElapsed + measureActionableGuide(restored);
                        if (sample >= 0) samples[sample] = elapsed;
                    }
                }
                java.util.Arrays.sort(samples);
                results.append(String.format(java.util.Locale.ROOT,
                    "channels=%d n=%d median_ms=%.3f p95_ms=%.3f max_ms=%.3f%n",
                    seed.directory().length(), samples.length, (samples[4] + samples[5]) / 2e6,
                    samples[9] / 1e6, samples[9] / 1e6));
            }
        } finally {
            context.deleteDatabase("jellycast-direct-" + id + ".sqlite");
        }
        return results.toString();
    }

    private long measureActionableGuide(DirectGuide guide) throws Exception {
        var context = getTargetContext();
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var prefs = host.getPreferences(Context.MODE_PRIVATE);
        String previous = prefs.getString("homeScreen", null);
        require(prefs.edit().putString("homeScreen", "GUIDE").commit(), "Could not select guide startup.");
        var pending = MainActivity.class.getDeclaredField("startupHomePending");
        var guideScroll = MainActivity.class.getDeclaredField("guideScroll");
        pending.setAccessible(true);
        guideScroll.setAccessible(true);
        var draw = new java.util.concurrent.CompletableFuture<Long>();
        try {
            runOnMainSync(() -> {
                try {
                    pending.setBoolean(host, true);
                    var root = host.getWindow().getDecorView();
                    long start = android.os.SystemClock.elapsedRealtimeNanos();
                    root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override public boolean onPreDraw() {
                            try {
                                var focus = host.getCurrentFocus();
                                var scroll = (android.view.View)guideScroll.get(host);
                                if (scroll != null && focus != null && focus.isShown() && focus.isClickable()) {
                                    for (var parent = focus.getParent(); parent != null; parent = parent.getParent()) {
                                        if (parent == scroll) {
                                            root.getViewTreeObserver().removeOnPreDrawListener(this);
                                            draw.complete(android.os.SystemClock.elapsedRealtimeNanos() - start);
                                            break;
                                        }
                                    }
                                }
                            } catch (IllegalAccessException failure) { draw.completeExceptionally(failure); }
                            return true;
                        }
                    });
                    host.connectDirect(guide);
                } catch (IllegalAccessException failure) { draw.completeExceptionally(failure); }
            });
            return draw.get(8, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            prefs.edit().putString("homeScreen", previous).commit();
            runOnMainSync(host::finish);
        }
    }
    private String benchmarkCachedGuide() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        var context = getTargetContext();
        String id = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Benchmark fixture",
            "fixture-benchmark", "guide-benchmark-test", "fixture-plex-server", true);
        long[] samples = new long[25];
        int count;
        try {
            var original = new DirectGuide(context, id, provider);
            try (var cache = original.cache) {
                original.refresh(provider.libraries(), new DirectSchedule.Settings());
                count = original.directory().length();
                require(count > 0, "The guide benchmark must have cached channels.");
            }
            for (int sample = -3; sample < samples.length; sample++) {
                long start = android.os.SystemClock.elapsedRealtimeNanos();
                var restored = new DirectGuide(context, id, provider);
                try (var cache = restored.cache) {
                    JSONArray directory = restored.directory();
                    long elapsed = android.os.SystemClock.elapsedRealtimeNanos() - start;
                    require(restored.ready() && directory.length() == count, "Restoration lost cached channels.");
                    if (sample >= 0) samples[sample] = elapsed;
                }
            }
        } finally { context.deleteDatabase("jellycast-direct-" + id + ".sqlite"); }
        java.util.Arrays.sort(samples);
        long version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode();
        return String.format(java.util.Locale.ROOT,
            "Cached guide reopen and directory build=%d channels=%d n=%d median_ms=%.3f p95_ms=%.3f max_ms=%.3f",
            version, count, samples.length, samples[12] / 1e6, samples[23] / 1e6, samples[24] / 1e6);
    }
    private void verifyBrowserAccountSwitch() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        var context = getTargetContext();
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        String firstId = UUID.randomUUID().toString(), secondId = UUID.randomUUID().toString();
        var connections = context.getSharedPreferences("jellycast-connections", Context.MODE_PRIVATE);
        String priorActive = connections.getString("active", null);
        var session = new RememberedSession(context.getSharedPreferences("jellycast-provider-" + secondId, Context.MODE_PRIVATE));
        var first = new DirectProvider("jellyfin", origin, "First fixture account",
            "0000000000000000000000000000005a", "profile-switch-test", "fixture-jellyfin-viewer-token", true);
        var second = new DirectProvider("jellyfin", origin, "Second fixture account",
            "0000000000000000000000000000005b", "profile-switch-test", "fixture-jellyfin-second-token", true);
        var initial = new DirectGuide(context, firstId, first);
        var target = new DirectGuide(context, secondId, second);
        initial.cache.set("account-switch-probe", "first");
        target.cache.set("account-switch-probe", "second");
        target.cache.close();
        require(session.save(second.origin, second.token), "Could not store the fixture account credentials securely.");
        connections.edit().putString("connection:" + secondId, second.config().toString()).commit();
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        var direct = MainActivity.class.getDeclaredField("direct");
        direct.setAccessible(true);
        String label = "Second fixture account · " + fixtureHost;
        try (var cache = initial.cache) {
            runOnMainSync(() -> host.connectBrowserAccount(initial));
            awaitHandoffState(() -> host.getWindow().getDecorView().findViewWithTag("media.account") != null,
                "Media Browser account avatar is missing.");
            var expired = new DirectProvider("jellyfin", origin, "Expired Jellyfin fixture", second.user,
                "profile-switch-test", "fixture-jellyfin-expired-token", true);
            try {
                expired.verifyJellyfinProfile();
                throw new AssertionError("An expired Jellyfin session was accepted.");
            } catch (IllegalStateException expected) {
                require(expected.getMessage().contains("expired"), "Credential expiry must request sign-in.");
            }
            openHeroAccountMenu(host);
            selectAccountMenuRow(label);
            awaitHandoffState(() -> direct.get(host) instanceof DirectGuide active && secondId.equals(active.connection) &&
                host.getWindow().getDecorView().findViewWithTag("media.account") != null,
                "Switching accounts did not reopen Media Browser.");
            DirectGuide active = (DirectGuide)direct.get(host);
            require(second.user.equals(active.provider.user) && "second".equals(active.cache.value("account-switch-probe", "")) &&
                "first".equals(cache.value("account-switch-probe", "")), "The two saved accounts must have independent caches.");
            openHeroAccountMenu(host);
            selectAccountMenuRow("Sign out");
            awaitHandoffState(() -> focusedAccountLabel("Sign out of Second fixture account?") != null,
                "Sign out did not ask for confirmation.");
            runOnMainSync(() -> {
                var title = focusedAccountLabel("Sign out of Second fixture account?");
                if (title != null) title.getRootView().findViewById(android.R.id.button1).performClick();
            });
            awaitHandoffState(() -> direct.get(host) == null, "Confirmed sign-out did not close the connection.");
            require(!session.hasStoredLogin(), "Confirmed sign-out retained the selected account credentials.");

            var plex = new DirectProvider("plex", origin, "Plex account fixture", "fixture-plex",
                "profile-switch-test", "fixture-plex-server", true);
            var plexGuide = new DirectGuide(context, firstId, plex);
            try (var plexCache = plexGuide.cache) {
                runOnMainSync(() -> host.connectBrowserAccount(plexGuide));
                openHeroAccountMenu(host);
                awaitHandoffState(() -> focusedAccountLabel("Switch Plex Home profile") != null &&
                    focusedAccountLabel("Sign out") != null, "The Plex hero menu did not offer profile switching and sign-out.");
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            }
        } finally {
            runOnMainSync(host::finish);
            session.clear();
            connections.edit().remove("connection:" + secondId).putString("active", priorActive).commit();
            context.deleteDatabase("jellycast-direct-" + firstId + ".sqlite");
            context.deleteDatabase("jellycast-direct-" + secondId + ".sqlite");
        }
    }
    private void openHeroAccountMenu(MainActivity host) throws Exception {
        awaitHandoffState(() -> host.getWindow().getDecorView().findViewWithTag("media.account") != null,
            "Media Browser account avatar is missing.");
        runOnMainSync(() -> host.getWindow().getDecorView().findViewWithTag("media.account").requestFocus());
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER);
        awaitHandoffState(() -> focusedAccountLabel("Sign out") != null, "The hero account button did not open account options.");
    }

    private android.view.View focusedAccountLabel(String label) {
        if (android.os.Build.VERSION.SDK_INT < 29) return null;
        for (var window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
            if (window.hasWindowFocus()) {
                var match = findLabel(window, label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private void selectAccountMenuRow(String label) throws Exception {
        awaitHandoffState(() -> focusedAccountLabel(label) != null, "Missing account option " + label);
        boolean[] selected = {false};
        runOnMainSync(() -> {
            var child = focusedAccountLabel(label);
            while (child != null && child.getParent() instanceof android.view.View parent) {
                if (parent instanceof android.widget.ListView list) {
                    int position = list.getPositionForView(child);
                    selected[0] = position >= 0 && list.performItemClick(child, position, list.getItemIdAtPosition(position));
                    return;
                }
                child = parent;
            }
        });
        require(selected[0], "Could not select account option " + label);
    }

    private void verifyRangeSocketTimeout() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a fixture port.");
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        String url = origin + "/library/parts/300/1/sample.mp4";
        okhttp3.OkHttpClient transport = new okhttp3.OkHttpClient.Builder()
            .readTimeout(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .addInterceptor(chain -> {
                okhttp3.Request.Builder request = chain.request().newBuilder();
                DirectProvider.headers("plex", "range-timeout-test", "fixture-plex-server").forEach(request::header);
                return chain.proceed(request.build());
            })
            .build();
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        var active = new java.util.concurrent.atomic.AtomicReference<okhttp3.Call>();
        List<String> trace = new ArrayList<>();
        setMediaFault(origin, "socket-timeout");
        try {
            try {
                PlexRangeRequest.download(url, 0, 255, -1, null, new byte[256], transport, closed, active, trace::add);
                throw new AssertionError("The fixture request must time out.");
            } catch (java.net.SocketTimeoutException expected) {
                require(active.get() == null && trace.stream().anyMatch(event -> event.contains("response=none")) &&
                    trace.stream().noneMatch(event -> event.contains("cancelled=true")),
                    "Timeout must leave no active call and must not appear as intentional cancellation.");
            }
            var retryTransport = transport.newBuilder().readTimeout(5000, java.util.concurrent.TimeUnit.MILLISECONDS).build();
            var next = PlexRangeRequest.download(url, 0, 255, -1, null, new byte[256], retryTransport, closed, active, trace::add);
            require(next.length() == 256 && active.get() == null, "The next request must return the complete range.");
        } finally {
            setMediaFault(origin, "");
            transport.connectionPool().evictAll();
            transport.dispatcher().executorService().shutdown();
        }
    }
    private void verifySearchWorkerIsolation() throws Exception {
        var intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        var host = (MainActivity)startActivitySync(intent);
        var busy = new java.util.concurrent.CountDownLatch(2);
        var release = new java.util.concurrent.CountDownLatch(1);
        var delivered = new java.util.concurrent.CountDownLatch(1);
        var sharedLaneDelivered = new java.util.concurrent.CountDownLatch(1);
        var provider = new DirectProvider("jellyfin", "http://" + fixtureHost + ":" + fixturePort,
            "Search fixture", "0000000000000000000000000000005a",
            "search-worker-fixture", "fixture-jellyfin-viewer-token", true);
        try {
            runOnMainSync(() -> {
                for (int i = 0; i < 2; i++) host.loadBrowserHome(() -> {
                    busy.countDown();
                    release.await();
                    return null;
                }, ignored -> {});
            });
            require(busy.await(6, java.util.concurrent.TimeUnit.SECONDS), "Home workers were not occupied.");
            long started = android.os.SystemClock.elapsedRealtime();
            var sharedLane = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
            runOnMainSync(() -> {
                sharedLane.set(host.loadBrowserHome(() -> provider.browserSearch("Action film", 0, 3),
                    result -> sharedLaneDelivered.countDown()));
                host.loadBrowserSearch(() -> provider.browserSearch("Action film", 0, 3), result -> {
                    if (result instanceof DirectProvider.LibraryPage page && !page.items.isEmpty()) delivered.countDown();
                });
            });
            require(delivered.await(6, java.util.concurrent.TimeUnit.SECONDS),
                "Native search could not produce results while both Home workers were occupied.");
            long searchMillis = android.os.SystemClock.elapsedRealtime() - started;
            require(!sharedLaneDelivered.await(500, java.util.concurrent.TimeUnit.MILLISECONDS),
                "The shared Home lane should still be waiting for its workers.");
            sharedLane.get().cancel(true);
            android.util.Log.i("ChannelCastEndurance", "search_dedicated_lane_ms=" + searchMillis +
                " shared_lane_still_queued_after_ms=" + (android.os.SystemClock.elapsedRealtime() - started));
        } finally {
            release.countDown();
            runOnMainSync(host::finish);
        }
    }

    private void verifyProviderSearch() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        var plex = new DirectProvider("plex", origin, "Fixture", "fixture-plex",
            "provider-search-test", "fixture-plex-server", true);
        var jellyfin = new DirectProvider("jellyfin", origin, "Fixture", "0000000000000000000000000000005a",
            "provider-search-test", "fixture-jellyfin-viewer-token", true);
        require(plex.browserSearch("Action film", 0, 3).items.size() == 3,
            "Plex search must return its bounded server results.");
        require(plex.browserSearch("not present + &", 0, 3).items.isEmpty(),
            "Plex empty search must not return unrelated titles.");
        var first = jellyfin.browserSearch("Action film", 0, 3);
        require(first.items.size() == 3 && first.next == 3, "Jellyfin must expose a second page.");
        var second = jellyfin.browserSearch("Action film", first.next, 3);
        require(second.items.size() == 3 && second.next == 6 &&
            !first.items.get(0).optString("key").equals(second.items.get(0).optString("key")),
            "Jellyfin second page must advance without repeating the first item.");
        require(jellyfin.browserSearch("not present + &", 0, 3).next == -1,
            "An empty Jellyfin search must not offer additional pages.");
    }
    private void verifyEndpointOutage() throws Exception {
        var retry = new EndpointRecovery();
        require(retry.failed(100, 10_000, 0) == 10_000 && retry.remaining(300) == 9_800 &&
            retry.failed(10_100, 0, 25) == 4025, "Endpoint cooldown must honour Retry-After and back off.");
        for (int attempt = 2; attempt <= 6; attempt++) retry.failed(100_000L * attempt, 0, 0);
        require(retry.exhausted(), "A persistent outage must exhaust its automatic retry budget.");
        require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Recovery fixture",
            "fixture-recovery", "endpoint-recovery-test", "fixture-plex-server", true);
        var guide = new DirectGuide(context, connection, provider);
        try (var cache = guide.cache) {
            guide.refresh(provider.libraries(), new DirectSchedule.Settings());
            JSONObject station = guide.directory().optJSONObject(0);
            require(station != null, "Recovery fixture needs a Live TV channel.");
            if (manualTakeover || retryExhaustion) guide.saveCustom(UUID.randomUUID().toString(),
                DirectProvider.json("name", "Recovery alternate", "mode", "filter", "filmsOnly", true));
            require(endpointStatus.matches("50[234]"), "Use HTTP 502, 503 or 504 for the endpoint fixture.");
            String fault = sessionTimeout ? "session-timeout" : interruptedRecovery ? "interrupt" : "persistent-" + endpointStatus;
            if (missingPlexMedia) {
                String unavailableChannel = UUID.randomUUID().toString();
                guide.saveCustom(unavailableChannel, DirectProvider.json("name", "Missing fixture movie",
                    "mode", "manual", "selected", new JSONArray().put("movie:300")));
                guide.saveCustom(UUID.randomUUID().toString(), DirectProvider.json("name", "Second missing fixture movie",
                    "mode", "manual", "selected", new JSONArray().put("movie:301")));
                guide.saveCustom(UUID.randomUUID().toString(), DirectProvider.json("name", "Available fixture movie",
                    "mode", "manual", "selected", new JSONArray().put("movie:302")));
                JSONArray roster = guide.directory();
                for (int i = 0; i < roster.length(); i++) {
                    JSONObject candidate = roster.getJSONObject(i);
                    if (unavailableChannel.equals(candidate.optString("id"))) station = candidate;
                }
                require(unavailableChannel.equals(station.optString("id")), "Could not create the missing fixture channel.");
            }
            setMediaFault(provider.origin, retryExhaustion || establishedOutage || missingPlexMedia ? "" : fault);
            String missingParts = provider.origin + "/fixture-missing-plex-parts?parts=";
            try {
                if (missingPlexMedia) configureFixture(missingParts + "300,301");
                verifyStartupDestination(guide, station, MainActivity.HomeScreen.LAST_CHANNEL,
                    interruptedRecovery ? null : provider.origin);
            } finally {
                if (missingPlexMedia) configureFixture(missingParts);
                setMediaFault(provider.origin, "");
            }
        } finally { context.deleteDatabase("jellycast-direct-" + connection + ".sqlite"); }
    }

    private void setMediaFault(String origin, String fault) throws Exception {
        configureFixture(origin + "/fixture-media-fault?mode=" + fault);
    }

    private void configureFixture(String url) throws Exception {
        var request = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        request.setRequestMethod("POST");
        request.setConnectTimeout(4000);
        request.setReadTimeout(4000);
        try { require(request.getResponseCode() == 200, "Could not configure media fixture fault."); }
        finally { request.disconnect(); }
    }

    private void verifyStartupDestinations() throws Exception {
        require(fixturePort.matches("3847[0-9]"), "Use a loopback fixture port.");
        var context = getTargetContext();
        String connection = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Fixture Plex",
            "fixture-startup", "guide-startup-test", "fixture-plex-server", true);
        try {
            var original = new DirectGuide(context, connection, provider);
            String firstChannel;
            int channels;
            try (var cache = original.cache) {
                original.refresh(provider.libraries(), new DirectSchedule.Settings());
                JSONArray directory = original.directory();
                require(directory.length() > 0, "The startup fixture must have channels.");
                firstChannel = directory.getJSONObject(0).getString("id");
                channels = directory.length();
            }
            var restored = new DirectGuide(context, connection, provider);
            try (var cache = restored.cache) {
                JSONArray directory = restored.directory();
                require(restored.ready() && directory.length() == channels &&
                    firstChannel.equals(directory.getJSONObject(0).getString("id")),
                    "The saved channel lineup and order must survive a cold database reopen.");
                for (MainActivity.HomeScreen choice : MainActivity.HomeScreen.values())
                    verifyStartupDestination(restored, directory.getJSONObject(0), choice);
            }
        } finally { context.deleteDatabase("jellycast-direct-" + connection + ".sqlite"); }
    }
    private void verifyStartupDestination(DirectGuide guide, JSONObject station, MainActivity.HomeScreen choice) throws Exception {
        verifyStartupDestination(guide, station, choice, null);
    }

    private void verifyStartupDestination(DirectGuide guide, JSONObject station, MainActivity.HomeScreen choice,
            String failingOrigin) throws Exception {
        var intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        var preferences = host.getPreferences(Context.MODE_PRIVATE);
        String original = preferences.getString("homeScreen", null);
        Object originalEngine = preferences.getAll().get("plexMpvPlayback");
        Object originalPrefetch = preferences.getAll().get("livePlexPrefetch");
        var startup = MainActivity.class.getDeclaredField("startupHomePending");
        var whatsOn = MainActivity.class.getDeclaredField("whatsOnPage");
        var guideScroll = MainActivity.class.getDeclaredField("guideScroll");
        var player = MainActivity.class.getDeclaredField("player");
        var scope = MainActivity.class.getDeclaredMethod("channelPrefsKey");
        scope.setAccessible(true);
        for (var field : new java.lang.reflect.Field[]{startup, whatsOn, guideScroll, player}) field.setAccessible(true);
        try {
            var seedPreferences = preferences.edit().putString("homeScreen", choice.name());
            if (choice == MainActivity.HomeScreen.LAST_CHANNEL && failingOrigin == null)
                seedPreferences.putBoolean("plexMpvPlayback", true);
            if (establishedOutage) seedPreferences.putBoolean("livePlexPrefetch", false);
            require(seedPreferences.commit(), "Could not save startup preferences.");
            runOnMainSync(() -> {
                try {
                    startup.setBoolean(host, true);
                    if (choice == MainActivity.HomeScreen.LAST_CHANNEL) {
                        var direct = MainActivity.class.getDeclaredField("direct");
                        direct.setAccessible(true);
                        direct.set(host, guide);
                        String key = (String)scope.invoke(host);
                        preferences.edit().putString("lastTuned:" + key, station.optString("id"))
                            .putString("lastTunedName:" + key, station.optString("name")).apply();
                    }
                    host.connectDirect(guide);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            if (missingPlexMedia && failingOrigin != null) {
                verifyMissingPlexMedia(host, guide, player);
                return;
            }
            if (failingOrigin != null) {
                var health = MainActivity.class.getDeclaredField("endpointRecovery");
                var skips = MainActivity.class.getDeclaredField("consecutiveSkips");
                var channel = MainActivity.class.getDeclaredField("channelId");
                for (var field : new java.lang.reflect.Field[]{health, skips, channel}) field.setAccessible(true);
                final JSONObject expectedChannel;
                if (retryExhaustion) {
                    awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player active && active.isPlaying(),
                        "Live TV must be playing before the outage fixture begins.");
                    expectedChannel = guide.directory().optJSONObject(1);
                    require(expectedChannel != null, "The exhaustion fixture needs a second channel.");
                    setMediaFault(failingOrigin, "persistent-" + endpointStatus);
                    var tune = MainActivity.class.getDeclaredMethod("tuneChannel", JSONObject.class);
                    tune.setAccessible(true);
                    runOnMainSync(() -> {
                        try { tune.invoke(host, expectedChannel); }
                        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                    });
                } else expectedChannel = station;
                if (establishedOutage) {
                    awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player active &&
                        active.isPlaying() && active.isCurrentMediaItemSeekable(),
                        "Live TV did not establish a seekable stream before the outage.");
                    setMediaFault(failingOrigin, "persistent-" + endpointStatus);
                    runOnMainSync(() -> {
                        try {
                            var active = (androidx.media3.common.Player)player.get(host);
                            active.seekTo(Math.min(active.getDuration() - 1, active.getBufferedPosition() + 3_600_000));
                        } catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
                    });
                }
                boolean[] unhealthy = {false};
                for (int i = 0; i < (sessionTimeout ? 260 : 100) && !unhealthy[0]; i++) {
                    runOnMainSync(() -> {
                        try { unhealthy[0] = !((java.util.Map<?, ?>)health.get(host)).isEmpty(); }
                        catch (IllegalAccessException error) { throw new AssertionError(error); }
                    });
                    if (!unhealthy[0]) Thread.sleep(150);
                }
                require(unhealthy[0], "Injected failure did not trigger endpoint recovery.");
                Thread.sleep(6500);
                runOnMainSync(() -> {
                    try {
                        require(skips.getInt(host) == 0 && expectedChannel.optString("id").equals(channel.get(host)) &&
                            !((java.util.Map<?, ?>)health.get(host)).isEmpty(),
                            "Persistent HTTP " + endpointStatus + " changed channel, skipped programmes or left recovery.");
                    } catch (IllegalAccessException error) { throw new AssertionError(error); }
                });
                if (retryExhaustion) {
                    String key = guide.connection + ":" + failingOrigin;
                    var recoveryTask = MainActivity.class.getDeclaredField("recoveryTask");
                    recoveryTask.setAccessible(true);
                    long deadline = android.os.SystemClock.elapsedRealtime() + 150_000;
                    boolean[] exhausted = {false};
                    while (!exhausted[0] && android.os.SystemClock.elapsedRealtime() < deadline) {
                        runOnMainSync(() -> {
                            try {
                                var endpoint = (EndpointRecovery)((java.util.Map<?, ?>)health.get(host)).get(key);
                                exhausted[0] = endpoint != null && endpoint.exhausted() && recoveryTask.get(host) == null;
                            } catch (IllegalAccessException failure) { throw new AssertionError(failure); }
                        });
                        if (!exhausted[0]) Thread.sleep(500);
                    }
                    require(exhausted[0], "The full automatic retry budget did not terminate.");
                }
                setMediaFault(failingOrigin, "");
                if (manualTakeover || retryExhaustion) {
                    JSONObject alternate = retryExhaustion ? expectedChannel : guide.directory().optJSONObject(1);
                    require(alternate != null, "Manual takeover requires two channels.");
                    var tune = MainActivity.class.getDeclaredMethod("tuneChannel", JSONObject.class);
                    tune.setAccessible(true);
                    runOnMainSync(() -> {
                        try {
                            var states = (java.util.Map<?, ?>)health.get(host);
                            var cooldown = (EndpointRecovery)states.get(guide.connection + ":" + failingOrigin);
                            require(cooldown != null, "Expected a media cooldown before manual tune.");
                            cooldown.failed(android.os.SystemClock.elapsedRealtime(), 0, 0);
                            tune.invoke(host, alternate);
                        } catch (Exception failure) { throw new AssertionError(failure); }
                    });
                    awaitHandoffState(() -> alternate.optString("id").equals(channel.get(host)) &&
                        player.get(host) instanceof androidx.media3.common.Player active && active.isPlaying() &&
                        skips.getInt(host) == 0, "Manual channel tune stayed blocked by the previous cooldown.");
                }
            }
            boolean[] ready = {false};
            for (int attempt = 0; attempt < 180 && !ready[0]; attempt++) {
                runOnMainSync(() -> {
                    try {
                        ready[0] = switch (choice) {
                            case WHATS_ON -> whatsOn.get(host) instanceof android.app.Dialog page && page.isShowing();
                            case GUIDE -> guideScroll.get(host) instanceof android.view.View view && view.isShown();
                            case MEDIA_BROWSER -> host.getWindow().getDecorView().findViewWithTag("media.sidebar") != null;
                            case LAST_CHANNEL -> player.get(host) instanceof androidx.media3.common.Player active && active.isPlaying();
                        };
                    } catch (IllegalAccessException error) { throw new AssertionError(error); }
                });
                if (!ready[0]) Thread.sleep(180);
            }
            require(ready[0], "Wrong standalone startup destination for " + choice.name());
            if (interruptedRecovery) {
                var ranges = MainActivity.class.getDeclaredField("playingPlexRanges");
                ranges.setAccessible(true);
                awaitHandoffState(() -> ranges.getBoolean(host), "Truncated HTTP body did not recover using bounded Plex ranges.");
            }
        } finally {
            var restore = preferences.edit().putString("homeScreen", original);
            if (originalEngine instanceof Boolean enabled) restore.putBoolean("plexMpvPlayback", enabled);
            else restore.remove("plexMpvPlayback");
            if (originalPrefetch instanceof Boolean enabled) restore.putBoolean("livePlexPrefetch", enabled);
            else restore.remove("livePlexPrefetch");
            restore.apply();
            runOnMainSync(host::finish);
        }
    }

    private void verifyMissingPlexMedia(MainActivity host, DirectGuide guide,
            java.lang.reflect.Field player) throws Exception {
        var programme = MainActivity.class.getDeclaredField("playingProgramme");
        var channel = MainActivity.class.getDeclaredField("channelId");
        var health = MainActivity.class.getDeclaredField("endpointRecovery");
        var attempts = MainActivity.class.getDeclaredField("recoveryAttempts");
        for (var field : new java.lang.reflect.Field[]{programme, channel, health, attempts}) field.setAccessible(true);
        var tune = MainActivity.class.getDeclaredMethod("tuneChannel", JSONObject.class);
        tune.setAccessible(true);
        awaitHandoffState(() -> attempts.getInt(host) > 0, "The missing item did not trigger recovery.");
        JSONArray roster = guide.directory();
        JSONObject[] next = new JSONObject[2];
        for (int i = 0; i < roster.length(); i++) {
            JSONObject candidate = roster.getJSONObject(i);
            switch (candidate.optString("name")) {
                case "Second missing fixture movie" -> next[0] = candidate;
                case "Available fixture movie" -> next[1] = candidate;
            }
        }
        require(next[0] != null && next[1] != null, "The isolation fixture needs both additional channels.");
        runOnMainSync(() -> {
            try { tune.invoke(host, next[0]); }
            catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        });
        awaitHandoffState(() -> next[0].optString("id").equals(channel.get(host)) && attempts.getInt(host) > 0 &&
            programme.get(host) instanceof JSONObject item && "301".equals(item.optString("itemId")) &&
            ((java.util.Map<?, ?>)health.get(host)).isEmpty(),
            "A second missing item was not recovered independently.");
        JSONObject alternate = next[1];
        runOnMainSync(() -> {
            try { tune.invoke(host, alternate); }
            catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        });
        awaitHandoffState(() -> alternate.optString("id").equals(channel.get(host)) &&
            player.get(host) instanceof androidx.media3.common.Player active && active.isPlaying() &&
            programme.get(host) instanceof JSONObject item && "302".equals(item.optString("itemId")) &&
            ((java.util.Map<?, ?>)health.get(host)).isEmpty(),
            "A missing Plex item prevented playback on an unaffected channel.");
    }

    private void verifyMpvFallback() throws Exception {
        var context = getTargetContext();
        String id = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://10.0.2.2:" + fixturePort, "mpv fixture",
            "fixture-browser", "mpv-fixture", "fixture-plex-server", true);
        var guide = new DirectGuide(context, id, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity) startActivitySync(intent);
        var preferences = host.getPreferences(Context.MODE_PRIVATE);
        Object original = preferences.getAll().get("plexMpvPlayback");
        preferences.edit().putBoolean("plexMpvPlayback", true).apply();
        var source = MainActivity.class.getDeclaredField("direct");
        var base = MainActivity.class.getDeclaredField("base");
        var mpv = MainActivity.class.getDeclaredField("mpvPlayer");
        var player = MainActivity.class.getDeclaredField("player");
        var programme = MainActivity.class.getDeclaredField("playingProgramme");
        var failure = MpvComparison.class.getDeclaredMethod("fail", String.class);
        for (var field : List.of(source, base, mpv, player, programme)) field.setAccessible(true);
        failure.setAccessible(true);
        try (var cache = guide.cache) {
            guide.refresh(provider.libraries(), new DirectSchedule.Settings());
            String itemId = mpvNativeOnly ? "200" : "300";
            JSONObject item = guide.browserProgramme(itemId);
            var error = new java.util.concurrent.atomic.AtomicReference<Exception>();
            runOnMainSync(() -> {
                try {
                    source.set(host, guide);
                    base.set(host, provider.origin);
                    host.playBrowserMedia(guide, item, true, () -> {});
                } catch (Exception problem) { error.set(problem); }
            });
            if (error.get() != null) throw error.get();
            if (mpvNativeOnly) verifyNativeMpvControls(host, mpv);
            awaitHandoffState(() -> {
                // The emulator may fail on its own before the injection is delivered.
                if (mpv.get(host) instanceof MpvComparison view) {
                    failure.invoke(view, "Fixture mpv playback failure");
                    return true;
                }
                return player.get(host) != null;
            }, "The experimental mpv route did not open.");
            awaitHandoffState(() -> mpv.get(host) == null &&
                player.get(host) instanceof androidx.media3.common.Player engine &&
                engine.isPlaying() && engine.getCurrentPosition() >= (mpvNativeOnly ? 14_000 : 500) &&
                programme.get(host) instanceof JSONObject playing && itemId.equals(playing.optString("itemId")),
                "Media3 did not resume the original title after mpv failure.");
        } finally {
            if (original instanceof Boolean enabled) preferences.edit().putBoolean("plexMpvPlayback", enabled).apply();
            else preferences.edit().remove("plexMpvPlayback").apply();
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + id + ".sqlite");
        }
    }

    private void verifyNativeMpvControls(MainActivity host, java.lang.reflect.Field mpv) throws Exception {
        var dialog = MainActivity.class.getDeclaredField("mpvDialog");
        dialog.setAccessible(true);
        awaitHandoffState(() -> {
            if (!(mpv.get(host) instanceof MpvComparison view) || view.fallbackPosition() < 1100 ||
                    !(dialog.get(host) instanceof android.app.Dialog popup)) return false;
            android.view.View skip = findLabel(popup.getWindow().getDecorView(), "Skip Intro");
            return skip != null && skip.isShown();
        }, "Native libmpv did not advance into the intro window.");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_DOWN);
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER);
        awaitHandoffState(() -> mpv.get(host) instanceof MpvComparison view && view.fallbackPosition() >= 5000,
            "Native libmpv did not seek to the intro end.");
        var active = (MpvComparison)mpv.get(host);
        runOnMainSync(() -> active.seekTo(15_000));
        awaitHandoffState(() -> active.fallbackPosition() >= 15_000, "Native libmpv did not seek forward.");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
        Thread.sleep(800);
        long paused = active.fallbackPosition();
        Thread.sleep(1100);
        require(active.fallbackPosition() <= paused + 250, "Native libmpv did not stay paused.");
        var scrubStart = new long[1];
        int left = android.view.KeyEvent.KEYCODE_DPAD_LEFT;
        runOnMainSync(() -> {
            active.requestFocus();
            long at = android.os.SystemClock.uptimeMillis();
            scrubStart[0] = at;
            active.dispatchKeyEvent(new android.view.KeyEvent(at, at, android.view.KeyEvent.ACTION_DOWN, left, 0));
            active.dispatchKeyEvent(new android.view.KeyEvent(at, at + 500, android.view.KeyEvent.ACTION_DOWN, left, 1));
        });
        Thread.sleep(700);
        require(Math.abs(active.fallbackPosition() - paused) <= 250, "Native scrubbing sought before release.");
        runOnMainSync(() -> active.dispatchKeyEvent(new android.view.KeyEvent(scrubStart[0],
            android.os.SystemClock.uptimeMillis(), android.view.KeyEvent.ACTION_UP, left, 0)));
        awaitHandoffState(() -> active.fallbackPosition() < 700, "Native libmpv did not commit the held seek.");
        runOnMainSync(() -> active.seekTo(paused));
        awaitHandoffState(() -> active.fallbackPosition() >= paused - 250, "Native fixture could not restore its position.");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
        awaitHandoffState(() -> active.fallbackPosition() >= paused + 700, "Native libmpv did not resume.");
    }
    private void verifyAudioPlaybackFixture(boolean automatic) throws Exception {
        verifyAudioPlaybackFixture(automatic, BuildConfig.FFMPEG_AUDIO);
    }

    private void verifyAudioPlaybackFixture(boolean automatic, boolean localDecode) throws Exception {
        var context = getTargetContext();
        var id = UUID.randomUUID().toString();
        var provider = new DirectProvider("plex", "http://" + fixtureHost + ":" + fixturePort, "Audio fixture",
            "0000000000000000000000000000005a", "audio-hls-fixture", "fixture-plex-server", true);
        var guide = new DirectGuide(context, id, provider);
        var intent = new android.content.Intent(context, MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        var options = host.getPreferences(Context.MODE_PRIVATE);
        var restore = options.getAll().get("browserAudioOnly");
        var restorePrefetch = options.getAll().get("browserPlexPrefetch");
        var restoreLocal = options.getAll().get("browserFfmpegAudio");
        options.edit().putBoolean("browserFfmpegAudio", localDecode).apply();
        options.edit().putBoolean("browserAudioOnly", automatic).putBoolean("browserPlexPrefetch", !automatic).apply();
        var source = MainActivity.class.getDeclaredField("direct");
        var base = MainActivity.class.getDeclaredField("base");
        var player = MainActivity.class.getDeclaredField("player");
        var transcoding = MainActivity.class.getDeclaredField("playingAudioOnly");
        var output = MainActivity.class.getDeclaredField("playingAudioDecision");
        var fallback = MainActivity.class.getDeclaredField("browserStandardFallback");
        var revision = MainActivity.class.getDeclaredField("tuneRevision");
        for (var field : new java.lang.reflect.Field[]{source, base, player, transcoding, output, revision, fallback})
            field.setAccessible(true);
        var negotiate = MainActivity.class.getDeclaredMethod("requestAudioOnly", androidx.media3.common.Format.class, long.class);
        negotiate.setAccessible(true);
        try (var cache = guide.cache) {
            guide.refresh(provider.libraries(), new DirectSchedule.Settings());
            JSONObject item = guide.browserProgramme("300");
            if (!automatic) setMediaFault(provider.origin, "503");
            var setupError = new java.util.concurrent.atomic.AtomicReference<Throwable>();
            runOnMainSync(() -> {
                try {
                    source.set(host, guide);
                    base.set(host, provider.origin);
                    host.playBrowserMedia(guide, item, true, () -> {});
                } catch (Exception error) { setupError.set(error); }
            });
            if (setupError.get() != null) throw new AssertionError(setupError.get());
            if (automatic && localDecode) {
                String expected = "truehd".equals(nativeFixtureCodec) ? "audio/true-hd" : "audio/vnd.dts";
                awaitHandoffState(() -> {
                    if (!(player.get(host) instanceof androidx.media3.exoplayer.ExoPlayer media) ||
                        !media.isPlaying() || media.getCurrentPosition() < 600 || media.getAudioFormat() == null) return false;
                    var audio = media.getAudioFormat();
                    require(expected.equals(audio.sampleMimeType) && audio.channelCount == 6 &&
                        ("eng".equals(audio.language) || "en".equals(audio.language)) && !transcoding.getBoolean(host),
                        "The preferred six-channel source audio must play locally.");
                    media.seekTo(6000);
                    return true;
                }, "Local FFmpeg audio did not start.");
                awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player active &&
                    active.isPlaying() && active.getCurrentPosition() >= 6000, "Local FFmpeg audio did not seek.");
                var events = new java.util.concurrent.CompletableFuture<String>();
                DiagnosticStore.open(context, options).read(events::complete);
                require(events.get(8, java.util.concurrent.TimeUnit.SECONDS).toLowerCase(java.util.Locale.ROOT)
                    .matches("(?s).*audio decoder initialized[^\n]*decoder=ffmpeg.*"), "No FFmpeg decoder initialisation was recorded.");
                return;
            }
            if (!automatic) {
                awaitHandoffState(() -> {
                    if (!(player.get(host) instanceof androidx.media3.common.Player media) ||
                            !media.isPlaying() || media.getCurrentPosition() < 600) return false;
                    for (var group : media.getCurrentTracks().getGroups()) {
                        if (group.getType() != androidx.media3.common.C.TRACK_TYPE_AUDIO) continue;
                        for (int index = 0; index < group.length; index++) {
                            var format = group.getTrackFormat(index);
                            if (!"audio/vnd.dts".equals(format.sampleMimeType)) continue;
                            require(fallback.getBoolean(host), "Range HTTP 503 must switch this session to standard HTTP.");
                            require((boolean)negotiate.invoke(host, format, revision.getLong(host)), "Manual audio-only request failed.");
                            return true;
                        }
                    }
                    return false;
                }, "No original DTS track available to select manually.");
            }
            awaitHandoffState(() -> {
                if (!(player.get(host) instanceof androidx.media3.exoplayer.ExoPlayer media) ||
                        !transcoding.getBoolean(host) || !media.isPlaying() || media.getAudioFormat() == null) return false;
                var decision = (DirectProvider.AudioOnlyDecision)output.get(host);
                require(decision != null && decision.videoCodec().equals("h264") &&
                    decision.originalAudio().language().equals("eng") &&
                    "audio/mp4a-latm".equals(media.getAudioFormat().sampleMimeType),
                    "Audio-only stream must play AAC while retaining the original H.264 and English track.");
                if (!automatic) require(media.getCurrentPosition() >= 500, "Manual switch lost playback position.");
                media.seekTo(6000);
                return true;
            }, (automatic ? "Automatic" : "Manual") + " audio-only HLS did not play.");
            awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player media &&
                media.isPlaying() && media.getCurrentPosition() >= 6000, "Audio-only stream did not seek forward.");
            runOnMainSync(() -> {
                try { ((androidx.media3.common.Player)player.get(host)).seekTo(2500); }
                catch (IllegalAccessException error) { setupError.set(error); }
            });
            if (setupError.get() != null) throw new AssertionError(setupError.get());
            awaitHandoffState(() -> player.get(host) instanceof androidx.media3.common.Player media &&
                media.isPlaying() && media.getCurrentPosition() >= 2500 && media.getCurrentPosition() < 6000,
                "Audio-only stream did not seek backward.");
            guide.request("POST", "/session/keepalive", DirectProvider.json("positionMs", 2500));
            require(fixtureEvents(provider.origin).toString().contains("plex-transcode-ping"),
                "Tracked Plex audio transcodes must receive session keepalives.");
        } finally {
            if (restoreLocal instanceof Boolean saved) options.edit().putBoolean("browserFfmpegAudio", saved).apply();
            else options.edit().remove("browserFfmpegAudio").apply();
            if (restore instanceof Boolean saved) options.edit().putBoolean("browserAudioOnly", saved).apply();
            else options.edit().remove("browserAudioOnly").apply();
            if (restorePrefetch instanceof Boolean saved) options.edit().putBoolean("browserPlexPrefetch", saved).apply();
            else options.edit().remove("browserPlexPrefetch").apply();
            runOnMainSync(host::finish);
            context.deleteDatabase("jellycast-direct-" + id + ".sqlite");
        }
    }

    private JSONArray fixtureEvents(String origin) throws Exception {
        var connection = (java.net.HttpURLConnection)new java.net.URL(origin + "/events").openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(4000);
        try (var input = connection.getInputStream()) {
            return new JSONArray(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        } finally { connection.disconnect(); }
    }

    private void verifyAudioOnly() throws Exception {
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        String user = "0000000000000000000000000000005a";
        var englishDts = new DirectProvider.AudioSelection("eng", "audio/vnd.dts", 6);
        for (String kind : new String[]{"plex", "jellyfin"}) {
            boolean plex = kind.equals("plex");
            DirectProvider provider = new DirectProvider(kind, origin, "Fixture", user, "audio-only-fixture",
                plex ? "fixture-plex-server" : "fixture-jellyfin-viewer-token", true);
            String playable = plex ? "300" : "0000000000000000000000000000012c";
            String forcedVideo = plex ? "301" : "0000000000000000000000000000012d";
            require(provider.browserPlaybackMarkers(playable).equals(List.of(
                new DirectProvider.PlaybackMarker("intro", 1000, 5000),
                new DirectProvider.PlaybackMarker("credits", 20000, 25000))),
                kind + " must normalise server markers and discard reversed ranges.");
            require(provider.browserPlaybackChapters(playable).equals(List.of(
                new DirectProvider.PlaybackChapter("Opening", 0),
                new DirectProvider.PlaybackChapter("Second", 10000))),
                kind + " must normalise and order chapter timestamps.");
            if (plex) require(provider.browserFileInformation(playable).contains("Codec: dca"),
                "Source file information must include the server-reported audio codec.");
            DirectProvider.Playback play = provider.playAudioOnly(playable, englishDts);
            require(play.conversion && !play.session.isEmpty(), kind + " audio conversion session expected.");
            require(play.audioOnlyDecision != null && play.audioOnlyDecision.videoCodec().equals("h264") &&
                play.audioOnlyDecision.originalAudio().equals(englishDts) && play.audioOnlyDecision.audioCodec().equals("aac"),
                kind + " must preserve diagnostic evidence for the copied video and selected audio.");
            require(play.path.contains(plex ? "audioStreamID=11" : "AudioStreamIndex=1"),
                kind + " must keep the selected English track.");
            if (plex) for (PlaybackPreset preset : PlaybackPreset.values()) {
                DirectProvider.Playback quality = provider.play(playable, true, preset.id);
                require(quality.path.contains("videoResolution=" + preset.width + "x" + preset.height) &&
                    quality.path.contains("maxVideoBitrate=" + preset.kbps), "Wrong Plex resolution or bitrate preset.");
            }
            try {
                provider.playAudioOnly(forcedVideo, englishDts);
                throw new AssertionError(kind + " must reject video conversion in audio-only mode.");
            } catch (DirectProvider.AudioOnlyUnavailable expected) { }
        }
    }

    private void verifyContinueWatchingProviders() throws Exception {
        String origin = "http://" + fixtureHost + ":" + fixturePort;
        String user = "0000000000000000000000000000005a";
        DirectProvider plex = new DirectProvider("plex", origin, "Fixture", user, "watching-fixture",
            "fixture-plex-server", true);
        DirectProvider jellyfin = new DirectProvider("jellyfin", origin, "Fixture", user, "watching-fixture",
            "fixture-jellyfin-viewer-token", true);
        JSONObject nathan = DirectProvider.json("name", "Nathan Fielder", "id", "501", "tagKey", "000000000000000000000501");
        JSONObject credits = plex.browserPerson(nathan);
        require(credits.getJSONArray("shows").getJSONObject(0).optString("title").equals("The Rehearsal"),
            "Plex person endpoint credits must work without embedded Role tags.");
        JSONObject bio = plex.browserPersonBiography(nathan, "");
        require(bio.optString("birthplace").equals("Vancouver, British Columbia, Canada") &&
            !bio.optString("biography").isEmpty(), "Nathan Fielder fixture biography and birthplace are missing.");
        JSONArray plexItems = plex.plexHomeRows().getJSONObject(0).getJSONArray("items");
        List<JSONObject> jellyfinItems = jellyfin.jellyfinContinueWatching(jellyfin.jellyfinBrowserResume());
        require(plexItems.length() == 2 && jellyfinItems.size() == 2, "Each series must occur once.");
        require(plexItems.getJSONObject(0).optLong("resumeMs") == 45000 &&
            jellyfinItems.get(0).optLong("resumeMs") == 45000, "Resume should take priority for the same series.");
        require(plexItems.getJSONObject(1).optLong("resumeMs") == 0 &&
            jellyfinItems.get(1).optLong("resumeMs") == 0, "The next episode must start at the beginning.");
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
                    (channel, entry, callback) -> {}, () -> {}, Map.of("Fixture shortcut", () -> {}), () -> {});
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
                    var overlay = (android.view.View)mini.get(host);
                    outcome[0] = overlay != null;
                    require(overlay != null && overlay.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams bounds &&
                        bounds.width == android.view.ViewGroup.LayoutParams.MATCH_PARENT &&
                        bounds.leftMargin == 0 && bounds.rightMargin == 0 &&
                        overlay.getBackground() instanceof android.graphics.drawable.GradientDrawable background &&
                        background.getCornerRadius() == 0f, "The mini guide must have full-width square edges.");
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
        String origin = "http://" + fixtureHost + ":" + fixturePort;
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
            verifyBrowserProviderActions(guide.provider);
            if (guide.provider.plex()) verifyArtworkRevision(guide.provider);
            verifyMediaBrowser(guide);
            verifyGuideDoesNotReportViewing(guide);
            verifyLiveFailureAdvances(guide);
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

    private void verifyArtworkRevision(DirectProvider provider) throws Exception {
        require(provider.browserThumbnail("99999", "99999", false, false) != null &&
            provider.browserThumbnail("99999", "99999", false, false) != null,
            "Revised Plex poster failed to load.");
        java.util.Set<String> revisions = new java.util.HashSet<>();
        try (var stream = new java.net.URL(provider.origin + "/events").openStream();
             var input = new java.io.BufferedReader(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8))) {
            JSONArray events = new JSONArray(input.readLine());
            for (int index = 0; index < events.length(); index++) {
                String event = events.optString(index);
                if (event.startsWith("poster-revision:")) revisions.add(event);
            }
        }
        require(revisions.size() >= 2, "Plex artwork requests did not follow updated thumb references.");
    }

    private android.widget.TextView awaitFeaturedControl(MainActivity host) throws InterruptedException {
        android.widget.TextView[] play = {null};
        for (int i = 0; i < 70; i++) {
            runOnMainSync(() -> {
                var hero = host.getWindow().getDecorView().findViewWithTag("media.hero");
                if (hero == null) return;
                var control = findLabel(hero, "Play");
                if (control instanceof android.widget.TextView action && action.isEnabled()) play[0] = action;
            });
            if (play[0] != null) return play[0];
            Thread.sleep(125);
        }
        throw new AssertionError("Featured Play action did not become available.");
    }

    private void verifyFeaturedLibrary(MainActivity host, java.lang.reflect.Field player, boolean activate, boolean television) throws Exception {
        var play = awaitFeaturedControl(host);
        String[] first = {null};
        runOnMainSync(() -> first[0] = host.getWindow().getDecorView()
            .findViewWithTag("media.hero").getContentDescription().toString());
        runOnMainSync(() -> findLabel(host.getWindow().getDecorView().findViewWithTag("media.library.tabs"), "Recommended").requestFocus());
        require(awaitFeaturedChange(host, first[0], 100), "The featured shelf did not rotate automatically.");
        runOnMainSync(() -> {
            var root = host.getWindow().getDecorView();
            var hero = root.findViewWithTag("media.hero");
            var tabs = root.findViewWithTag("media.library.tabs");
            var recommended = (android.widget.TextView)findLabel(tabs, "Recommended");
            recommended.requestFocus();
            int focused = recommended.getCurrentTextColor();
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
            require(hero.hasFocus(), "Down from the library tabs did not enter featured content.");
            int gold = TvTheme.current().light() ? 0xff76591f : TvTheme.Preset.ORIGINAL.accent;
            require(play.getCurrentTextColor() == gold, "Play was not highlighted when the hero received focus.");
            require(recommended.getCurrentTextColor() != focused, "The unfocused Recommended tab kept the focus colour.");
            require(findLabel(hero, "More Options") == null, "Library hero still has More Options.");
            android.view.View backdrop = root.findViewWithTag("media.hero.background");
            android.graphics.Rect art = new android.graphics.Rect();
            android.graphics.Rect shelf = new android.graphics.Rect();
            require(backdrop != null && backdrop.getGlobalVisibleRect(art) &&
                root.findViewWithTag("media.carousel").getGlobalVisibleRect(shelf) && art.bottom > shelf.top,
                "Library art does not reach behind the first shelf.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
            require(host.getCurrentFocus() == play, "Featured Play did not receive focus.");
            first[0] = hero.getContentDescription().toString();
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
        });
        require(awaitFeaturedChange(host, first[0], 60), "Right did not advance the featured title.");
        runOnMainSync(() -> {
            require(host.getCurrentFocus() == play, "Moving right changed Play focus.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
        });
        for (int attempt = 0; attempt < 80; attempt++) {
            String[] visible = {""};
            runOnMainSync(() -> visible[0] = host.getWindow().getDecorView()
                .findViewWithTag("media.hero").getContentDescription().toString());
            if (first[0].equals(visible[0])) break;
            require(attempt < 79, "Left from Play did not restore the previous title.");
            Thread.sleep(125);
        }
        runOnMainSync(() -> {
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
            var tabs = host.getWindow().getDecorView().findViewWithTag("media.library.tabs");
            require(tabs.hasFocus(), "Up from Play did not reach library tabs.");
            play.requestFocus();
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
            require(host.getWindow().getDecorView().findViewWithTag("media.carousel").hasFocus(),
                "Down from Play did not reach the first shelf.");
            play.requestFocus();
            if (activate) play.performClick();
        });
        if (!activate) return;
        if (television) {
            awaitLabel(host, "Episodes");
            boolean[] edge = {false};
            for (int attempt = 0; attempt < 40 && !edge[0]; attempt++) {
                runOnMainSync(() -> {
                    var root = host.getWindow().getDecorView();
                    var backdrop = root.findViewWithTag("media.hero.background");
                    android.graphics.Rect art = new android.graphics.Rect(), viewport = new android.graphics.Rect();
                    edge[0] = backdrop != null && backdrop.getGlobalVisibleRect(art) &&
                        root.getGlobalVisibleRect(viewport) && art.top == viewport.top && art.right == viewport.right;
                });
                if (!edge[0]) Thread.sleep(125);
            }
            require(edge[0], "TV details artwork did not reach the top-right edge.");
            runOnMainSync(() -> {
                try { require(player.get(host) == null, "Featured TV Play started an episode."); }
                catch (IllegalAccessException unavailable) { throw new AssertionError(unavailable); }
                host.onBackPressed();
            });
            awaitFeaturedControl(host);
            return;
        }
        boolean[] playing = {false};
        for (int i = 0; i < 120 && !playing[0]; i++) {
            runOnMainSync(() -> {
                try {
                    var active = (androidx.media3.common.Player)player.get(host);
                    playing[0] = active != null && active.isPlaying();
                } catch (IllegalAccessException unavailable) { throw new AssertionError(unavailable); }
            });
            if (!playing[0]) Thread.sleep(200);
        }
        require(playing[0], "Featured title did not start playback.");
        runOnMainSync(() -> {
            host.onBackPressed();
            try { if (player.get(host) != null) host.onBackPressed(); }
            catch (IllegalAccessException unavailable) { throw new AssertionError(unavailable); }
        });
        awaitFeaturedControl(host);
    }

    private boolean awaitFeaturedChange(MainActivity host, String initial, int attempts) throws InterruptedException {
        boolean[] changed = {false};
        for (int i = 0; i < attempts && !changed[0]; i++) {
            runOnMainSync(() -> {
                var hero = host.getWindow().getDecorView().findViewWithTag("media.hero");
                changed[0] = !initial.contentEquals(hero.getContentDescription());
            });
            if (!changed[0]) Thread.sleep(100);
        }
        return changed[0];
    }

    private void verifyBrowserProviderActions(DirectProvider provider) throws Exception {
        String id = provider.plex() ? "300" : String.format(java.util.Locale.ROOT, "%032x", 300);
        var actions = provider.browserActions(id);
        require(actions.audio().length() > 0 && actions.subtitles().length() > 0,
            "Media Browser actions could not read audio and subtitle stream metadata.");
        require(actions.trailers().length() == 1 && actions.trailers().getJSONObject(0).optBoolean("browserTrailer"),
            "Media Browser actions could not resolve the available trailer.");
        if (provider.plex()) provider.addBrowserPlaylistItem("96", id);
    }

    private android.view.View libraryCard(MainActivity host, String name) {
        var matches = new ArrayList<android.view.View>();
        host.getWindow().getDecorView().findViewsWithText(matches, name, android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return matches.stream().filter(view -> view.isClickable() && name.contentEquals(view.getContentDescription()))
            .findFirst().orElseThrow();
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
            verifyBrowserSettings(host);
            if (guide.provider.plex()) capture("library-home");
            verifyContinueWatchingOffset(host, player, guide.provider.plex());
            pressLabel(host, "Library");
            awaitLabel(host, "Connected libraries");
            runOnMainSync(() -> {
                var root = host.getWindow().getDecorView();
                var tile = libraryCard(host, "Films");
                android.graphics.Rect visible = new android.graphics.Rect();
                require(tile != null && tile.getGlobalVisibleRect(visible) && visible.height() == tile.getHeight(),
                    "A connected library tile was clipped vertically.");
                var heading = findLabel(root, "Libraries");
                require(heading == null || "media.hero.title".equals(heading.getTag()), "A redundant Libraries heading remains.");
            });
            runOnMainSync(() -> libraryCard(host, "Films").performClick());
            awaitLabel(host, guide.provider.plex() ? "Recently Released Movies" : "Recently Added");
            verifyFeaturedLibrary(host, player, !longCarousel, false);
            runOnMainSync(() -> {
                var root = host.getWindow().getDecorView();
                var counters = new ArrayList<android.view.View>();
                root.findViewsWithText(counters, " / 10", android.view.View.FIND_VIEWS_WITH_TEXT);
                require(!counters.isEmpty(), "The Films hero did not expose ten features.");
            });
            if (guide.provider.plex() && longCarousel) verifyFilmCatalogue(host);
            verifyLibraryTiles(host);
            runOnMainSync(host::onBackPressed);
            awaitLabel(host, "Connected libraries");
            runOnMainSync(() -> {
                var films = libraryCard(host, "Films");
                var television = libraryCard(host, "TV Programmes");
                require(films.getParent() == television.getParent(), "Libraries should use one carousel.");
                films.requestFocus();
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                if (host.getCurrentFocus() != television) {
                    films.requestFocus();
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
                }
                require(host.getCurrentFocus() == television, "Could not navigate between library cards.");
                var strip = (android.view.ViewGroup)television.getParent();
                int original = strip.indexOfChild(television), target = strip.indexOfChild(films);
                int forward = target > original ? android.view.KeyEvent.KEYCODE_DPAD_RIGHT : android.view.KeyEvent.KEYCODE_DPAD_LEFT;
                int reverse = target > original ? android.view.KeyEvent.KEYCODE_DPAD_LEFT : android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
                require(television.performLongClick(), "Long Select did not enter library reorder mode.");
                sendDirectionalKey(host, forward);
                require(strip.indexOfChild(television) == target && host.getCurrentFocus() == television,
                    "Library ordering did not move the focused card.");
                require(television.performClick(), "Could not save reordered libraries.");
                var preferences = host.getSharedPreferences("media-browser-library-order", android.content.Context.MODE_PRIVATE);
                String key = guide.provider.kind + ":" + guide.provider.origin + ":" + guide.provider.user;
                require(preferences.getString(key, "").startsWith("["), "Library order was not saved.");
                television.performLongClick();
                sendDirectionalKey(host, reverse);
                television.performClick();
            });
            runOnMainSync(() -> libraryCard(host, "TV Programmes").performClick());
            awaitLabel(host, guide.provider.plex() ? "Recently Added TV" : "Recently Added");
            verifyFeaturedLibrary(host, player, !longCarousel, true);
            if (guide.provider.plex()) {
                awaitFeaturedControl(host);
                runOnMainSync(() -> {
                    require(host.getCurrentFocus() == host.getWindow().getDecorView().findViewWithTag("media.hero"),
                        "Library should initially focus the featured hero.");
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                    require(host.getCurrentFocus() != host.getWindow().getDecorView().findViewWithTag("media.hero"),
                        "Down did not move from the featured hero to the first shelf.");
                    sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                });
                awaitLabel(host, "Recommended TV");
                Thread.sleep(3900);
                runOnMainSync(() -> {
                    var root = host.getWindow().getDecorView();
                    var meta = (android.widget.TextView)root.findViewWithTag("media.hero.meta");
                    var play = findLabel(root.findViewWithTag("media.hero"), "Play");
                    require(meta.getText().toString().contains("Recommended TV") && (play == null || !play.isShown()),
                        "Trending content replaced the lower shelf's focused details.");
                });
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
            verifyAlphabetRail(host, "C");
            pressCatalogueItem(host, "Comedy series 1");
            awaitLabel(host, "Episode 1");
            awaitLabel(host, "Cast");
            runOnMainSync(() -> {
                android.view.View root = host.getWindow().getDecorView();
                require(findLabel(root, "Show") == null, "Obsolete Show tab remains.");
                require(host.getCurrentFocus() instanceof android.widget.TextView play && play.getText().toString().contains("Play Episode"),
                    "Opening a series did not start on the Play action.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                android.view.View episode = host.getCurrentFocus();
                require(episode.getContentDescription().toString().contains("S01 E01"), "The next episode did not receive focus.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                require(host.getCurrentFocus() instanceof android.widget.TextView button &&
                    button.getText().toString().contains("Play Episode"), "Up did not focus the primary episode action.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require(host.getCurrentFocus() == episode, "Down did not return to the episode.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require(host.getCurrentFocus().getContentDescription().toString().startsWith("Season 1"),
                    "Down did not move from Episodes to Seasons.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                require(host.getCurrentFocus() == episode, "Up did not restore episode focus.");
            });
            runOnMainSync(() -> {
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                var primary = host.getCurrentFocus();
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
                require(host.getCurrentFocus().getParent() ==
                    host.getWindow().getDecorView().findViewWithTag("media.sidebar"), "Left from Play did not enter the sidebar.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                require(host.getCurrentFocus() == primary, "Right from the sidebar did not restore Play.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                require(host.getCurrentFocus() != primary && host.getCurrentFocus().getParent() == primary.getParent(),
                    "Right did not move within the episode actions.");
                var actions = (android.view.ViewGroup) primary.getParent();
                for (int i = 0; i < actions.getChildCount(); i++) sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                require(host.getCurrentFocus() instanceof android.widget.TextView more &&
                    more.getText().toString().contains("More Options"), "More Options could not be reached with Right.");
            });
            Thread.sleep(350);
            runOnMainSync(() -> {
                require(host.browserScrollPosition() == 0, "Returning to playback actions did not reveal the full hero.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
                require(host.getCurrentFocus().getContentDescription().toString().startsWith("Season 2"),
                    "Right did not move between season posters.");
                host.getCurrentFocus().performClick();
            });
            awaitLabel(host, "Episode 3");
            runOnMainSync(() -> {
                android.widget.TextView meta = host.getWindow().getDecorView().findViewWithTag("media.hero.meta");
                require(meta.getText().toString().contains("S02 E01"), "Season change did not replace the episode hero.");
            });
            pressLabel(host, "Season 1");
            awaitLabel(host, "Episode 1");
            if (guide.provider.plex()) capture("library-season");
            runOnMainSync(() -> {
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
                var episodeCard = host.getCurrentFocus();
                require(episodeCard.getContentDescription().toString().contains("S01 E01"), "Episode card did not receive focus.");
                episodeCard.performClick();
            });
            boolean[] playing = {false};
            for (int attempt = 0; attempt < 75 && !playing[0]; attempt++) {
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
            awaitLabel(host, "Episode 1");
            awaitLabel(host, "Fixture Actor · Lead");
            runOnMainSync(() -> {
                android.view.View actor = findLabel(host.getWindow().getDecorView(), "Fixture Actor · Lead");
                actor.requestFocus();
                require(actor.getBackground() == null && actor.getTag() instanceof android.view.View portrait &&
                    portrait.getForeground() != null, "Cast focus did not outline only the portrait.");
                actor.performClick();
            });
            awaitLabel(host, "Movies");
            awaitLabel(host, "TV Series");
            awaitLabel(host, "Actor · Director");
            if (!guide.provider.plex()) awaitLabel(host, "Biography from the fixture media server.");
            if (guide.provider.plex()) capture("library-person");
            runOnMainSync(() -> {
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require("Action film 1".contentEquals(host.getCurrentFocus().getContentDescription()),
                    "Down did not focus the person’s movie credits.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require("Comedy series 1".contentEquals(host.getCurrentFocus().getContentDescription()),
                    "Down did not focus the person’s television credits.");
            });
            pressLabel(host, "Action film 1");
            awaitLabel(host, "▶  Play Movie");
            awaitLabel(host, "Action film 2");
            awaitLabel(host, "Directed by Fixture Director");
            awaitLabel(host, "Crew");
            if (guide.provider.plex()) {
                awaitLabel(host, "IMDb 8.2/10");
                awaitLabel(host, "Rotten Tomatoes critics 93%");
                awaitLabel(host, "Rotten Tomatoes audience 88%");
                capture("library-movie");
                if (largeCrew) verifyLargeCrew(host);
            }
            runOnMainSync(() -> {
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require("Fixture Actor · Lead".contentEquals(host.getCurrentFocus().getContentDescription()),
                    "Down did not focus the movie’s cast.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require("Fixture Director · Director".contentEquals(host.getCurrentFocus().getContentDescription()),
                    "Down did not move from Cast to Crew.");
                sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                require("Action film 2".contentEquals(host.getCurrentFocus().getContentDescription()),
                    "Down did not focus similar movies.");
            });
            pressLabel(host, "▶  Play Movie");
            boolean[] moviePlaying = {false};
            for (int attempt = 0; attempt < 75 && !moviePlaying[0]; attempt++) {
                runOnMainSync(() -> {
                    try {
                        androidx.media3.common.Player current = (androidx.media3.common.Player)player.get(host);
                        moviePlaying[0] = current != null && current.isPlaying();
                    } catch (Exception error) { failure[0] = error; }
                });
                if (failure[0] != null) throw failure[0];
                if (!moviePlaying[0]) Thread.sleep(200);
            }
            require(moviePlaying[0], "Media Browser movie did not start playing.");
            runOnMainSync(() -> {
                host.onBackPressed();
                try { if (player.get(host) != null) host.onBackPressed(); }
                catch (Exception error) { failure[0] = error; }
            });
            if (failure[0] != null) throw failure[0];
            awaitLabel(host, "Similar Movies");
            runOnMainSync(host::onBackPressed);
            awaitLabel(host, "TV Series");
            runOnMainSync(host::onBackPressed);
            awaitLabel(host, "Cast");
            waitForIdleSync();
            runOnMainSync(() -> require(host.getCurrentFocus() != null &&
                "Fixture Actor · Lead".contentEquals(host.getCurrentFocus().getContentDescription()),
                "Back did not restore the cast tile."));
            runOnMainSync(host::onBackPressed);
            awaitLabel(host, "Comedy series 1");
            awaitBrowserSessionReports(guide.provider);
        } finally { runOnMainSync(host::finish); }
    }

    private void verifyLibraryTiles(MainActivity host) throws Exception {
        for (String tab : new String[]{"Categories", "Playlists"}) {
            pressLabel(host, tab);
            android.widget.GridView[] ready = {null};
            for (int i = 0; i < 45 && ready[0] == null; i++) {
                runOnMainSync(() -> {
                    android.widget.GridView grid = host.getWindow().getDecorView().findViewWithTag("media.library.tiles");
                    if (grid != null && grid.getCount() > 0 && grid.getChildCount() > 0) ready[0] = grid;
                });
                if (ready[0] == null) Thread.sleep(130);
            }
            require(ready[0] != null, tab + " did not show a graphical grid.");
            runOnMainSync(() -> {
                var grid = ready[0];
                require(grid.performItemClick(grid.getChildAt(0), 0, 0), "Could not open " + tab + " tile.");
            });
            awaitLabel(host, "Action film 1");
            runOnMainSync(host::onBackPressed);
            runOnMainSync(host::onBackPressed);
            awaitFeaturedControl(host);
        }
    }

    private void verifyAlphabetRail(MainActivity host, String initial) throws Exception {
        awaitLabel(host, "Jump to " + initial);
        runOnMainSync(() -> {
            var root = host.getWindow().getDecorView();
            var rail = root.findViewWithTag("media.alphabet");
            var grid = root.findViewWithTag("media.catalogue");
            var letter = findLabel(rail, "Jump to " + initial);
            require(rail != null && letter != null && grid != null, "Missing the alphabet or poster grid.");
            grid.requestFocus();
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_MENU);
            require(host.getCurrentFocus() == letter, "The remote did not focus the selected title's letter.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_UP);
            require(host.getCurrentFocus() == letter, "Up and Down did not stay in the alphabet.");
            sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
            require(host.getCurrentFocus() == grid, "Left from the alphabet did not return to the poster grid.");
            letter.requestFocus();
            letter.performClick();
            require(host.getCurrentFocus() == grid, "Selecting a letter did not return to the posters.");
        });
    }

    private void verifyFilmCatalogue(MainActivity host) throws Exception {
        pressLabel(host, "Collections");
        awaitLabel(host, "Fixture Collection");
        capture("library-collections");
        pressCatalogueItem(host, "Fixture Collection");
        awaitLabel(host, "Action film 1");
        runOnMainSync(host::onBackPressed);
        awaitLabel(host, "Fixture Collection");
        pressLabel(host, "Library");
        awaitLabel(host, "Action film 1");
        verifyAlphabetRail(host, "A");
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
        awaitLabel(host, "\u25b6  Play Movie");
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

    private void verifyHomeAvatarAndMovieRuntime(MainActivity host) throws Exception {
        var root = host.getWindow().getDecorView();
        var tile = new java.util.concurrent.atomic.AtomicReference<android.view.View>();
        runOnMainSync(() -> tile.set(host.getCurrentFocus()));
        require(tile.get() != null, "Home did not focus a poster.");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_UP);
        awaitHandoffState(() -> host.getCurrentFocus() == root.findViewWithTag("media.account"),
            "Up from the first Home shelf did not focus the account avatar.");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_DOWN);
        awaitHandoffState(() -> host.getCurrentFocus() == tile.get(),
            "Down from the account avatar did not restore the selected poster.");
        var field = MainActivity.class.getDeclaredField("mediaBrowser");
        var highlight = MediaBrowser.class.getDeclaredMethod("highlight", JSONObject.class, String.class);
        field.setAccessible(true);
        highlight.setAccessible(true);
        var browser = field.get(host);
        runOnMainSync(() -> invoke(highlight, browser,
            DirectProvider.json("title", "Fixture film", "mediaType", "movie", "durationMs", 95L * 60_000), ""));
        awaitHandoffState(() -> root.findViewWithTag("media.hero.meta") instanceof android.widget.TextView metadata &&
            metadata.getText().toString().contains("95 min"), "Home hero did not show the movie runtime.");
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
                var carousel = host.getWindow().getDecorView().findViewWithTag("media.carousel");
                android.graphics.Rect art = new android.graphics.Rect(), shelf = new android.graphics.Rect();
                require(image.getGlobalVisibleRect(art) && carousel.getGlobalVisibleRect(shelf) && art.bottom > shelf.top,
                    "Home artwork did not extend behind the carousel.");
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
            require(expanded.top == original.top && expanded.bottom == original.bottom,
                "Expanding the sidebar shifted the hero vertically.");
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
                android.view.View icon = sidebar.findViewWithTag("media.sidebar.icon");
                complete[0] = width[0] == expected && sidebar.hasFocus() == focused &&
                    label != null && label.isShown() == focused && icon != null && icon.isShown() != focused;
            });
            if (!complete[0]) Thread.sleep(100);
        }
        require(complete[0], "Sidebar width " + width[0] + " did not settle at " + expected + " pixels.");
    }

    private void verifyContinueWatchingOffset(MainActivity host, java.lang.reflect.Field player, boolean verifyControls) throws Exception {
        runOnMainSync(() -> host.getCurrentFocus().performClick());
        long[] position = {-1};
        for (int attempt = 0; attempt < 180 && position[0] < 0; attempt++) {
            runOnMainSync(() -> {
                try {
                    androidx.media3.common.Player active = (androidx.media3.common.Player)player.get(host);
                    if (active != null && active.isPlaying()) position[0] = active.getCurrentPosition();
                } catch (IllegalAccessException error) { throw new AssertionError(error); }
            });
            if (position[0] < 0) Thread.sleep(180);
        }
        require(position[0] >= 45_000 && position[0] < 52_000, "Continue Watching resumed at " + position[0] + " ms.");
        if (verifyControls) verifyControlTimeout(host);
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

    private void verifyLargeCrew(MainActivity host) throws Exception {
        android.view.View[] previous = {null};
        runOnMainSync(() -> {
            previous[0] = host.getCurrentFocus();
            var first = findLabel(host.getWindow().getDecorView(), "Fixture Director · Director");
            require(first != null && first.requestFocus(), "Crew row did not accept focus.");
        });
        for (int i = 0; i < 100; i++) {
            runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
            if (i % 12 == 0) Thread.sleep(35);
        }
        runOnMainSync(() -> {
            var tile = (android.widget.LinearLayout)host.getCurrentFocus();
            require(tile.getContentDescription().toString().startsWith("Crew member 100"),
                "Large crew navigation did not reach later pages: " + tile.getContentDescription());
            var portrait = (android.view.View)tile.getTag();
            require(portrait != null && tile.getChildAt(0) == portrait &&
                (((android.widget.TextView)tile.getChildAt(1)).getGravity() & android.view.Gravity.HORIZONTAL_GRAVITY_MASK) ==
                    android.view.Gravity.CENTER_HORIZONTAL,
                "Crew caption or portrait alignment differed.");
        });
        for (int i = 0; i < 100; i++)
            runOnMainSync(() -> sendDirectionalKey(host, android.view.KeyEvent.KEYCODE_DPAD_LEFT));
        runOnMainSync(() -> {
            require("Fixture Director · Director".contentEquals(host.getCurrentFocus().getContentDescription()),
                "Large crew navigation did not return to the first item.");
            if (previous[0] != null) previous[0].requestFocus();
        });
    }

    private void verifyControlTimeout(MainActivity host) throws Exception {
        var field = MainActivity.class.getDeclaredField("playerView");
        field.setAccessible(true);
        var view = (androidx.media3.ui.PlayerView)field.get(host);
        runOnMainSync(() -> {
            view.showController();
            var pause = view.findViewById(androidx.media3.ui.R.id.exo_play_pause);
            if (pause != null) pause.requestFocus();
            var rewind = (android.widget.ImageView)view.findViewById(androidx.media3.ui.R.id.exo_rew);
            var forward = (android.widget.ImageView)view.findViewById(androidx.media3.ui.R.id.exo_ffwd);
            require(rewind != null && rewind.getDrawable() instanceof PlayerActionIcon.SkipLabel &&
                forward != null && forward.getDrawable() instanceof PlayerActionIcon.SkipLabel &&
                view.getPlayer().getSeekBackIncrement() == 10000 && view.getPlayer().getSeekForwardIncrement() == 30000,
                "Skip controls: " + (rewind == null ? "missing rewind" : rewind.getDrawable()) + ", " +
                (forward == null ? "missing forward" : forward.getDrawable()) + ", increments " +
                view.getPlayer().getSeekBackIncrement() + " / " + view.getPlayer().getSeekForwardIncrement());
        });
        Thread.sleep(3350);
        runOnMainSync(() -> {
            require(view.isControllerFullyVisible(), "Controls disappeared before five seconds.");
            host.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
            host.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
        });
        Thread.sleep(2400);
        runOnMainSync(() -> require(view.isControllerFullyVisible(), "Remote navigation did not restart the timeout."));
        var pending = MainActivity.class.getDeclaredField("pendingSeek");
        var closing = MainActivity.class.getDeclaredField("closingPlayerOptions");
        pending.setAccessible(true);
        closing.setAccessible(true);
        Thread.sleep(4100);
        runOnMainSync(() -> {
            try {
                require(!view.isControllerFullyVisible(), "Controls did not hide after inactivity: windowFocus=" +
                    host.hasWindowFocus() + ", pendingSeek=" + pending.getLong(host) + ", closing=" + closing.getBoolean(host));
            } catch (IllegalAccessException error) { throw new AssertionError(error); }
            var player = view.getPlayer();
            player.pause();
            player.seekTo(40_000);
            host.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT));
            host.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_LEFT));
            require(Math.abs(player.getCurrentPosition() - 30_000) < 1000, "Full-screen Left did not skip back ten seconds.");
            host.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
            host.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
            require(Math.abs(player.getCurrentPosition() - 60_000) < 1000, "Full-screen Right did not skip forward thirty seconds.");
        });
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

    private void verifyLiveFailureAdvances(DirectGuide guide) throws Exception {
        long now = System.currentTimeMillis();
        JSONArray rows = guide.discoveryWindow(now, now + 6 * 60 * 60_000L);
        JSONObject first = null, next = null;
        for (int i = 0; i < rows.length() && next == null; i++) {
            JSONObject row = rows.getJSONObject(i);
            JSONArray entries = DirectProvider.array(row, "programmes");
            JSONObject candidate = entries.optJSONObject(0), successor = entries.optJSONObject(1);
            if (candidate != null && PlaybackRecovery.isLaterProgramme(candidate, successor, row.optString("id"))) {
                first = candidate;
                next = successor;
            }
        }
        require(next != null, "No consecutive live occurrences in the fixture.");
        JSONObject failing = first, expected = next;
        String channel = failing.getString("id").split("/")[0];
        android.content.Intent intent = new android.content.Intent(getTargetContext(), MainActivity.class)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("jellycast.setup", true);
        MainActivity host = (MainActivity)startActivitySync(intent);
        java.lang.reflect.Field direct = MainActivity.class.getDeclaredField("direct");
        java.lang.reflect.Field tuned = MainActivity.class.getDeclaredField("channelId");
        java.lang.reflect.Field active = MainActivity.class.getDeclaredField("active");
        java.lang.reflect.Field playing = MainActivity.class.getDeclaredField("playingProgramme");
        java.lang.reflect.Field attempts = MainActivity.class.getDeclaredField("recoveryAttempts");
        java.lang.reflect.Field item = MainActivity.class.getDeclaredField("recoveryItem");
        java.lang.reflect.Field started = MainActivity.class.getDeclaredField("recoveryStarted");
        java.lang.reflect.Field root = MainActivity.class.getDeclaredField("playbackRoot");
        for (var field : new java.lang.reflect.Field[]{direct, tuned, active, playing, attempts, item, started, root})
            field.setAccessible(true);
        var recover = MainActivity.class.getDeclaredMethod("recoverPlayback", JSONObject.class, boolean.class,
            boolean.class, long.class, String.class, long.class);
        recover.setAccessible(true);
        try {
            runOnMainSync(() -> {
                try {
                    direct.set(host, guide);
                    tuned.set(host, channel);
                    active.setBoolean(host, true);
                    attempts.setInt(host, 6);
                    started.setLong(host, android.os.SystemClock.elapsedRealtime());
                    item.set(host, failing.optString("id"));
                    recover.invoke(host, failing, false, true, 0L, "connection", 0L);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            boolean[] advanced = {false};
            for (int retry = 0; retry < 100 && !advanced[0]; retry++) {
                runOnMainSync(() -> {
                    try {
                        JSONObject current = (JSONObject)playing.get(host);
                        advanced[0] = current != null && expected.optString("id").equals(current.optString("id")) &&
                            channel.equals(tuned.get(host)) && root.get(host) instanceof android.view.View view &&
                            view.isAttachedToWindow();
                    } catch (IllegalAccessException error) { throw new AssertionError(error); }
                });
                if (!advanced[0]) Thread.sleep(150);
            }
            require(advanced[0], "Exhausted recovery did not tune the next programme in full-screen on the same channel.");
        } finally { runOnMainSync(host::finish); }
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

    private void verifyBrowserSettings(MainActivity host) {
        runOnMainSync(() -> {
            android.app.Dialog dialog = host.showMediaBrowserSettings();
            try {
                android.view.View root = dialog.getWindow().getDecorView();
                verifyBrowserSettingsCategory(root, "Video", "Default playback quality");
                verifyBrowserSettingsCategory(root, "Audio and Subtitles", "Preferred audio language");
            } finally {
                dialog.dismiss();
            }
        });
    }

    private void verifyBrowserSettingsCategory(android.view.View root, String category, String expected) {
        android.view.View button = findLabel(root, category);
        require(button instanceof android.widget.Button && button.performClick(),
            "Could not activate Media Browser settings category " + category);
        var settings = new ArrayList<android.view.View>();
        root.findViewsWithText(settings, expected, android.view.View.FIND_VIEWS_WITH_TEXT);
        require(!settings.isEmpty() && findLabel(root, "Build a Channel") == null &&
            findLabel(root, "Create Channel") == null, category + " did not open its Media Browser settings.");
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

    private void pressCatalogueItem(MainActivity host, String label) throws InterruptedException {
        boolean[] clicked = {false};
        for (int attempt = 0; attempt < 40 && !clicked[0]; attempt++) {
            runOnMainSync(() -> {
                android.widget.GridView grid = host.getWindow().getDecorView().findViewWithTag("media.catalogue");
                if (grid == null) return;
                for (int i = 0; i < grid.getChildCount(); i++) {
                    android.view.View child = grid.getChildAt(i);
                    if (findLabel(child, label) == null) continue;
                    int position = grid.getPositionForView(child);
                    clicked[0] = grid.performItemClick(child, position, grid.getItemIdAtPosition(position));
                    return;
                }
            });
            if (!clicked[0]) Thread.sleep(150);
        }
        require(clicked[0], "Could not select catalogue item " + label);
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
