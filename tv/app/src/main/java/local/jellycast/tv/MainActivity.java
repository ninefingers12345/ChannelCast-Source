package local.jellycast.tv;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.util.LruCache;
import android.view.View;

import androidx.media3.common.MediaItem;
import androidx.media3.common.C;
import androidx.media3.common.Tracks;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.DefaultTimeBar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@androidx.media3.common.util.UnstableApi
public final class MainActivity extends Activity {
    private volatile String base;
    private static final long SLOT = 1800000L;
    private static final int GUIDE_SLOTS = 6;
    private String lastPlayingChannel;
    private String lastPlayedProgramme;
    private final ExecutorService artworkNetwork = Executors.newSingleThreadExecutor();
    private final ExecutorService browserArtworkNetwork = Executors.newFixedThreadPool(2);
    private final java.util.Map<String, java.util.List<ShowArtwork>> pendingArtwork = new java.util.HashMap<>();
    private static final long LIVE_POSITION = -1;
    private long gridStart;
    private volatile long gatewayClockOffset;
    private JSONArray guideChannels;
    private String focusedProgramme;
    private int pageDirection;
    private String streamPath;
    private DirectProvider playbackEndpoint;
    private okhttp3.OkHttpClient playbackTransport;
    private okhttp3.OkHttpClient plexRanges;
    private volatile long unavailableHttpRevision = -1;
    private volatile MediaRequestTrace lastMediaHeaders;
    private long renderedPlaybackMs;
    private boolean alternatePlexTried;
    private final ExecutorService mediaProbeNetwork = Executors.newSingleThreadExecutor();
    private long probedMediaRevision = -1;
    private PlexRoute preparedPlexRoute;

    private static final class PlexRoute {
        final long revision;
        final DirectProvider provider;
        final DirectProvider.Playback media;

        PlexRoute(long revision, DirectProvider provider, DirectProvider.Playback media) {
            this.revision = revision;
            this.provider = provider;
            this.media = media;
        }
    }
    private final Runnable keepPlayback = new Runnable() {
        @Override public void run() {
            if (!active || player == null || streamPath == null) return;
            reportBrowserTimeline(false);
            long revision = tuneRevision;
            String auth = token;
            JSONObject payload = DirectProvider.json("path", streamPath, "positionMs", player.getCurrentPosition(),
                "isPaused", mediaBrowserReturn != null && !player.getPlayWhenReady());
            network.execute(() -> {
                if (revision != tuneRevision) return;
                try { request("POST", "/session/keepalive", payload, auth); }
                catch (Exception ignored) { }
            });
            progress.postDelayed(this, 20000);
        }
    };
    private long artworkRevision;
    private volatile long detailsRevision;
    private final LruCache<String, JSONObject> guideDetails = new LruCache<>(64);
    private final LruCache<String, Bitmap> programmeArtwork = bitmapBudget(5 * 1024 * 1024);
    private final LruCache<String, Bitmap> guideBackdrops = bitmapBudget(2 * 1024 * 1024);
    private final LruCache<String, Boolean> unavailableBackdrops = new LruCache<>(64);
    private Runnable pendingBackdrop;
    private java.util.concurrent.Future<?> backdropRequest;
    private ImageView guideBackdropView;
    private final ExecutorService detailsNetwork = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> artwork = bitmapBudget(3 * 1024 * 1024);
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService playbackNetwork = Executors.newSingleThreadExecutor();
    private final ExecutorService guideNetwork = Executors.newSingleThreadExecutor();
    private final LruCache<Long, JSONArray> guideWindows = new LruCache<>(5);
    private long guideCacheRevision;
    private boolean guideProgrammesFresh;
    private long guideWindowGeneration;
    private long guideRefreshAt;
    private String token;
    private RememberedSession rememberedSession;
    private volatile DirectGuide direct;
    private DirectSetup directSetup;
    private boolean localPreview;
    private String channelId;
    private String channelName;
    private volatile long viewGeneration;
    private boolean active;
    private boolean foreground;
    private LinearLayout layout;
    private TextView status;
    private ExoPlayer player;
    private android.app.Dialog mpvDialog;
    private MpvComparison mpvPlayer;
    private PlayerView playerView;
    private Runnable refreshPlayerPalette;
    private FrameLayout playbackRoot;
    private FrameLayout videoFrame;
    private LinearLayout miniGuide;
    private TextView miniChannel, miniNow, miniNext, miniSummary;
    private ImageView miniLogo;
    private Runnable miniArtLookup;
    private volatile long miniArtRevision;
    private final LruCache<String,Bitmap> miniArtwork = bitmapBudget(1024 * 1024);
    private ProgressBar miniProgress;
    private JSONArray miniRows;
    private int miniIndex;
    private volatile long miniRevision;
    private final LruCache<String, JSONObject> miniDetails = new LruCache<>(160);
    private final LruCache<String, Long> miniMetadataRetry = new LruCache<>(160);
    private Runnable miniMetadataLookup;
    private final java.util.Set<String> miniMetadataPending = new java.util.HashSet<>();
    private final LruCache<String, JSONArray> miniSchedule = new LruCache<>(64);
    private String miniLookupChannel;
    private String previousChannel;
    private String playerChannel;
    private JSONObject playingProgramme;
    private boolean playingConverted;
    private boolean playingLive;
    private final StringBuilder channelDigits = new StringBuilder();
    private final Runnable hideMini = this::closeMiniGuide;
    private final Runnable numericTune = this::confirmChannelNumber;
    private final Runnable tickMini = new Runnable() {
        @Override public void run() {
            if (miniGuide == null) return;
            renderMiniGuide();
            progress.postDelayed(this, 1000);
        }
    };
    private LinearLayout guideLayer;
    private TextView previewLabel;
    private boolean guideVisible;
    private String guidePageChannel;
    private String highlightedChannel;
    private long pendingSeek = C.TIME_UNSET;
    private CharSequence seekLabel;
    private TextView seekPreview;
    private ScrollView guideScroll;
    private LinearLayout guideShell;
    private static final int GUIDE_NAVIGATION_HEIGHT = 48;
    private boolean guideShellPreview;
    private GuideRenderer renderGuideWindow;
    private int revealControlsKey = KeyEvent.KEYCODE_UNKNOWN;
    private TextView playerMode;
    private TextView playerTitle;
    private TextView playerTime;
    private View playerInformation, playerControls, externalPlayerActions, playerActionHint;
    private boolean closingPlayerOptions;
    private static final int PLAYER_OPTIONS_TIMEOUT = 3000;
    private static final int PLAYER_OPTIONS_FADE = 130;
    private final Runnable hidePlayerOptions = this::dismissPlayerOptions;
    private final Runnable finishHidingPlayerOptions = () -> {
        if (closingPlayerOptions && playerView != null) playerView.hideController();
    };
    private Button restartPlayback;
    private Runnable restartAction;
    private Player.Listener playbackListener;
    private JSONObject nextProgramme;
    private volatile long tuneRevision;
    private boolean switching;
    private final ExecutorService tuneLookup = Executors.newFixedThreadPool(2);
    private Runnable pendingTune;
    private final android.os.Handler progress = new android.os.Handler(android.os.Looper.getMainLooper());
    private String progressId;
    private Runnable liveTransition;
    private Runnable returnToLive;
    private long progressDuration;
    private final Runnable saveProgress = new Runnable() {
        @Override public void run() {
            if (progressId == null || player == null) return;
            reportProgress(false);
            progress.postDelayed(this, 15000);
        }
    };
    private Runnable back;

    interface Load { Object run() throws Exception; }
    interface Show { void run(Object data); }
    private interface GuideRenderer { void render(long from, JSONArray channels); }
    private interface ShowArtwork { void accept(Bitmap bitmap); }
    private static final class SessionRejected extends IllegalStateException {
        SessionRejected() { super("Your ChannelCast session ended. Sign in again."); }
    }
    private static final class GatewayRejected extends IllegalStateException {
        final int status;
        GatewayRejected(int status) { super("ChannelCast returned HTTP " + status + "."); this.status = status; }
    }
    private Runnable recoveryTask, bufferingWatch;
    private String recoveryItem;
    private int recoveryAttempts, consecutiveSkips;
    private long recoveryStarted;
    private boolean recoveryConnectionFailure;
    private boolean reconnecting, recoveringLineup;
    private TextView playbackNotice;
    private JSONObject browsedMiniProgramme;
    private String queuedSeries;
    private long sleepDeadline;
    private Runnable updateGuideClock;
    private final Runnable expireSleepTimer = () -> {
        sleepDeadline = 0;
        endPlayback();
        showMainMenu();
    };
    private ReleaseUpdater updater;
    private boolean restoreLiveOnStartup;
    private boolean startingLastChannel;
    private static final String RETURN_CHANNEL = "returnChannel";
    private record ReturnChannel(String scope, String id, String name) {}
    private ReturnChannel returnChannel;

    private ReturnChannel channelToResume() {
        if (localPreview || (player == null && mpvPlayer == null && !startingLastChannel)) return returnChannel;
        String id = playerChannel == null ? channelId : playerChannel;
        if (id == null || !id.matches("[a-f0-9-]{36}")) return null;
        return new ReturnChannel(channelPrefsKey(), id, channelName);
    }

    private DiagnosticStore diagnostics;

    @Override public void onCreate(Bundle restored) {
        applyAppearance(TvTheme.saved(getPreferences(MODE_PRIVATE).getString("appearanceTheme", null)));
        super.onCreate(restored);
        diagnostics = DiagnosticStore.open(this, getPreferences(MODE_PRIVATE));
        rememberedSession = new RememberedSession(getPreferences(MODE_PRIVATE));
        directSetup = new DirectSetup(this);
        String saved = getPreferences(MODE_PRIVATE).getString("gateway", BuildConfig.API_ORIGIN);
        try { base = saved.isEmpty() ? "" : ServerAddress.parse(saved, BuildConfig.DEBUG); }
        catch (IllegalArgumentException ignored) { base = ""; }
        localPreview = BuildConfig.DEBUG && base.equals("http://127.0.0.1:38471")
            && getIntent().getBooleanExtra("jellycast.preview", true);
        if (restored != null && !localPreview) {
            Bundle savedReturn = restored.getBundle(RETURN_CHANNEL);
            if (savedReturn != null) {
                returnChannel = new ReturnChannel(savedReturn.getString("scope", ""),
                    savedReturn.getString("id", ""), savedReturn.getString("name", ""));
            }
        }
        restoreLiveOnStartup = !localPreview && !getIntent().getBooleanExtra("jellycast.setup", false) &&
            (directSetup.hasActive() || !base.isEmpty());
        if (BuildConfig.DEBUG && getIntent().getBooleanExtra("jellycast.setup", false)) {
            localPreview = false;
            directSetup.welcome();
        } else if (localPreview) startPreview();
        else if (directSetup.hasActive()) directSetup.restore();
        else if (base.isEmpty() || getPreferences(MODE_PRIVATE).getBoolean("chooseConnectionOnLaunch", false)) directSetup.welcome();
        else restoreSession();
        updater = new ReleaseUpdater(this);
        after(5000, () -> { if (!isFinishing() && !isDestroyed()) updater.check(); });
    }

    @Override protected void onResume() {
        super.onResume();
        updater.resume();
        if (startup == null && (direct != null || token != null) && returnChannel != null &&
            !resumePreviousChannel()) showWhatsOn();
        if (direct != null) directSetup.resume(direct);
        else if (startup == null && unfilteredRows != null) syncManagedPreferences(this::applyChannelPreferences);
    }

    void configureGateway() {
        screen("Connect to ChannelCast", base.isEmpty() ? directSetup::welcome : this::restoreSession);
        EditText address = new EditText(this);
        address.setSingleLine(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setHint("Server address");
        address.setText(base);
        layout.addView(address);
        button("Continue", () -> {
            try {
                String candidate = ServerAddress.parse(address.getText().toString(), BuildConfig.DEBUG);
                viewGeneration++;
                load(() -> requestTo(candidate, "GET", "/auth/login", null, null, true), ignored -> {
                    if (!candidate.equals(base)) rememberedSession.clear();
                    base = candidate;
                    getPreferences(MODE_PRIVATE).edit().putString("gateway", base).apply();
                    gatewayClockOffset = 0;
                    gridStart = 0;
                    artwork.evictAll();
                    guideDetails.evictAll();
                    programmeArtwork.evictAll();
                    restoreSession();
                });
            } catch (IllegalArgumentException error) {
                status.setText(error.getMessage());
            }
        });
        address.requestFocus();
    }

    private void startPreview() {
        screen("ChannelCast TV preview", () -> finish());
        button("Connect to local preview", () -> loadPreview()).requestFocus();
        button("Use viewer sign-in", () -> {
            viewGeneration++;
            localPreview = false;
            signIn();
        });
        loadPreview();
    }

    private void loadPreview() {
        load(() -> request("POST", "/lab/tv-preview", null, null), data -> {
            token = ((JSONObject)data).optString("token");
            showChannels();
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    void screen(String title, Runnable previous) {
        closeStartup();
        back = previous;
        viewGeneration++;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(TvTheme.background());
        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(40), dp(28), dp(40), dp(28));
        layout.setBackgroundColor(TvTheme.background());
        scroll.addView(layout);
        setContentView(scroll);
        if (!title.isEmpty()) heading(title, TvTheme.HEADING, TvTheme.primary());
        status = heading("", TvTheme.DESCRIPTION, TvTheme.secondary());
    }

    TextView heading(String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(TvTheme.REGULAR);
        view.setPadding(0, dp(6), 0, dp(8));
        layout.addView(view);
        return view;
    }

    Button button(String label, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setFocusable(true);
        view.setMinimumHeight(dp(52));
        view.setTextColor(TvTheme.primary());
        view.setBackground(focusBackground(TvTheme.surface()));
        view.setOnClickListener(ignored -> action.run());
        layout.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }

    private JSONObject object(String first, String firstValue, String second, String secondValue) {
        JSONObject body = new JSONObject();
        try { body.put(first, firstValue).put(second, secondValue); }
        catch (org.json.JSONException exception) { throw new IllegalArgumentException(exception); }
        return body;
    }

    private Object request(String method, String path, JSONObject payload, String auth) throws Exception {
        DirectGuide local = direct;
        if (local != null) return local.request(method, path, payload);
        return requestTo(base, method, path, payload, auth, false);
    }

    private Object requestTo(String origin, String method, String path, JSONObject payload, String auth,
                             boolean probe) throws Exception {
        HttpURLConnection connection = ServerAddress.open(origin, path, BuildConfig.DEBUG);
        try {
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(12000);
            connection.setRequestMethod(method);
            if (auth != null) connection.setRequestProperty("Authorization", "Bearer " + auth);
            if (method.equals("POST") && path.startsWith("/channels/") &&
                    (path.endsWith("/play") || path.endsWith("/play/720p"))) {
                connection.setRequestProperty("X-JellyCast-Media-Auth", "bearer");
            }
            if (localPreview && path.equals("/lab/tv-preview")) {
                connection.setRequestProperty("X-JellyCast-Preview", "local-tv");
            }
            if (payload != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (java.io.OutputStream output = connection.getOutputStream()) {
                    output.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = connection.getResponseCode();
            long serverDate = connection.getDate();
            if (!probe && serverDate > 0) gatewayClockOffset = serverDate + 500 - android.os.SystemClock.elapsedRealtime();
            if (probe) {
                if (code == 401) {
                    try (InputStream input = connection.getErrorStream()) {
                        if (input != null) {
                            byte[] bytes = new byte[256];
                            ByteArrayOutputStream body = new ByteArrayOutputStream();
                            for (int n; (n = input.read(bytes)) != -1 && body.size() < 256;) body.write(bytes, 0, n);
                            if ("Unauthorised.".equals(new JSONObject(body.toString("UTF-8")).optString("error"))) return true;
                        }
                    } catch (org.json.JSONException ignored) {
                    }
                }
                throw new IllegalStateException("This address did not respond as a ChannelCast server (HTTP " + code + ").");
            }
            if (code < 200 || code >= 300) {
                if (localPreview && path.equals("/lab/tv-preview") && code == 404) {
                    throw new IllegalStateException("Start ChannelCast on Windows with Android preview enabled.");
                }
                if (code == 401 && path.equals("/auth/login")) {
                    throw new IllegalStateException("The ChannelCast username or password was incorrect.");
                }
                if (code == 401 && auth != null && !localPreview) throw new SessionRejected();
                throw new GatewayRejected(code);
            }
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                byte[] block = new byte[8192];
                for (int count; (count = input.read(block)) != -1;) {
                    if (data.size() + count > 4 * 1024 * 1024) throw new IllegalStateException("Guide response is too large.");
                    data.write(block, 0, count);
                }
                String json = new String(data.toByteArray(), StandardCharsets.UTF_8);
                return json.startsWith("[") ? new JSONArray(json) : new JSONObject(json);
            }
        } finally {
            connection.disconnect();
        }
    }

    void load(Load action, Show display) {
        load(action, display, null);
    }

    interface StartupWork { Object run(DirectProvider.Progress progress) throws Exception; }
    private StartupTask startup;

    void startup(String title, StartupWork action, Show display, String... stages) {
        startup(title, 200, action, display, stages);
    }

    void startup(String title, int revealAfterMs, StartupWork action, Show display, String... stages) {
        beginStartup(title, revealAfterMs, action, display, null, stages);
    }

    void startupConnection(String title, int revealAfterMs, StartupWork action, Show display, String... stages) {
        beginStartup(title, revealAfterMs, action, display, error -> {
            restoreLiveOnStartup = false;
            showWhatsOn();
            android.widget.Toast.makeText(this, connectionMessage(error) +
                " Use Settings → Account and Connection to reconnect.", android.widget.Toast.LENGTH_LONG).show();
        }, stages);
    }

    private void beginStartup(String title, int revealAfterMs, StartupWork action, Show display,
                              java.util.function.Consumer<Exception> failure, String... stages) {
        if (startup != null) return;
        StartupTask task = new StartupTask(title, stages, failure);
        startup = task;
        // The grace period only controls presentation. Work and navigation start immediately.
        progress.postDelayed(task.reveal, revealAfterMs);
        load(() -> action.run(task), display, task);
    }

    private void closeStartup() {
        StartupTask task = startup;
        if (task == null) return;
        startup = null;
        synchronized (task) { task.closed = true; }
        progress.removeCallbacks(task.reveal);
        progress.removeCallbacks(task.render);
        if (task.overlay != null) {
            if (task.overlay.getParent() instanceof ViewGroup)
                ((ViewGroup)task.overlay.getParent()).removeView(task.overlay);
            if (task.underlay != null) task.underlay.setImportantForAccessibility(task.originalAccessibility);
            if (task.previousFocus != null) task.previousFocus.requestFocus();
        }
    }

    private final class StartupTask implements DirectProvider.Progress {
        final long generation = viewGeneration;
        final long started = android.os.SystemClock.elapsedRealtime();
        final String title;
        final String[] stages;
        final java.util.function.Consumer<Exception> failure;
        StartupView overlay;
        View underlay, previousFocus;
        int originalAccessibility;
        int stage, done, total;
        String detail = "";
        boolean posted, closed;

        StartupTask(String title, String[] stages, java.util.function.Consumer<Exception> failure) {
            this.title = title;
            this.stages = stages;
            this.failure = failure;
        }

        final Runnable reveal = this::show;

        private void show() {
            if (startup != this || generation != viewGeneration || isFinishing()) return;
            FrameLayout root = findViewById(android.R.id.content);
            underlay = root.getChildAt(0);
            if (underlay != null) {
                originalAccessibility = underlay.getImportantForAccessibility();
                underlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
            previousFocus = getCurrentFocus();
            overlay = new StartupView(MainActivity.this, title, stages);
            root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
            overlay.requestFocus();
            render.run();
        }

        final Runnable render = () -> {
            int phase, completed, maximum;
            String message;
            synchronized (this) {
                posted = false;
                phase = stage; completed = done; maximum = total; message = detail;
            }
            if (startup == this && overlay != null) overlay.update(phase, message, completed, maximum);
        };

        @Override public synchronized void phase(int index, String message) {
            stage = index;
            update(message, 0, 0);
        }

        @Override public synchronized void update(String message, int completed, int maximum) {
            if (closed) return;
            detail = message; done = completed; total = maximum;
            if (!posted) {
                posted = true;
                progress.post(render);
            }
        }
    }

    private void load(Load action, Show display, StartupTask task) {
        long generation = viewGeneration;
        network.execute(() -> {
            try {
                Object data = action.run();
                runOnUiThread(() -> {
                    if (!isFinishing() && generation == viewGeneration) {
                        if (task != null) {
                            if (startup != task) return;
                            if (BuildConfig.DEBUG) android.util.Log.i("JellyCastStartup", "ready_ms=" +
                                (android.os.SystemClock.elapsedRealtime() - task.started) + " overlay=" + (task.overlay != null));
                            closeStartup();
                        }
                        message("");
                        display.run(data);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing() && generation == viewGeneration) {
                        if (task != null) {
                            if (startup != task) return;
                            closeStartup();
                        }
                        if (error instanceof SessionRejected) {
                            endPlayback();
                            rememberedSession.clear();
                            signIn();
                        } else if (task != null && task.failure != null) {
                            task.failure.accept(error);
                            return;
                        }
                        message(connectionMessage(error));
                    }
                });
            }
        });
    }

    EditText input(String hint, int type) {
        EditText value = new EditText(this);
        value.setHint(hint);
        value.setInputType(type);
        value.setSingleLine(true);
        layout.addView(value);
        return value;
    }

    void addSetupControl(View view) { layout.addView(view); }

    void message(String text) {
        if (status != null) showText(status, text);
        else if (!text.isEmpty())
            android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show();
    }
    long screenGeneration() { return viewGeneration; }
    void after(long milliseconds, Runnable action) { progress.postDelayed(action, milliseconds); }

    private void resetGuide() {
        stopGuideBackdrop();
        guideBackdrops.evictAll();
        unavailableBackdrops.evictAll();
        ++guideCacheRevision;
        guideProgrammesFresh = false;
        closeMiniGuide();
        miniArtwork.evictAll();
        miniDetails.evictAll();
        miniMetadataRetry.evictAll();
        miniMetadataPending.clear();
        previousChannel = playerChannel = null;
        gridStart = 0;
        focusedProgramme = null;
        guidePageChannel = null;
        highlightedChannel = null;
        guideChannels = null;
        unfilteredRows = null;
        miniSchedule.evictAll();
        guideWindows.evictAll();
        guideDetails.evictAll();
        programmeArtwork.evictAll();
        artwork.evictAll();
        channelId = null;
        channelName = null;
        lastPlayingChannel = null;
        lastPlayedProgramme = null;
        gatewayClockOffset = 0;
    }

    void connectDirect(DirectGuide next) {
        boolean resumeAfterRediscovery = startingLastChannel && direct != null && direct.connection.equals(next.connection);
        endPlayback();
        restoreLiveOnStartup |= resumeAfterRediscovery;
        resetGuide();
        token = null;
        direct = next;
        base = next.provider.origin;
        if ((restoreLiveOnStartup || returnChannel != null) && foreground) showStartupHome();
        else showChannels();
    }

    void connectManaged() {
        getPreferences(MODE_PRIVATE).edit().remove("chooseConnectionOnLaunch").apply();
        directSetup.selectManaged();
        direct = null;
        resetGuide();
        base = getPreferences(MODE_PRIVATE).getString("gateway", BuildConfig.DEBUG ? BuildConfig.API_ORIGIN : "");
        if (base.isEmpty()) configureGateway();
        else restoreSession();
    }

    void switchConnection() {
        endPlayback();
        direct = null;
        token = null;
        resetGuide();
        directSetup.welcome();
    }

    boolean canRefreshDirect(DirectGuide guide) { return direct == guide && !active && foreground; }
    boolean canReconnectDirect(DirectGuide guide) { return direct == guide && foreground && (!active || startingLastChannel); }
    boolean usesDirect(DirectGuide guide) { return direct == guide; }

    void directUpdated(DirectGuide updated) {
        if (direct == updated && foreground) refreshVisibleGuide();
    }

    private void settingsMenu(String title, String[] labels, java.util.List<Runnable> actions, Runnable previous) {
        android.app.AlertDialog dialog = TvTheme.dialog(this).setTitle(title)
            .setItems(labels, (popup, index) -> actions.get(index).run()).create();
        if (previous != null) dialog.setOnCancelListener(ignored -> previous.run());
        dialog.show();
        dialog.getListView().setSelector(focusBackground(TvTheme.surface()));
    }

    private void applyAppearance(TvTheme.Preset preset) {
        TvTheme.apply(preset);
        setTheme(preset.light() ? android.R.style.Theme_Material_Light_NoActionBar : R.style.JellyCastTv);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(TvTheme.background()));
        getWindow().setStatusBarColor(TvTheme.background());
        getWindow().setNavigationBarColor(TvTheme.background());
    }

    private static final String[] SETTINGS_CATEGORIES = {"Manage Channels", "Channel Builder", "Programme Scheduling",
        "Guide and Schedule", "Account and Connection", "Media Libraries", "Playback Settings", "Appearance", "About", "Remote controls", "Audio and Subtitles"};
    private int settingsCategory;

    private void showTvSettings() {
        new SettingsPanels().show();
    }

    final class SettingsPanels extends android.app.Dialog {
        private final LinearLayout columns = new LinearLayout(MainActivity.this);
        private final LinearLayout categories;
        private final LinearLayout details;
        private final View divider;
        private final TextView settingsTitle;
        private final String[] names;
        private final Button[] categoryButtons;
        private final DirectGuide generated;
        private int selectedCategory;
        private final java.util.ArrayList<Button> rows = new java.util.ArrayList<>();
        private final java.util.ArrayDeque<Page> history = new java.util.ArrayDeque<>();
        private Page page;
        private boolean rendering;

        private final class Page {
            final String title;
            final Runnable render;
            int selected;

            Page(String title, Runnable render) {
                this.title = title;
                this.render = render;
            }
        }

        SettingsPanels() { this(null, settingsCategory); }

        SettingsPanels(DirectGuide generated, int initialCategory) {
            super(MainActivity.this);
            this.generated = generated;
            this.selectedCategory = initialCategory;
            names = generated == null ? SETTINGS_CATEGORIES : DirectSetup.GENERATED_SETTINGS;
            categoryButtons = new Button[names.length];
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            columns.setBackground(TvTheme.canvas());
            columns.setPadding(dp(30), dp(20), dp(30), dp(20));
            categories = settingsColumn(columns, 1);
            details = settingsColumn(columns, 2);
            divider = new View(MainActivity.this);
            divider.setBackgroundColor(TvTheme.tint(TvTheme.primary(), 0x27));
            columns.addView(divider, 1, new LinearLayout.LayoutParams(dp(1), -1));
            details.setPadding(dp(28), dp(8), dp(18), dp(16));
            details.setFocusable(true);
            details.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            LinearLayout heading = new LinearLayout(MainActivity.this);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            ImageView mark = new ImageView(MainActivity.this);
            mark.setImageResource(R.drawable.startup_mark);
            heading.addView(mark, dp(30), dp(30));
            settingsTitle = guideLabel(generated == null ? "Settings" : "Manage channels", TvTheme.TITLE, TvTheme.primary());
            heading.addView(settingsTitle);
            categories.addView(heading, -1, dp(50));
            for (int i = 0; i < categoryButtons.length; i++) {
                int category = i;
                Button tile = programmeTile(names[i], TvTheme.surface(), false, () -> {
                    if (generated == null && category == 0) channelManagement();
                    else if (generated == null && category == 1) showStationBuilder();
                    else {
                        if (selectedCategory != category || !history.isEmpty()) select(category);
                        focusRow(0);
                    }
                });
                tile.setId(View.generateViewId());
                tile.setOnFocusChangeListener((view, focused) -> {
                    if (focused && !rendering && (page == null || selectedCategory != category || !history.isEmpty()))
                        select(category);
                });
                categoryButtons[i] = tile;
                addSettingsRow(categories, tile, 40);
            }
            setContentView(columns);
        }

        @Override public void show() {
            super.show();
            android.view.Window window = getWindow();
            if (window != null) {
                window.setWindowAnimations(0);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(TvTheme.background()));
                window.setLayout(-1, -1);
            }
            select(selectedCategory);
            categoryButtons[selectedCategory].requestFocus();
        }

        @Override public void onBackPressed() {
            if (!history.isEmpty()) {
                page = history.pop();
                redraw(true);
            } else if (!categoryButtons[selectedCategory].hasFocus()) {
                categoryButtons[selectedCategory].requestFocus();
            } else {
                dismiss();
            }
        }

        private void select(int category) {
            selectedCategory = category;
            if (generated == null) settingsCategory = category;
            history.clear();
            updatePalette();
            page = new Page(names[category], () -> {
                if (generated == null) renderCategory(category);
                else directSetup.generatedSettings(this, generated, category);
            });
            redraw(false);
        }

        void open(String title, Runnable render) {
            history.push(page);
            page = new Page(title, render);
            redraw(true);
        }

        void redraw(boolean focus) {
            rendering = true;
            try {
                details.removeAllViews();
                ((ScrollView)details.getParent()).scrollTo(0, 0);
                rows.clear();
                details.addView(guideLabel(page.title, TvTheme.TITLE, TvTheme.primary()), -1, dp(46));
                page.render.run();
                Button category = categoryButtons[selectedCategory];
                View first = firstDetailControl();
                if (first != null && first.getId() == View.NO_ID) first.setId(View.generateViewId());
                category.setNextFocusRightId(first == null ? category.getId() : first.getId());
                if (focus) focusRow(page.selected);
            } finally {
                rendering = false;
            }
        }

        private View firstDetailControl() {
            for (int i = 1; i < details.getChildCount(); i++) {
                View child = details.getChildAt(i);
                if (child.isFocusable()) return child;
            }
            return null;
        }

        private void focusRow(int index) {
            View first = firstDetailControl();
            if (index == 0 && first != null && first.requestFocus()) return;
            if (!rows.isEmpty()) rows.get(Math.min(index, rows.size() - 1)).requestFocus();
        }

        void text(String value) {
            TextView label = new TextView(MainActivity.this);
            label.setText(value);
            label.setTextColor(TvTheme.secondary());
            label.setTextSize(TvTheme.DESCRIPTION);
            label.setPadding(0, dp(8), 0, dp(12));
            details.addView(label, -1, -2);
        }

        void row(String label, Runnable action) {
            int index = rows.size();
            Button tile = programmeTile(label, TvTheme.surface(), false, action);
            tile.setId(View.generateViewId());
            tile.setNextFocusLeftId(history.isEmpty() ? categoryButtons[selectedCategory].getId() : tile.getId());
            tile.setOnFocusChangeListener((view, focused) -> { if (focused) page.selected = index; });
            rows.add(tile);
            addSettingsRow(details, tile, 40);
        }

        private void addSettingsRow(LinearLayout column, Button tile, int height) {
            tile.setFocusableInTouchMode(true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(height));
            params.bottomMargin = dp(4);
            column.addView(tile, params);
        }

        private void launch(Runnable action) {
            dismiss();
            action.run();
        }

        LinearLayout fields() { return details; }

        Object pageKey() { return page; }

        boolean displaying(Object key) { return isShowing() && page == key; }

        private void managed() {
            text("Your ChannelCast server administrator manages this setting in the web portal.");
        }

        private void renderCategory(int category) {
            switch (category) {
                case 0 -> row("Open Manage Channels", MainActivity.this::channelManagement);
                case 1 -> row("Open Channel Builder", MainActivity.this::showStationBuilder);
                case 2 -> {
                    if (direct == null) managed();
                    else {
                        row("Channel programme order", () -> open("Channel programme order", this::channelOrder));
                        row("Automatic channel rules", () -> open("Automatic channel rules",
                            () -> directSetup.showRuleFields(direct, details, this::row, this::onBackPressed)));
                    }
                }
                case 3 -> {
                    row("Jump to now", () -> launch(() -> {
                        long now = scheduleNow();
                        focusedProgramme = null;
                        navigateGuideWindow(now - now % SLOT);
                    }));
                    if (direct == null) {
                        row("Reload server guide", MainActivity.this::refreshVisibleGuide);
                        row("About shared schedules", () -> open("Shared schedules", this::managed));
                    } else {
                        row("Refresh highlighted channel schedule", () -> {
                            if (highlightedChannel != null) refreshChannelSchedules(highlightedChannel);
                        });
                        row("Refresh entire guide", () -> refreshChannelSchedules(null));
                    }
                    row("Synchronise media libraries", () -> {
                        if (direct != null) directSetup.update(direct, true);
                        else open("Media Libraries", this::managed);
                    });
                }
                case 4 -> account();
                case 5 -> {
                    if (direct == null) managed();
                    else row("Select libraries", this::chooseLibraries);
                }
                case 6 -> {
                    row("Video scaling", () -> open("Video scaling", this::scaling));
                    row("Playback engine", () -> open("Direct Plex playback engine", this::engine));
                }
                case 7 -> appearance();
                case 9 -> remoteControls();
                case 10 -> audioAndSubtitles();
                case 8 -> {
                    text("Version " + BuildConfig.VERSION_NAME + "  ·  Build " + BuildConfig.VERSION_CODE);
                    row("Diagnostics", this::diagnosticsPage);
                    if (updater != null) row("Check for updates", updater::checkManually);
                    if (!BuildConfig.TRENDING_ORIGIN.isEmpty()) row("TMDB credits",
                        () -> open("The Movie Database", () -> details.addView(tmdbCredits())));
                }
            }
        }

        private void audioAndSubtitles() {
            languageRow("Preferred audio language", "preferredAudio");
            languageRow("Preferred subtitle language", "preferredSubtitle");
            subtitleToggle("Subtitles for preferred-language audio", "sameLanguageCaptions", false);
            subtitleToggle("Automatically enable subtitles for foreign-language audio", "foreignCaptions", true);
            subtitleToggle("Remember subtitle preferences per channel", "rememberCaptions", true);
            subtitleToggle("Remember selected audio language per channel", "rememberAudio", true);
            java.util.Set<String> channels = new java.util.TreeSet<>();
            String prefix = trackScope();
            for (String key : trackPreferences().getAll().keySet()) {
                if (key.startsWith(prefix) && key.endsWith(":name"))
                    channels.add(key.substring(prefix.length(), key.length() - 5));
            }
            if (!channels.isEmpty()) row("Reset channel-specific preferences", () -> open("Reset channel preferences", () -> {
                for (String id : channels) row(trackPreferences().getString(prefix + id + ":name", id), () -> {
                    trackPreferences().edit().remove(prefix + id + ":name").remove(prefix + id + ":audio")
                        .remove(prefix + id + ":text").apply();
                    if (id.equals(playerChannel) && player != null) {
                        manualCaptions = false;
                        applyAutomaticSubtitles(player.getCurrentTracks());
                    }
                    onBackPressed();
                });
            }));
        }

        private void languageRow(String label, String key) {
            String[] codes = {"eng", "fra", "spa", "deu", "ita", "por", "jpn", "kor", "zho", "hin",
                "ara", "nld", "pol", "rus", "swe", "dan", "nor", "fin", "tur", "ukr"};
            String current = trackPreferences().getString(key, "eng");
            row(label + "  ·  " + new java.util.Locale(current).getDisplayLanguage(), () -> open(label, () -> {
                for (String code : codes) row(new java.util.Locale(code).getDisplayLanguage(), () -> {
                    trackPreferences().edit().putString(key, code).apply();
                    onBackPressed();
                });
            }));
        }

        private void subtitleToggle(String label, String key, boolean fallback) {
            boolean enabled = trackPreferences().getBoolean(key, fallback);
            row(label + "  ·  " + (enabled ? "On" : "Off"), () -> {
                trackPreferences().edit().putBoolean(key, !enabled).apply();
                if (player != null) applyAutomaticSubtitles(player.getCurrentTracks());
                redraw(true);
            });
        }

        private void channelOrder() {
            if (guideChannels == null || guideChannels.length() == 0) {
                text("No channels available.");
                return;
            }
            DirectGuide connection = direct;
            for (int i = 0; i < guideChannels.length(); i++) {
                JSONObject channel = guideChannels.optJSONObject(i);
                if (channel == null) continue;
                String name = channel.optString("name");
                String id = channel.optString("id");
                row(name, () -> {
                    String[] modes = {"shuffle", "sequential", "chronological", "random", "source"};
                    String[] labels = {"Shuffle series and episodes", "Shuffle series, sequential episodes",
                        "Chronological", "Fully random", "Source order"};
                    int saved = Math.max(0, java.util.Arrays.asList(modes).indexOf(connection.channelOrder(id)));
                    int[] selected = {saved};
                    open(name, () -> {
                        for (int index = 0; index < labels.length; index++) {
                            int option = index;
                            row(choice(labels[index], option == selected[0]), () -> {
                                selected[0] = option;
                                redraw(true);
                            });
                        }
                        row("Save future schedule", () -> {
                            if (direct == connection && selected[0] != saved) refreshChannelSchedules(id, modes[selected[0]]);
                            onBackPressed();
                        });
                    });
                });
            }
        }

        private void account() {
            DirectGuide connection = direct;
            String type = connection == null ? "ChannelCast server" : connection.provider.plex() ? "Plex" : "Jellyfin";
            String name = connection == null ? getPreferences(MODE_PRIVATE).getString("managedViewer:" + base, "") :
                connection.provider.plex() ? connection.provider.name : connection.provider.name + "  ·  " + connection.provider.user;
            text(type + (name.isEmpty() ? "" : "  ·  " + name) + "\n" + base);
            if (connection != null && connection.provider.plex()) {
                row("Plex connection", () -> open("Plex connection", () -> {
                    row("Reconnect to Plex", () -> launch(() -> { endPlayback(); directSetup.plex(); }));
                    row("Connection diagnostics", () -> open("Plex connection diagnostics", () -> {
                        String report = DirectProvider.plexDiagnostics();
                        row("Copy report", () -> copyReport("Plex diagnostics", report));
                        text(report.isEmpty() ? "No connection events in this session." : report);
                    }));
                }));
            }
            row("Switch connection", () -> launch(MainActivity.this::switchConnection));
            row("Sign out", () -> open("Sign out", () -> {
                text("Sign out of ChannelCast?");
                row("Cancel", this::onBackPressed);
                row("Sign out", () -> launch(MainActivity.this::signOut));
            }));
        }

        private void appearance() {
            for (TvTheme.Preset preset : TvTheme.Preset.values()) {
                row(choice(preset.label, preset == TvTheme.current()), () -> {
                    if (preset == TvTheme.current()) return;
                    getPreferences(MODE_PRIVATE).edit().putString("appearanceTheme", preset.name()).apply();
                    applyAppearance(preset);
                    if (refreshPlayerPalette != null) refreshPlayerPalette.run();
                    updatePalette();
                    redraw(true);
                });
            }
        }

        private void updatePalette() {
            columns.setBackground(TvTheme.canvas());
            divider.setBackgroundColor(TvTheme.tint(TvTheme.primary(), 0x27));
            settingsTitle.setTextColor(TvTheme.primary());
            for (int i = 0; i < categoryButtons.length; i++) {
                categoryButtons[i].setTextColor(TvTheme.primary());
                categoryButtons[i].setBackground(focusBackground(i == selectedCategory ? TvTheme.selection() : TvTheme.surface()));
            }
            if (getWindow() != null)
                getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(TvTheme.background()));
        }

        private void remoteControls() {
            text("Choose a button to change what it does during Media3 playback. Arrow and OK shortcuts apply when the video is full-screen and player controls are hidden.");
            text("Back, number keys, and menu navigation keep their usual behaviour. Home, volume and power are handled by your TV. The experimental mpv player keeps its own controls.");
            row("Restore default controls", () -> {
                RemoteControls.reset(getPreferences(MODE_PRIVATE));
                redraw(true);
            });
            for (RemoteControls.Button button : RemoteControls.BUTTONS) {
                RemoteControls.Action current = RemoteControls.assigned(getPreferences(MODE_PRIVATE), button);
                String assignment = current == RemoteControls.Action.DEFAULT ? button.defaultAction().label : current.label;
                row(button.label() + "  ·  " + assignment, () -> open(button.label(), () -> editRemoteButton(button)));
            }
        }

        private void editRemoteButton(RemoteControls.Button button) {
            RemoteControls.Action selected = RemoteControls.assigned(getPreferences(MODE_PRIVATE), button);
            for (RemoteControls.Action action : RemoteControls.Action.values()) {
                String label = action == RemoteControls.Action.DEFAULT ? "Default · " + button.defaultAction().label : action.label;
                row(choice(label, action == selected), () -> {
                    RemoteControls.set(getPreferences(MODE_PRIVATE), button, action);
                    onBackPressed();
                });
            }
        }

        private void scaling() {
            boolean zoom = getPreferences(MODE_PRIVATE).getBoolean("zoomVideo", false);
            row(choice("Fit", !zoom), () -> setScaling(false));
            row(choice("Zoom", zoom), () -> setScaling(true));
        }

        private void setScaling(boolean zoom) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("zoomVideo", zoom).apply();
            if (playerView != null) applyVideoScaling();
            redraw(true);
        }

        private void engine() {
            boolean mpv = getPreferences(MODE_PRIVATE).getBoolean("plexMpvPlayback", false);
            row(choice("Media3", !mpv), () -> setEngine(false));
            row(choice("mpv (experimental)", mpv), () -> setEngine(true));
        }

        private void setEngine(boolean mpv) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("plexMpvPlayback", mpv).apply();
            redraw(true);
        }

        String choice(String label, boolean selected) {
            return selected ? "✓  " + label : label;
        }

        private void chooseLibraries() {
            DirectGuide connection = direct;
            String[][] names = {null};
            String[] error = {"Loading accessible libraries…"};
            boolean[][] checked = {null};
            TvSelection.Confirm[] save = {null};
            open("Select libraries", () -> {
                if (checked[0] == null) {
                    text(error[0]);
                    row("Back", this::onBackPressed);
                    return;
                }
                String[] labels = names[0];
                for (int i = 0; i < labels.length; i++) {
                    int index = i;
                    row(choice(labels[i], checked[0][i]), () -> {
                        checked[0][index] = !checked[0][index];
                        redraw(true);
                    });
                }
                row("Select all", () -> { java.util.Arrays.fill(checked[0], true); redraw(true); });
                row("Clear selection", () -> { java.util.Arrays.fill(checked[0], false); redraw(true); });
                row("Save and synchronise", () -> {
                    for (boolean selected : checked[0]) if (selected) {
                        save[0].apply(checked[0].clone());
                        onBackPressed();
                        return;
                    }
                    android.widget.Toast.makeText(MainActivity.this, "Select at least one library.", android.widget.Toast.LENGTH_SHORT).show();
                });
            });
            Page loading = page;
            directSetup.loadLibraryChoices(connection, (labels, selected, confirm) -> {
                if (!isShowing() || page != loading) return;
                names[0] = labels;
                checked[0] = selected;
                save[0] = confirm;
                redraw(true);
            }, message -> {
                if (!isShowing() || page != loading) return;
                error[0] = message;
                redraw(true);
            });
        }

        private void diagnosticsPage() {
            String[] report = {"Loading diagnostics…"};
            open("Diagnostics", () -> {
                row("Copy report", () -> readDiagnosticReport(diagnosticHeader(),
                    value -> copyReport("ChannelCast diagnostics", value)));
                text(report[0]);
            });
            Page loading = page;
            readDiagnosticReport(diagnosticHeader(), value -> {
                if (!isShowing() || page != loading) return;
                report[0] = value;
                redraw(true);
            });
        }
    }

    private void copyReport(String label, String value) {
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, value));
    }

    private LinearLayout settingsColumn(LinearLayout columns, float weight) {
        ScrollView scroll = new ScrollView(this);
        columns.addView(scroll, new LinearLayout.LayoutParams(0, -1, weight));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(8), 0, dp(12), 0);
        scroll.addView(column);
        return column;
    }

    private void showMainMenu() {
        android.app.Dialog menu = new android.app.Dialog(this);
        menu.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(45), dp(30), dp(45), dp(24));
        content.setBackground(TvTheme.canvas());
        TextView title = guideLabel("", TvTheme.TITLE, TvTheme.primary());
        title.setTypeface(TvTheme.MEDIUM);
        TvTheme.setWordmark(title, "");
        content.addView(title, -1, dp(52));
        String[] labels = {"Return to TV", "Programme Guide", "Channel Builder",
            "Manage Channels", "Settings", "What's On"};
        Runnable[] actions = {() -> {}, this::showChannels, this::showStationBuilder,
            this::channelManagement, this::showTvSettings, this::showWhatsOn};
        Button first = null;
        LinearLayout row = null;
        int count = 0;
        for (int index = player == null ? 1 : 0; index < labels.length; index++) {
            if (count++ % 2 == 0) {
                row = new LinearLayout(this);
                content.addView(row, -1, dp(80));
            }
            Runnable action = actions[index];
            Button tile = programmeTile(labels[index], TvTheme.surface(), false, () -> {
                menu.dismiss();
                action.run();
            });
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(0, -1, 1);
            bounds.setMargins(dp(4), dp(4), dp(4), dp(4));
            row.addView(tile, bounds);
            if (first == null) first = tile;
        }
        menu.setContentView(content);
        if (menu.getWindow() != null) menu.getWindow().setWindowAnimations(0);
        menu.show();
        if (menu.getWindow() != null) menu.getWindow().setLayout(-1, -1);
        if (first != null) first.requestFocus();
    }

    private void showWhatsOn() {
        DirectGuide source = direct;
        if (source == null) {
            openWhatsOn(guideChannels == null ? new JSONArray() : guideChannels);
            return;
        }
        long now = scheduleNow();
        load(() -> source.discoveryWindow(now, now + 30 * 60000L), data -> {
            if (direct == source && !isFinishing()) openWhatsOn((JSONArray)data);
        });
    }

    FrameLayout mediaBrowserScreen(String title, Runnable previous, View sidebar) {
        screen(title, previous);
        View content = (View)layout.getParent();
        ((ViewGroup)content.getParent()).removeView(content);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(TvTheme.background());
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout.LayoutParams body = new FrameLayout.LayoutParams(-1, -1);
        body.setMarginStart(dp(62));
        frame.addView(pane, body);
        frame.addView(sidebar, new FrameLayout.LayoutParams(dp(62), -1, Gravity.START));
        setContentView(frame);
        return frame;
    }

    void pinBrowserHero(View hero, int height) {
        View scroll = (View)layout.getParent();
        LinearLayout pane = (LinearLayout)scroll.getParent();
        pane.addView(hero, 0, new LinearLayout.LayoutParams(-1, dp(height)));
        layout.setPadding(dp(26), 0, dp(22), 0);
    }

    void mountBrowserCatalogue(View grid) {
        View scroll = (View)layout.getParent();
        LinearLayout pane = (LinearLayout)scroll.getParent();
        scroll.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, 0, 1);
        size.setMarginStart(dp(26));
        size.setMarginEnd(dp(22));
        pane.addView(grid, size);
    }

    private PlexTimelineSession browserPlexTimeline;
    private record BrowserStop(DirectGuide source, PlexTimelineSession timeline) {}
    private volatile BrowserStop browserStop;

    void awaitBrowserProgress(DirectGuide source) throws InterruptedException {
        BrowserStop pending = browserStop;
        if (pending != null && pending.source() == source) {
            pending.timeline().awaitStop();
            if (browserStop == pending) browserStop = null;
        }
    }

    private void rememberBrowserStop(PlexTimelineSession timeline) {
        if (timeline != null && direct != null) browserStop = new BrowserStop(direct, timeline);
    }

    private void reportBrowserTimeline(boolean stopped) {
        if (browserPlexTimeline == null || player == null) return;
        long duration = player.getDuration();
        if (duration <= 0) duration = progressDuration;
        long position = player.getPlaybackState() == Player.STATE_ENDED && duration > 0
            ? duration : player.getCurrentPosition();
        String state = stopped ? "stopped" : !player.getPlayWhenReady() ? "paused" :
            player.getPlaybackState() == Player.STATE_BUFFERING ? "buffering" : "playing";
        browserPlexTimeline.report(state, position, duration);
        if (stopped) {
            rememberBrowserStop(browserPlexTimeline);
            browserPlexTimeline = null;
        }
    }

    private Runnable mediaBrowserReturn;

    private void showMediaBrowser() {
        if (whatsOnPage != null) whatsOnPage.dismiss();
        endPlayback();
        DirectGuide source = direct;
        if (source == null) {
            screen("Media Browser", this::showWhatsOn);
            heading("Connect directly to Plex or Jellyfin to browse a media library.", TvTheme.DESCRIPTION, TvTheme.secondary());
            button("Back to What’s On", this::showWhatsOn).requestFocus();
            return;
        }
        new MediaBrowser(this, source, this::showWhatsOn).open();
    }

    void playBrowserMedia(DirectGuide source, JSONObject programme, boolean fromStart, Runnable returnToDetails) {
        if (!usesDirect(source) || !foreground) return;
        endPlayback();
        viewGeneration++;
        mediaBrowserReturn = returnToDetails;
        channelId = "";
        channelName = "Media Browser";
        back = this::finishBrowserPlayback;
        requestPlayback(programme, false, false, fromStart ? 0 : programme.optLong("resumeMs"),
            fromStart ? "browser_restart" : "initial");
    }

    private void finishBrowserPlayback() {
        Runnable returnToDetails = mediaBrowserReturn;
        endPlayback();
        if (returnToDetails != null) returnToDetails.run();
    }

    private final ExecutorService browserHeroNetwork = Executors.newSingleThreadExecutor();

    java.util.concurrent.Future<?> loadBrowserHero(DirectGuide source, String id, String still,
            java.util.function.Consumer<DirectProvider.BrowserArtwork> display) {
        long generation = viewGeneration;
        android.app.ActivityManager memory = getSystemService(android.app.ActivityManager.class);
        int width = getResources().getDisplayMetrics().widthPixels >= 3000 && memory != null && !memory.isLowRamDevice()
            ? 3840 : 1920;
        return browserHeroNetwork.submit(() -> {
            if (generation != viewGeneration || Thread.currentThread().isInterrupted()) return;
            DirectProvider.BrowserArtwork result;
            try { result = source.provider.browserHeroArtwork(id, still, width); }
            catch (Exception ignored) { result = new DirectProvider.BrowserArtwork(null, null, ""); }
            if (Thread.currentThread().isInterrupted()) return;
            DirectProvider.BrowserArtwork artwork = result;
            runOnUiThread(() -> {
                if (generation == viewGeneration && direct == source && !isFinishing()) display.accept(artwork);
            });
        });
    }

    void loadBrowserThumbnail(DirectGuide source, String id, String item, boolean landscape, boolean episode,
            java.util.function.Consumer<Bitmap> display) {
        long generation = viewGeneration;
        browserArtworkNetwork.execute(() -> {
            if (generation != viewGeneration || Thread.currentThread().isInterrupted()) return;
            Bitmap result;
            try { result = source.provider.browserThumbnail(id, item, landscape, episode); }
            catch (Exception ignored) { result = null; }
            Bitmap artwork = result;
            runOnUiThread(() -> {
                if (generation == viewGeneration && direct == source && !isFinishing()) display.accept(artwork);
            });
        });
    }

    void loadBrowserArtwork(DirectGuide source, String id, java.util.function.Consumer<Bitmap> display) {
        long generation = viewGeneration;
        browserArtworkNetwork.execute(() -> {
            if (generation != viewGeneration || Thread.currentThread().isInterrupted()) return;
            try {
                Bitmap bitmap = source.provider.stationPoster(id, 208, 312);
                runOnUiThread(() -> {
                    if (bitmap != null && generation == viewGeneration && direct == source && !isFinishing())
                        display.accept(bitmap);
                });
            } catch (Exception ignored) { }
        });
    }

    private WhatsOnPage whatsOnPage;

    private void openWhatsOn(JSONArray current) {
        String last = player != null ? playerChannel : getPreferences(MODE_PRIVATE)
            .getString("lastTuned:" + channelPrefsKey(), "");
        JSONObject preferences = channelPreferences();
        JSONArray available = orderedChannels(current, preferences, false);
        if (direct == null) {
            JSONArray saved = DirectProvider.array(preferences, "favourites");
            java.util.Set<String> favouriteIds = new java.util.HashSet<>();
            for (int i = 0; i < saved.length(); i++) favouriteIds.add(saved.optString(i));
            JSONArray decorated = new JSONArray();
            for (int i = 0; i < available.length(); i++) {
                JSONObject station = available.optJSONObject(i);
                try {
                    JSONObject copy = new JSONObject(station.toString());
                    copy.put("favourite", favouriteIds.contains(station.optString("id")));
                    decorated.put(copy);
                } catch (org.json.JSONException invalid) { decorated.put(station); }
            }
            available = decorated;
        }
        boolean hasFavourites = false;
        for (int i = 0; i < available.length(); i++) {
            if (available.optJSONObject(i).optBoolean("favourite")) hasFavourites = true;
        }
        JSONArray ordered = new JSONArray();
        JSONObject first = null;
        for (int i = 0; i < available.length(); i++) {
            JSONObject station = available.optJSONObject(i);
            if (station != null && java.util.Objects.equals(last, station.optString("id"))) first = station;
        }
        if (first != null) ordered.put(first);
        for (int i = 0; i < available.length(); i++) {
            JSONObject station = available.optJSONObject(i);
            if (station != null && station != first && (!hasFavourites || station.optBoolean("favourite"))) ordered.put(station);
        }
        JSONObject lastStation = first;
        java.util.Map<String, Runnable> actions = new java.util.LinkedHashMap<>();
        Runnable resume = () -> {
            if (player != null) returnToVideo();
            else if (lastStation != null) openStudioStation(lastStation.optString("id"), lastStation.optString("name"), true);
        };
        actions.put("Media Browser", this::showMediaBrowser);
        actions.put("TV Guide", this::showChannels);
        actions.put("Channel Builder", this::showStationBuilder);
        actions.put("Manage Channels", this::channelManagement);
        actions.put("Settings", this::showTvSettings);
        actions.put("Server and Libraries", this::accountSettings);
        String tuned = player == null ? null : playerChannel;
        WhatsOnPage page = new WhatsOnPage(this, ordered, scheduleNow(), tuned, (channel, programme) -> {
            String id = channel.optString("id");
            if (player != null && id.equals(playerChannel)) returnToVideo();
            else openStudioStation(id, channel.optString("name"), true);
        },
            this::requestDiscoveryArtwork, this::showChannels, actions);
        page.setOnCancelListener(dialog -> { if (lastStation == null && player == null) showChannels(); else resume.run(); });
        page.setDetailsLoader(this::loadWhatsOnDetails);
        if (whatsOnPage != null) whatsOnPage.dismiss();
        whatsOnPage = page;
        page.setOnDismissListener(dialog -> { if (whatsOnPage == page) whatsOnPage = null; });
        page.show();
    }

    private final LruCache<String, JSONObject> whatsOnDetails = new LruCache<>(48);

    private void loadWhatsOnDetails(JSONObject entry, boolean expanded, java.util.function.Consumer<JSONObject> display) {
        String id = entry.optString("id");
        if (!id.matches("[a-f0-9-]{36}/[0-9]+/[0-9]+")) return;
        String key = channelPrefsKey() + ":" + metadataKey(entry) + ":" + expanded;
        JSONObject cached = whatsOnDetails.get(key);
        if (cached != null) { display.accept(cached); return; }
        int separator = id.indexOf('/');
        String route = "/channels/" + id.substring(0, separator) + "/programmes" + id.substring(separator) + (expanded ? "/details?text=2" : direct == null ? "/details?text=1" : "/details");
        String auth = token;
        DirectGuide source = direct;
        detailsNetwork.execute(() -> {
            try {
                JSONObject details = (JSONObject) request("GET", route, null, auth);
                runOnUiThread(() -> {
                    if (source != direct || !java.util.Objects.equals(auth, token) || isFinishing()) return;
                    whatsOnDetails.put(key, details);
                    display.accept(details);
                });
            } catch (Exception ignored) { }
        });
    }

    private void requestDiscoveryArtwork(JSONObject channel, JSONObject programme,
            WhatsOnPage.ArtworkResult display) {
        String id = programme.optString("id");
        String itemId = programme.optString("itemId", id);
        Bitmap cached = programmeArtwork.get(itemId);
        if (cached != null) {
            display.accept(cached);
            return;
        }
        int separator = id.indexOf('/');
        if (separator < 1) {
            requestChannelArtwork(channel, display::accept);
            return;
        }
        DirectGuide source = direct;
        String auth = token;
        artworkNetwork.execute(() -> {
            Bitmap image = programmeArtwork.get(itemId);
            if (image == null) {
                try {
                    String route = "/channels/" + id.substring(0, separator) + "/programmes" +
                        id.substring(separator) + "/details";
                    JSONObject details = (JSONObject)request("GET", route, null, auth);
                    if (source != null) {
                        image = backdropBitmap(source, details.optString("backdrop"));
                        if (image == null) image = backdropBitmap(source, details.optString("parentBackdrop"));
                    }
                    if (image == null) image = decodeArtwork(details.optString("artwork"), 480);
                } catch (Exception ignored) {
                    // Keep the channel artwork or the title card when programme artwork is unavailable.
                }
            }
            Bitmap result = image;
            runOnUiThread(() -> {
                if (source != direct || !java.util.Objects.equals(auth, token) || isFinishing()) return;
                if (result == null) requestChannelArtwork(channel, display::accept);
                else {
                    programmeArtwork.put(itemId, result);
                    display.accept(result);
                }
            });
        });
    }

    private static LruCache<String, Bitmap> bitmapBudget(int bytes) {
        return new LruCache<String, Bitmap>(bytes) {
            @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
        };
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            artwork.evictAll();
            programmeArtwork.evictAll();
            guideBackdrops.evictAll();
        }
    }

    private void sleepTimer() {
        String[] labels = {"Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes", "90 minutes", "120 minutes"};
        int[] minutes = {0, 15, 30, 45, 60, 90, 120};
        long remaining = Math.max(0, sleepDeadline - android.os.SystemClock.elapsedRealtime());
        TvTheme.dialog(this).setTitle(remaining == 0 ? "Sleep timer" :
            "Sleep timer  ·  " + ((remaining + 59999) / 60000) + " min remaining")
            .setItems(labels, (dialog, choice) -> {
                progress.removeCallbacks(expireSleepTimer);
                long delay = minutes[choice] * 60000L;
                sleepDeadline = delay == 0 ? 0 : android.os.SystemClock.elapsedRealtime() + delay;
                if (delay != 0) progress.postDelayed(expireSleepTimer, delay);
                if (updateGuideClock != null) updateGuideClock.run();
            }).setNegativeButton("Cancel", null).show();
    }

    private int compatibilityProfile = -1;

    private int sourceHeight(JSONObject programme) {
        String resolution = programme.optString("resolution").toLowerCase(java.util.Locale.ROOT);
        if (resolution.equals("4k") || resolution.equals("2160p")) return 2160;
        if (resolution.matches("[0-9]{3,4}p")) return Integer.parseInt(resolution.substring(0, resolution.length() - 1));
        return 0;
    }

    private void qualityOptions() {
        qualityOptions(null);
    }

    private void qualityOptions(Runnable previous) {
        if (player == null || playingProgramme == null) return;
        long revision = tuneRevision;
        int height = sourceHeight(playingProgramme);
        if (!playingConverted && player.getVideoFormat() != null)
            height = Math.max(height, player.getVideoFormat().height);
        String[] labels = direct != null && height >= 1080 ?
            new String[]{"Original", "720p compatible", "1080p standard", "1080p high quality"} :
            new String[]{"Original", "720p compatible"};
        int selected = playingConverted ? Math.min(labels.length - 1, Math.max(0, compatibilityProfile) + 1) : 0;
        TvTheme.dialog(this).setTitle("Playback quality")
            .setSingleChoiceItems(labels, selected, (quality, index) -> {
                quality.dismiss();
                if (player == null || playingProgramme == null || switching || revision != tuneRevision) return;
                if (selected == index) { if (previous != null) previous.run(); return; }
                compatibilityProfile = index - 1;
                switchProgramme(playingProgramme, index != 0, playingLive, player.getCurrentPosition(),
                    "quality", android.os.SystemClock.elapsedRealtime());
            }).setNegativeButton("Cancel", (dialog, which) -> { if (previous != null) previous.run(); })
            .setOnCancelListener(dialog -> { if (previous != null) previous.run(); }).show();
    }

    private void accountSettings() {
        settingsCategory = 4;
        showTvSettings();
    }

    void plexConnectionDiagnostics(Runnable back) {
        String events = DirectProvider.plexDiagnostics();
        android.app.AlertDialog.Builder dialog = TvTheme.dialog(this).setTitle("Plex connection diagnostics")
            .setMessage(events.isEmpty() ? "No connection events in this session." : events)
            .setNeutralButton("Copy report", (popup, button) -> {
                android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Plex diagnostics", events));
                if (back != null) back.run();
            }).setPositiveButton("Back", (popup, button) -> { if (back != null) back.run(); });
        if (back != null) dialog.setOnCancelListener(popup -> back.run());
        dialog.show();
    }

    private String connectionMessage(Exception error) {
        if (error instanceof IllegalStateException) return error.getMessage();
        if (direct != null) return guideFailureMessage(error, direct.provider.kind);
        if (error instanceof javax.net.ssl.SSLException) return "Could not verify the server’s HTTPS certificate.";
        if (error instanceof java.net.UnknownHostException) return "Server name not found. Check the address.";
        if (error instanceof java.net.SocketTimeoutException) return "Connection timed out. Check the server address and network.";
        if (error instanceof java.net.ConnectException) return "Could not connect. Check that ChannelCast is running and the port is reachable.";
        return "Unable to reach ChannelCast. Check the server address and network.";
    }

    void restoreSession() {
        String saved = rememberedSession.read(base);
        if (saved == null) {
            restoreLiveOnStartup = false;
            returnChannel = null;
            signIn();
            return;
        }
        token = saved;
        if (returnChannel != null && resumePreviousChannel()) return;
        expireGuideWindows();
        long now = scheduleNow();
        long from = gridStart == 0 ? now - now % SLOT : gridStart;
        startupConnection("Connecting to ChannelCast Server…", 1200, reporter -> loadGuideWindow(from, saved), data -> {
            guideWindows.put(from, (JSONArray)data);
            syncManagedPreferences(() -> showGrid(from));
        });
    }

    private void signIn() {
        token = null;
        guideWindows.evictAll();
        screen("Sign in to ChannelCast", () -> finish());
        EditText user = new EditText(this);
        user.setHint("Username");
        user.setSingleLine(true);
        layout.addView(user);
        EditText password = new EditText(this);
        password.setHint("Password");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSingleLine(true);
        layout.addView(password);
        button("Sign in", () -> {
            JSONObject credentials = object("name", user.getText().toString().trim(), "password", password.getText().toString());
            password.setText("");
            load(() -> request("POST", "/auth/login", credentials.put("remember", true), null), data -> {
                token = ((JSONObject)data).optString("token");
                getPreferences(MODE_PRIVATE).edit().putString("managedViewer:" + base,
                    credentials.optString("name").toLowerCase(java.util.Locale.ROOT)).apply();
                if (!rememberedSession.save(base, token)) {
                    android.widget.Toast.makeText(this, "This TV could not save your sign-in.", android.widget.Toast.LENGTH_LONG).show();
                }
                syncManagedPreferences(this::showChannels);
            });
        });
        if (!BuildConfig.DEBUG) button("Change server", this::configureGateway);
        user.requestFocus();
    }

    private long scheduleNow() {
        long offset = gatewayClockOffset;
        return offset == 0 ? System.currentTimeMillis() : offset + android.os.SystemClock.elapsedRealtime();
    }

    void showChannels() {
        long now = scheduleNow();
        if (player != null && !guideVisible) {
            focusedProgramme = null;
            highlightedChannel = playerChannel;
            showGrid(now - now % SLOT);
            return;
        }
        showGrid(gridStart == 0 ? now - now % SLOT : gridStart);
    }

    private TextView guideLabel(String text, int size, int color) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setTypeface(TvTheme.REGULAR);
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setPadding(dp(9), 0, dp(8), 0);
        label.setSingleLine();
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return label;
    }

    private GradientDrawable rounded(int color, int border) {
        return TvTheme.panel(this, color, border, TvTheme.TILE_RADIUS);
    }

    private StateListDrawable focusBackground(int normal) {
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, rounded(TvTheme.selection(), TvTheme.focus()));
        background.addState(new int[0], rounded(normal, 0));
        return background;
    }

    private StateListDrawable playbackActionBackground() {
        int gold = TvTheme.Preset.ORIGINAL.focus;
        GradientDrawable glow = rounded(android.graphics.Color.TRANSPARENT, 0);
        glow.setStroke(dp(4), TvTheme.tint(gold, 0x45));
        GradientDrawable outline = rounded(android.graphics.Color.TRANSPARENT, gold);
        android.graphics.drawable.LayerDrawable focus = new android.graphics.drawable.LayerDrawable(
            new android.graphics.drawable.Drawable[]{glow, outline});
        focus.setLayerInset(1, dp(1), dp(1), dp(1), dp(1));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focus);
        states.addState(new int[]{android.R.attr.state_hovered}, focus.getConstantState().newDrawable().mutate());
        states.addState(new int[0], new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        states.setEnterFadeDuration(100);
        return states;
    }

    private Button programmeTile(String label, int fill, boolean past, Runnable action) {
        Button control = new Button(this);
        control.setText(label);
        control.setTextColor(past ? TvTheme.secondary() : TvTheme.primary());
        control.setTextSize(TvTheme.PROGRAMME);
        control.setTypeface(TvTheme.MEDIUM);
        control.setStateListAnimator(null);
        control.setAllCaps(false);
        control.setSingleLine();
        control.setEllipsize(android.text.TextUtils.TruncateAt.END);
        control.setMinWidth(0);
        control.setMinimumWidth(0);
        control.setPadding(dp(8), 0, dp(6), 0);
        control.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        control.setBackground(focusBackground(fill));
        control.setOnClickListener(ignored -> action.run());
        return control;
    }

    private String scheduleLabel(JSONObject programme) {
        DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
        long start = programme.optLong("startsAt");
        long end = programme.optLong("endsAt");
        int episode = programme.optInt("episode");
        String number = isEpisode(programme) ? "S" + programme.optInt("season") + " E" + episode + "  ·  " : "";
        return number + time.format(new Date(start)) + " – " + time.format(new Date(end));
    }

    private String initials(String name) {
        StringBuilder letters = new StringBuilder();
        for (String word : name.trim().split("\\s+")) {
            if (!word.isEmpty()) letters.appendCodePoint(word.codePointAt(0));
            if (letters.codePointCount(0, letters.length()) == 2) break;
        }
        return letters.toString().toUpperCase(java.util.Locale.ROOT);
    }

    private void setLogo(Bitmap bitmap, ImageView logo, TextView fallback) {
        logo.setImageBitmap(bitmap);
        logo.setVisibility(bitmap == null ? View.GONE : View.VISIBLE);
        if (fallback != null) fallback.setVisibility(bitmap == null ? View.VISIBLE : View.GONE);
    }

    private void addCachedLogo(JSONObject channel, ImageView logo, TextView fallback) {
        setLogo(artwork.get(channel.optString("id")), logo, fallback);
    }

    private void showChannelArtwork(JSONObject channel, ImageView image, TextView tile, ImageView selectedLogo) {
        long revision = ++artworkRevision;
        long generation = viewGeneration;
        tile.setText(initials(channel.optString("name")));
        setLogo(null, image, tile);
        setLogo(null, selectedLogo, null);
        if (!channel.optBoolean("hasArtwork")) return;
        requestChannelArtwork(channel, bitmap -> {
            if (generation != viewGeneration || revision != artworkRevision || isFinishing()) return;
            setLogo(bitmap, image, tile);
            setLogo(bitmap, selectedLogo, null);
        });
    }

    private void requestChannelArtwork(JSONObject channel, ShowArtwork display) {
        if (!channel.optBoolean("hasArtwork")) return;
        String id = channel.optString("id");
        Bitmap cached = artwork.get(id);
        if (cached != null) {
            display.accept(cached);
            return;
        }
        java.util.List<ShowArtwork> waiting = pendingArtwork.get(id);
        if (waiting != null) {
            if (waiting.size() == 8) waiting.remove(0);
            waiting.add(display);
            return;
        }
        if (pendingArtwork.size() >= 24) return;
        DirectGuide source = direct;
        String auth = token;
        pendingArtwork.put(id, new java.util.ArrayList<>(java.util.Collections.singletonList(display)));
        artworkNetwork.execute(() -> {
            Bitmap loaded = null;
            try {
                if (source != null) {
                    int style = channel.optInt("artStyle");
                    if (style == 0) loaded = source.provider.stationPoster(channel.optString("artId"));
                    else loaded = studioLogo(channel.optString("name"), style);
                } else {
                    JSONObject result = (JSONObject)request("GET", "/channels/" + id + "/art", null, auth);
                    loaded = decodeArtwork(result.optString("thumbnail"), 160);
                }
            } catch (Exception ignored) {
                // Initials remain available when a channel logo cannot be loaded.
            }
            Bitmap bitmap = loaded;
            runOnUiThread(() -> {
                java.util.List<ShowArtwork> consumers = pendingArtwork.remove(id);
                if (bitmap == null || source != direct || !java.util.Objects.equals(auth, token) || isFinishing()) return;
                artwork.put(id, bitmap);
                if (consumers != null) {
                    for (ShowArtwork consumer : consumers) consumer.accept(bitmap);
                }
            });
        });
    }

    private Bitmap studioLogo(String name, int style) {
        int[] colors = {TvTheme.tile(), 0xff184b7b, 0xff513577, 0xff166571};
        Bitmap image = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(image);
        canvas.drawColor(colors[Math.max(0, Math.min(3, style))]);
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(TvTheme.primary());
        paint.setTypeface(TvTheme.MEDIUM);
        paint.setTextSize(33);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        canvas.drawText(initials(name), 80, 45 - (paint.ascent() + paint.descent()) / 2, paint);
        return image;
    }

    private Bitmap decodeArtwork(String data, int maxEdge) {
        int comma = data.indexOf(',');
        if (comma < 0 || !data.startsWith("data:image/")) return null;
        byte[] bytes = Base64.decode(data.substring(comma + 1), Base64.DEFAULT);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth > 8192 || options.outHeight > 8192) return null;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > maxEdge) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private void showGrid(long from) {
        stopGuideBackdrop();
        clearSeekFeedback();
        closeMiniGuide();
        expireGuideWindows();
        boolean preview = player != null;
        if (layout != guideShell || guideShell == null || !guideShell.isAttachedToWindow() ||
            guideShellPreview != preview || preview && !guideVisible) createGuideShell(preview);
        ++viewGeneration;
        String auth = token;
        JSONArray cached = guideWindows.get(from);
        if (cached == null) load(() -> loadGuideWindow(from, auth), data -> renderGuideWindow.render(from, (JSONArray)data));
        else renderGuideWindow.render(from, cached);
    }

    private LinearLayout createGuideNavigation() {
        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = guideLabel("", TvTheme.EPISODE, TvTheme.primary());
        TvTheme.setWordmark(brand, "");
        brand.setTypeface(TvTheme.MEDIUM);
        android.graphics.drawable.Drawable mark = getDrawable(R.drawable.startup_mark);
        mark.setBounds(0, 0, dp(24), dp(24));
        brand.setCompoundDrawables(mark, null, null, null);
        brand.setCompoundDrawablePadding(dp(6));
        navigation.addView(brand, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout timeBlock = new LinearLayout(this);
        timeBlock.setOrientation(LinearLayout.VERTICAL);
        timeBlock.setGravity(Gravity.CENTER_VERTICAL);
        TextView clock = guideLabel("", TvTheme.CHANNEL, TvTheme.primary());
        TextView date = guideLabel("", 11, TvTheme.secondary());
        TextView sleep = guideLabel("", 10, TvTheme.focus());
        for (TextView label : new TextView[]{clock, date, sleep}) {
            label.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            label.setPadding(0, 0, 0, 0);
            timeBlock.addView(label);
        }
        navigation.addView(timeBlock, new LinearLayout.LayoutParams(dp(105), -1));
        updateGuideClock = new Runnable() {
            @Override public void run() {
                timeBlock.removeCallbacks(this);
                if (!timeBlock.isAttachedToWindow()) return;
                long now = scheduleNow();
                Date instant = new Date(now);
                clock.setText(DateFormat.getTimeInstance(DateFormat.SHORT).format(instant));
                date.setText(new java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(instant));
                long remaining = sleepDeadline - android.os.SystemClock.elapsedRealtime();
                showText(sleep, remaining > 0 ? "◷  Sleep in " + ((remaining + 59999) / 60000) + " min" : "");
                long update = 60000 - now % 60000;
                if (remaining > 0) update = Math.min(update, (remaining - 1) % 60000 + 1);
                timeBlock.postDelayed(this, update);
            }
        };
        Runnable clockUpdate = updateGuideClock;
        timeBlock.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                view.post(clockUpdate);
            }

            @Override public void onViewDetachedFromWindow(View view) {
                view.removeCallbacks(clockUpdate);
                if (updateGuideClock == clockUpdate) updateGuideClock = null;
            }
        });
        return navigation;
    }

    private void showStartupHome() {
        if ((!restoreLiveOnStartup && returnChannel == null) || !foreground || player != null) return;
        restoreLiveOnStartup = false;
        if (!resumePreviousChannel()) showWhatsOn();
    }

    private boolean resumePreviousChannel() {
        ReturnChannel previous = returnChannel;
        if (previous == null || !foreground || active) return false;
        returnChannel = null;
        if (!channelPrefsKey().equals(previous.scope()) || !previous.id().matches("[a-f0-9-]{36}") ||
                studioStationHidden(previous.id())) return false;

        channelId = previous.id();
        channelName = previous.name();
        startingLastChannel = true;
        active = true;
        restoreLiveOnStartup = false;
        setScreenAwake(true);
        long revision = ++tuneRevision;
        long started = android.os.SystemClock.elapsedRealtime();
        String auth = token;
        DirectGuide source = direct;
        tuneLookup.execute(() -> {
            JSONObject found = null;
            Exception failure = null;
            try { found = lookupProgramme(previous.id(), scheduleNow(), auth); }
            catch (Exception error) { failure = error; }
            JSONObject programme = found;
            Exception error = failure;
            runOnUiThread(() -> {
                if (revision != tuneRevision || !foreground || !active || direct != source || isFinishing()) return;
                if (error instanceof SessionRejected) {
                    endPlayback();
                    rememberedSession.clear();
                    signIn();
                } else if (programme == null || programme.optLong("endsAt") <= scheduleNow()) {
                    stopWithPlaybackNotice("The last channel is unavailable right now.");
                } else {
                    tuneProgrammeStream(programme, false, true, LIVE_POSITION, revision, started, "resume_channel");
                }
            });
        });
        return true;
    }

    void manageGeneratedChannels(DirectGuide guide) {
        if (direct == guide) directSetup.manage(guide);
    }

    private void showStationBuilder() {
        new StationStudio(this, direct).show();
    }

    private JSONObject displayedNumbers = new JSONObject();

    int studioStationNumber(String id) { return displayedNumbers.optInt(id); }

    void studioStationChanged(String id) {
        artwork.remove(id);
        refreshVisibleGuide();
    }

    boolean studioStationHidden(String id) {
        JSONArray hidden = DirectProvider.array(channelPreferences(), "hidden");
        for (int i = 0; i < hidden.length(); i++) if (id.equals(hidden.optString(i))) return true;
        return false;
    }

    void toggleStudioStation(String id) {
        JSONObject preferences = channelPreferences();
        JSONArray previous = DirectProvider.array(preferences, "hidden");
        JSONArray hidden = new JSONArray();
        boolean found = false;
        for (int i = 0; i < previous.length(); i++) {
            String channel = previous.optString(i);
            if (channel.equals(id)) found = true;
            else hidden.put(channel);
        }
        if (!found) hidden.put(id);
        saveChannelChoice(preferences, "hidden", hidden);
    }

    void moveStudioStationFirst(String id) {
        JSONObject preferences = channelPreferences();
        JSONArray order = new JSONArray().put(id);
        JSONArray previous = orderedChannels(channelDirectory(), preferences, true);
        for (int i = 0; i < previous.length(); i++) {
            String channel = previous.optJSONObject(i).optString("id");
            if (!channel.equals(id)) order.put(channel);
        }
        saveChannelChoice(preferences, "order", order);
    }

    void openStudioStation(String id, String name, boolean play) {
        if (channelManagementPage != null) channelManagementPage.dismiss();
        if (studioStationHidden(id)) toggleStudioStation(id);
        if (!play) {
            long now = scheduleNow();
            highlightedChannel = id;
            guidePageChannel = id;
            focusedProgramme = null;
            pageDirection = 1;
            showGrid(now - now % SLOT);
            return;
        }
        if (player != null) {
            if (guideVisible) returnToVideo();
            tuneChannel(DirectProvider.json("id", id, "name", name));
            return;
        }
        if (status == null) screen("Tuning " + name, this::showChannels);
        load(() -> lookupProgramme(id, scheduleNow(), token), value -> {
            if (value == null) { message("No programme is scheduled right now."); return; }
            channelId = id;
            channelName = name;
            tuneProgramme((JSONObject)value);
        });
    }

    private boolean televisionProgramme(JSONObject programme) {
        String type = programme.optString("mediaType");
        if ("movie".equalsIgnoreCase(type)) return false;
        if ("episode".equalsIgnoreCase(type) || "series".equalsIgnoreCase(type)) return true;
        return !programme.optString("seriesTitle").isEmpty() || !programme.optString("showId").isEmpty() ||
            !programme.optString("seriesId").isEmpty() || isEpisode(programme);
    }

    private boolean isEpisode(JSONObject programme) {
        return !"movie".equalsIgnoreCase(programme.optString("mediaType")) && programme.optInt("episode") > 0;
    }

    private void createGuideShell(boolean preview) {
        guideScroll = null;
        boolean openingPreview = !guideVisible && preview;
        guideVisible = preview;
        back = this::showMainMenu;
        layout = new LinearLayout(this);
        guideShell = layout;
        guideShellPreview = preview;
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(TvTheme.background());
        layout.setPadding(dp(TvTheme.SAFE_HORIZONTAL), dp(TvTheme.SAFE_VERTICAL),
            dp(TvTheme.SAFE_HORIZONTAL), dp(TvTheme.SAFE_VERTICAL));
        if (guideVisible) {
            if (guideLayer != null) playbackRoot.removeView(guideLayer);
            guideLayer = layout;
            playbackRoot.addView(guideLayer, 0, new FrameLayout.LayoutParams(-1, -1));
            playerView.hideController();
            playerView.setUseController(false);
            applyVideoScaling();
            videoFrame.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            videoFrame.setFocusable(true);
            videoFrame.setContentDescription("Return to full-screen playback");
            videoFrame.setOnClickListener(ignored -> returnToVideo());
            previewLabel.setVisibility(View.VISIBLE);
            if (openingPreview) logGuidePlayback("open");
        } else setContentView(layout);
        layout.addView(createGuideNavigation(), new LinearLayout.LayoutParams(-1, dp(GUIDE_NAVIGATION_HEIGHT)));
        int availableWidth = getResources().getDisplayMetrics().widthPixels - dp(TvTheme.SAFE_HORIZONTAL * 2);
        int channelWidth = Math.min(dp(TvTheme.CHANNEL_WIDTH), availableWidth / 4);
        int columnWidth = (availableWidth - channelWidth) / GUIDE_SLOTS;
        int artworkWidth = Math.min(dp(368), availableWidth * 40 / 100);
        int artworkHeight = artworkWidth * 9 / 16;
        int spotlightHeight = Math.max(dp(188), artworkHeight);
        LinearLayout spotlight = new LinearLayout(this);
        spotlight.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout summary = new LinearLayout(this);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setGravity(Gravity.TOP);
        summary.setPadding(0, dp(TvTheme.GAP), dp(TvTheme.GAP * 2), 0);
        LinearLayout channelLine = new LinearLayout(this);
        channelLine.setGravity(Gravity.CENTER_VERTICAL);
        ImageView selectedLogo = new ImageView(this);
        selectedLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        selectedLogo.setVisibility(View.GONE);
        channelLine.addView(selectedLogo, dp(TvTheme.LOGO_SIZE), dp(TvTheme.LOGO_SIZE));
        TextView selectedChannel = guideLabel("", TvTheme.CHANNEL, TvTheme.primary());
        selectedChannel.setTypeface(TvTheme.MEDIUM);
        selectedChannel.setMaxWidth((availableWidth - artworkWidth) * 3 / 4);
        channelLine.addView(selectedChannel, new LinearLayout.LayoutParams(-2, -1));
        TextView liveBadge = guideLabel("●  LIVE", TvTheme.META, TvTheme.live());
        liveBadge.setTypeface(TvTheme.MEDIUM);
        liveBadge.setVisibility(View.GONE);
        channelLine.addView(liveBadge, new LinearLayout.LayoutParams(-2, -1));
        TextView reviewScores = guideLabel("", TvTheme.META, TvTheme.secondary());
        reviewScores.setPadding(dp(TvTheme.GAP), 0, 0, 0);
        reviewScores.setVisibility(View.GONE);
        channelLine.addView(reviewScores, new LinearLayout.LayoutParams(-2, -1));
        TextView selectedTitle = guideLabel("Choose a programme", TvTheme.TITLE, TvTheme.primary());
        selectedTitle.setTypeface(TvTheme.MEDIUM);
        TextView episode = guideLabel("", TvTheme.EPISODE, TvTheme.primary());
        TextView facts = guideLabel("", TvTheme.META, TvTheme.secondary());
        TextView selectedTime = guideLabel("", TvTheme.TIME, TvTheme.secondary());
        TextView synopsis = guideLabel("", TvTheme.DESCRIPTION, TvTheme.secondary());
        synopsis.setSingleLine(false);
        synopsis.setGravity(Gravity.TOP);
        synopsis.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int fit = Math.max(1, (bottom - top - synopsis.getCompoundPaddingTop() -
                synopsis.getCompoundPaddingBottom()) / synopsis.getLineHeight());
            if (synopsis.getMaxLines() != fit) synopsis.setMaxLines(fit);
        });
        ProgressBar elapsed = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        elapsed.setMax(1000);
        elapsed.setProgressTintList(android.content.res.ColorStateList.valueOf(TvTheme.accent()));
        elapsed.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(TvTheme.selection()));
        elapsed.setVisibility(View.GONE);
        summary.addView(channelLine, new LinearLayout.LayoutParams(-1, dp(25)));
        summary.addView(selectedTitle, new LinearLayout.LayoutParams(-1, dp(38)));
        LinearLayout episodeLine = new LinearLayout(this);
        episodeLine.setGravity(Gravity.CENTER_VERTICAL);
        episode.setMaxWidth((availableWidth - artworkWidth) * 2 / 5);
        episodeLine.addView(episode, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout metadata = new LinearLayout(this);
        metadata.setOrientation(LinearLayout.VERTICAL);
        metadata.addView(facts, new LinearLayout.LayoutParams(-1, -2));
        metadata.addView(selectedTime, new LinearLayout.LayoutParams(-1, -2));
        episodeLine.addView(metadata, new LinearLayout.LayoutParams(0, -2, 1));
        summary.addView(episodeLine, new LinearLayout.LayoutParams(-1, -2));
        summary.addView(synopsis, new LinearLayout.LayoutParams(-1, 0, 1));
        for (TextView detail : new TextView[] {episode, facts, selectedTime, synopsis}) {
            detail.setVisibility(View.GONE);
        }
        LinearLayout.LayoutParams progressSpace = new LinearLayout.LayoutParams(-1, dp(3));
        progressSpace.setMargins(dp(TvTheme.GAP), dp(4), dp(TvTheme.GAP), dp(4));
        summary.addView(elapsed, progressSpace);
        FrameLayout summaryPanel = new FrameLayout(this);
        ImageView backdrop = new ImageView(this);
        guideBackdropView = backdrop;
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        summaryPanel.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View textShade = new View(this);
        textShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{TvTheme.tint(TvTheme.background(), 0xfa), TvTheme.tint(TvTheme.background(), 0xbf),
                TvTheme.tint(TvTheme.background(), 0x28)}));
        summaryPanel.addView(textShade, new FrameLayout.LayoutParams(-1, -1));
        View edgeShade = new View(this);
        edgeShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{TvTheme.transparent(), TvTheme.background()}));
        summaryPanel.addView(edgeShade, new FrameLayout.LayoutParams(dp(16), -1, Gravity.END));
        View bottomShade = new View(this);
        bottomShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{TvTheme.transparent(), TvTheme.background()}));
        summaryPanel.addView(bottomShade, new FrameLayout.LayoutParams(-1, dp(56), Gravity.BOTTOM));
        summaryPanel.addView(summary, new FrameLayout.LayoutParams(-1, -1));
        spotlight.addView(summaryPanel, new LinearLayout.LayoutParams(0, -1, 1));
        FrameLayout artworkTile = new FrameLayout(this);
        artworkTile.setBackgroundColor(TvTheme.surface());
        artworkTile.setClipToOutline(true);
        TextView initials = guideLabel("", TvTheme.TITLE, TvTheme.secondary());
        initials.setGravity(Gravity.CENTER);
        initials.setTypeface(TvTheme.MEDIUM);
        artworkTile.addView(initials, new FrameLayout.LayoutParams(-1, -1));
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setVisibility(View.GONE);
        artworkTile.addView(art, new FrameLayout.LayoutParams(-1, -1));
        ImageView programmeImage = new ImageView(this);
        programmeImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        programmeImage.setVisibility(View.GONE);
        artworkTile.addView(programmeImage, new FrameLayout.LayoutParams(-1, -1));
        spotlight.addView(artworkTile, new LinearLayout.LayoutParams(artworkWidth, artworkHeight));
        if (guideVisible) {
            FrameLayout.LayoutParams previewBounds = new FrameLayout.LayoutParams(artworkWidth, artworkHeight,
                Gravity.TOP | Gravity.RIGHT);
            previewBounds.rightMargin = dp(TvTheme.SAFE_HORIZONTAL);
            previewBounds.topMargin = dp(TvTheme.SAFE_VERTICAL + GUIDE_NAVIGATION_HEIGHT) + (spotlightHeight - artworkHeight) / 2;
            videoFrame.setLayoutParams(previewBounds);
        }
        layout.addView(spotlight, new LinearLayout.LayoutParams(-1, spotlightHeight));
        status = heading("", TvTheme.DESCRIPTION, TvTheme.secondary());
        status.setVisibility(View.GONE);
        FrameLayout schedule = new FrameLayout(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        schedule.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        layout.addView(schedule, new LinearLayout.LayoutParams(-1, 0, 1));
        renderGuideWindow = (from, data) -> {
            long renderingStarted = android.os.SystemClock.elapsedRealtime();
            int previousScroll = guideScroll == null ? 0 : guideScroll.getScrollY();
            boolean preserveScroll = gridStart != from;
            gridStart = from;
            int direction = pageDirection;
            pageDirection = 0;
            long to = from + GUIDE_SLOTS * SLOT;
            grid.removeAllViews();
            while (schedule.getChildCount() > 1) schedule.removeViewAt(1);
            ScrollView scroll = new ScrollView(this);
            guideScroll = scroll;
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setFocusable(false);
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(rows);
            JSONObject[] focusEntry = new JSONObject[1];
            String auth = token;
            JSONArray channels = visibleChannels(data);
            unfilteredRows = data;
            guideWindows.put(from, unfilteredRows);
            guideChannels = channels;
            guideProgrammesFresh = true;
            if (channels.length() == 0) {
                status.setVisibility(View.VISIBLE);
                status.setText("No enabled channels are available.");
                selectedTitle.setText("Choose a programme");
                showText(synopsis, "");
                return;
            }
            status.setVisibility(View.GONE);
            LinearLayout times = new LinearLayout(this);
            times.setGravity(Gravity.BOTTOM);
            times.setBackgroundColor(TvTheme.background());
            DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
            times.addView(guideLabel(DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(from)),
                TvTheme.TIME, TvTheme.secondary()), channelWidth, dp(24));
            for (int slot = 0; slot < GUIDE_SLOTS; slot++) {
                times.addView(guideLabel(time.format(new Date(from + slot * SLOT)), TvTheme.TIME, TvTheme.secondary()),
                    columnWidth, dp(24));
            }
            grid.addView(times, -1, dp(TvTheme.TIMELINE_HEIGHT));
            grid.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            Button[] first = new Button[1];
            Button[] firstLive = new Button[1];
            Button[] returnFocus = new Button[1];
            Button[] sameChannel = new Button[1];
            Button[] currentChannelLive = new Button[1];
            int rowHeight = dp(TvTheme.ROW_HEIGHT);
            long currentTime = scheduleNow();
            long generation = viewGeneration;
            JSONObject numbers = displayedNumbers;
            java.util.List<Runnable> renderRows = new java.util.ArrayList<>();
            for (int i = 0; i < channels.length(); i++) {
                JSONObject channel = channels.optJSONObject(i);
                String name = channel.optString("name");
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                rows.addView(row, -1, rowHeight);
                renderRows.add(() -> {
                    if (row.getChildCount() != 0) return;
                    LinearLayout station = new LinearLayout(this);
                    station.setGravity(Gravity.CENTER_VERTICAL);
                    boolean playingChannel = player != null && channel.optString("id").equals(lastPlayingChannel);
                    station.setBackground(TvTheme.panel(this, TvTheme.surface(), playingChannel ? TvTheme.focus() : channel.optBoolean("seasonal") ? TvTheme.accent() : 0, 0));
                    TextView numberLabel = guideLabel(String.format(java.util.Locale.ROOT, playingChannel ? "▶ %02d" : "%02d",
                        numbers == null ? 0 : numbers.optInt(channel.optString("id"))),
                        TvTheme.META, playingChannel ? TvTheme.focus() : TvTheme.secondary());
                    numberLabel.setPadding(dp(6), 0, dp(2), 0);
                    station.addView(numberLabel, dp(60), -1);
                    LinearLayout stationName = new LinearLayout(this);
                    stationName.setOrientation(LinearLayout.VERTICAL);
                    stationName.setGravity(Gravity.CENTER_VERTICAL);
                    stationName.addView(guideLabel(name, TvTheme.CHANNEL, TvTheme.primary()));
                    if (playingChannel)
                        stationName.addView(guideLabel("NOW PLAYING", 10, TvTheme.focus()));
                    station.addView(stationName, new LinearLayout.LayoutParams(0, -1, 1));
                    row.addView(station, channelWidth, dp(TvTheme.ROW_HEIGHT));
                    FrameLayout programmes = new FrameLayout(this);
                    programmes.setBackgroundColor(TvTheme.surface());
                    row.addView(programmes, columnWidth * GUIDE_SLOTS, dp(TvTheme.ROW_HEIGHT));
                    View separator = new View(this);
                    separator.setBackgroundColor(TvTheme.selection());
                    FrameLayout.LayoutParams rule = new FrameLayout.LayoutParams(-1, dp(1), Gravity.BOTTOM);
                    programmes.addView(separator, rule);
                    JSONArray entries = channel.optJSONArray("programmes");
                    if (entries == null || entries.length() == 0) {
                        programmes.addView(guideLabel("No scheduled programmes", TvTheme.META, TvTheme.secondary()));
                        return;
                    }
                    for (int j = 0; j < entries.length(); j++) {
                        JSONObject entry = entries.optJSONObject(j);
                        boolean live = entry.optLong("startsAt") <= currentTime && currentTime < entry.optLong("endsAt");
                        int left = (int)((Math.max(from, entry.optLong("startsAt")) - from) * columnWidth / SLOT);
                        int right = (int)((Math.min(to, entry.optLong("endsAt")) - from) * columnWidth / SLOT);
                        String title = guideTitle(entry);
                        String resolution = entry.optString("resolution");
                        boolean past = entry.optLong("endsAt") <= currentTime;
                        boolean lastPlayed = playingChannel && entry.optString("id").equals(lastPlayedProgramme);
                        boolean television = televisionProgramme(entry);
                        int fill = television ? TvTheme.tile() : TvTheme.surface();
                        int border = lastPlayed ? TvTheme.Preset.ORIGINAL.focus : 0;
                        Button tile = programmeTile(resolution.isEmpty() || right - left < dp(125) ?
                            title : title + "  ·  " + resolution, fill, past, () -> {
                            channelId = channel.optString("id");
                            channelName = name;
                            tuneProgramme(entry);
                        });
                        StateListDrawable state = new StateListDrawable();
                        android.graphics.drawable.Drawable focusOutline =
                            TvTheme.panel(this, TvTheme.selection(), TvTheme.primary(), 0);
                        if (lastPlayed) {
                            android.graphics.drawable.LayerDrawable outlines = new android.graphics.drawable.LayerDrawable(
                                new android.graphics.drawable.Drawable[]{TvTheme.panel(this, fill, border, 0), focusOutline});
                            outlines.setLayerInset(1, dp(3), dp(3), dp(3), dp(3));
                            focusOutline = outlines;
                        }
                        state.addState(new int[]{android.R.attr.state_focused}, focusOutline);
                        state.addState(new int[0], TvTheme.panel(this, fill, border, 0));
                        tile.setBackground(state);
                        if (right - left >= dp(110)) {
                            tile.setCompoundDrawables(new PlayerActionIcon(television ? 1 : 6, dp(14)), null, null, null);
                            tile.setCompoundDrawablePadding(dp(6));
                        }
                        boolean atLeft = j == 0;
                        boolean atRight = j == entries.length() - 1;
                        String entryId = entry.optString("id");
                        if (entryId.equals(focusedProgramme)) returnFocus[0] = tile;
                        if (channel.optString("id").equals(guidePageChannel) && (direction < 0 ? atRight : atLeft)) sameChannel[0] = tile;
                        tile.setOnKeyListener((control, key, event) -> {
                            boolean previous = atLeft && key == KeyEvent.KEYCODE_DPAD_LEFT;
                            boolean nextPage = atRight && key == KeyEvent.KEYCODE_DPAD_RIGHT;
                            if (!previous && !nextPage) return false;
                            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                                guidePageChannel = channel.optString("id");
                                pageDirection = previous ? -1 : 1;
                                navigateGuideWindow(previous ? from - GUIDE_SLOTS * SLOT : to);
                            }
                            return true;
                        });
                        tile.setContentDescription(name + ", " + title + ", " + scheduleLabel(entry) +
                            (lastPlayed ? ", Now playing" : live ? ", Live" : past ? ", Available on demand" : ""));
                        tile.setOnFocusChangeListener((control, focused) -> {
                            if (!focused) return;
                            focusedProgramme = entryId;
                            highlightedChannel = channel.optString("id");
                            focusEntry[0] = entry;
                            selectedChannel.setText(name);
                            showText(reviewScores, entry.optString("reviewScores"));
                            selectedTitle.setText(title);
                            showText(selectedTime, timeRange(entry));
                            long occurrenceRevision = ++detailsRevision;
                            stopGuideBackdrop();
                            showText(episode, "");
                            showText(facts, resolution);
                            showText(synopsis, entry.optString("summary"));
                            setLogo(null, programmeImage, null);
                            showProgrammeDetails(entry, occurrenceRevision, selectedTitle, episode, facts, synopsis, reviewScores, programmeImage, backdrop);
                            updateLiveDisplay(entry, liveBadge, elapsed, scheduleNow());
                            showChannelArtwork(channel, art, initials, selectedLogo);
                        });
                        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(Math.max(1, right - left - dp(2)), dp(TvTheme.ROW_HEIGHT - 2));
                        bounds.leftMargin = left;
                        bounds.topMargin = dp(1);
                        programmes.addView(tile, bounds);
                        JSONObject following = entries.optJSONObject(j + 1);
                        if (!television && following != null && !televisionProgramme(following) &&
                            entry.optLong("endsAt") == following.optLong("startsAt") && right - left > dp(2) &&
                            entry.optLong("endsAt") < to) {
                            View divider = new View(this);
                            divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                            divider.setBackgroundColor(TvTheme.tint(TvTheme.primary(), 0x66));
                            FrameLayout.LayoutParams line = new FrameLayout.LayoutParams(dp(1), dp(TvTheme.ROW_HEIGHT - 8));
                            line.leftMargin = right - dp(1);
                            line.topMargin = dp(4);
                            programmes.addView(divider, line);
                        }
                        if (first[0] == null) first[0] = tile;
                        if (firstLive[0] == null && live) firstLive[0] = tile;
                        if (live && channel.optString("id").equals(playerChannel == null ? channelId : playerChannel)) currentChannelLive[0] = tile;
                    }
                });
            }
            int preferred = indexOfChannel(channels, direction != 0 ? guidePageChannel : highlightedChannel);
            if (preferred < 0) preferred = indexOfChannel(channels, channelId);
            for (int index = Math.max(0, preferred - 3); index < Math.min(channels.length(), Math.max(0, preferred) + 10); index++)
                renderRows.get(index).run();
            Runnable renderVisible = () -> {
                int start = Math.max(0, scroll.getScrollY() / rowHeight - 3);
                int end = Math.min(renderRows.size(), (scroll.getScrollY() + scroll.getHeight() + rowHeight - 1) / rowHeight + 3);
                for (int index = start; index < end; index++) renderRows.get(index).run();
                for (int index = 0; index < rows.getChildCount(); index++) {
                    if (index >= start && index < end) continue;
                    LinearLayout row = (LinearLayout)rows.getChildAt(index);
                    if (!row.hasFocus() && row.getChildCount() != 0) row.removeAllViews();
                }
            };
            scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> renderVisible.run());
            scroll.post(() -> {
                if (generation != viewGeneration) return;
                if (direction != 0 && preserveScroll) scroll.scrollTo(0, previousScroll);
                renderVisible.run();
                android.util.Log.d("JellyCastGuide", "window_ms=" +
                    (android.os.SystemClock.elapsedRealtime() - renderingStarted) + " channels=" + channels.length());
            });
            attachTimeIndicator(schedule, channelWidth, columnWidth, from, to, focusEntry, liveBadge, elapsed);
            // An empty group of rows can occur on dates with sparse schedules.
            if (first[0] == null) for (int index = 0; index < channels.length(); index++) {
                if (DirectProvider.array(channels.optJSONObject(index), "programmes").length() == 0) continue;
                renderRows.get(index).run();
                break;
            }
            Button initial = direction != 0 && sameChannel[0] != null ? sameChannel[0] :
                returnFocus[0] != null ? returnFocus[0] : currentChannelLive[0] != null ? currentChannelLive[0] :
                    firstLive[0] != null ? firstLive[0] : first[0];
            if (initial == null) {
                Button earlier = programmeTile("Previous time window", TvTheme.surface(), false,
                    () -> navigateGuideWindow(from - GUIDE_SLOTS * SLOT));
                grid.addView(earlier);
                grid.addView(programmeTile("Next time window", TvTheme.surface(), false, () -> navigateGuideWindow(to)));
                earlier.requestFocus();
            }
            if (initial != null) {
                initial.setFocusableInTouchMode(true);
                initial.requestFocus();
            }
            // Cached schedules remain usable while the optional live preview reconnects.
            showStartupHome();
            long cacheRevision = guideCacheRevision;
            long windowRequest = guideWindowGeneration;
            after(600, () -> {
                if (generation != viewGeneration || cacheRevision != guideCacheRevision ||
                    windowRequest != guideWindowGeneration ||
                    guideWindows.get(to) != null || isFinishing() || isDestroyed()) return;
                guideNetwork.execute(() -> {
                    try {
                        JSONArray prefetched = loadGuideWindow(to, auth);
                        runOnUiThread(() -> {
                            if (cacheRevision == guideCacheRevision && java.util.Objects.equals(auth, token) && !isFinishing())
                                guideWindows.put(to, prefetched);
                        });
                    } catch (Exception ignored) { }
                });
            });
        };
    }

    private JSONArray loadGuideWindow(long from, String auth) throws Exception {
        JSONArray cached = guideWindows.get(from);
        if (cached != null) return cached;
        return (JSONArray)request("GET", "/channels/grid?from=" + from + "&to=" +
            (from + GUIDE_SLOTS * SLOT), null, auth);
    }

    private void navigateGuideWindow(long from) {
        expireGuideWindows();
        long requestId = ++guideWindowGeneration;
        long generation = viewGeneration;
        String auth = token;
        if (guideWindows.get(from) != null) {
            showGrid(from);
            return;
        }
        guideNetwork.execute(() -> {
            try {
                JSONArray channels = loadGuideWindow(from, auth);
                runOnUiThread(() -> {
                    if (generation != viewGeneration || requestId != guideWindowGeneration) return;
                    guideWindows.put(from, channels);
                    showGrid(from);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (generation == viewGeneration && requestId == guideWindowGeneration) {
                        status.setText("Could not load the next schedule window.");
                    }
                });
            }
        });
    }

    private void expireGuideWindows() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < guideRefreshAt) return;
        guideWindows.evictAll();
        guideRefreshAt = now + 180000;
    }

    private void attachTimeIndicator(FrameLayout schedule, int channelWidth, int columnWidth, long from, long to,
                                     JSONObject[] focus, TextView liveBadge, ProgressBar elapsed) {
        View marker = new View(this);
        marker.setBackgroundColor(TvTheme.accent());
        marker.setAlpha(0.65f);
        FrameLayout.LayoutParams line = new FrameLayout.LayoutParams(dp(1), -1);
        line.topMargin = dp(TvTheme.TIMELINE_HEIGHT);
        schedule.addView(marker, line);
        TextView clock = guideLabel("", TvTheme.TIME, TvTheme.background());
        clock.setTypeface(TvTheme.MEDIUM);
        clock.setBackground(TvTheme.panel(this, TvTheme.accent(), 0, 0));
        FrameLayout.LayoutParams clockBounds = new FrameLayout.LayoutParams(-2, dp(21));
        schedule.addView(clock, clockBounds);
        long generation = viewGeneration;
        DateFormat formatter = DateFormat.getTimeInstance(DateFormat.SHORT);
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (generation != viewGeneration || isFinishing()) return;
                long now = scheduleNow();
                boolean visible = now >= from && now < to;
                marker.setVisibility(visible ? View.VISIBLE : View.GONE);
                clock.setVisibility(visible ? View.VISIBLE : View.GONE);
                if (visible) {
                    int x = channelWidth + (int)((now - from) * columnWidth / SLOT);
                    marker.setTranslationX(x);
                    clock.setText(formatter.format(new Date(now)));
                    clock.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
                    clock.setTranslationX(Math.max(channelWidth, Math.min(x - clock.getMeasuredWidth() / 2,
                        channelWidth + columnWidth * GUIDE_SLOTS - clock.getMeasuredWidth())));
                }
                updateLiveDisplay(focus[0], liveBadge, elapsed, now);
                progress.postDelayed(this, 15000);
            }
        };
        schedule.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}

            @Override public void onViewDetachedFromWindow(View view) {
                progress.removeCallbacks(tick);
            }
        });
        tick.run();
    }

    private void updateLiveDisplay(JSONObject entry, TextView badge, ProgressBar bar, long now) {
        long start = entry == null ? now + 1 : entry.optLong("startsAt");
        long end = entry == null ? now : entry.optLong("endsAt");
        boolean live = now >= start && now < end;
        badge.setVisibility(live ? View.VISIBLE : View.GONE);
        bar.setVisibility(live ? View.VISIBLE : View.GONE);
        if (live) bar.setProgress((int)((now - start) * 1000 / (end - start)));
    }

    private String timeRange(JSONObject programme) {
        DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
        return time.format(new Date(programme.optLong("startsAt"))) + " – " +
            time.format(new Date(programme.optLong("endsAt")));
    }

    private void showText(TextView view, String text) {
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showProgrammeDetails(JSONObject entry, long revision, TextView title, TextView episodeTitle,
                                      TextView facts, TextView synopsis, TextView reviewScores, ImageView image, ImageView backdrop) {
        String programmeId = entry.optString("id");
        if (!programmeId.matches("[a-f0-9-]{36}/[0-9]+/[0-9]+")) return;
        String itemId = entry.optString("itemId", programmeId);
        JSONObject cached = guideDetails.get(itemId);
        if (cached != null) {
            bindProgrammeDetails(cached, title, episodeTitle, facts, synopsis);
            showText(reviewScores, cached.optString("reviewScores", entry.optString("reviewScores")));
            Bitmap bitmap = programmeArtwork.get(itemId);
            if (bitmap != null || !cached.optBoolean("artAvailable")) {
                setLogo(bitmap, image, null);
                queueGuideBackdrop(cached, revision, backdrop);
                return;
            }
        }
        long generation = viewGeneration;
        String auth = token;
        progress.postDelayed(() -> {
            if (generation != viewGeneration || revision != detailsRevision || isFinishing()) return;
            detailsNetwork.execute(() -> {
                if (generation != viewGeneration || revision != detailsRevision) return;
                try {
                    int separator = programmeId.indexOf('/');
                    String route = "/channels/" + programmeId.substring(0, separator) + "/programmes" +
                        programmeId.substring(separator) + "/details";
                    JSONObject details = (JSONObject)request("GET", route, null, auth);
                    if (DirectProvider.field(details, "summary").isEmpty()) details.put("summary", entry.optString("summary"));
                    if (DirectProvider.field(details, "resolution").isEmpty()) details.put("resolution", entry.optString("resolution"));
                    Bitmap bitmap = decodeArtwork(details.optString("artwork"), 960);
                    details.remove("artwork");
                    details.put("artAvailable", bitmap != null);
                    runOnUiThread(() -> {
                        if (generation != viewGeneration || revision != detailsRevision || isFinishing()) return;
                        guideDetails.put(itemId, details);
                        if (bitmap != null) programmeArtwork.put(itemId, bitmap);
                        setLogo(bitmap, image, null);
                        bindProgrammeDetails(details, title, episodeTitle, facts, synopsis);
                        showText(reviewScores, details.optString("reviewScores", entry.optString("reviewScores")));
                        queueGuideBackdrop(details, revision, backdrop);
                    });
                } catch (Exception ignored) {
                    // The schedule title and time remain visible when provider metadata is unavailable.
                }
            });
        }, 180);
    }

    private void stopGuideBackdrop() {
        if (pendingBackdrop != null) progress.removeCallbacks(pendingBackdrop);
        pendingBackdrop = null;
        if (backdropRequest != null) backdropRequest.cancel(true);
        backdropRequest = null;
        if (guideBackdropView != null) {
            guideBackdropView.animate().cancel();
            guideBackdropView.setImageDrawable(null);
        }
    }

    private void queueGuideBackdrop(JSONObject details, long revision, ImageView view) {
        DirectGuide connection = direct;
        if (connection == null || view != guideBackdropView) return;
        String primary = details.optString("backdrop");
        String inherited = details.optString("parentBackdrop");
        String series = details.optString("backdropSeries");
        if (primary.isEmpty() && inherited.isEmpty() && series.isEmpty()) return;
        long generation = viewGeneration;
        pendingBackdrop = () -> {
            pendingBackdrop = null;
            if (generation != viewGeneration || revision != detailsRevision || direct != connection) return;
            backdropRequest = artworkNetwork.submit(() -> {
                Bitmap bitmap = backdropBitmap(connection, primary);
                if (bitmap == null && !Thread.currentThread().isInterrupted()) {
                    if (!inherited.isEmpty() && !inherited.equals(primary)) bitmap = backdropBitmap(connection, inherited);
                    else if (!series.isEmpty()) try {
                        String seriesPath = connection.provider.seriesBackdrop(series);
                        if (!seriesPath.equals(primary)) bitmap = backdropBitmap(connection, seriesPath);
                    } catch (Exception ignored) { }
                }
                Bitmap result = bitmap;
                if (result == null) return;
                runOnUiThread(() -> {
                    if (view != guideBackdropView || !view.isAttachedToWindow() || direct != connection ||
                        generation != viewGeneration || revision != detailsRevision || isFinishing()) return;
                    view.setAlpha(0f);
                    view.setImageBitmap(result);
                    view.animate().alpha(1f).setDuration(140).start();
                });
            });
        };
        progress.postDelayed(pendingBackdrop, 90);
    }

    private Bitmap backdropBitmap(DirectGuide connection, String path) {
        if (path.isEmpty() || Thread.currentThread().isInterrupted()) return null;
        String key = connection.connection + ":" + path;
        Bitmap cached = guideBackdrops.get(key);
        if (cached != null || unavailableBackdrops.get(key) != null) return cached;
        try {
            Bitmap bitmap = connection.provider.guideBackdrop(path);
            if (Thread.currentThread().isInterrupted()) return null;
            if (bitmap != null) guideBackdrops.put(key, bitmap);
            else unavailableBackdrops.put(key, true);
            return bitmap;
        } catch (Exception ignored) { return null; }
    }

    private void bindProgrammeDetails(JSONObject details, TextView title, TextView episodeTitle, TextView facts, TextView synopsis) {
        String name = details.optString("title");
        String series = details.optString("series");
        if (!name.isEmpty() || !series.isEmpty()) title.setText(series.isEmpty() ? name : series);
        showText(episodeTitle, isEpisode(details) && !series.isEmpty() && !series.equals(name) ? name : "");
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        int season = details.optInt("season", -1);
        int episode = details.optInt("episode", -1);
        if (season >= 0 && isEpisode(details)) labels.add(String.format(java.util.Locale.ROOT, "S%02d E%02d", season, episode));
        int year = details.optInt("year");
        if (year > 0) labels.add(Integer.toString(year));
        String rating = details.optString("rating");
        if (!rating.isEmpty()) labels.add(rating);
        String resolution = details.optString("resolution");
        if (!resolution.isEmpty()) labels.add(resolution);
        long minutes = details.optLong("durationMs") / 60000;
        if (minutes > 0 && !isEpisode(details)) labels.add(minutes + " min");
        showText(facts, android.text.TextUtils.join("  ·  ", labels));
        showText(synopsis, details.optString("summary"));
    }

    private void tuneProgramme(JSONObject programme) {
        queuedSeries = null;
        long now = scheduleNow();
        boolean live = programme.optLong("startsAt") <= now && programme.optLong("endsAt") > now;
        long position = live ? LIVE_POSITION : programme.optLong("endsAt") <= now ? programme.optLong("resumeMs") : 0;
        if (guideVisible && player != null) {
            returnToVideo();
            switchProgramme(programme, false, live, position, "guide", android.os.SystemClock.elapsedRealtime());
            return;
        }
        if (active && startingLastChannel && player == null) endPlayback();
        if (active) return;
        requestPlayback(programme, false, live, position);
    }

    private void returnToVideo() {
        if (!guideVisible || player == null) return;
        stopGuideBackdrop();
        guideBackdropView = null;
        logGuidePlayback("close");
        guideVisible = false;
        ++viewGeneration;
        playbackRoot.removeView(guideLayer);
        guideLayer = null;
        if (layout == guideShell) { layout = null; status = null; }
        guideShell = null;
        guideScroll = null;
        renderGuideWindow = null;
        videoFrame.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        applyVideoScaling();
        videoFrame.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        videoFrame.setOnClickListener(null);
        videoFrame.setClickable(false);
        videoFrame.setFocusable(false);
        videoFrame.setContentDescription(null);
        previewLabel.setVisibility(View.GONE);
        playerView.setUseController(true);
        playerView.hideController();
        playerView.requestFocus();
    }

    private void logGuidePlayback(String action) {
        if (BuildConfig.DEBUG) android.util.Log.d("JellyCastPlayback", "guide_" + action +
            " engine=" + System.identityHashCode(player) + " revision=" + tuneRevision +
            " position_ms=" + player.getCurrentPosition() + " playing=" + player.isPlaying());
    }

    private void requestPlayback(JSONObject programme, boolean conversion, boolean live, long position) {
        requestPlayback(programme, conversion, live, position, "initial");
    }

    private void requestPlayback(JSONObject programme, boolean conversion, boolean live, long position, String reason) {
        if (active || !foreground) return;
        active = true;
        setScreenAwake(true);
        tuneProgrammeStream(programme, conversion, live, position, ++tuneRevision,
            android.os.SystemClock.elapsedRealtime(), reason);
    }

    private void tuneProgrammeStream(JSONObject programme, boolean conversion, boolean live, long position,
                                     long revision, long startedAt, String reason) {
        String[] id = programme.optString("id").split("/");
        String route;
        boolean trackViewing = direct != null && id.length == 2 && "media".equals(id[0]);
        if (direct != null && id.length == 2 && "local".equals(id[0]) && id[1].matches("[a-fA-F0-9-]{1,36}"))
            route = "/local/episodes/" + id[1] + "/play";
        else if (direct != null && id.length == 2 && "media".equals(id[0]) && id[1].matches("[a-fA-F0-9-]{1,36}"))
            route = "/local/media/" + id[1] + "/play";
        else if (id.length != 3 || !id[0].matches("[a-f0-9-]{36}") || !id[1].matches("[0-9]+") || !id[2].matches("[0-9]+")) {
            stopWithPlaybackNotice("Programme unavailable.");
            return;
        } else route = "/channels/" + id[0] + "/programmes/" + id[1] + "/" + id[2] + "/play";
        String auth = token;
        DirectGuide source = direct;
        String failedOrigin = playbackEndpoint == null ? base : playbackEndpoint.origin;
        PlexRoute prepared = preparedPlexRoute;
        preparedPlexRoute = null;
        if (!conversion) compatibilityProfile = -1;
        else if (compatibilityProfile < 0)
            compatibilityProfile = direct != null && sourceHeight(programme) >= 1080 ? 2 : 0;
        JSONObject quality = conversion && direct != null ? DirectProvider.json("profile", compatibilityProfile) : null;
        playbackNetwork.execute(() -> {
            if (revision != tuneRevision) return;
            try {
                DirectProvider alternate = null;
                JSONObject resolved = null;
                if (prepared != null && prepared.revision == revision - 1 && !conversion &&
                        ("recovery".equals(reason) || "plex_endpoint".equals(reason)) &&
                        programme.optString("itemId").equals(prepared.media.item)) {
                    alternate = prepared.provider;
                    resolved = DirectProvider.json("path", prepared.media.path, "playbackId", prepared.media.item,
                        "conversion", false);
                    diagnosticEvent("Using prevalidated Plex route revision=" + revision);
                } else if ("plex_endpoint".equals(reason) && source != null && source.provider.plex() && !conversion) {
                    try {
                        DirectProvider provider = directSetup.alternativePlaybackEndpoint(source, failedOrigin);
                        if (provider != null && revision == tuneRevision && direct == source) {
                            DirectProvider.Playback media = provider.play(programme.optString("itemId"), false, 0);
                            if (provider.probeOriginalMedia(media.path)) {
                                alternate = provider;
                                resolved = DirectProvider.json("path", media.path, "playbackId", media.item,
                                    "conversion", false);
                            }
                        }
                    } catch (Exception unavailable) {
                        diagnosticEvent("Plex alternate probe failed revision=" + revision + failureDetails(unavailable));
                    }
                }
                if (revision != tuneRevision || direct != source) return;
                String mediaId = programme.optString("itemId");
                boolean recovering = reason.equals("recovery") || reason.equals("plex_endpoint") || reason.equals("compatibility");
                if (resolved == null && source != null && recovering && mediaId.matches("[a-fA-F0-9-]{1,36}")) {
                    // Recovery belongs to the tuned media, independent of later guide rotations.
                    resolved = source.playItem(mediaId, conversion, quality == null ? 0 : quality.optInt("profile"), trackViewing);
                }
                JSONObject result = resolved == null ?
                    (JSONObject)request("POST", route + (conversion ? "/720p" : ""), quality, auth) : resolved;
                DirectProvider selectedEndpoint = alternate;
                runOnUiThread(() -> {
                    if (revision != tuneRevision || !foreground || !active || direct != source) return;
                    String path = result.optString("path");
                    if (direct == null ? !path.matches("/stream/[a-f0-9]{48}(/index\\.m3u8)?") :
                        !path.startsWith("/") || path.startsWith("//")) {
                        recoverPlayback(programme, conversion, live, position, "connection", revision);
                        return;
                    }
                    long offset = position == LIVE_POSITION ?
                        Math.max(0, scheduleNow() - programme.optLong("startsAt")) + programme.optLong("mediaOffsetMs") :
                        "restart".equals(reason) ? position : Math.max(position, programme.optLong("mediaOffsetMs"));
                    if (trackViewing && position == 0 && !live && reason.equals("initial") &&
                        programme.optLong("endsAt") <= scheduleNow()) offset = result.optLong("resumeMs");
                    progressId = trackViewing ? result.optString("playbackId", null) : null;
                    progressDuration = programme.optLong("durationMs");
                    long resumeOffset = Math.min(offset, Math.max(0, progressDuration - 1));
                    boolean sameStream = path.equals(streamPath);
                    diagnosticEvent("Stream resolved revision=" + revision + " reason=" + reason +
                        " same_path=" + sameStream + " position_ms=" + resumeOffset + " guide_revision=" + guideCacheRevision +
                        " converted=" + (conversion || result.optBoolean("conversion")));
                    if (BuildConfig.DEBUG) android.util.Log.d("JellyCastPlayback", reason + " authorised_ms=" +
                        (android.os.SystemClock.elapsedRealtime() - startedAt));
                    DirectProvider provider = selectedEndpoint != null ? selectedEndpoint : source == null ? null : source.provider;
                    String item = programme.optString("itemId");
                    if (provider != null && provider.plex() && player == null && !conversion &&
                        !result.optBoolean("conversion") && item.matches("[0-9]+") &&
                        path.matches("/library/parts/[0-9]+(?:/[0-9]+)?/[^?&#]+") &&
                        getPreferences(MODE_PRIVATE).getBoolean("plexMpvPlayback", false)) {
                        showMpvPlayback(provider, new DirectProvider.Playback(path, "", item, "", false), resumeOffset, programme);
                        return;
                    }
                    serverTracks = source == null ? result.optJSONObject("trackPreferences") : null;
                    startPlayback(path, resumeOffset, programme,
                        live, conversion || result.optBoolean("conversion"), revision, startedAt, reason, selectedEndpoint);
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (revision == tuneRevision && foreground && active) {
                        diagnosticEvent("Stream resolution failed revision=" + revision + failureDetails(failure));
                        recoverPlayback(programme, conversion, live, position, playbackErrorCategory(failure), revision);
                    }
                });
            }
        });
    }

    private void stopWithPlaybackNotice(String message) {
        diagnosticEvent("Playback stopped; returning to the programme browser");
        if (mediaBrowserReturn != null) finishBrowserPlayback();
        else { endPlayback(); showWhatsOn(); }
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private void setScreenAwake(boolean awake) {
        int flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (awake && foreground && active) getWindow().addFlags(flag);
        else getWindow().clearFlags(flag);
    }

    private String playbackErrorCategory(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SessionRejected) return "sign_in";
            int status = cause instanceof GatewayRejected ? ((GatewayRejected)cause).status :
                cause instanceof DirectProvider.Rejected ? ((DirectProvider.Rejected)cause).status :
                cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException ?
                    ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)cause).responseCode : 0;
            if (status == 401 || status == 403) {
                if (cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)
                    return "session";
                return "sign_in";
            }
            if (status > 0) return PlaybackRecovery.httpCategory(status);
        }
        if (error instanceof PlaybackException) {
            int code = ((PlaybackException)error).errorCode;
            if (unsupportedOnDevice(code) || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                code == PlaybackException.ERROR_CODE_DECODING_FAILED || code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
                return "media";
        }
        return "connection";
    }

    private String failureDetails(Throwable error) {
        StringBuilder report = new StringBuilder();
        for (Throwable cause = error; cause != null && report.length() < 500; cause = cause.getCause()) {
            report.append(' ').append(cause.getClass().getSimpleName());
            StackTraceElement[] frames = cause.getStackTrace();
            if (frames.length > 0) report.append('@').append(frames[0].getClassName())
                .append('.').append(frames[0].getMethodName()).append(':').append(frames[0].getLineNumber());
            if (cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException http =
                    (androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)cause;
                report.append(" status=").append(http.responseCode)
                    .append(" method=").append(http.dataSpec.getHttpMethodString())
                    .append(" offset=").append(http.dataSpec.position)
                    .append(" length=").append(http.dataSpec.length)
                    .append(" redirect=").append(http.responseCode >= 300 && http.responseCode < 400);
                for (String name : new String[]{"Retry-After", "Content-Length", "Content-Range"}) {
                    for (java.util.Map.Entry<String, java.util.List<String>> header : http.headerFields.entrySet()) {
                        if (!name.equalsIgnoreCase(header.getKey()) || header.getValue().isEmpty()) continue;
                        String value = header.getValue().get(0);
                        if (value != null && value.length() <= 60 && value.matches("(?:bytes )?[0-9*/ -]+"))
                            report.append(' ').append(name).append('=').append(value);
                    }
                }
            } else if (cause instanceof DirectProvider.Rejected)
                report.append(" status=").append(((DirectProvider.Rejected)cause).status);
            else if (cause instanceof GatewayRejected)
                report.append(" status=").append(((GatewayRejected)cause).status);
        }
        return report.toString();
    }

    private void playbackNotice(String message) {
        if (playbackNotice != null) showText(playbackNotice, message);
        else if (status != null) { status.setVisibility(View.VISIBLE); status.setText(message); }
    }

    private void diagnosticEvent(String detail) {
        diagnostics.record(detail);
    }

    private View tmdbCredits() {
        LinearLayout credits = new LinearLayout(this);
        credits.setOrientation(LinearLayout.VERTICAL);
        credits.setPadding(dp(24), dp(12), dp(24), dp(12));
        ImageView logo = new ImageView(this);
        logo.setContentDescription("TMDB");
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        try (java.io.InputStream input = getAssets().open("tmdb-credit.png")) {
            logo.setImageBitmap(BitmapFactory.decodeStream(input));
            credits.addView(logo, dp(120), dp(34));
        } catch (java.io.IOException unavailable) { }
        TextView notice = new TextView(this);
        notice.setText("This product uses the TMDB API but is not endorsed or certified by TMDB.");
        notice.setPadding(0, dp(12), 0, 0);
        credits.addView(notice);
        notice.setTextColor(TvTheme.secondary());
        return credits;
    }

    private String diagnosticHeader() {
        String mode = direct != null ? direct.provider.kind : "ChannelCast server";
        boolean local = false;
        try {
            String host = java.net.URI.create(base).getHost();
            local = host != null && (ServerAddress.privateAddress(host) || host.equals("127.0.0.1"));
        } catch (IllegalArgumentException ignored) { }
        android.app.ActivityManager system = (android.app.ActivityManager)getSystemService(ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        if (system != null) system.getMemoryInfo(memory);
        android.os.Debug.MemoryInfo process = new android.os.Debug.MemoryInfo();
        android.os.Debug.getMemoryInfo(process);
        StringBuilder report = new StringBuilder("ChannelCast TV ").append(BuildConfig.VERSION_NAME)
            .append(" (").append(BuildConfig.VERSION_CODE).append(")\n").append(android.os.Build.MANUFACTURER)
            .append(' ').append(android.os.Build.MODEL).append(" · Android ").append(android.os.Build.VERSION.RELEASE)
            .append("\nAvailable memory: ").append(memory.availMem / 1048576).append(" MiB\nApp memory: ")
            .append(process.getTotalPss() / 1024).append(" MiB PSS\nConnection: ").append(mode)
            .append(base.isEmpty() ? " · unconfigured" : local ? " · private address" : " · server hostname or public address");
        if (direct != null && direct.provider.plex()) {
            DirectProvider api = direct.provider;
            DirectProvider media = playbackEndpoint == null ? api : playbackEndpoint;
            report.append("\nPlex API: ").append(api.plexRoute).append(" · ").append(Integer.toHexString(api.origin.hashCode()));
            if (player != null) report.append("\nPlex media: ").append(media.plexRoute).append(" · ")
                .append(Integer.toHexString(media.origin.hashCode()));
        }
        if (player != null && playingProgramme != null) {
            String source = playingProgramme.optString("resolution");
            if (source.matches("[A-Za-z0-9]{1,12}")) report.append("\nSource resolution: ").append(source);
            report.append("\nPlayback: ").append(playingConverted ? "compatible" : "original");
            androidx.media3.common.Format video = player.getVideoFormat();
            androidx.media3.common.Format audio = player.getAudioFormat();
            if (video != null) report.append("\nVideo: ").append(video.width).append('×').append(video.height)
                .append(" · ").append(validMime(video.sampleMimeType));
            if (audio != null) report.append("\nAudio: ").append(validMime(audio.sampleMimeType));
        }
        return report.toString();
    }

    private void readDiagnosticReport(String header, DiagnosticStore.Callback<String> callback) {
        diagnostics.read(events -> runOnUiThread(() -> {
            if (!foreground || isFinishing() || isDestroyed()) return;
            callback.accept(events.isEmpty() ? header :
                header + "\n\nRecent playback events (UTC)\n" + events);
        }));
    }

    private String validMime(String mime) {
        return mime != null && mime.matches("[a-zA-Z0-9./+_-]{1,48}") ? mime : "unknown";
    }

    private void resetRecovery() {
        if (recoveryTask != null) progress.removeCallbacks(recoveryTask);
        if (bufferingWatch != null) progress.removeCallbacks(bufferingWatch);
        recoveryTask = bufferingWatch = null;
        recoveryItem = null;
        recoveryConnectionFailure = false;
        alternatePlexTried = false;
        recoveryAttempts = consecutiveSkips = 0;
        reconnecting = recoveringLineup = false;
    }

    private long retryAfterMillis(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (!(cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)) continue;
            androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException response =
                (androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)cause;
            if (response.responseCode != 429 && response.responseCode != 503) return 0;
            for (java.util.Map.Entry<String, java.util.List<String>> header : response.headerFields.entrySet()) {
                if (!"Retry-After".equalsIgnoreCase(header.getKey()) || header.getValue().isEmpty()) continue;
                String value = header.getValue().get(0);
                if (value == null) return 0;
                if (value.matches("[0-9]{1,9}")) return Long.parseLong(value) * 1000;
                java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                    "EEE, dd MMM yyyy HH:mm:ss z", java.util.Locale.US);
                try { return Math.max(0, format.parse(value).getTime() - System.currentTimeMillis()); }
                catch (java.text.ParseException ignored) { return 0; }
            }
        }
        return 0;
    }

    private void recoverPlayback(JSONObject item, boolean conversion, boolean live, long position, String category, long revision) {
        recoverPlayback(item, conversion, live, position, category, revision, 0);
    }

    private void recoverPlayback(JSONObject item, boolean conversion, boolean live, long position, String category,
            long revision, long retryAfter) {
        if (!active || !foreground || revision != tuneRevision || recoveryTask != null) return;
        if (startingLastChannel && player == null && direct != null && category.equals("connection")) {
            stopWithPlaybackNotice("Could not restore your last channel. The saved guide is available.");
            return;
        }
        if (category.equals("sign_in")) {
            stopWithPlaybackNotice(direct == null ? "Sign in again to continue playback." : "Reconnect your media account in Settings.");
            return;
        }
        String id = item.optString("id");
        long now = android.os.SystemClock.elapsedRealtime();
        if (!id.equals(recoveryItem)) {
            recoveryItem = id;
            recoveryStarted = now;
            recoveryConnectionFailure = false;
            recoveryAttempts = 0;
        }
        if (now - recoveryStarted >= 45000 || recoveryAttempts >= 6) {
            diagnosticEvent("Recovery exhausted attempts=" + recoveryAttempts + " elapsed_ms=" + (now - recoveryStarted));
            stopWithPlaybackNotice("Playback could not be restored.");
            return;
        }
        boolean unsupported = category.equals("unsupported");
        boolean missing = category.equals("missing") || category.equals("early_end");
        recoveryConnectionFailure |= category.equals("connection") || category.equals("session");
        boolean transport = PlaybackRecovery.isTransport(category);
        boolean expiredSession = category.equals("session");
        boolean invalidRange = category.equals("range");
        if (category.equals("request") || (expiredSession || invalidRange) && recoveryAttempts >= 1 ||
            missing && recoveryAttempts >= 1 && (!live || consecutiveSkips >= 2)) {
            stopWithPlaybackNotice(invalidRange ? "The stream rejected the requested position." :
                expiredSession ? "The server rejected the refreshed playback session." :
                "The server rejected the playback request.");
            return;
        }
        long resumeAt = invalidRange ? 0 : position;
        boolean offline = transport;
        if (offline && (recoveryAttempts >= 3 || now - recoveryStarted >= 25000)) {
            if (live && !conversion && direct != null && direct.provider.plex() && consecutiveSkips == 0 &&
                    retryAfter == 0 && unavailableHttpRevision == revision) {
                diagnosticEvent("Plex recovery exhausted; trying next scheduled programme revision=" + revision);
                if (player != null) {
                    prepareSwitch();
                    player.stop();
                    player.clearMediaItems();
                }
                if (playbackTransport != null) playbackTransport.dispatcher().cancelAll();
                closeSession("/session", token);
                playbackNotice("Playing the next programme…");
                advanceAfterFailure(item, ++tuneRevision);
                return;
            }
            stopWithPlaybackNotice("The stream is temporarily unavailable.");
            return;
        }
        boolean compatibilityFailure = category.equals("media") || unsupported;
        boolean fallback = !conversion && compatibilityFailure && PlaybackRecovery.tryCompatibility(
            unsupported, recoveryConnectionFailure, recoveryAttempts);
        boolean lowerQuality = conversion && compatibilityFailure && compatibilityProfile > 0;
        if (lowerQuality) compatibilityProfile--;
        if (conversion && compatibilityFailure && !lowerQuality && consecutiveSkips >= 2) {
            stopWithPlaybackNotice("Several programmes could not be played.");
            return;
        }
        boolean skip = live && consecutiveSkips < 2 &&
            (missing && recoveryAttempts >= 1 || conversion && compatibilityFailure && !lowerQuality);
        boolean slow = offline && recoveryAttempts >= 1;
        long delay = category.equals("rate_limit") ? Math.max(2000, retryAfter == 0 ? 10000 : retryAfter) :
            skip || fallback || lowerQuality ? 0 : Math.max(retryAfter, slow ? 2000 : 500);
        if (delay >= 45000 - (now - recoveryStarted)) {
            stopWithPlaybackNotice("The server asked the player to wait before retrying.");
            return;
        }
        boolean revalidate = !alternatePlexTried && !conversion && transport && recoveryAttempts >= 1 &&
            unavailableHttpRevision == revision && direct != null && direct.provider.plex() &&
            item.optString("id").startsWith(channelId + "/") && !item.optString("itemId").isEmpty();
        if (revalidate) alternatePlexTried = true;
        recoveryAttempts++;
        diagnosticEvent("Recovery " + category + " attempt " + recoveryAttempts +
            (fallback ? " compatible requested" : skip ? " advance" : ""));
        reconnecting = slow;
        if (player != null) {
            prepareSwitch();
            player.stop();
            player.clearMediaItems();
        }
        boolean freshTransport = transport && unavailableHttpRevision == revision && playbackTransport != null;
        if (freshTransport) {
            // Isolate the next source from connections owned by the failed source.
            int activeRequests = playbackTransport.dispatcher().runningCallsCount();
            int queuedRequests = playbackTransport.dispatcher().queuedCallsCount();
            playbackTransport.dispatcher().cancelAll();
            playbackTransport.connectionPool().evictAll();
            diagnosticEvent("Media requests cancelled revision=" + revision +
                " active=" + activeRequests + " queued=" + queuedRequests);
            playbackTransport = playbackTransport.newBuilder().connectionPool(new okhttp3.ConnectionPool()).build();
            diagnosticEvent("Media transport replaced revision=" + revision);
        }
        closeSession("/session", token);
        setScreenAwake(!slow);
        playbackNotice(skip ? "Playing the next programme…" : fallback ? "Requesting compatible playback…" : slow ? "Reconnecting stream…" : "Restoring playback…");
        android.util.Log.i("JellyCastPlayback", "recovery programme=" + id + " provider=" +
            (direct == null ? "gateway" : direct.provider.kind) + " converted=" + conversion +
            " category=" + category + " attempt=" + recoveryAttempts + " elapsed_ms=" + (now - recoveryStarted) +
            " compatibility=" + fallback + " skip=" + skip + " delay_ms=" + delay);
        recoveryTask = () -> {
            recoveryTask = null;
            if (!active || !foreground || tuneRevision != revision) return;
            long scheduleEnd = item.optLong("endsAt");
            boolean wasAtLiveEdge = position == LIVE_POSITION ||
                scheduleNow() - item.optLong("startsAt") - position < 15000;
            if (live && wasAtLiveEdge && scheduleEnd > 0 && scheduleNow() >= scheduleEnd) {
                followLive(scheduleNow(), true);
            } else if (skip) advanceAfterFailure(item, revision);
            else {
                setScreenAwake(true);
                tuneProgrammeStream(item, conversion || fallback, live, resumeAt, ++tuneRevision,
                    android.os.SystemClock.elapsedRealtime(), revalidate ? "plex_endpoint" : fallback || lowerQuality ? "compatibility" : "recovery");
            }
        };
        progress.postDelayed(recoveryTask, delay);
    }

    private void advanceAfterFailure(JSONObject item, long revision) {
        long boundary = item.optLong("endsAt");
        String auth = token;
        String channel = channelId;
        tuneLookup.execute(() -> {
            JSONObject found = null;
            boolean networkFailure = false;
            try { found = lookupProgramme(channel, boundary, auth); }
            catch (Exception unavailable) { networkFailure = true; }
            JSONObject next = found;
            boolean retry = networkFailure;
            runOnUiThread(() -> {
                if (revision != tuneRevision || !foreground || !active) return;
                if (next == null) {
                    if (retry) stopWithPlaybackNotice("Could not load the next programme. Check your server connection.");
                    else stopWithPlaybackNotice("No later programme is available on this channel.");
                    return;
                }
                consecutiveSkips++;
                recoveringLineup = true;
                tuneProgrammeStream(next, false, false, 0, ++tuneRevision,
                    android.os.SystemClock.elapsedRealtime(), "recovery_next");
            });
        });
    }

    private void styleTransportFocus(View control) {
        StateListDrawable outline = new StateListDrawable();
        outline.addState(new int[]{android.R.attr.state_focused}, TvTheme.panel(this, 0x30ffffff, 0xfff4f6f9, 16));
        outline.addState(new int[0], rounded(android.graphics.Color.TRANSPARENT, 0));
        control.setForeground(outline);
    }

    private View programmeSkipButton(boolean forward) {
        android.widget.ImageButton button = new android.widget.ImageButton(this);
        button.setId(View.generateViewId());
        button.setScaleType(ImageView.ScaleType.CENTER);
        android.graphics.drawable.LayerDrawable icon = new android.graphics.drawable.LayerDrawable(
            new android.graphics.drawable.Drawable[]{new PlayerActionIcon(10, dp(24))});
        icon.setLayerSize(0, dp(24), dp(24));
        icon.setLayerGravity(0, Gravity.CENTER);
        button.setImageDrawable(icon);
        button.setBackgroundTintList(null);
        button.setBackground(rounded(android.graphics.Color.TRANSPARENT, 0));
        styleTransportFocus(button);
        button.setStateListAnimator(null);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(forward ? "Skip to next programme" : "Skip to previous programme");
        if (!forward) button.setScaleX(-1f);
        button.setOnClickListener(control -> adjacentProgramme(forward));
        return button;
    }

    private void createPlayer() {
        PlayerView view = localPreview
            ? (PlayerView)getLayoutInflater().inflate(R.layout.jellycast_preview_player, null)
            : new PlayerView(this);
        playerView = view;
        View rewind = view.findViewById(androidx.media3.ui.R.id.exo_rew);
        View forward = view.findViewById(androidx.media3.ui.R.id.exo_ffwd);
        if (rewind == null) rewind = view.findViewById(androidx.media3.ui.R.id.exo_rew_with_amount);
        if (forward == null) forward = view.findViewById(androidx.media3.ui.R.id.exo_ffwd_with_amount);
        if (rewind != null) rewind.setOnClickListener(control -> seekRelative(-30000));
        if (forward != null) forward.setOnClickListener(control -> seekRelative(30000));
        View dimmer = view.findViewById(androidx.media3.ui.R.id.exo_controls_background);
        if (dimmer != null) dimmer.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        View controlsBar = view.findViewById(androidx.media3.ui.R.id.exo_bottom_bar);
        if (controlsBar != null) controlsBar.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        view.setShowSubtitleButton(true);
        View subtitleButton = view.findViewById(androidx.media3.ui.R.id.exo_subtitle);
        if (subtitleButton != null) subtitleButton.setOnClickListener(control -> chooseTracks(view, C.TRACK_TYPE_TEXT));
        View speedSettings = view.findViewById(androidx.media3.ui.R.id.exo_settings);
        if (speedSettings != null) {
            speedSettings.setVisibility(View.GONE);
            speedSettings.setFocusable(false);
        }
        View playPause = view.findViewById(androidx.media3.ui.R.id.exo_play_pause);
        for (View control : new View[]{rewind, playPause, forward, subtitleButton}) {
            if (control != null) styleTransportFocus(control);
        }
        view.setControllerAutoShow(false);
        view.setKeepContentOnPlayerReset(true);
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        View controls = view.findViewById(androidx.media3.ui.R.id.exo_center_controls);
        if (controls != null && controls.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams placement = (FrameLayout.LayoutParams)controls.getLayoutParams();
            placement.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            placement.bottomMargin = dp(76);
            controls.setLayoutParams(placement);
        }
        View timeline = view.findViewById(androidx.media3.ui.R.id.exo_progress);
        if (timeline instanceof DefaultTimeBar) {
            DefaultTimeBar bar = (DefaultTimeBar)timeline;
            bar.setPlayedColor(TvTheme.accent());
            bar.setScrubberColor(TvTheme.primary());
            bar.setOnFocusChangeListener((control, focused) ->
                bar.setScrubberColor(focused ? TvTheme.focus() : TvTheme.primary()));
        }
        FrameLayout frame = new FrameLayout(this);
        playbackRoot = new FrameLayout(this);
        videoFrame = frame;
        playbackRoot.setBackgroundColor(android.graphics.Color.BLACK);
        frame.setBackgroundColor(android.graphics.Color.BLACK);
        view.setBackgroundColor(android.graphics.Color.BLACK);
        view.setShutterBackgroundColor(android.graphics.Color.BLACK);
        playbackRoot.addView(videoFrame, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setPadding(dp(34), dp(24), dp(30), dp(12));
        playerMode = guideLabel("", TvTheme.META, TvTheme.accent());
        playerTitle = guideLabel("", TvTheme.TITLE, TvTheme.primary());
        playerTime = guideLabel("", TvTheme.DESCRIPTION, TvTheme.secondary());
        overlay.addView(playerMode);
        overlay.addView(playerTitle);
        overlay.addView(playerTime);
        Button restart = programmeTile("Play from start", TvTheme.surface(), false, () -> {
            if (restartAction != null && !switching) restartAction.run();
        });
        restartPlayback = restart;
        restart.setId(View.generateViewId());
        if (playPause != null) {
            playPause.setNextFocusDownId(androidx.media3.ui.R.id.exo_progress);
        }
        Button scale = programmeTile("Quality / resolution", TvTheme.surface(), false, this::qualityOptions);
        scale.setId(View.generateViewId());
        Button live = programmeTile("Return to live", TvTheme.surface(), false, () -> {
            if (returnToLive != null && !switching) returnToLive.run();
        });
        live.setId(View.generateViewId());
        Button audio = programmeTile("Audio tracks", TvTheme.surface(), false, () -> chooseAudio(view));
        audio.setId(View.generateViewId());
        Button timer = programmeTile("Sleep timer", TvTheme.surface(), false, this::sleepTimer);
        Button manage = programmeTile("Options", TvTheme.surface(), false, this::playbackOptions);
        timer.setId(View.generateViewId());
        manage.setId(View.generateViewId());
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        Button previousAction = null;
        TextView actionHint = guideLabel("", TvTheme.META, TvTheme.primary());
        actionHint.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        Button[] playerActions = {restart, scale, live, audio, timer, manage};
        int[] icons = {0, 1, 2, 3, 4, 5};
        if (controls instanceof LinearLayout) {
            LinearLayout transport = (LinearLayout)controls;
            View next = view.findViewById(androidx.media3.ui.R.id.exo_next);
            if (next != null) next.setVisibility(View.GONE);
            View previous = view.findViewById(androidx.media3.ui.R.id.exo_prev);
            if (previous != null) previous.setVisibility(View.GONE);
            View prior = programmeSkipButton(false);
            View skip = programmeSkipButton(true);
            transport.addView(prior, 0, new LinearLayout.LayoutParams(dp(52), dp(48)));
            transport.addView(skip, dp(52), dp(48));
            View left = null;
            for (View control : new View[]{prior, rewind, playPause, forward, skip}) {
                if (control == null) continue;
                control.setFocusable(true);
                if (timeline != null) control.setNextFocusDownId(timeline.getId());
                if (left != null) {
                    left.setNextFocusRightId(control.getId());
                    control.setNextFocusLeftId(left.getId());
                }
                left = control;
            }
        }
        for (int icon = 0; icon < playerActions.length; icon++) {
            Button action = playerActions[icon];
            String label = action.getText().toString();
            action.setContentDescription(label);
            action.setText("");
            action.setBackgroundTintList(null);
            action.setStateListAnimator(null);
            action.setCompoundDrawables(new PlayerActionIcon(icons[icon], dp(20)), null, null, null);
            action.setOnFocusChangeListener((control, focused) -> {
                if (focused) actionHint.setText(label);
                else if (label.contentEquals(actionHint.getText())) actionHint.setText("");
            });
            action.setTextSize(12);
            action.setMinWidth(0);
            action.setMinimumWidth(0);
            action.setPadding(dp(8), 0, dp(8), 0);
            LinearLayout.LayoutParams buttonBounds = new LinearLayout.LayoutParams(dp(36), dp(36));
            if (previousAction != null) {
                buttonBounds.setMarginStart(dp(3));
                previousAction.setNextFocusRightId(action.getId());
                action.setNextFocusLeftId(previousAction.getId());
            }
            if (timeline != null) action.setNextFocusUpId(timeline.getId());
            actions.addView(action, buttonBounds);
            previousAction = action;
        }
        View captions = view.findViewById(androidx.media3.ui.R.id.exo_subtitle);
        if (captions != null) {
            manage.setNextFocusRightId(captions.getId());
            captions.setNextFocusLeftId(manage.getId());
        }
        FrameLayout bottomBar = view.findViewById(androidx.media3.ui.R.id.exo_bottom_bar);
        FrameLayout.LayoutParams actionBounds = new FrameLayout.LayoutParams(-2, -2,
            (bottomBar == null ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL) | Gravity.END);
        actionBounds.setMarginEnd(dp(52));
        if (bottomBar == null) {
            actionBounds.bottomMargin = dp(10);
            frame.addView(actions, actionBounds);
        } else bottomBar.addView(actions, actionBounds);
        FrameLayout.LayoutParams hintBounds = new FrameLayout.LayoutParams(-2, dp(25), Gravity.BOTTOM | Gravity.END);
        hintBounds.bottomMargin = dp(51);
        hintBounds.setMarginEnd(dp(52));
        frame.addView(actionHint, hintBounds);
        if (timeline != null) {
            timeline.setNextFocusDownId(restart.getId());
            if (playPause != null) timeline.setNextFocusUpId(playPause.getId());
        }
        View controller = view.findViewById(androidx.media3.ui.R.id.exo_controller);
        if (controller instanceof androidx.media3.ui.PlayerControlView)
            ((androidx.media3.ui.PlayerControlView)controller).setAnimationEnabled(false);
        view.setControllerShowTimeoutMs(0);
        FrameLayout.LayoutParams information = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        information.bottomMargin = dp(187);
        frame.addView(overlay, information);
        previewLabel = guideLabel("", TvTheme.META, TvTheme.primary());
        previewLabel.setBackgroundColor(TvTheme.overlay());
        previewLabel.setVisibility(View.GONE);
        frame.addView(previewLabel, new FrameLayout.LayoutParams(-1, dp(29), Gravity.BOTTOM));
        playbackNotice = guideLabel("", TvTheme.META, TvTheme.primary());
        playbackNotice.setBackground(rounded(TvTheme.overlay(), 0));
        FrameLayout.LayoutParams noticeBounds = new FrameLayout.LayoutParams(-2, dp(32), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        noticeBounds.topMargin = dp(24);
        frame.addView(playbackNotice, noticeBounds);
        playbackNotice.setVisibility(View.GONE);
        refreshPlayerPalette = () -> {
            int shadow = TvTheme.current().light() ? android.graphics.Color.WHITE : android.graphics.Color.BLACK;
            overlay.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{TvTheme.tint(TvTheme.background(), 0xf5), TvTheme.tint(TvTheme.background(), 0xac),
                    TvTheme.tint(TvTheme.background(), 0x56), TvTheme.transparent()}));
            playerMode.setTextColor(TvTheme.accent());
            playerTitle.setTextColor(TvTheme.primary());
            playerTime.setTextColor(TvTheme.secondary());
            actionHint.setTextColor(TvTheme.primary());
            for (TextView label : new TextView[]{playerMode, playerTitle, playerTime, actionHint})
                label.setShadowLayer(dp(3), 0, dp(1), shadow);
            if (timeline instanceof DefaultTimeBar bar) {
                bar.setPlayedColor(TvTheme.accent());
                bar.setScrubberColor(bar.hasFocus() ? TvTheme.focus() : TvTheme.primary());
            }
            for (Button action : playerActions) action.setBackground(playbackActionBackground());
            previewLabel.setTextColor(TvTheme.primary());
            previewLabel.setBackgroundColor(TvTheme.overlay());
            playbackNotice.setTextColor(TvTheme.primary());
            playbackNotice.setBackground(rounded(TvTheme.overlay(), 0));
        };
        refreshPlayerPalette.run();
        playerInformation = overlay;
        playerControls = controller;
        playerActionHint = actionHint;
        externalPlayerActions = bottomBar == null ? actions : null;
        view.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) visibility -> {
            closingPlayerOptions = false;
            progress.removeCallbacks(hidePlayerOptions);
            progress.removeCallbacks(finishHidingPlayerOptions);
            boolean showing = visibility == View.VISIBLE;
            setPlayerOptionsAlpha(showing ? 0f : 1f, false);
            overlay.setVisibility(visibility);
            actions.setVisibility(visibility);
            actionHint.setVisibility(visibility);
            if (!showing) actionHint.setText("");
            if (showing) {
                setPlayerOptionsAlpha(1f, true);
                keepPlayerOptionsOpen();
            }
            if (BuildConfig.DEBUG) android.util.Log.d("JellyCastPlayback", "controls_visible=" + showing);
        });
        overlay.setVisibility(View.GONE);
        actions.setVisibility(View.GONE);
        actionHint.setVisibility(View.GONE);
        setContentView(playbackRoot);
        back = mediaBrowserReturn != null ? this::finishBrowserPlayback : () -> { endPlayback(); showChannels(); };
        attachPlaybackEngine();
        applyVideoScaling();
        view.requestFocus();
    }

    private String audioRole(androidx.media3.common.Format format) {
        if ((format.roleFlags & C.ROLE_FLAG_COMMENTARY) != 0) return "Commentary";
        if ((format.roleFlags & C.ROLE_FLAG_DESCRIBES_VIDEO) != 0) return "Audio description";
        return "";
    }

    private boolean chooseCompatibleAudio(Tracks tracks, String preferredLanguage, boolean retry) {
        androidx.media3.common.TrackSelectionOverride choice = null;
        String language = "";
        boolean audioPresent = false;
        int best = Integer.MIN_VALUE;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
            audioPresent |= group.length > 0;
            for (int index = 0; index < group.length; index++) {
                if (!group.isTrackSupported(index)) continue;
                if (group.isTrackSelected(index)) {
                    if (!retry) return false;
                    continue;
                }
                androidx.media3.common.Format format = group.getTrackFormat(index);
                String candidate = format.language == null ? "" : format.language;
                int score = (candidate.equalsIgnoreCase(preferredLanguage) ? 100 : 0) +
                    (audioRole(format).isEmpty() ? 20 : 0) + Math.max(0, Math.min(8, format.channelCount));
                if (score <= best) continue;
                best = score;
                language = candidate;
                choice = new androidx.media3.common.TrackSelectionOverride(group.getMediaTrackGroup(), index);
            }
        }
        if (!audioPresent || choice == null) return false;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
            .setOverrideForType(choice).build());
        String message = "Switched to compatible audio";
        if (!language.isEmpty() && !language.equals("und"))
            message += " · " + java.util.Locale.forLanguageTag(language).getDisplayLanguage();
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
        return true;
    }

    private boolean manualCaptions;
    private boolean manualAudio;
    private JSONObject serverTracks;

    private android.content.SharedPreferences trackPreferences() {
        return getSharedPreferences("channel-track-preferences", MODE_PRIVATE);
    }

    private String trackScope() { return "tracks:" + channelPrefsKey() + ":"; }

    private String savedTrack(String suffix, String toggle) {
        return playerChannel == null || !trackPreferences().getBoolean(toggle, true) ? "" :
            trackPreferences().getString(trackScope() + playerChannel + suffix, "");
    }

    private void rememberTrack(String suffix, String toggle, String language) {
        if (playerChannel == null || !trackPreferences().getBoolean(toggle, true) || language.isEmpty()) return;
        String key = trackScope() + playerChannel;
        trackPreferences().edit().putString(key + suffix, language)
            .putString(key + ":name", channelName == null ? playerChannel : channelName).apply();
    }

    static String trackLanguage(String language) {
        if (language == null || language.isEmpty() || "und".equalsIgnoreCase(language)) return "";
        java.util.Locale locale = java.util.Locale.forLanguageTag(language.replace('_', '-'));
        try { return locale.getISO3Language(); }
        catch (java.util.MissingResourceException unavailable) { return locale.getLanguage(); }
    }

    private String serverTrackPreference(String key, String fallback) {
        String value = serverTracks == null ? "" : serverTracks.optString(key);
        return value.isEmpty() ? fallback : value;
    }

    private androidx.media3.common.TrackSelectionOverride exactServerTrack(Tracks tracks, int type, String key) {
        JSONObject descriptor = serverTracks == null ? null : serverTracks.optJSONObject(key);
        if (descriptor == null) return null;
        String label = descriptor.optString("label"), id = descriptor.optString("id");
        String language = trackLanguage(descriptor.optString("language"));
        androidx.media3.common.TrackSelectionOverride matchedLabel = null;
        int matches = 0;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int index = 0; index < group.length; index++) {
                androidx.media3.common.Format format = group.getTrackFormat(index);
                if (!group.isTrackSupported(index) || (!language.isEmpty() && !language.equals(trackLanguage(format.language)))) continue;
                boolean matchingLabel = !label.isEmpty() && label.equalsIgnoreCase(format.label);
                if (!id.isEmpty() && id.equals(format.id) && (label.isEmpty() || matchingLabel))
                    return new androidx.media3.common.TrackSelectionOverride(group.getMediaTrackGroup(), index);
                if (matchingLabel) {
                    matches++;
                    matchedLabel = new androidx.media3.common.TrackSelectionOverride(group.getMediaTrackGroup(), index);
                }
            }
        }
        return matches == 1 ? matchedLabel : null;
    }

    private void applyServerAudio(Tracks tracks) {
        if (manualAudio || !savedTrack(":audio", "rememberAudio").isEmpty()) return;
        var exact = exactServerTrack(tracks, C.TRACK_TYPE_AUDIO, "audioTrack");
        if (exact == null) return;
        var current = player.getTrackSelectionParameters();
        var next = current.buildUpon().setOverrideForType(exact).build();
        if (!next.equals(current)) player.setTrackSelectionParameters(next);
    }

    private String selectedTrackLanguage(Tracks tracks) {
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int index = 0; index < group.length; index++) {
                if (group.isTrackSelected(index)) return trackLanguage(group.getTrackFormat(index).language);
            }
        }
        return "";
    }

    static boolean automaticCaptions(String audio, String preferred, String mode, boolean same, boolean foreign) {
        return switch (mode) {
            case "off" -> false;
            case "on" -> true;
            default -> !audio.isEmpty() && (audio.equals(preferred) ? same : foreign || mode.equals("automatic"));
        };
    }

    private void applyAutomaticSubtitles(Tracks tracks) {
        if (player == null || manualCaptions) return;
        String saved = savedTrack(":text", "rememberCaptions");
        String subtitle = saved;
        String preferredAudio = trackPreferences().getString("preferredAudio", "eng");
        String mode = serverTrackPreference("subtitleMode", "inherit");
        if (subtitle.isEmpty()) {
            boolean enabled = automaticCaptions(selectedTrackLanguage(tracks), preferredAudio, mode,
                trackPreferences().getBoolean("sameLanguageCaptions", false),
                trackPreferences().getBoolean("foreignCaptions", true));
            subtitle = enabled ? serverTrackPreference("subtitleLanguage",
                trackPreferences().getString("preferredSubtitle", "eng")) : "off";
        }
        androidx.media3.common.TrackSelectionOverride best = saved.isEmpty() && !subtitle.equals("off") ?
            exactServerTrack(tracks, C.TRACK_TYPE_TEXT, "subtitleTrack") : null;
        int priority = best == null ? -1 : Integer.MAX_VALUE;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int index = 0; index < group.length; index++) {
                androidx.media3.common.Format format = group.getTrackFormat(index);
                if (!group.isTrackSupported(index) || !subtitle.equals(trackLanguage(format.language))) continue;
                int score = (format.selectionFlags & C.SELECTION_FLAG_FORCED) == 0 ? 2 : 0;
                if ((format.selectionFlags & C.SELECTION_FLAG_DEFAULT) != 0) score++;
                if (score > priority) {
                    priority = score;
                    best = new androidx.media3.common.TrackSelectionOverride(group.getMediaTrackGroup(), index);
                }
            }
        }
        androidx.media3.common.TrackSelectionParameters current = player.getTrackSelectionParameters();
        var builder = current.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, best == null);
        if (best != null) builder.setOverrideForType(best);
        var next = builder.build();
        if (!next.equals(current)) player.setTrackSelectionParameters(next);
    }

    private android.app.AlertDialog playbackTrackDialog;

    private void chooseAudio(PlayerView view) {
        chooseTracks(view, C.TRACK_TYPE_AUDIO);
    }

    private void chooseTracks(PlayerView view, int type) {
        ExoPlayer current = player;
        if (current == null || view != playerView || switching || playbackTrackDialog != null) return;
        long revision = tuneRevision;
        boolean captions = type == C.TRACK_TYPE_TEXT;
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<androidx.media3.common.TrackSelectionOverride> choices = new java.util.ArrayList<>();
        int selected = captions ? 0 : -1;
        if (captions) {
            labels.add("Off");
            choices.add(null);
        }
        androidx.media3.ui.DefaultTrackNameProvider names = new androidx.media3.ui.DefaultTrackNameProvider(getResources());
        for (Tracks.Group group : current.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int index = 0; index < group.length; index++) {
                androidx.media3.common.Format format = group.getTrackFormat(index);
                boolean supported = group.isTrackSupported(index);
                if (group.isTrackSelected(index)) selected = labels.size();
                String codec = format.sampleMimeType == null ? "" : format.sampleMimeType;
                switch (codec) {
                    case "audio/eac3-joc": codec = "Dolby Atmos"; break;
                    case "audio/eac3": codec = "Dolby Digital Plus"; break;
                    case "audio/ac3": codec = "Dolby Digital"; break;
                    case "audio/mp4a-latm": codec = "AAC"; break;
                    default: if (codec.startsWith("audio/")) codec = codec.substring(6).toUpperCase(java.util.Locale.ROOT);
                }
                String role = audioRole(format);
                String title = names.getTrackName(format) + (codec.isEmpty() ? "" : " · " + codec);
                if (format.channelCount > 0) title += " · " + format.channelCount + " ch";
                if (!role.isEmpty() && !title.contains(role)) title += " · " + role;
                if (!supported) title += " · Unsupported";
                else if (!captions && group.isTrackSelected(index))
                    title += playingConverted ? " · Compatible stream" : " · Original stream";
                labels.add(title);
                choices.add(supported ? new androidx.media3.common.TrackSelectionOverride(group.getMediaTrackGroup(), index) : null);
            }
        }
        android.app.AlertDialog.Builder builder = TvTheme.dialog(this)
            .setTitle(captions ? "Subtitles" : "Audio tracks");
        if (labels.size() == (captions ? 1 : 0))
            builder.setMessage(captions ? "This stream has no available subtitles." : "This stream has no available audio tracks.");
        else builder.setSingleChoiceItems(labels.toArray(new String[0]), selected, (dialog, option) -> {
            if (player != current || view != playerView || revision != tuneRevision || switching) {
                dialog.dismiss();
                return;
            }
            androidx.media3.common.TrackSelectionOverride choice = choices.get(option);
            boolean off = captions && option == 0;
            if (!off && (choice == null || !availableTrack(current.getCurrentTracks(), choice))) return;
            if (captions) {
                manualCaptions = true;
                rememberTrack(":text", "rememberCaptions", off ? "off" :
                    trackLanguage(choice.mediaTrackGroup.getFormat(choice.trackIndices.get(0)).language));
            } else {
                manualAudio = true;
                rememberTrack(":audio", "rememberAudio",
                    trackLanguage(choice.mediaTrackGroup.getFormat(choice.trackIndices.get(0)).language));
            }
            androidx.media3.common.TrackSelectionParameters.Builder parameters = current.getTrackSelectionParameters().buildUpon();
            if (off) parameters.clearOverridesOfType(type).setTrackTypeDisabled(type, true);
            else parameters.setTrackTypeDisabled(type, false).setOverrideForType(choice);
            androidx.media3.common.TrackSelectionParameters next = parameters.build();
            if (!next.equals(current.getTrackSelectionParameters())) current.setTrackSelectionParameters(next);
            dialog.dismiss();
        });
        if (!captions) {
            TextView help = new TextView(this);
            help.setText("If no audio is available, try transcoding.");
            help.setTextColor(TvTheme.secondary());
            help.setTextSize(TvTheme.META);
            help.setPadding(dp(22), dp(12), dp(22), dp(6));
            builder.setView(help).setNeutralButton("Transcoding Options", (audio, which) -> {
                if (player != current || revision != tuneRevision || switching) return;
                playbackTrackDialog = null;
                qualityOptions(() -> {
                    if (player == current && revision == tuneRevision && !switching) chooseAudio(view);
                });
            });
        }
        android.app.AlertDialog dialog = builder.setNegativeButton("Close", null).create();
        playbackTrackDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (playbackTrackDialog == dialog) playbackTrackDialog = null;
            if (player != current || view != playerView || revision != tuneRevision || switching || guideVisible) return;
            view.showController();
            keepPlayerOptionsOpen();
        });
        dialog.show();
        if (dialog.getListView() != null) dialog.getListView().setSelector(focusBackground(TvTheme.surface()));
    }

    private static boolean availableTrack(Tracks tracks, androidx.media3.common.TrackSelectionOverride choice) {
        for (Tracks.Group group : tracks.getGroups())
            if (group.getMediaTrackGroup().equals(choice.mediaTrackGroup) &&
                group.isTrackSupported(choice.trackIndices.get(0))) return true;
        return false;
    }

    private void setPlayerOptionsAlpha(float alpha, boolean animate) {
        androidx.media3.common.Format video = player == null ? null : player.getVideoFormat();
        if (video != null && (video.width >= 3840 || video.height >= 2160)) animate = false;
        for (View element : new View[]{playerControls, playerInformation, externalPlayerActions, playerActionHint}) {
            if (element == null) continue;
            element.animate().cancel();
            if (animate) element.animate().alpha(alpha).setDuration(PLAYER_OPTIONS_FADE).start();
            else element.setAlpha(alpha);
        }
    }

    private void keepPlayerOptionsOpen() {
        progress.removeCallbacks(hidePlayerOptions);
        if (playerView == null || !playerView.isControllerFullyVisible() || !hasWindowFocus() ||
                pendingSeek != C.TIME_UNSET) return;
        if (closingPlayerOptions) {
            closingPlayerOptions = false;
            progress.removeCallbacks(finishHidingPlayerOptions);
            setPlayerOptionsAlpha(1f, false);
        }
        progress.postDelayed(hidePlayerOptions, PLAYER_OPTIONS_TIMEOUT);
    }

    private void dismissPlayerOptions() {
        PlayerView view = playerView;
        progress.removeCallbacks(hidePlayerOptions);
        if (view == null || !view.isControllerFullyVisible() || closingPlayerOptions) return;
        closingPlayerOptions = true;
        setPlayerOptionsAlpha(0f, true);
        progress.postDelayed(finishHidingPlayerOptions, PLAYER_OPTIONS_FADE);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) keepPlayerOptionsOpen();
        else progress.removeCallbacks(hidePlayerOptions);
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (playerView != null && playerView.isControllerFullyVisible()) keepPlayerOptionsOpen();
        return super.dispatchTouchEvent(event);
    }

    private void applyVideoScaling() {
        boolean zoom = !guideVisible && getPreferences(MODE_PRIVATE).getBoolean("zoomVideo", false);
        playerView.setResizeMode(zoom ? androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM :
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
    }

    private String responseSignature(okhttp3.Response response) {
        if (!PlaybackRecovery.isUnavailable(response.code())) return "";
        String body = "";
        try { body = response.peekBody(512).string(); }
        catch (java.io.IOException ignored) { }
        return " response=" + PlaybackRecovery.responseSignature(body, response.header("Server"), response.header("Via"));
    }

    private void preparePlexRecovery(long revision, String range, DirectProvider provider, DirectGuide source) {
        if (revision != tuneRevision || revision == probedMediaRevision || !foreground || !active ||
                switching || reconnecting || recoveryItem != null || source != direct || player == null || playingConverted ||
                playingProgramme == null || streamPath == null) return;
        String id = playingProgramme.optString("itemId");
        if (id.isEmpty()) return;
        probedMediaRevision = revision;
        String path = streamPath;
        long forward = Math.max(0, player.getBufferedPosition() - player.getCurrentPosition());
        diagnosticEvent("Plex route check revision=" + revision + " position_ms=" + player.getCurrentPosition() +
            " forward_ms=" + forward);
        mediaProbeNetwork.execute(() -> {
            try {
                boolean available = false;
                int apiStatus = -1;
                try { available = provider.probeOriginalMedia(path, range); }
                catch (Exception failure) { diagnosticEvent("Plex media probe unavailable revision=" + revision + failureDetails(failure)); }
                if (revision != tuneRevision) return;
                try { apiStatus = provider.probePlexIdentity(); }
                catch (Exception failure) { diagnosticEvent("Plex API probe unavailable revision=" + revision + failureDetails(failure)); }
                diagnosticEvent("Plex route check revision=" + revision + " media=" + available + " api_status=" + apiStatus);
                if (available || revision != tuneRevision) return;
                DirectProvider alternative = directSetup.alternativePlaybackEndpoint(source, provider.origin);
                if (alternative == null || revision != tuneRevision) {
                    diagnosticEvent("No alternate Plex route revision=" + revision);
                    return;
                }
                DirectProvider.Playback media = alternative.play(id, false, 0);
                boolean verified = alternative.probeOriginalMedia(media.path, range);
                diagnosticEvent("Alternate Plex media check revision=" + revision + " verified=" + verified);
                if (verified) runOnUiThread(() -> {
                    if (revision == tuneRevision && source == direct && active && foreground) {
                        preparedPlexRoute = new PlexRoute(revision, alternative, media);
                    }
                });
            } catch (Exception failure) {
                diagnosticEvent("Plex route check failed revision=" + revision + failureDetails(failure));
            }
        });
    }

    private void attachPlaybackEngine() {
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        DirectGuide local = direct;
        DirectProvider mediaProvider = playbackEndpoint == null ?
            (local == null ? null : local.provider) : playbackEndpoint;
        String origin = mediaProvider == null ? base : mediaProvider.origin;
        String mediaToken = token;
        okhttp3.OkHttpClient.Builder transport = new okhttp3.OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .eventListenerFactory(call -> {
                MediaRequestTrace trace = call.request().tag(MediaRequestTrace.class);
                return trace == null ? okhttp3.EventListener.NONE : trace;
            })
            .addInterceptor(chain -> {
                ServerAddress.requireSameOrigin(origin, chain.request().url().toString(), BuildConfig.DEBUG);
                okhttp3.Request request = chain.request();
                if (mediaProvider != null) {
                    okhttp3.Request.Builder authenticated = request.newBuilder();
                    for (java.util.Map.Entry<String,String> header : DirectProvider.headers(mediaProvider.kind,
                        mediaProvider.device, mediaProvider.token).entrySet()) authenticated.header(header.getKey(), header.getValue());
                    request = authenticated.build();
                } else if (mediaToken != null && request.url().encodedPath().startsWith("/stream/")) {
                    request = request.newBuilder().header("Authorization", "Bearer " + mediaToken).build();
                }
                MediaRequestTrace trace = request.tag(MediaRequestTrace.class);
                long requestRevision = trace == null ? -1 : trace.revision;
                long requestStarted = android.os.SystemClock.elapsedRealtime();
                okhttp3.Response response = chain.proceed(request);
                if (response.isSuccessful() && trace != null && requestRevision == tuneRevision) {
                    lastMediaHeaders = trace;
                }
                if (!response.isSuccessful() && requestRevision == tuneRevision) {
                    if (PlaybackRecovery.isUnavailable(response.code())) {
                        unavailableHttpRevision = requestRevision;
                        if (mediaProvider != null && mediaProvider.plex() && response.header("Retry-After") == null) {
                            String range = PlaybackRecovery.safeRange(request.header("Range"));
                            runOnUiThread(() -> preparePlexRecovery(requestRevision, range, mediaProvider, local));
                        }
                    }
                    boolean authenticated = request.header("X-Plex-Token") != null ||
                        request.header("X-Emby-Authorization") != null || request.header("Authorization") != null ||
                        request.header("X-Emby-Token") != null;
                    String requestType = request.url().encodedPath().endsWith(".m3u8") ? "manifest" : "media";
                    diagnosticEvent("Media HTTP status=" + response.code() + " revision=" + requestRevision +
                        " type=" + requestType + " scheme=" + request.url().scheme() +
                        " method=" + request.method() + " range=" + PlaybackRecovery.safeRange(request.header("Range")) +
                        " auth_header=" + authenticated + " redirect=" + response.isRedirect() +
                        " protocol=" + response.protocol() + " ms=" + (android.os.SystemClock.elapsedRealtime() - requestStarted) +
                        " endpoint=" + Integer.toHexString(origin.hashCode()) +
                        (trace == null ? "" : trace.connectionDetails()) + responseSignature(response));
                }
                return response;
            });
        if (origin.startsWith("http:")) transport.proxy(Proxy.NO_PROXY);
        android.app.ActivityManager memory = getSystemService(android.app.ActivityManager.class);
        int bufferMiB = memory != null && (memory.isLowRamDevice() || memory.getMemoryClass() <= 128) ? 24 : 48;
        playbackTransport = transport.build();
        player = new ExoPlayer.Builder(this, renderers)

            .setLoadControl(new DefaultLoadControl.Builder().setTargetBufferBytes(bufferMiB * 1024 * 1024)
                .setPrioritizeTimeOverSizeThresholds(false).setBackBuffer(5000, false).build())
            .setSeekBackIncrementMs(30000).setSeekForwardIncrementMs(30000).build();
        player.addAnalyticsListener(new androidx.media3.exoplayer.analytics.AnalyticsListener() {
            @Override public void onVideoDecoderInitialized(EventTime event, String decoder, long timestamp, long duration) {
                diagnosticEvent("Video decoder initialized revision=" + tuneRevision + " ms=" + duration);
            }

            @Override public void onVideoDecoderReleased(EventTime event, String decoder) {
                diagnosticEvent("Video decoder released revision=" + tuneRevision);
            }
        });
        player.setPlaybackSpeed(1f);
        playerView.setPlayer(player);
    }

    private okhttp3.OkHttpClient createPlexRangeClient(DirectProvider provider, long revision) {
        okhttp3.OkHttpClient.Builder builder = new okhttp3.OkHttpClient.Builder()
            .protocols(java.util.Collections.singletonList(okhttp3.Protocol.HTTP_1_1))
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .eventListener(new okhttp3.EventListener() {
                @Override public void connectionAcquired(okhttp3.Call call, okhttp3.Connection connection) {
                    diagnosticEvent("Plex range connection=" + Integer.toHexString(System.identityHashCode(connection)) +
                        " revision=" + revision + " range=" + PlaybackRecovery.safeRange(call.request().header("Range")));
                }
            })
            .addInterceptor(chain -> {
                okhttp3.Request original = chain.request();
                ServerAddress.requireSameOrigin(provider.origin, original.url().toString(), BuildConfig.DEBUG);
                okhttp3.Request.Builder authenticated = original.newBuilder();
                DirectProvider.headers(provider.kind, provider.device, provider.token).forEach(authenticated::header);
                return chain.proceed(authenticated.build());
            });
        if (provider.origin.startsWith("http:")) builder.proxy(Proxy.NO_PROXY);
        return builder.build();
    }

    private void stopPlexRanges() {
        if (plexRanges == null) return;
        plexRanges.dispatcher().cancelAll();
        plexRanges.connectionPool().evictAll();
        plexRanges = null;
    }

    private void showMpvPlayback(DirectProvider provider, DirectProvider.Playback media, long position,
                                 JSONObject programme) {
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        DirectGuide browserSource = programme.optString("id").startsWith("media/") ? direct : null;
        MpvComparison view = new MpvComparison(this, provider, media, position, report -> {
            if (mpvDialog != dialog || isFinishing() || isDestroyed()) return;
            diagnosticEvent(report);
            dialog.dismiss();
            TvTheme.dialog(this).setTitle(programme.optString("title", "Playback stopped"))
                .setMessage(report).setPositiveButton("Back to guide", null).show();
        }, dialog::dismiss, browserSource != null, browserSource == null ? null : saved -> {
            try { browserSource.cache.progress(media.item, saved); }
            catch (android.database.sqlite.SQLiteException ignored) { }
        });
        mpvDialog = dialog;
        mpvPlayer = view;
        dialog.setContentView(view);
        dialog.setOnDismissListener(ignored -> {
            if (mpvDialog != dialog) return;
            mpvDialog = null;
            mpvPlayer = null;
            view.stop();
            if (mediaBrowserReturn != null) {
                rememberBrowserStop(view.timelineSession());
                finishBrowserPlayback();
            }
            else endPlayback();
        });
        dialog.show();
        view.requestFocus();
    }

    private void startPlayback(String path, long offset, JSONObject programme, boolean live, boolean conversion,
                               long revision, long startedAt, String reason, DirectProvider endpoint) {
        stopPlexRanges();
        reportBrowserTimeline(true);
        boolean endpointChanged = playbackEndpoint != endpoint;
        playbackEndpoint = endpoint;
        if (endpointChanged) diagnosticEvent("Media endpoint changed revision=" + revision + " alternate=" + (endpoint != null));
        boolean channelChanged = playerChannel != null && !playerChannel.equals(channelId);
        if (channelChanged) previousChannel = playerChannel;
        playerChannel = channelId;
        playingProgramme = programme;
        renderedPlaybackMs = 0;
        playingConverted = conversion;
        playingLive = live;
        boolean initial = player == null;
        if (initial) {
            viewGeneration++;
            createPlayer();
        } else if (reason.equals("compatibility") || endpointChanged) {
            // A failed decoder may no longer be able to flush for a new source.
            if (playbackListener != null) player.removeListener(playbackListener);
            playerView.setPlayer(null);
            player.release();
            playbackListener = null;
            attachPlaybackEngine();
        }
        manualCaptions = false;
        manualAudio = false;
        String savedAudio = savedTrack(":audio", "rememberAudio");
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setPreferredAudioLanguage(savedAudio.isEmpty() ? serverTrackPreference("audioLanguage",
                trackPreferences().getString("preferredAudio", "eng")) : savedAudio)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        streamPath = path;
        nextProgramme = null;
        switching = false;
        reconnecting = false;
        setScreenAwake(true);
        setPlayerTitle(programme, "");
        previewLabel.setText("Playing  ·  " + programme.optString("title"));
        playerTime.setText(scheduleLabel(programme));
        restartPlayback.setEnabled(true);
        returnToLive = mediaBrowserReturn == null ? () -> goLive(programme, live) : null;
        restartAction = () -> {
            if (player.isCurrentMediaItemSeekable() && player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                if (liveTransition != null) progress.removeCallbacks(liveTransition);
                liveTransition = null;
                player.seekTo(0);
                player.play();
                View playPause = playerView.findViewById(androidx.media3.ui.R.id.exo_play_pause);
                if (playPause != null) playPause.requestFocus();
                playerView.showController();
            } else switchProgramme(programme, conversion, live, 0, "restart", android.os.SystemClock.elapsedRealtime());
        };
        if (playbackListener != null) player.removeListener(playbackListener);
        DirectProvider rangeProvider = endpoint != null ? endpoint : direct == null ? null : direct.provider;
        if (mediaBrowserReturn != null && rangeProvider != null && rangeProvider.plex())
            browserPlexTimeline = new PlexTimelineSession(rangeProvider, programme.optString("itemId"),
                java.util.UUID.randomUUID().toString());
        boolean usePlexRanges = !conversion && rangeProvider != null && rangeProvider.plex() &&
            path.matches("/library/parts/[0-9]+(?:/[0-9]+)?/[^?&#]+") && !localPreview;
        playbackListener = new Player.Listener() {
            private boolean firstFrame;
            private long bufferingSince = -1;

            @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize size) {
                if (revision == tuneRevision && !switching)
                    setPlayerTitle(programme, DirectProvider.resolution(size.width, size.height));
            }

            @Override public void onRenderedFirstFrame() {
                if (firstFrame || revision != tuneRevision) return;
                firstFrame = true;
                String occurrence = programme.optString("id");
                boolean changed = !java.util.Objects.equals(lastPlayingChannel, playerChannel) ||
                    !java.util.Objects.equals(lastPlayedProgramme, occurrence);
                lastPlayingChannel = playerChannel;
                lastPlayedProgramme = occurrence;
                if (changed && guideVisible) showGrid(gridStart);
                startingLastChannel = false;
                androidx.media3.common.Format video = player.getVideoFormat();
                if (video != null) android.util.Log.i("JellyCastPlayback", "video mode=" +
                    (conversion ? "compatible" : "original") + " dimensions=" + video.width + "x" + video.height +
                    " mime=" + video.sampleMimeType + " bitrate=" + video.bitrate +
                    " color_transfer=" + (video.colorInfo == null ? 0 : video.colorInfo.colorTransfer));
                if (mediaBrowserReturn == null)
                    getPreferences(MODE_PRIVATE).edit().putString("lastTuned:" + channelPrefsKey(), playerChannel).apply();
                playbackNotice("");
                if (BuildConfig.DEBUG) android.util.Log.d("JellyCastPlayback", reason +
                    (conversion ? " compatible" : " original") + " first_frame_ms=" +
                    (android.os.SystemClock.elapsedRealtime() - startedAt));
            }

            @Override public void onPlaybackStateChanged(int playbackState) {
                if (revision != tuneRevision || switching) return;
                if (playbackState == Player.STATE_READY) reportBrowserTimeline(false);
                setScreenAwake(player.getPlayWhenReady());
                if (bufferingWatch != null) progress.removeCallbacks(bufferingWatch);
                if (!usePlexRanges && playbackState == Player.STATE_BUFFERING && player.getPlayWhenReady()) {
                    bufferingWatch = new Runnable() {
                        private long buffered = player.getBufferedPosition();
                    private final long started = android.os.SystemClock.elapsedRealtime();
                        private long lastGrowth = started;
                        @Override public void run() {
                            if (revision != tuneRevision || player == null || !player.getPlayWhenReady() ||
                                    player.getPlaybackState() != Player.STATE_BUFFERING) return;
                            long available = player.getBufferedPosition();
                            long now = android.os.SystemClock.elapsedRealtime();
                            if (available - buffered >= 500) {
                                buffered = available;
                                lastGrowth = now;
                            }
                            if (PlaybackRecovery.waitForBuffer(firstFrame, conversion, now - started, now - lastGrowth)) {
                                progress.postDelayed(this, 1000);
                            } else {
                                diagnosticEvent("Buffer stall position=" + player.getCurrentPosition() +
                                    " buffered=" + available + " stalled_ms=" + (now - lastGrowth));
                                recoverPlayback(programme, conversion, live, player.getCurrentPosition(), "buffering", revision);
                            }
                        }
                    };
                    progress.postDelayed(bufferingWatch, 1000);
                }
                if (firstFrame && playbackState == Player.STATE_BUFFERING) {
                    if (bufferingSince < 0) diagnosticEvent("Playback buffering");
                    bufferingSince = android.os.SystemClock.elapsedRealtime();
                } else if (bufferingSince >= 0) {
                    if (BuildConfig.DEBUG && playbackState == Player.STATE_READY) {
                        android.util.Log.d("JellyCastPlayback", "buffering_ms=" +
                            (android.os.SystemClock.elapsedRealtime() - bufferingSince));
                    }
                    bufferingSince = -1;
                }

                if (playbackState != Player.STATE_ENDED || !active) return;
                diagnosticEvent("Programme ended revision=" + revision + " live=" + live);
                if (player.getPlayWhenReady() && queuedSeries != null && queuedSeries.equals(programme.optString("seriesId"))) {
                    advanceEpisodeQueue(programme, revision);
                } else if (live) {
                    advanceAfterEnd();
                } else if (recoveringLineup && player.getPlayWhenReady()) {
                    reportProgress(true);
                    progressId = null;
                    followLive(programme.optLong("endsAt"), false);
                } else {
                    reportProgress(true);
                    progressId = null;
                    back.run();
                }
            }
            @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int changeReason) {
                if (revision == tuneRevision && !switching) {
                    setScreenAwake(playWhenReady);
                    if (mediaBrowserReturn != null) {
                        reportBrowserTimeline(false);
                        if (direct != null && !direct.provider.plex()) reportProgress(false);
                    }
                    if (player.getPlaybackState() == Player.STATE_BUFFERING) onPlaybackStateChanged(Player.STATE_BUFFERING);
                }
                if (live && playWhenReady && revision == tuneRevision && !switching &&
                    player.getPlaybackState() == Player.STATE_ENDED) advanceAfterEnd();
            }

            private void advanceAfterEnd() {
                if (!player.getPlayWhenReady()) return;
                long boundary = programme.optLong("endsAt");
                if (liveTransition != null) progress.removeCallbacks(liveTransition);
                long remaining = boundary - scheduleNow();
                if (remaining <= 0) followLive(boundary, false);
                else if (remaining > 30000) {
                    diagnosticEvent("Premature end revision=" + revision + " remaining_ms=" + remaining);
                    recoverPlayback(programme, conversion, true, Math.max(0, player.getCurrentPosition() - 1000),
                        "early_end", revision);
                } else {
                    liveTransition = () -> {
                        if (revision == tuneRevision && player != null && player.getPlayWhenReady() &&
                            player.getPlaybackState() == Player.STATE_ENDED) followLive(boundary, false);
                    };
                    progress.postDelayed(liveTransition, remaining);
                }
            }

            private boolean audioFallbackAttempted;
            private Tracks recentAudioTracks = Tracks.EMPTY;
            private String selectedAudioLanguage;

            @Override public void onTracksChanged(Tracks tracks) {
                if (switching || revision != tuneRevision) return;
                for (Tracks.Group group : tracks.getGroups()) {
                    if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
                    recentAudioTracks = tracks;
                    for (int index = 0; index < group.length; index++)
                        if (group.isTrackSelected(index)) selectedAudioLanguage = group.getTrackFormat(index).language;
                }
                if (!audioFallbackAttempted) {
                    java.util.List<String> languages = player.getTrackSelectionParameters().preferredAudioLanguages;
                    audioFallbackAttempted = true;
                    audioFallbackAttempted = chooseCompatibleAudio(tracks, languages.isEmpty() ? "" : languages.get(0), false);
                }
                applyServerAudio(tracks);
                applyAutomaticSubtitles(tracks);
                if (conversion || switching || revision != tuneRevision) return;
                boolean hasVideo = false;
                for (Tracks.Group group : tracks.getGroups()) {
                    if (group.getType() != C.TRACK_TYPE_VIDEO) continue;
                    if (group.isSupported()) return;
                    hasVideo = true;
                }
                if (hasVideo) recoverPlayback(programme, false, live, Math.max(0, player.getCurrentPosition()),
                    "unsupported", revision);
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (!active || switching || revision != tuneRevision) return;
                MediaRequestTrace previous = lastMediaHeaders;
                Runtime runtime = Runtime.getRuntime();
                diagnosticEvent("Playback error " + error.getErrorCodeName() + " (" + error.errorCode + ") revision=" + revision +
                    " provider=" + (direct == null ? "gateway" : direct.provider.kind) + " converted=" + conversion +
                    " position=" + player.getCurrentPosition() + " buffered=" + player.getBufferedPosition() +
                    " forward_ms=" + Math.max(0, player.getBufferedPosition() - player.getCurrentPosition()) +
                    " advancing_ms=" + renderedPlaybackMs +
                    " tune_elapsed_ms=" + (android.os.SystemClock.elapsedRealtime() - startedAt) +
                    " state=" + player.getPlaybackState() + " channel=" + channelId + " programme=" + programme.optString("id") +
                    " item=" + Integer.toHexString(programme.optString("itemId").hashCode()) +
                    " part=" + Integer.toHexString(path.hashCode()) +
                    " java_heap_bytes=" + (runtime.totalMemory() - runtime.freeMemory()) +
                    " sockets=" + playbackTransport.connectionPool().connectionCount() +
                    (previous != null && previous.revision == revision ? previous.successDetails() : "") +
                    failureDetails(error));
                long retryAt = Math.max(0, player.getCurrentPosition());
                if (!audioFallbackAttempted && (error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)) {
                    audioFallbackAttempted = true;
                    if (chooseCompatibleAudio(recentAudioTracks, selectedAudioLanguage, true)) {
                        player.prepare();
                        return;
                    }
                }
                if (!conversion && unsupportedOnDevice(error.errorCode)) {
                    recoverPlayback(programme, false, live, retryAt, "unsupported", revision);
                    return;
                }
                if (usePlexRanges) {
                    stopWithPlaybackNotice("Original Plex playback stopped. Select the programme again to retry.");
                    return;
                }
                recoverPlayback(programme, conversion, live, retryAt, playbackErrorCategory(error), revision, retryAfterMillis(error));
            }
        };
        player.addListener(playbackListener);
        okhttp3.OkHttpClient sourceTransport = playbackTransport;
        okhttp3.Call.Factory sourceCalls = request -> sourceTransport.newCall(request.newBuilder()
            .tag(MediaRequestTrace.class, new MediaRequestTrace(revision,
                System.identityHashCode(sourceTransport.connectionPool()))).build());
        MediaItem media = MediaItem.fromUri((endpoint == null ? base : endpoint.origin) + path);
        androidx.media3.datasource.DataSource.Factory mediaSource = new OkHttpDataSource.Factory(sourceCalls);
        if (usePlexRanges) {
            okhttp3.OkHttpClient rangeClient = createPlexRangeClient(rangeProvider, revision);
            plexRanges = rangeClient;
            String route = rangeProvider.plexRoute + " endpoint=" + Integer.toHexString(rangeProvider.origin.hashCode());
            diagnosticEvent("Playback engine=Media3 transport=prefetched ranges window_MiB=" +
                BuildConfig.PLEX_WINDOW_MIB + " route=" + route + " revision=" + revision);
            mediaSource = () -> new PrefetchedPlexSource(rangeClient, BuildConfig.PLEX_WINDOW_MIB,
                event -> diagnosticEvent(event + " route=" + route + " revision=" + revision));
        }
        DefaultMediaSourceFactory sourceFactory = new DefaultMediaSourceFactory(mediaSource);
        if (usePlexRanges) sourceFactory.setLoadErrorHandlingPolicy(
            new androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy(0));
        player.setMediaSource(sourceFactory.createMediaSource(media), offset);
        player.prepare();
        player.play();
        if (channelChanged && !guideVisible) openMiniGuide();
        if (progressId != null) progress.postDelayed(saveProgress, 15000);
        progress.postDelayed(keepPlayback, 20000);
        ExoPlayer playing = player;
        if (programme.optLong("endsAt") > 0) lookupNextProgramme(programme, revision);

        Runnable updateMode = new Runnable() {
            private long priorPosition = offset;
            private long lastSample;
            private long lastRangeSample;

            @Override public void run() {
                if (player != playing || revision != tuneRevision) return;
                long position = playing.getCurrentPosition();
                if (playing.isPlaying() && position > priorPosition && position - priorPosition < 2500) {
                    renderedPlaybackMs += position - priorPosition;
                    if (renderedPlaybackMs >= 10000 && recoveryItem != null) {
                        diagnosticEvent("Playback resumed after " +
                            (android.os.SystemClock.elapsedRealtime() - recoveryStarted) + " ms");
                        boolean shifted = recoveringLineup;
                        resetRecovery();
                        recoveringLineup = shifted;
                    }
                }
                priorPosition = position;
                long clock = android.os.SystemClock.elapsedRealtime();
                if (usePlexRanges && clock - lastRangeSample >= 30000) {
                    lastRangeSample = clock;
                    Runtime runtime = Runtime.getRuntime();
                    diagnosticEvent("Plex range playback revision=" + revision + " elapsed_ms=" + (clock - startedAt) +
                        " position_ms=" + position + " forward_ms=" + Math.max(0, playing.getBufferedPosition() - position) +
                        " heap_bytes=" + (runtime.totalMemory() - runtime.freeMemory()));
                }
                if (BuildConfig.DEBUG) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - lastSample >= 5000) {
                        lastSample = now;
                        android.util.Log.i("ChannelCastSoak", "revision=" + revision +
                            " position_ms=" + position + " advancing_ms=" + renderedPlaybackMs +
                            " buffer_ms=" + Math.max(0, playing.getBufferedPosition() - position) +
                            " playing=" + playing.isPlaying() + " state=" + playing.getPlaybackState());
                    }
                }
                long lag = scheduleNow() - programme.optLong("startsAt") + programme.optLong("mediaOffsetMs") - playing.getCurrentPosition();
                String label = live ? (lag > 12000 ? "TIME SHIFT" : "LIVE") : "ON DEMAND";
                int displayedNumber = studioStationNumber(playerChannel);
                String badge = (displayedNumber > 0 ? String.format(java.util.Locale.ROOT, "%02d  ", displayedNumber) : "") + channelName + "  ·  " + label + "  ·  " + (conversion ? "Server transcoding" : "Original");
                if (!badge.contentEquals(playerMode.getText())) playerMode.setText(badge);
                if (pendingSeek == C.TIME_UNSET && playerView.isControllerFullyVisible()) {
                    long duration = playing.getDuration();
                    String time = timeRange(programme);
                    if (duration > 0) time += "  ·  " + android.text.format.DateUtils.formatElapsedTime(
                        Math.max(0, duration - position) / 1000) + " remaining";
                    if (nextProgramme != null) time += "  ·  Next: " + guideTitle(nextProgramme);
                    if (!time.contentEquals(playerTime.getText())) playerTime.setText(time);
                }
                progress.postDelayed(this, 1000);
            }
        };
        updateMode.run();
    }

    private void setPlayerTitle(JSONObject programme, String actual) {
        String source = programme.optString("resolution");
        JSONObject cached = guideDetails.get(programme.optString("itemId", programme.optString("id")));
        if (source.isEmpty() && cached != null) source = cached.optString("resolution");
        String label = actual.isEmpty() ? (source.isEmpty() ? "" : source + " source") :
            actual + (source.isEmpty() || source.equals(actual) ? "" : "  ·  " + source + " source");
        playerTitle.setText(programme.optString("title") + (label.isEmpty() ? "" : "  |  " + label));
    }

    private void goLive(JSONObject programme, boolean live) {
        queuedSeries = null;
        long now = scheduleNow();
        if (player != null && live && player.isCurrentMediaItemSeekable()
            && now < programme.optLong("endsAt") && now >= programme.optLong("startsAt")) {
            long offset = now - programme.optLong("startsAt") + programme.optLong("mediaOffsetMs");
            if (player.getDuration() > offset) {
                player.seekTo(offset);
                player.play();
                return;
            }
        }
        followLive(now, true);
    }

    private long managedPreferencesRevision;

    private void syncManagedPreferences(Runnable complete) {
        if (localPreview || direct != null || token == null) { complete.run(); return; }
        String origin = base, auth = token, scope = channelPrefsKey();
        long revision = ++managedPreferencesRevision, generation = viewGeneration;
        network.execute(() -> {
            JSONObject shared = null;
            try { shared = (JSONObject)requestTo(origin, "GET", "/viewer/channel-preferences", null, auth, false); }
            catch (Exception ignored) { }
            JSONObject result = shared;
            runOnUiThread(() -> {
                if (isFinishing() || direct != null || !java.util.Objects.equals(auth, token) ||
                        !scope.equals(channelPrefsKey()) || generation != viewGeneration) return;
                if (result != null && revision == managedPreferencesRevision) {
                    JSONObject preferences = channelPreferences();
                    try {
                        for (String field : new String[]{"order", "favourites"}) {
                            JSONArray values = result.optJSONArray(field);
                            if (values == null) continue;
                            preferences.put(field, values);
                            if ("order".equals(field)) preferences.put("orderMode", values.length() == 0 ? "alphabetical" : "custom");
                        }
                        saveChannelPreferences(preferences);
                    } catch (org.json.JSONException ignored) { }
                }
                complete.run();
            });
        });
    }

    private void shareManagedChannelChoice(String field, JSONArray values) {
        if (localPreview || direct != null || token == null) return;
        if (!"favourites".equals(field) && !"order".equals(field)) return;
        ++managedPreferencesRevision;
        String origin = base, auth = token;
        JSONObject body = DirectProvider.json(field, values);
        network.execute(() -> {
            try { requestTo(origin, "PUT", "/viewer/channel-preferences", body, auth, false); }
            catch (GatewayRejected failure) {
                if (failure.status == 404 || failure.status == 403) return;
                runOnUiThread(() -> {
                    if (!isFinishing() && java.util.Objects.equals(auth, token))
                        android.widget.Toast.makeText(this, "Could not share channel preferences.", android.widget.Toast.LENGTH_SHORT).show();
                });
            } catch (Exception ignored) { }
        });
    }

    private String channelPrefsKey() {
        return "channelPreferences:" + (direct == null ? base + "/" +
            getPreferences(MODE_PRIVATE).getString("managedViewer:" + base, "") :
            direct.connection);
    }

    private JSONObject channelPreferences() {
        try { return new JSONObject(getPreferences(MODE_PRIVATE).getString(channelPrefsKey(), "{}")); }
        catch (org.json.JSONException ignored) { return new JSONObject(); }
    }

    private void saveChannelPreferences(JSONObject preferences) {
        getPreferences(MODE_PRIVATE).edit().putString(channelPrefsKey(), preferences.toString()).apply();
    }

    private JSONArray unfilteredRows;

    private JSONArray channelDirectory() {
        return direct != null ? direct.directory() : unfilteredRows == null ? new JSONArray() : unfilteredRows;
    }

    private boolean customChannelOrder(JSONObject preferences) {
        return "custom".equals(preferences.optString("orderMode")) ||
            !preferences.has("orderMode") && DirectProvider.array(preferences, "order").length() > 0;
    }

    private ChannelManagementPage channelManagementPage;

    private void chooseFavouriteChannels() {
        DirectGuide source = direct;
        JSONObject preferences = channelPreferences();
        JSONArray channels = orderedChannels(source == null ? channelDirectory() : source.directory(), preferences, false);
        java.util.Set<String> savedIds = new java.util.HashSet<>();
        JSONArray managed = DirectProvider.array(preferences, "favourites");
        for (int i = 0; i < managed.length(); i++) savedIds.add(managed.optString(i));
        String[] names = new String[channels.length()];
        boolean[] saved = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            JSONObject station = channels.optJSONObject(i);
            names[i] = station.optString("name");
            saved[i] = source == null ? savedIds.contains(station.optString("id")) : station.optBoolean("favourite");
        }
        TvSelection.show(this, "Favourite Channels", names, saved, "Save favourites", false, selected -> {
            if (source != direct) return;
            if (source == null) {
                for (int i = 0; i < selected.length; i++) {
                    String id = channels.optJSONObject(i).optString("id");
                    if (selected[i]) savedIds.add(id);
                    else savedIds.remove(id);
                }
                saveChannelChoice(preferences, "favourites", new JSONArray(savedIds));
                showWhatsOn();
                return;
            }
            for (int i = 0; i < selected.length; i++) {
                if (selected[i] == saved[i]) continue;
                JSONObject station = channels.optJSONObject(i);
                source.configure(station.optString("id"), station.optString("name"), true, selected[i], false);
            }
            showWhatsOn();
        }, this::showWhatsOn);
    }

    private void channelManagement() {
        ChannelManagementPage page = new ChannelManagementPage(this);
        channelManagementPage = page;
        page.group("Channel organisation");
        page.option("◉", "Show or hide channels", "Choose which channels appear in the programme guide.",
            this::channelOrderSummary, () -> chooseVisibleChannels(channelPreferences()));
        page.option("↕", "Reorder channels", "Press OK to pick up a channel. Move it with Up or Down, then press OK to place it.",
            this::channelOrderSummary, () -> chooseChannelOrder(channelPreferences()));
        page.option("⇅", "Sort alphabetically", "Restore the default A–Z order and renumber the visible channels.",
            this::channelOrderSummary, this::restoreAlphabeticalOrder);
        page.option("★", "Favourite Channels", "Choose which visible channels appear first on the home screen.",
            () -> "", this::chooseFavouriteChannels);
        page.group("Channel creation");
        page.option("+", "Build a channel", "Create a channel with content from your library.",
            this::channelServerName, this::showStationBuilder);
        if (direct != null) {
            page.option("≡", "Manage created channels", "Edit the channels you created, including lineups, artwork and schedules.",
                this::channelServerName, () -> new StationStudio(this, direct, 2).show());
            page.option("▦", "Manage generated channels", "Control generated lineups, guide filters and generation rules.",
                this::channelServerName, () -> directSetup.manage(direct));
        }
        page.group("Programme guide and library");
        page.option("↻", "Refresh entire guide", "Update future programme schedules for your channels.",
            this::guideRefreshDetails, () -> refreshChannelSchedules(null));
        page.option("↻", "Refresh current channel schedule", "Update the schedule for the selected channel.",
            this::guideRefreshDetails, () -> {
                String station = playerChannel == null || guideVisible ? highlightedChannel : playerChannel;
                if (station != null) refreshChannelSchedules(station);
                else channelManagementMessage("Tune to a channel first.");
            });
        page.option("⇄", "Synchronise media library", "Check the media server for new or updated titles.",
            () -> direct == null ? "Managed by your ChannelCast server administrator." :
                guideRefreshProgress.isEmpty() ? directSetup.syncSummary(direct) : guideRefreshProgress,
            () -> {
                if (direct != null) directSetup.update(direct, true);
                else channelManagementMessage("Media library sync is managed by your server administrator.");
            });
        page.group("Current channel");
        page.option("⊘", "Hide current channel", "Remove the currently playing channel from the visible guide.",
            () -> playerChannel == null ? "No channel is playing." : channelName, () -> {
                if (playerChannel == null) { channelManagementMessage("Tune to a channel first."); return; }
                JSONObject prefs = channelPreferences();
                if (studioStationHidden(playerChannel)) { channelManagementMessage("This channel is already hidden."); return; }
                JSONArray hidden = DirectProvider.array(prefs, "hidden");
                hidden.put(playerChannel);
                saveChannelChoice(prefs, "hidden", hidden);
            });
        page.setOnDismissListener(ignored -> {
            if (channelManagementPage == page) channelManagementPage = null;
        });
        page.show();
    }

    private void channelManagementMessage(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private String channelServerName() { return direct == null ? "ChannelCast Server" : direct.provider.name; }

    private String channelOrderSummary() {
        JSONObject prefs = channelPreferences();
        JSONArray rows = orderedChannels(channelDirectory(), prefs, false);
        StringBuilder text = new StringBuilder()
            .append(rows.length()).append(" visible channels\n")
            .append(customChannelOrder(prefs) ? "Order: Custom" : "Order: Alphabetical (A–Z)");
        for (int i = 0; i < Math.min(5, rows.length()); i++)
            text.append('\n').append(i + 1).append("   ").append(rows.optJSONObject(i).optString("name"));
        return text.toString();
    }

    private void restoreAlphabeticalOrder() {
        JSONObject prefs = channelPreferences();
        if (!customChannelOrder(prefs)) {
            channelManagementMessage("Channels are already sorted A–Z.");
            return;
        }
        TvTheme.dialog(this).setTitle("Sort channels alphabetically?")
            .setMessage("This replaces your personalised channel order with the default A–Z order.")
            .setNegativeButton("Cancel", null).setPositiveButton("Sort A–Z", (dialog, which) -> {
                prefs.remove("order");
                try { prefs.put("orderMode", "alphabetical"); }
                catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
                saveChannelPreferences(prefs);
                shareManagedChannelChoice("order", new JSONArray());
                applyChannelPreferences();
                channelManagementMessage("Channels sorted A–Z.");
            }).show();
    }
    private boolean guideRefreshRunning;
    private String guideRefreshProgress = "";

    boolean guideRefreshRunning() { return guideRefreshRunning; }

    void showGuideProgress(String progress) {
        guideRefreshProgress = progress;
        if (channelManagementPage != null) channelManagementPage.refreshDetails();
    }

    private String guideRefreshDetails() {
        return guideRefreshProgress.isEmpty() ? channelServerName() : guideRefreshProgress;
    }

    private void refreshChannelSchedules(String id) {
        refreshChannelSchedules(id, null);
    }

    void refreshChannelSchedules(String id, String order) {
        replaceGuideWindow(id, order, true);
    }

    private void refreshVisibleGuide() {
        replaceGuideWindow(null, null, false);
    }

    private void replaceGuideWindow(String id, String order, boolean manual) {
        DirectGuide connection = direct;
        if (guideRefreshRunning || manual && connection != null && directSetup.isRefreshing()) {
            if (manual) channelManagementMessage("A guide or library update is already running.");
            return;
        }
        guideRefreshRunning = true;
        if (manual) showGuideProgress(connection == null ? "Connecting to ChannelCast Server…" : "Reading saved schedules…");
        String origin = base, auth = token;
        long now = scheduleNow();
        long from = gridStart == 0 ? now - now % SLOT : gridStart;
        long requestId = guideWindowGeneration;
        long screen = viewGeneration;
        boolean hadPlayableGuide = GuideWindowCheck.hasPlayable(unfilteredRows);
        String kind = connection == null ? "managed" : connection.provider.kind;
        guideNetwork.execute(() -> {
            long started = android.os.SystemClock.elapsedRealtime();
            DirectGuide.ScheduleRefresh result = new DirectGuide.ScheduleRefresh(0, 0);
            String operation = manual ? id == null ? "refresh-all" : "refresh-channel" : "reload-window";
            String stage = "schedule-generation";
            try {
                if (manual && connection != null) result = connection.refreshSchedules(id, order, (message, done, total) -> {
                    if (done == 1 || done == total || done % 10 == 0) runOnUiThread(() -> {
                        if (!isFinishing() && direct == connection)
                            showGuideProgress(message + (total > 0 ? " · " + done + "/" + total : ""));
                    });
                });
                stage = "guide-window";
                String path = "/channels/grid?from=" + from + "&to=" + (from + GUIDE_SLOTS * SLOT);
                Object response = connection == null ? requestTo(origin, "GET", path, null, auth, false)
                    : connection.request("GET", path, null);
                if (!(response instanceof JSONArray) || !GuideWindowCheck.valid((JSONArray)response) ||
                    (manual || connection == null) && hadPlayableGuide && !GuideWindowCheck.hasPlayable((JSONArray)response))
                    throw new IllegalStateException("The replacement guide contained no usable schedules. The previous guide was kept.");
                JSONArray candidate = (JSONArray)response;
                int updated = result.updated(), failed = result.failed();
                if (manual) diagnosticEvent("Guide " + operation + " complete (" + kind + ") elapsedMs=" +
                    (android.os.SystemClock.elapsedRealtime() - started) + " updated=" + updated + " failed=" + failed +
                    " cachedMetadata=" + (connection != null) + " retainedSchedules=" + failed);
                runOnUiThread(() -> {
                    guideRefreshRunning = false;
                    if (isFinishing() || direct != connection || !java.util.Objects.equals(base, origin)) return;
                    ++guideCacheRevision;
                    guideWindows.evictAll();
                    guideWindows.put(from, candidate);
                    guideRefreshAt = android.os.SystemClock.elapsedRealtime() + 180000;
                    miniSchedule.evictAll();
                    nextProgramme = null;
                    if (player != null && playingLive && playingProgramme != null)
                        lookupNextProgramme(playingProgramme, tuneRevision);
                    if (guideVisible && screen == viewGeneration && requestId == guideWindowGeneration) showGrid(from);
                    else if (miniGuide != null) openMiniGuide();
                    if (manual) {
                        String message = failed > 0 ? updated + " schedules updated. " + failed + " previous schedules kept."
                            : connection == null ? "Guide reloaded from ChannelCast Server."
                            : updated == 0 ? "Guide is current. No alternate schedules were available." : updated + " future schedules updated.";
                        showGuideProgress(message);
                        channelManagementMessage(message);
                    }
                });
            } catch (Exception error) {
                logGuideFailure(operation + " stage=" + stage + " elapsedMs=" +
                    (android.os.SystemClock.elapsedRealtime() - started) + " updated=" + result.updated() +
                    " failed=" + result.failed() + " cachedMetadata=" + (connection != null) + " previousWindowRetained=true", kind, error);
                runOnUiThread(() -> {
                    guideRefreshRunning = false;
                    if (manual && !isFinishing() && direct == connection && java.util.Objects.equals(base, origin)) {
                        showGuideProgress(guideFailureMessage(error, kind));
                        if (screen == viewGeneration) showGuideRefreshFailure(error, kind, () -> replaceGuideWindow(id, order, true));
                    }
                });
            }
        });
    }

    void logGuideFailure(String operation, String kind, Exception error) {
        int code = error instanceof DirectProvider.Rejected ? ((DirectProvider.Rejected)error).status
            : error instanceof GatewayRejected ? ((GatewayRejected)error).status : 0;
        android.util.Log.w("JellyCastGuide", "operation=" + operation + " mode=" + kind +
            " failure=" + error.getClass().getSimpleName() + " http=" + code);
        diagnosticEvent("Guide " + operation + " failed (" + kind + ", " + error.getClass().getSimpleName() +
            (code == 0 ? "" : ", HTTP " + code) + ")" + failureDetails(error));
        if (error instanceof IndexOutOfBoundsException || error instanceof IllegalStateException) {
            StringBuilder frames = new StringBuilder();
            for (StackTraceElement frame : error.getStackTrace()) {
                if (frames.length() >= 1000) break;
                frames.append(' ').append(frame.getClassName()).append('.')
                    .append(frame.getMethodName()).append(':').append(frame.getLineNumber());
            }
            diagnosticEvent("Guide stack revision=" + tuneRevision + frames);
        }
    }

    String guideFailureMessage(Exception error, String kind) {
        String name = "plex".equals(kind) ? "Plex" : "jellyfin".equals(kind) ? "Jellyfin" : "ChannelCast Server";
        if (error instanceof SessionRejected) return "Your ChannelCast Server session expired. Sign in again when you are ready.";
        if (error instanceof android.database.sqlite.SQLiteFullException) return "The TV has insufficient free storage to save replacement schedules.";
        if (error instanceof DirectProvider.Rejected) {
            int code = ((DirectProvider.Rejected)error).status;
            if (code == 401 || code == 403) return name + " rejected access. Check the saved connection in Settings.";
            return name + " returned HTTP " + code + " while reading library metadata.";
        }
        if (error instanceof GatewayRejected) return name + " returned HTTP " + ((GatewayRejected)error).status + ".";
        if (error instanceof java.net.SocketTimeoutException) return name + " took too long to respond.";
        if (error instanceof javax.net.ssl.SSLException) return name + " could not establish a trusted HTTPS connection.";
        if (error instanceof android.database.sqlite.SQLiteException) return "The TV could not read or write its guide database.";
        if (error instanceof org.json.JSONException) return "The guide or library metadata could not be read.";
        if (error instanceof java.io.IOException) return "Could not connect to " + name + ". Check the saved address and network.";
        if (error instanceof IllegalStateException) return error.getMessage();
        return "ChannelCast could not generate the replacement guide. See Diagnostics for the failure stage.";
    }

    void showGuideRefreshFailure(Exception error, String kind, Runnable retry) {
        TvTheme.dialog(this).setTitle("Guide refresh failed")
            .setMessage(guideFailureMessage(error, kind) + "\n\nYou can keep using the last available guide.")
            .setNegativeButton("Continue", null).setPositiveButton("Retry", (popup, which) -> retry.run()).show();
    }
    private void chooseVisibleChannels(JSONObject preferences) {
        DirectGuide connection = direct;
        JSONArray source = orderedChannels(channelDirectory(), preferences, true);
        JSONArray hidden = DirectProvider.array(preferences, "hidden");
        java.util.Set<String> excluded = new java.util.HashSet<>();
        for (int i = 0; i < hidden.length(); i++) excluded.add(hidden.optString(i));
        String[] labels = new String[source.length()];
        boolean[] selected = new boolean[source.length()];
        for (int i = 0; i < labels.length; i++) {
            JSONObject row = source.optJSONObject(i);
            int number = channelNumber(row);
            labels[i] = (number > 0 ? number + "  " : "") + row.optString("name");
            selected[i] = row.optBoolean("enabled", true) && !excluded.contains(row.optString("id"));
        }
        TvSelection.show(this, "Visible channels", labels, selected, "Save visibility", false, checked -> {
                JSONArray values = new JSONArray();
                if (connection != direct) return;
                for (int i = 0; i < checked.length; i++) {
                    JSONObject row = source.optJSONObject(i);
                    String id = row.optString("id");
                    if (!checked[i]) values.put(id);
                    else if (connection != null && !row.optBoolean("enabled", true))
                        connection.configure(id, row.optString("name"), true, row.optBoolean("favourite"), false);
                }
                saveChannelChoice(preferences, "hidden", values);
            }, null);
    }

    private void chooseChannelOrder(JSONObject preferences) {
        JSONArray channels = orderedChannels(channelDirectory(), preferences, false);
        if (channels == null || channels.length() < 2) return;
        java.util.List<JSONObject> draft = new java.util.ArrayList<>();
        for (int i = 0; i < channels.length(); i++) draft.add(channels.optJSONObject(i));
        ChannelOrderDialog.show(this, draft, rows -> {
            JSONArray order = new JSONArray();
            java.util.Set<String> moved = new java.util.HashSet<>();
            for (JSONObject row : rows) moved.add(row.optString("id"));
            JSONArray original = orderedChannels(channelDirectory(), preferences, true);
            int next = 0;
            for (int i = 0; i < original.length(); i++) {
                String id = original.optJSONObject(i).optString("id");
                order.put(moved.contains(id) ? rows.get(next++).optString("id") : id);
            }
            saveChannelChoice(preferences, "order", order);
        });
    }

    private void saveChannelChoice(JSONObject preferences, String field, JSONArray values) {
        try {
            preferences.put(field, values);
            if (field.equals("order")) preferences.put("orderMode", "custom");
        }
        catch (org.json.JSONException error) { throw new IllegalStateException(error); }
        saveChannelPreferences(preferences);
        shareManagedChannelChoice(field, values);
        applyChannelPreferences();
    }

    private void applyChannelPreferences() {
        if (unfilteredRows == null) return;
        guideChannels = visibleChannels(unfilteredRows);
        if (player == null || guideVisible) showChannels();
    }

    private JSONArray visibleChannels(JSONArray source) {
        JSONObject preferences = channelPreferences();
        JSONArray directory = direct == null ? source : direct.directory();
        rememberNewCustomChannels(directory, preferences);
        JSONArray ranking = orderedChannels(directory, preferences, false);
        JSONObject numbers = new JSONObject();
        for (int i = 0; i < ranking.length(); i++) {
            try { numbers.put(ranking.optJSONObject(i).optString("id"), i + 1); }
            catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
        }
        displayedNumbers = numbers;
        return directory == source ? ranking : orderedChannels(source, preferences, false);
    }

    private void rememberNewCustomChannels(JSONArray directory, JSONObject preferences) {
        if (!customChannelOrder(preferences)) return;
        JSONArray order = DirectProvider.array(preferences, "order");
        java.util.Set<String> known = new java.util.HashSet<>();
        for (int i = 0; i < order.length(); i++) known.add(order.optString(i));
        int previous = order.length();
        for (int i = 0; i < directory.length(); i++) {
            JSONObject row = directory.optJSONObject(i);
            if (row != null && known.add(row.optString("id"))) order.put(row.optString("id"));
        }
        if (order.length() != previous || !preferences.has("orderMode")) {
            try { preferences.put("order", order).put("orderMode", "custom"); }
            catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
            saveChannelPreferences(preferences);
        }
    }

    private JSONArray orderedChannels(JSONArray source, JSONObject preferences, boolean includeHidden) {
        java.util.Set<String> hidden = new java.util.HashSet<>();
        JSONArray exclusions = DirectProvider.array(preferences, "hidden");
        for (int i = 0; i < exclusions.length(); i++) hidden.add(exclusions.optString(i));
        java.util.Map<String,JSONObject> usable = new java.util.LinkedHashMap<>();
        for (int i = 0; i < source.length(); i++) {
            JSONObject row = source.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id");
            if (includeHidden || row.optBoolean("enabled", true) && !hidden.contains(id)) usable.put(id, row);
        }
        JSONArray result = new JSONArray();
        boolean custom = customChannelOrder(preferences);
        JSONArray order = custom ? DirectProvider.array(preferences, "order") : new JSONArray();
        for (int i = 0; i < order.length(); i++) {
            JSONObject row = usable.remove(order.optString(i));
            if (row != null) result.put(row);
        }
        java.util.List<JSONObject> remaining = new java.util.ArrayList<>(usable.values());
        if (!custom) java.util.Collections.sort(remaining, (left, right) -> {
            int name = ChannelOrdering.compareNames(left.optString("name"), right.optString("name"));
            return name != 0 ? name : left.optString("id").compareTo(right.optString("id"));
        });
        for (JSONObject row : remaining) result.put(row);
        return result;
    }

    private int channelNumber(JSONObject row) { return studioStationNumber(row.optString("id")); }

    private static int indexOfChannel(JSONArray rows, String id) {
        if (rows != null) for (int i = 0; i < rows.length(); i++)
            if (rows.optJSONObject(i).optString("id").equals(id)) return i;
        return -1;
    }

    private void openMiniGuide() {
        if (player == null || guideVisible) return;
        long measure = android.os.SystemClock.elapsedRealtime();
        closeMiniGuide();
        playerView.hideController();
        miniGuide = new LinearLayout(this);
        miniGuide.setOrientation(LinearLayout.HORIZONTAL);
        miniGuide.setPadding(dp(18), dp(12), dp(18), dp(12));
        GradientDrawable panel = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{TvTheme.tint(TvTheme.surface(), 0xe9), TvTheme.tint(TvTheme.background(), 0xf8)});
        panel.setCornerRadius(dp(TvTheme.ART_RADIUS));
        miniGuide.setBackground(panel);
        LinearLayout header = new LinearLayout(this);
        miniLogo = new ImageView(this);
        miniLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        miniLogo.setBackground(rounded(TvTheme.surface(), TvTheme.selection()));
        miniGuide.addView(miniLogo, dp(66), dp(98));
        LinearLayout information = new LinearLayout(this);
        information.setOrientation(LinearLayout.VERTICAL);
        information.setPadding(dp(12), 0, 0, 0);
        miniGuide.addView(information, new LinearLayout.LayoutParams(0, -2, 1));
        miniChannel = guideLabel("", TvTheme.CHANNEL, TvTheme.accent());
        header.addView(miniChannel, new LinearLayout.LayoutParams(0, dp(25), 1));
        information.addView(header);
        miniNow = guideLabel("", TvTheme.EPISODE, TvTheme.primary());
        miniNow.setTypeface(TvTheme.MEDIUM);
        miniNext = guideLabel("", TvTheme.META, TvTheme.secondary());
        information.addView(miniNow, -1, dp(24));
        miniSummary = guideLabel("", TvTheme.META, TvTheme.secondary());
        miniSummary.setPadding(dp(9), dp(5), dp(8), 0);
        miniSummary.setLineSpacing(dp(2), 1f);
        miniSummary.setSingleLine(false);
        miniSummary.setMaxLines(2);
        miniSummary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        information.addView(miniSummary, -1, -2);
        miniProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        miniProgress.setMax(100);
        miniProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(TvTheme.accent()));
        information.addView(miniProgress, -1, dp(5));
        information.addView(miniNext, -1, dp(22));
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        bounds.setMargins(dp(TvTheme.SAFE_HORIZONTAL), 0, dp(TvTheme.SAFE_HORIZONTAL), dp(TvTheme.SAFE_VERTICAL));
        playbackRoot.addView(miniGuide, bounds);
        long now = scheduleNow(), from = now - now % SLOT;
        JSONArray cached = guideWindows.get(from);
        miniRows = cached == null ? guideChannels : visibleChannels(cached);
        if (miniRows == null || miniRows.length() == 0) {
            if (direct != null) miniRows = visibleChannels(direct.directory());
            if (miniRows == null || miniRows.length() == 0) {
                miniRows = new JSONArray();
                if (playerChannel != null && !playerChannel.isEmpty()) {
                    java.util.Map<String, String> tuned = new java.util.HashMap<>();
                    tuned.put("id", playerChannel);
                    tuned.put("name", channelName);
                    miniRows.put(new JSONObject(tuned));
                    if (direct == null) loadMiniChannels(from);
                }
            }
        }
        miniIndex = Math.max(0, indexOfChannel(miniRows, playerChannel));
        tickMini.run();
        refreshMiniTimeout();
        logGuidePlayback("mini_open");
        if (BuildConfig.DEBUG) android.util.Log.d("JellyCastPlayback", "mini_open_ms=" +
            (android.os.SystemClock.elapsedRealtime() - measure) + " revision=" + tuneRevision);
    }

    private void loadMiniChannels(long from) {
        long revision = miniRevision;
        String auth = token;
        guideNetwork.execute(() -> {
            try {
                JSONArray rows = loadGuideWindow(from, auth);
                runOnUiThread(() -> {
                    if (revision != miniRevision || miniGuide == null) return;
                    JSONArray channels = visibleChannels(rows);
                    if (channels.length() == 0) return;
                    guideWindows.put(from, rows);
                    miniRows = channels;
                    miniIndex = Math.max(0, indexOfChannel(miniRows, playerChannel));
                    renderMiniGuide();
                });
            } catch (Exception ignored) { }
        });
    }

    private void fetchMiniSchedule(String id, long now) {
        if (id.equals(miniLookupChannel)) return;
        miniLookupChannel = id;
        long revision = miniRevision;
        String auth = token;
        guideNetwork.execute(() -> {
            try {
                JSONArray entries = (JSONArray)request("GET", "/channels/" + id + "/guide?from=" +
                    now + "&to=" + (now + 3 * 60 * 60 * 1000), null, auth);
                runOnUiThread(() -> {
                    if (revision != miniRevision || miniGuide == null) return;
                    miniSchedule.put(id, entries);
                    renderMiniGuide();
                });
            } catch (Exception ignored) { }
        });
    }

    private String miniProgramme(String prefix, JSONObject entry) {
        if (entry == null) return prefix + "  ·  Schedule unavailable";
        String episode = isEpisode(entry) ?
            "  ·  S" + entry.optInt("season") + " E" + entry.optInt("episode") : "";
        String episodeTitle = isEpisode(entry) ? entry.optString("episodeTitle") : "";
        String title = guideTitle(entry);
        if (!episodeTitle.isEmpty() && !title.contains(episodeTitle)) episode += "  ·  " + episodeTitle;
        if (!isEpisode(entry) && entry.optInt("year") > 0) episode = "  ·  " + entry.optInt("year");
        return prefix + "  ·  " + title + episode + "  ·  " + timeRange(entry);
    }

    private String metadataKey(JSONObject entry) {
        return entry.optString("itemId", entry.optString("id"));
    }

    private JSONObject cachedGuideText(JSONObject entry) {
        JSONObject cached = guideDetails.get(metadataKey(entry));
        return cached == null ? miniDetails.get(metadataKey(entry)) : cached;
    }

    private String guideTitle(JSONObject entry) {
        String series = entry.optString("seriesTitle");
        if (series.isEmpty()) {
            JSONObject cached = cachedGuideText(entry);
            if (cached != null) series = cached.optString("series");
        }
        String title = entry.optString("title");
        if (series.isEmpty() && entry.has("showId") && title.contains(" - "))
            series = title.substring(0, title.indexOf(" - "));
        return series.isEmpty() ? title : series;
    }

    private void loadMiniText(JSONObject entry) {
        if (entry == null || !entry.optString("summary").isEmpty() || cachedGuideText(entry) != null) return;
        String id = entry.optString("id");
        String item = metadataKey(entry);
        Long retryAt = miniMetadataRetry.get(item);
        if (retryAt != null && retryAt > android.os.SystemClock.elapsedRealtime()) return;
        if (!id.matches("[a-f0-9-]{36}/[0-9]+/[0-9]+") || miniMetadataPending.contains(item)) return;
        if (miniMetadataLookup != null) progress.removeCallbacks(miniMetadataLookup);
        long revision = miniRevision;
        int index = miniIndex;
        String auth = token;
        boolean managed = direct == null;
        int separator = id.indexOf('/');
        String route = "/channels/" + id.substring(0, separator) + "/programmes" + id.substring(separator) + "/details";
        miniMetadataLookup = () -> {
            if (miniGuide == null || revision != miniRevision || index != miniIndex ||
                    cachedGuideText(entry) != null || !miniMetadataPending.add(item)) return;
            detailsNetwork.execute(() -> {
                JSONObject result = null;
                try {
                    if (revision == miniRevision)
                        result = (JSONObject)request("GET", route + (managed ? "?text=1" : ""), null, auth);
                }
                catch (Exception ignored) { }
                JSONObject details = result;
                runOnUiThread(() -> {
                    miniMetadataPending.remove(item);
                    if (revision != miniRevision || miniGuide == null) return;
                    if (details == null) {
                        miniMetadataRetry.put(item, android.os.SystemClock.elapsedRealtime() + 30000);
                        return;
                    }
                    miniDetails.put(item, details);
                    if (index == miniIndex) renderMiniGuide();
                });
            });
        };
        progress.postDelayed(miniMetadataLookup, 350);
    }

    private void renderMiniGuide() {
        JSONObject row = miniRows == null ? null : miniRows.optJSONObject(miniIndex);
        long now = scheduleNow();
        JSONObject current = null, next = null;
        if (row != null) {
            String id = row.optString("id");
            JSONArray programmes = miniSchedule.get(id);
            if (programmes == null || programmes.length() == 0 ||
                programmes.optJSONObject(programmes.length() - 1).optLong("endsAt") <= now)
                programmes = guideProgrammesFresh ? DirectProvider.array(row,"programmes") : new JSONArray();
            for (int i = 0; i < programmes.length(); i++) {
                JSONObject item = programmes.optJSONObject(i);
                if (item.optLong("startsAt") <= now && now < item.optLong("endsAt")) current = item;
                else if (item.optLong("startsAt") > now) { next = item; break; }
            }
            if (current == null && playingLive && id.equals(playerChannel) && playingProgramme != null &&
                playingProgramme.optLong("startsAt") <= now && now < playingProgramme.optLong("endsAt")) {
                current = playingProgramme;
            }
            if (current == null || next == null) fetchMiniSchedule(id, now);
        }
        String name = row == null ? channelName : row.optString("name");
        String id = row == null ? playerChannel : row.optString("id");
        String number = row == null ? "" : channelNumber(row) + "  ·  ";
        if (channelDigits.length() == 0) miniChannel.setText(number + name +
            (java.util.Objects.equals(playerChannel,id) ? "  ·  Watching" : "  ·  OK to tune")
            + "  ·  " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(now)));
        miniNow.setText(miniProgramme("Now playing",current));
        browsedMiniProgramme = current;
        String summary = current == null ? "" : current.optString("summary");
        if (summary.isEmpty() && current != null) {
            JSONObject cached = cachedGuideText(current);
            if (cached != null) summary = cached.optString("summary");
        }
        if (summary.isEmpty()) loadMiniText(current);
        showText(miniSummary, summary);
        miniNext.setText(miniProgramme("Next",next));
        miniProgress.setProgress(current == null ? 0 : (int)(100 * (now - current.optLong("startsAt")) /
            Math.max(1,current.optLong("endsAt") - current.optLong("startsAt"))));
        renderMiniArtwork(current);
    }

    private void renderMiniArtwork(JSONObject programme) {
        String occurrence = programme == null ? "" : programme.optString("id");
        if (occurrence.equals(miniLogo.getTag())) return;
        miniLogo.setTag(occurrence);
        miniLogo.setImageDrawable(null);
        if (miniArtLookup != null) progress.removeCallbacks(miniArtLookup);
        long revision = ++miniArtRevision;
        if (occurrence.isEmpty()) return;
        boolean television = televisionProgramme(programme);
        String item = programme.optString("itemId");
        String series = programme.optString("seriesId");
        String key = television && !series.isEmpty() ? "series:" + series : "poster:" + metadataKey(programme);
        Bitmap cached = miniArtwork.get(key);
        if (cached != null) { miniLogo.setImageBitmap(cached); return; }
        DirectGuide source = direct;
        String auth = token;
        miniArtLookup = () -> artworkNetwork.execute(() -> {
            if (revision != miniArtRevision) return;
            Bitmap bitmap = null;
            String cacheKey = key;
            try {
                if (source != null) {
                    if (!television) bitmap = source.provider.stationPoster(item, 100, 150);
                    else {
                        if (!series.isEmpty()) bitmap = source.provider.seriesPoster(series);
                        if (bitmap == null && revision == miniArtRevision) {
                            DirectProvider.PosterParents parent = source.provider.posterParents(item);
                            if (!parent.series.equals(series)) bitmap = source.provider.seriesPoster(parent.series);
                            if (bitmap == null && !parent.season.isEmpty()) {
                                cacheKey = "season:" + parent.season;
                                bitmap = miniArtwork.get(cacheKey);
                                if (bitmap == null) bitmap = source.provider.stationPoster(parent.season, 100, 150);
                            }
                        }
                    }
                } else if (!television && occurrence.matches("[a-f0-9-]{36}/[0-9]+/[0-9]+")) {
                    int slash = occurrence.indexOf('/');
                    JSONObject details = (JSONObject)request("GET", "/channels/" + occurrence.substring(0, slash) +
                        "/programmes" + occurrence.substring(slash) + "/details", null, auth);
                    bitmap = decodeArtwork(details.optString("artwork"), 160);
                }
            } catch (Exception unavailable) { }
            Bitmap result = bitmap;
            String resolvedKey = cacheKey;
            runOnUiThread(() -> {
                if (revision != miniArtRevision || miniLogo == null || result == null) return;
                miniArtwork.put(resolvedKey, result);
                miniLogo.setImageBitmap(result);
            });
        });
        progress.postDelayed(miniArtLookup, 250);
    }

    private void refreshMiniTimeout() {
        progress.removeCallbacks(hideMini);
        progress.postDelayed(hideMini,8000);
    }

    private void closeMiniGuide() {
        ++miniRevision;
        ++miniArtRevision;
        if (miniArtLookup != null) progress.removeCallbacks(miniArtLookup);
        if (miniMetadataLookup != null) progress.removeCallbacks(miniMetadataLookup);
        progress.removeCallbacks(hideMini);
        progress.removeCallbacks(tickMini);
        if (miniGuide == null) return;
        logGuidePlayback("mini_close");
        if (playbackRoot != null) playbackRoot.removeView(miniGuide);
        miniGuide = null;
        miniLogo = null;
        miniChannel = null;
        miniRows = null;
        miniLookupChannel = null;
        browsedMiniProgramme = null;
    }

    private void tuneChannel(JSONObject row) {
        if (row == null || player == null) return;
        String id = row.optString("id");
        closeMiniGuide();
        if (id.equals(playerChannel)) return;
        if (mediaBrowserReturn != null) {
            mediaBrowserReturn = null;
            back = () -> { endPlayback(); showChannels(); };
        }
        queuedSeries = null;
        if (guideVisible) returnToVideo();
        channelId = id;
        channelName = row.optString("name");
        focusedProgramme = null;
        followLive(scheduleNow(),true);
    }

    private void confirmChannelNumber() {
        progress.removeCallbacks(numericTune);
        if (channelDigits.length() == 0) return;
        int number = Integer.parseInt(channelDigits.toString());
        channelDigits.setLength(0);
        if (guideChannels != null) for (int i = 0; i < guideChannels.length(); i++) {
            JSONObject row = guideChannels.optJSONObject(i);
            if (channelNumber(row) != number) continue;
            if (guideVisible || player == null && guideScroll != null && guideScroll.isShown()) {
                guidePageChannel = row.optString("id");
                focusedProgramme = null;
                pageDirection = 1;
                showGrid(gridStart);
            } else tuneChannel(row);
            return;
        }
        android.widget.Toast.makeText(this, "Channel " + number + " is unavailable.", android.widget.Toast.LENGTH_SHORT).show();
    }

    private void changeChannel(int direction) {
        if (guideChannels == null || guideChannels.length() == 0 || player == null) return;
        for (int index = 0; index < guideChannels.length(); index++) {
            if (!guideChannels.optJSONObject(index).optString("id").equals(channelId)) continue;
            JSONObject channel = guideChannels.optJSONObject(Math.floorMod(index + direction, guideChannels.length()));
            tuneChannel(channel);
            return;
        }
        tuneChannel(guideChannels.optJSONObject(direction > 0 ? 0 : guideChannels.length() - 1));
    }

    private final android.util.SparseBooleanArray remappedRemoteKeys = new android.util.SparseBooleanArray();

    private boolean handleRemoteOverride(KeyEvent event) {
        int key = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_UP) {
            boolean handled = remappedRemoteKeys.get(key);
            remappedRemoteKeys.delete(key);
            return handled;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (event.getRepeatCount() != 0) return remappedRemoteKeys.get(key);
        remappedRemoteKeys.delete(key);
        if (player == null || playerView == null || guideVisible) return false;
        boolean navigation = miniGuide != null || playerView.isControllerFullyVisible() ||
            channelDigits.length() != 0 || pendingSeek != C.TIME_UNSET;
        RemoteControls.Action action = RemoteControls.override(getPreferences(MODE_PRIVATE), key, navigation);
        if (action == RemoteControls.Action.DEFAULT) return false;
        remappedRemoteKeys.put(key, true);
        switch (action) {
            case CONTROLS -> {
                closeMiniGuide();
                playerView.showController();
                View playPause = playerView.findViewById(androidx.media3.ui.R.id.exo_play_pause);
                if (playPause != null) playPause.requestFocus();
            }
            case GUIDE -> { finishSeek(false); showChannels(); }
            case MINI_GUIDE -> { if (miniGuide == null) openMiniGuide(); else closeMiniGuide(); }
            case TOGGLE_PLAY -> { if (player.getPlayWhenReady()) player.pause(); else player.play(); }
            case PLAY -> player.play();
            case PAUSE -> player.pause();
            case REWIND -> seekRelative(-30000);
            case FORWARD -> seekRelative(30000);
            case PREVIOUS -> adjacentProgramme(false);
            case NEXT -> adjacentProgramme(true);
            case CHANNEL_UP -> changeChannel(1);
            case CHANNEL_DOWN -> changeChannel(-1);
            case LAST_CHANNEL -> {
                int previous = indexOfChannel(guideChannels, previousChannel);
                if (previous >= 0) tuneChannel(guideChannels.optJSONObject(previous));
            }
            case LIVE -> { if (returnToLive != null && !switching) returnToLive.run(); }
            case OPTIONS -> playbackOptions();
            case AUDIO -> { closeMiniGuide(); playerView.showController(); chooseAudio(playerView); }
            case CAPTIONS -> { closeMiniGuide(); playerView.showController(); chooseTracks(playerView, C.TRACK_TYPE_TEXT); }
            case STOP -> { if (mediaBrowserReturn != null) finishBrowserPlayback(); else { endPlayback(); showChannels(); } }
            case NONE, DEFAULT -> { }
        }
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (handleRemoteOverride(event)) return true;
        int key = event.getKeyCode();
        boolean pressed = event.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = pressed && event.getRepeatCount() == 0;
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER;
        if (key != KeyEvent.KEYCODE_UNKNOWN && key == revealControlsKey) {
            if (event.getAction() == KeyEvent.ACTION_UP) revealControlsKey = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if ((player != null || guideScroll != null && guideScroll.isShown()) &&
            key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9) {
            if (first) {
                if (channelDigits.length() >= 4) channelDigits.setLength(0);
                channelDigits.append(key - KeyEvent.KEYCODE_0);
                progress.removeCallbacks(numericTune);
                progress.postDelayed(numericTune,1000);
                if (miniChannel != null) miniChannel.setText(channelDigits.toString());
                else android.widget.Toast.makeText(this,channelDigits.toString(),android.widget.Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        if (ok && channelDigits.length() != 0) {
            if (first) { revealControlsKey = key; confirmChannelNumber(); }
            return true;
        }
        if (player != null && key == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (first) { endPlayback(); showChannels(); }
            return true;
        }
        if (player != null && (key == KeyEvent.KEYCODE_MEDIA_PLAY || key == KeyEvent.KEYCODE_MEDIA_PAUSE ||
            key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key == KeyEvent.KEYCODE_MEDIA_REWIND ||
            key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || key == KeyEvent.KEYCODE_MEDIA_PREVIOUS ||
            key == KeyEvent.KEYCODE_MEDIA_NEXT || key == KeyEvent.KEYCODE_LAST_CHANNEL)) {
            if (first) switch (key) {
                case KeyEvent.KEYCODE_MEDIA_PLAY: player.play(); break;
                case KeyEvent.KEYCODE_MEDIA_PAUSE: player.pause(); break;
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: if (player.getPlayWhenReady()) player.pause(); else player.play(); break;
                case KeyEvent.KEYCODE_MEDIA_REWIND: seekRelative(-30000); break;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: seekRelative(30000); break;
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS: adjacentProgramme(false); break;
                case KeyEvent.KEYCODE_MEDIA_NEXT: adjacentProgramme(true); break;
                case KeyEvent.KEYCODE_LAST_CHANNEL:
                    int previous = indexOfChannel(guideChannels,previousChannel);
                    if (previous >= 0) tuneChannel(guideChannels.optJSONObject(previous));
                    break;
            }
            return true;
        }
        if (player != null && (key == KeyEvent.KEYCODE_INFO || key == KeyEvent.KEYCODE_MENU ||
            key == KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK || key == KeyEvent.KEYCODE_CAPTIONS)) {
            if (first) {
                if (key == KeyEvent.KEYCODE_INFO) {
                    if (guideVisible) showHighlightedInformation();
                    else if (miniGuide != null) closeMiniGuide();
                    else openMiniGuide();
                } else if (key == KeyEvent.KEYCODE_MENU) {
                    if (miniGuide != null) {
                        JSONObject entry = browsedMiniProgramme;
                        if (entry != null && direct != null && !entry.optString("seriesId").isEmpty()) showEpisodeOptions(entry, true);
                        else playbackOptions();
                    } else if (guideVisible) showGuideProgrammeOptions(); else playbackOptions();
                } else if (key == KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK && !guideVisible) {
                    closeMiniGuide();
                    playerView.showController();
                    chooseAudio(playerView);
                } else if (key == KeyEvent.KEYCODE_CAPTIONS && !guideVisible) {
                    closeMiniGuide();
                    playerView.showController();
                    chooseTracks(playerView, C.TRACK_TYPE_TEXT);
                }
            }
            return true;
        }
        if (player != null && !guideVisible && (key == KeyEvent.KEYCODE_DPAD_UP ||
            key == KeyEvent.KEYCODE_DPAD_DOWN || ok)) {
            if (miniGuide != null) {
                if (pressed) {
                    refreshMiniTimeout();
                    if (ok) {
                        if (first) {
                            revealControlsKey = key;
                            tuneChannel(miniRows == null ? null : miniRows.optJSONObject(miniIndex));
                        }
                    } else if (miniRows != null && miniRows.length() > 0) {
                        int step = (event.getRepeatCount() > 8 ? 3 : 1) * (key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                        miniIndex = Math.floorMod(miniIndex + step,miniRows.length());
                        renderMiniGuide();
                    }
                }
                return true;
            }
            if (!playerView.isControllerFullyVisible()) {
                if (first) {
                    revealControlsKey = key;
                    if (key == KeyEvent.KEYCODE_DPAD_UP) showChannels();
                    else if (key == KeyEvent.KEYCODE_DPAD_DOWN) openMiniGuide();
                    else {
                        playerView.showController();
                        View playPause = playerView.findViewById(androidx.media3.ui.R.id.exo_play_pause);
                        if (playPause != null) playPause.requestFocus();
                    }
                }
                return true;
            }
        }
        if (pressed && player != null && !guideVisible && playerView.isControllerFullyVisible() &&
            (ok || key >= KeyEvent.KEYCODE_DPAD_UP && key <= KeyEvent.KEYCODE_DPAD_RIGHT))
            keepPlayerOptionsOpen();
        if (key == KeyEvent.KEYCODE_BACK && player != null) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
            return true;
        }
        if (player != null && !guideVisible && !switching &&
            (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            View seekBar = playerView.findViewById(androidx.media3.ui.R.id.exo_progress);
            if (pendingSeek != C.TIME_UNSET || (!playerView.isControllerFullyVisible() &&
                player.isCurrentMediaItemSeekable() && player.getDuration() > 0)) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (pendingSeek == C.TIME_UNSET) {
                        pendingSeek = player.getCurrentPosition();
                        seekLabel = playerTime.getText();
                        progress.removeCallbacks(hidePlayerOptions);
                    }
                    long held = event.getEventTime() - event.getDownTime();
                    long step = held < 2000 ? 30000 : held < 4000 ? 60000 : held < 6000 ? 120000 : 300000;
                    long target = pendingSeek + (key == KeyEvent.KEYCODE_DPAD_RIGHT ? step : -step);
                    pendingSeek = Math.max(0, Math.min(player.getDuration() - 1, target));
                    String time = android.text.format.DateUtils.formatElapsedTime(pendingSeek / 1000);
                    playerTime.setText("Seek to " + time);
                    if (miniGuide != null) refreshMiniTimeout();
                    if (miniGuide == null && playerView.isControllerFullyVisible()) playerView.showController();
                } else if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    finishSeek(true);
                } else finishSeek(false);
                return true;
            }
        }
        if (player != null && (key == KeyEvent.KEYCODE_GUIDE || key == KeyEvent.KEYCODE_L)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (key == KeyEvent.KEYCODE_GUIDE) {
                    finishSeek(false);
                    if (guideVisible) returnToVideo();
                    else showChannels();
                } else if (!guideVisible && returnToLive != null && !switching) returnToLive.run();
            }
            return true;
        }
        if ((player != null || guideScroll != null && guideScroll.isShown()) &&
            (key == KeyEvent.KEYCODE_CHANNEL_UP || key == KeyEvent.KEYCODE_CHANNEL_DOWN ||
            key == KeyEvent.KEYCODE_PAGE_UP || key == KeyEvent.KEYCODE_PAGE_DOWN)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (player != null && !guideVisible) changeChannel(key == KeyEvent.KEYCODE_CHANNEL_UP || key == KeyEvent.KEYCODE_PAGE_UP ? 1 : -1);
                else if (guideScroll != null) guideScroll.pageScroll(
                    key == KeyEvent.KEYCODE_CHANNEL_UP || key == KeyEvent.KEYCODE_PAGE_UP ? View.FOCUS_UP : View.FOCUS_DOWN);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void finishSeek(boolean commit) {
        if (pendingSeek == C.TIME_UNSET) return;
        long target = pendingSeek;
        pendingSeek = C.TIME_UNSET;
        playerTime.setText(seekLabel);
        keepPlayerOptionsOpen();
        if (commit) seekToWithFeedback(target);
    }

    private void seekRelative(long offset) {
        if (switching || !player.isCurrentMediaItemSeekable() || player.getDuration() <= 0) return;
        long origin = seekDistance != 0 && Math.abs(player.getCurrentPosition() - feedbackTarget) <= 1500 ?
            feedbackTarget : player.getCurrentPosition();
        seekToWithFeedback(Math.max(0, Math.min(player.getDuration() - 1, origin + offset)));
    }

    private long seekDistance;
    private long feedbackTarget;
    private final Runnable dismissSeekFeedback = () -> {
        TextView badge = seekPreview;
        seekDistance = 0;
        if (badge == null) return;
        badge.animate().alpha(0f).setDuration(180).withEndAction(() -> {
            if (seekPreview == badge) clearSeekFeedback();
        }).start();
    };

    private void clearSeekFeedback() {
        progress.removeCallbacks(dismissSeekFeedback);
        seekDistance = 0;
        if (seekPreview != null) {
            seekPreview.animate().cancel();
            if (seekPreview.getParent() instanceof ViewGroup)
                ((ViewGroup)seekPreview.getParent()).removeView(seekPreview);
            seekPreview = null;
        }
    }

    private void seekToWithFeedback(long target) {
        long origin = seekDistance != 0 && Math.abs(player.getCurrentPosition() - feedbackTarget) <= 1500 ?
            feedbackTarget : player.getCurrentPosition();
        player.seekTo(target);
        long delta = target - origin;
        if (delta == 0 || guideVisible || playbackRoot == null) return;
        if (seekDistance != 0 && (delta > 0) != (seekDistance > 0)) seekDistance = 0;
        seekDistance += delta;
        feedbackTarget = target;
        progress.removeCallbacks(dismissSeekFeedback);
        if (seekPreview == null) {
            seekPreview = guideLabel("", TvTheme.CHANNEL, TvTheme.primary());
            seekPreview.setGravity(Gravity.CENTER);
            seekPreview.setAlpha(0);
            seekPreview.setBackground(rounded(TvTheme.overlay(), 0));
            FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(dp(100), dp(38),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            bounds.topMargin = dp(22);
            playbackRoot.addView(seekPreview, bounds);
        }
        seekPreview.animate().cancel();
        long seconds = Math.round(Math.abs(seekDistance) / 1000d);
        seekPreview.setText((seekDistance < 0 ? "«  −" : "»  +") + seconds + "s");
        seekPreview.setContentDescription("Skipped " + (seekDistance < 0 ? "back " : "forward ") + seconds + " seconds");
        seekPreview.animate().alpha(1f).setDuration(120).start();
        progress.postDelayed(dismissSeekFeedback, 1820);
    }

    private void adjacentProgramme(boolean forward) {
        if (switching || playingProgramme == null || mediaBrowserReturn != null) return;
        long at = forward ? playingProgramme.optLong("endsAt") : playingProgramme.optLong("startsAt") - 1;
        long revision = tuneRevision;
        String channel = playerChannel;
        String auth = token;
        tuneLookup.execute(() -> {
            try {
                JSONObject entry = lookupProgramme(channel, at, auth);
                runOnUiThread(() -> {
                    if (revision != tuneRevision || player == null) return;
                    if (entry == null) {
                        android.widget.Toast.makeText(this, "No adjacent programme is scheduled.", android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (guideVisible) returnToVideo();
                    closeMiniGuide();
                    switchProgramme(entry, false, false, 0, "skip", android.os.SystemClock.elapsedRealtime());
                });
            } catch (Exception ignored) {
                runOnUiThread(() -> {
                    if (revision == tuneRevision) android.widget.Toast.makeText(this,
                        "Could not load the adjacent programme.", android.widget.Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void showHighlightedInformation() {
        if (guideChannels == null) return;
        for (int row = 0; row < guideChannels.length(); row++) {
            JSONArray entries = DirectProvider.array(guideChannels.optJSONObject(row), "programmes");
            for (int index = 0; index < entries.length(); index++) {
                JSONObject entry = entries.optJSONObject(index);
                if (java.util.Objects.equals(focusedProgramme, entry.optString("id"))) {
                    JSONObject cached = cachedGuideText(entry);
                    showProgrammeInformation(guideTitle(entry), entry, cached == null ? entry.optString("summary") :
                        cached.optString("summary", entry.optString("summary")));
                    return;
                }
            }
        }
    }

    private void showGuideProgrammeOptions() {
        if (direct != null && guideChannels != null) for (int i = 0; i < guideChannels.length(); i++) {
            JSONArray entries = DirectProvider.array(guideChannels.optJSONObject(i), "programmes");
            for (int j = 0; j < entries.length(); j++) {
                JSONObject entry = entries.optJSONObject(j);
                if (entry.optString("id").equals(focusedProgramme) && !entry.optString("seriesId").isEmpty()) {
                    showEpisodeOptions(entry, false);
                    return;
                }
            }
        }
        showHighlightedInformation();
    }

    private void showEpisodeOptions(JSONObject entry, boolean fromMini) {
        boolean playingSeries = player != null && playingProgramme != null &&
            entry.optString("seriesId").equals(playingProgramme.optString("seriesId"));
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        java.util.ArrayList<Runnable> actions = new java.util.ArrayList<>();
        labels.add("View Show");
        actions.add(() -> viewShow(entry, fromMini));
        if (playingSeries) {
            boolean queued = entry.optString("seriesId").equals(queuedSeries);
            labels.add(queued ? "Cancel episode queue" : "Queue Next Episode");
            actions.add(() -> {
                queuedSeries = queued ? null : entry.optString("seriesId");
                android.widget.Toast.makeText(this, queued ? "Episode queue cancelled." : "Episode queue enabled for " + guideTitle(entry),
                    android.widget.Toast.LENGTH_SHORT).show();
            });
        }
        settingsMenu(guideTitle(entry), labels.toArray(new String[0]), actions, null);
    }

    private void viewShow(JSONObject entry, boolean fromMini) {
        DirectGuide connection = direct;
        long generation = viewGeneration;
        closeMiniGuide();
        String show = guideTitle(entry);
        tuneLookup.execute(() -> {
            try {
                java.util.List<JSONObject> episodes = connection.seriesEpisodes(entry.optString("seriesId"));
                runOnUiThread(() -> {
                    if (connection != direct || generation != viewGeneration || isFinishing()) return;
                    java.util.Map<Integer, java.util.List<JSONObject>> seasons = new java.util.LinkedHashMap<>();
                    for (JSONObject episode : episodes) {
                        int number = episode.optInt("season");
                        java.util.List<JSONObject> season = seasons.get(number);
                        if (season == null) {
                            season = new java.util.ArrayList<>();
                            seasons.put(number, season);
                        }
                        season.add(episode);
                    }
                    if (seasons.isEmpty()) { android.widget.Toast.makeText(this, "No available episodes.", android.widget.Toast.LENGTH_SHORT).show(); return; }
                    String[] labels = new String[seasons.size()];
                    java.util.List<Runnable> actions = new java.util.ArrayList<>();
                    int index = 0;
                    for (java.util.Map.Entry<Integer, java.util.List<JSONObject>> season : seasons.entrySet()) {
                        int number = season.getKey();
                        String label = number == 0 ? "Specials" : "Season " + number;
                        labels[index++] = label;
                        actions.add(() -> browseSeason(show, label, season.getValue(), entry, () -> viewShow(entry, fromMini)));
                    }
                    settingsMenu(show, labels, actions, fromMini ? this::openMiniGuide : null);
                });
            } catch (Exception ignored) { }
        });
    }

    private void browseSeason(String show, String season, java.util.List<JSONObject> episodes, JSONObject station, Runnable previous) {
        String[] labels = new String[episodes.size()];
        java.util.List<Runnable> actions = new java.util.ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            JSONObject entry = episodes.get(i);
            labels[i] = entry.optInt("episode") + "  ·  " + entry.optString("title");
            actions.add(() -> TvTheme.dialog(this).setTitle(entry.optString("title"))
                .setMessage((entry.optLong("durationMs") / 60000) + " min\n" + entry.optString("summary"))
                .setNegativeButton("Back", (dialog, back) -> browseSeason(show, season, episodes, station, previous))
                .setPositiveButton("Play from start", (dialog, play) -> playLocalEpisode(entry, station)).show());
        }
        settingsMenu(show + "  ·  " + season, labels, actions, previous);
    }

    private void playLocalEpisode(JSONObject entry, JSONObject station) {
        String stationId = station.optString("id").split("/")[0];
        int index = indexOfChannel(guideChannels, stationId);
        if (index >= 0) {
            channelId = stationId;
            channelName = guideChannels.optJSONObject(index).optString("name");
        }
        queuedSeries = null;
        if (player == null) requestPlayback(entry, false, false, 0);
        else {
            if (guideVisible) returnToVideo();
            switchProgramme(entry, false, false, 0, "episode", android.os.SystemClock.elapsedRealtime());
        }
    }

    private void advanceEpisodeQueue(JSONObject programme, long revision) {
        DirectGuide connection = direct;
        String series = queuedSeries;
        tuneLookup.execute(() -> {
            JSONObject next = null;
            try { if (connection != null) next = connection.nextEpisode(programme); }
            catch (Exception ignored) { }
            JSONObject episode = next;
            runOnUiThread(() -> {
                if (revision != tuneRevision || player == null || !java.util.Objects.equals(series, queuedSeries)) return;
                if (episode == null) { queuedSeries = null; followLive(scheduleNow(), true); }
                else switchProgramme(episode, false, false, 0, "episode_queue", android.os.SystemClock.elapsedRealtime());
            });
        });
    }

    private void showProgrammeInformation(JSONObject entry) {
        if (entry == null) return;
        showProgrammeInformation(entry.optString("title"), entry, entry.optString("summary"));
    }

    private void showProgrammeInformation(String title, JSONObject entry, String summary) {
        TvTheme.dialog(this).setTitle(title)
            .setMessage(timeRange(entry) + (summary.isEmpty() ? "" : "\n\n" + summary))
            .setPositiveButton("Close", null).show();
    }

    private void playbackOptions() {
        closeMiniGuide();
        String[] choices = {"Programme information", "Audio tracks", "Subtitles", "Video scaling",
            "Channel management", "Go live", "Playback quality"};
        TvTheme.dialog(this).setTitle("Playback options").setItems(choices, (dialog, choice) -> {
            if (player == null) return;
            switch (choice) {
                case 0: showProgrammeInformation(playingProgramme); break;
                case 1: chooseAudio(playerView); break;
                case 2: chooseTracks(playerView, C.TRACK_TYPE_TEXT); break;
                case 3:
                    TvTheme.dialog(this).setTitle("Video scaling")
                        .setItems(new String[]{"Fit", "Zoom"}, (scaling, index) -> {
                            getPreferences(MODE_PRIVATE).edit().putBoolean("zoomVideo", index == 1).apply();
                            if (playerView != null) applyVideoScaling();
                        }).show();
                    break;
                case 4: channelManagement(); break;
                case 5: if (returnToLive != null && !switching) returnToLive.run(); break;
                case 6: qualityOptions(); break;
            }
        }).show();
    }

    private boolean unsupportedOnDevice(int code) {
        return code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
            || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
            || code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
            || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED;
    }

    private void prepareSwitch() {
        clearSeekFeedback();
        if (switching) return;
        finishSeek(false);
        switching = true;
        if (playbackTrackDialog != null) playbackTrackDialog.dismiss();
        setScreenAwake(true);
        reportProgress(false);
        progressId = null;
        progress.removeCallbacks(saveProgress);
        progress.removeCallbacks(keepPlayback);
        if (liveTransition != null) progress.removeCallbacks(liveTransition);
        liveTransition = null;
        player.pause();
        restartPlayback.setEnabled(false);
        playerMode.setText("Tuning " + channelName + "…");
    }

    private void switchProgramme(JSONObject programme, boolean conversion, boolean live, long position,
                                 String reason, long startedAt) {
        if (!reason.equals("compatibility")) resetRecovery();
        prepareSwitch();
        tuneProgrammeStream(programme, conversion, live, position, ++tuneRevision, startedAt, reason);
    }

    private JSONObject scheduledAt(String channel, long at) {
        if (guideChannels == null || !guideProgrammesFresh) return null;
        for (int i = 0; i < guideChannels.length(); i++) {
            JSONObject station = guideChannels.optJSONObject(i);
            if (!station.optString("id").equals(channel)) continue;
            JSONArray entries = station.optJSONArray("programmes");
            if (entries == null) return null;
            for (int j = 0; j < entries.length(); j++) {
                JSONObject entry = entries.optJSONObject(j);
                if (entry.optLong("startsAt") <= at && at < entry.optLong("endsAt")) return entry;
            }
        }
        return null;
    }

    private JSONObject lookupProgramme(String channel, long at, String auth) throws Exception {
        String route = "/channels/" + channel + "/guide?from=" + at + "&to=" + (at + 1);
        return ((JSONArray)request("GET", route, null, auth)).optJSONObject(0);
    }

    private void lookupNextProgramme(JSONObject programme, long revision) {
        long boundary = programme.optLong("endsAt");
        String channel = channelId;
        nextProgramme = scheduledAt(channel, boundary);
        if (nextProgramme != null) return;
        String auth = token;
        long cacheRevision = guideCacheRevision;
        tuneLookup.execute(() -> {
            try {
                JSONObject next = lookupProgramme(channel, boundary, auth);
                runOnUiThread(() -> {
                    if (revision == tuneRevision && cacheRevision == guideCacheRevision && !switching) nextProgramme = next;
                });
            } catch (Exception ignored) { }
        });
    }

    private void followLive(long at, boolean useClock) {
        if (player == null || !foreground) return;
        if (useClock) resetRecovery();
        long startedAt = android.os.SystemClock.elapsedRealtime();
        long revision = ++tuneRevision;
        prepareSwitch();
        playerMode.setText("Tuning " + channelName + "…");
        if (pendingTune != null) progress.removeCallbacks(pendingTune);
        String channel = channelId;
        String auth = token;
        long position = useClock ? LIVE_POSITION : 0;
        String reason = useClock ? "retune" : "handoff";
        boolean scheduledLive = useClock || !recoveringLineup;
        JSONObject cached = !useClock && nextProgramme != null && nextProgramme.optLong("startsAt") <= at &&
            nextProgramme.optLong("endsAt") > at && nextProgramme.optString("id").startsWith(channel + "/") ?
            nextProgramme : scheduledAt(channel, at);
        pendingTune = () -> {
            if (revision != tuneRevision || !foreground) return;
            if (cached != null) {
                tuneProgrammeStream(cached, false, scheduledLive, position, revision, startedAt, reason);
                return;
            }
            tuneLookup.execute(() -> {
                JSONObject result = null;
                try { result = lookupProgramme(channel, at, auth); }
                catch (Exception failure) {
                    diagnosticEvent("Handoff lookup failed revision=" + revision + failureDetails(failure));
                }
                if (result == null && revision == tuneRevision && !useClock) {
                    long now = scheduleNow();
                    if (now > at) try { result = lookupProgramme(channel, now, auth); }
                    catch (Exception failure) {
                        diagnosticEvent("Live handoff lookup failed revision=" + revision + failureDetails(failure));
                    }
                }
                JSONObject next = result;
                runOnUiThread(() -> {
                    if (revision != tuneRevision || !foreground) return;
                    if (next != null) tuneProgrammeStream(next, false, scheduledLive, position, revision, startedAt, reason);
                    else stopWithPlaybackNotice("The next programme could not be loaded.");
                });
            });
        };
        if (useClock) progress.postDelayed(pendingTune, 120);
        else pendingTune.run();
    }

    private void reportProgress(boolean finished) {
        if (progressId == null || player == null || progressDuration <= 0) return;
        long position = finished ? progressDuration : Math.min(player.getCurrentPosition(), progressDuration);
        if (position <= 0) return;
        String auth = token;
        JSONObject payload = new JSONObject();
        try { payload.put("playbackId", progressId).put("positionMs", position)
            .put("isPaused", mediaBrowserReturn != null && !player.getPlayWhenReady()); }
        catch (org.json.JSONException invalid) { return; }
        network.execute(() -> {
            try { request("POST", "/session/progress", payload, auth); }
            catch (Exception ignored) { }
        });
    }

    private void endPlayback() {
        boolean browserPlayback = mediaBrowserReturn != null;
        reportBrowserTimeline(true);
        mediaBrowserReturn = null;
        stopPlexRanges();
        if (mpvPlayer != null) {
            if (browserPlayback) rememberBrowserStop(mpvPlayer.timelineSession());
            mpvPlayer.stop();
        }
        if (mpvDialog != null) {
            android.app.Dialog dialog = mpvDialog;
            mpvDialog = null;
            mpvPlayer = null;
            dialog.dismiss();
        }
        clearSeekFeedback();
        startingLastChannel = false;
        if (!active) return;
        stopGuideBackdrop();
        guideBackdropView = null;
        resetRecovery();
        setScreenAwake(false);
        progress.removeCallbacks(hidePlayerOptions);
        progress.removeCallbacks(finishHidingPlayerOptions);
        closingPlayerOptions = false;
        revealControlsKey = KeyEvent.KEYCODE_UNKNOWN;
        closeMiniGuide();
        progress.removeCallbacks(numericTune);
        channelDigits.setLength(0);
        playerChannel = previousChannel = null;
        playingProgramme = null;
        queuedSeries = null;
        finishSeek(false);
        active = false;
        ++tuneRevision;
        if (playbackTrackDialog != null) playbackTrackDialog.dismiss();
        switching = false;
        if (pendingTune != null) progress.removeCallbacks(pendingTune);
        pendingTune = null;
        nextProgramme = null;
        progress.removeCallbacks(saveProgress);
        progress.removeCallbacks(keepPlayback);
        streamPath = null;
        playbackEndpoint = null;
        if (playbackTransport != null) playbackTransport.connectionPool().evictAll();
        playbackTransport = null;
        returnToLive = null;
        if (liveTransition != null) progress.removeCallbacks(liveTransition);
        liveTransition = null;
        reportProgress(false);
        progressId = null;
        if (player != null) { player.release(); player = null; }
        playbackListener = null;
        restartAction = null;
        restartPlayback = null;
        playerView = null;
        refreshPlayerPalette = null;
        playbackRoot = null;
        videoFrame = null;
        guideLayer = null;
        previewLabel = null;
        playbackNotice = null;
        guideVisible = false;
        if (browserPlayback && direct != null) {
            DirectGuide source = direct;
            network.execute(() -> {
                try { source.request("DELETE", "/session", null); }
                catch (Exception ignored) { }
            });
        } else closeSession("/session", token);
    }

    private void closeSession(String path, String auth) {
        DirectGuide local = direct;
        String origin = base;
        if (auth == null && local == null) return;
        playbackNetwork.execute(() -> {
            try {
                if (local != null) local.request("DELETE", path, null);
                else requestTo(origin, "DELETE", path, null, auth, false);
            }
            catch (Exception ignored) { }
        });
    }

    void signOut() {
        endPlayback();
        if (direct != null) {
            directSetup.signOut(direct);
            getPreferences(MODE_PRIVATE).edit().putBoolean("chooseConnectionOnLaunch", true).apply();
            direct = null;
            base = "";
            token = null;
            returnChannel = null;
            restoreLiveOnStartup = false;
            resetGuide();
            directSetup.welcome();
            return;
        }
        if (!localPreview) rememberedSession.clear();
        closeSession("/auth/session", token);
        guideWindows.evictAll();
        if (localPreview) {
            token = null;
            finish();
        } else signIn();
    }

    @Override public void onBackPressed() {
        if (startup != null && startup.failure != null) {
            closeStartup();
            viewGeneration++;
            FrameLayout root = findViewById(android.R.id.content);
            if (root.getChildCount() == 0) showWhatsOn();
            return;
        }
        closeStartup();
        if (player != null) {
            finishSeek(false);
            if (miniGuide != null) closeMiniGuide();
            else if (guideVisible) returnToVideo();
            else if (playerView.isControllerFullyVisible()) dismissPlayerOptions();
            else if (mediaBrowserReturn != null) finishBrowserPlayback();
            else showWhatsOn();
            return;
        }
        if (active && mediaBrowserReturn != null) { finishBrowserPlayback(); return; }
        if (active) endPlayback();
        if (back != null) back.run();
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = true;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        ReturnChannel previous = channelToResume();
        if (previous == null || isFinishing()) return;
        Bundle savedReturn = new Bundle();
        savedReturn.putString("scope", previous.scope());
        savedReturn.putString("id", previous.id());
        savedReturn.putString("name", previous.name());
        state.putBundle(RETURN_CHANNEL, savedReturn);
    }

    @Override protected void onStop() {
        if (!isFinishing()) returnChannel = channelToResume();
        foreground = false;
        super.onStop();
        if (active || player != null || mpvPlayer != null) {
            viewGeneration++;
            endPlayback();
            if (returnChannel == null && !isFinishing()) showChannels();
        }
    }

    @Override protected void onDestroy() {
        stopGuideBackdrop();
        closeStartup();
        progress.removeCallbacks(expireSleepTimer);
        endPlayback();
        if (localPreview) closeSession("/auth/session", token);
        network.shutdown();
        playbackNetwork.shutdown();
        mediaProbeNetwork.shutdownNow();
        guideNetwork.shutdownNow();
        detailsNetwork.shutdownNow();
        artworkNetwork.shutdownNow();
        browserArtworkNetwork.shutdownNow();
        browserHeroNetwork.shutdownNow();
        directSetup.close();
        tuneLookup.shutdownNow();
        super.onDestroy();
    }
}


