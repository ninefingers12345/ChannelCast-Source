package local.jellycast.tv;

import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class MediaBrowser {
    private static final int PAGE_ROWS = 3;
    private final MainActivity activity;
    private final DirectGuide source;
    private final Runnable exit;
    private final Map<String, String> libraries = new LinkedHashMap<>();
    private List<JSONObject> titles;
    private String library = "";
    private String search = "";
    private record CachedSearch(CatalogueBatch firstPage, long savedAt) {}
    private final android.util.LruCache<String, CachedSearch> searchCache = new android.util.LruCache<>(12);
    private java.util.concurrent.Future<?> searchRequest;
    private DirectProvider.PlaybackRequest searchConnection;
    private String genre = "";
    private String selectedTitle = "";
    private int type;
    private int page;
    private boolean ascending = true;
    private View sidebarTarget;
    private View lastContentFocus;
    private static final long ARTWORK_DAY_MS = 24 * 60 * 60 * 1000L;
    private int heroHeight;
    private long artworkMountedDay = -1;
    private JSONObject highlightedArtwork;
    private String highlightedArtworkRow;
    private final Map<ImageView, Runnable> portraitRequests = new LinkedHashMap<>();
    private final java.util.Set<ImageView> watchedPortraits = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private final java.util.Set<String> resumeEpisodeFocus = new java.util.HashSet<>();
    private final java.util.WeakHashMap<ImageView, JSONObject> personArtwork = new java.util.WeakHashMap<>();
    private int shelfPosterHeight;
    static long artworkDay(long now) { return now / ARTWORK_DAY_MS; }

    private final Map<String, Integer> activeRows = new LinkedHashMap<>();
    private final Map<String, Integer> activeItems = new LinkedHashMap<>();
    private final Map<String, Integer> shelfScroll = new LinkedHashMap<>();
    private final android.util.LruCache<String, DirectProvider.BrowserArtwork> heroCache =
        new android.util.LruCache<String, DirectProvider.BrowserArtwork>(26 * 1024 * 1024) {
            @Override protected int sizeOf(String key, DirectProvider.BrowserArtwork value) {
                return 1024 + (value.background == null ? 0 : value.background.getAllocationByteCount()) +
                    (value.logo == null ? 0 : value.logo.getAllocationByteCount());
            }
        };
    private final android.util.LruCache<String, Bitmap> thumbnailCache = new android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };
    private String section = "Home";
    private long pageGeneration;

    private boolean isHomePage() { return "Home".equals(section) && landingKey == null; }
    private JSONObject selectedLibrary;
    private JSONArray libraryDirectory;
    private final Map<String, String> librarySamples = new java.util.concurrent.ConcurrentHashMap<>();
    private final android.util.LruCache<String, JSONArray> directoryFeatures = new android.util.LruCache<>(24);
    private final Map<String, JSONArray> libraryShelves = new LinkedHashMap<>();
    private LinearLayout currentLibraryTabs;
    private TextView currentLibraryTab;
    private android.animation.ValueAnimator libraryTabAnimation;
    private boolean libraryTabsVisible;
    private int librarySort;
    private final Map<String, List<DirectProvider.LibrarySort>> availableLibrarySorts = new LinkedHashMap<>();
    private String librarySearch = "";
    private View featureControl;
    private View libraryContentFocus;
    private FeaturedShelf libraryFeatured;
    private Runnable featureTimer;
    private java.util.concurrent.Future<?> featureArtwork;
    private JSONObject shownFeature;

    MediaBrowser(MainActivity activity, DirectGuide source, Runnable exit) {
        this.activity = activity;
        this.source = source;
        this.exit = exit;
    }

    void open() {
        if (homeRows == null) home();
        else refreshHome();
    }

    void dispose() {
        pageGeneration++;
        cancelSearch();
        cancelHomeLoads();
        stopFeatured();
        if (directoryRequest != null) directoryRequest.cancel(true);
        if (heroRequest != null) heroRequest.cancel(true);
        if (libraryTabAnimation != null) libraryTabAnimation.cancel();
        portraitRequests.values().forEach(Runnable::run);
        portraitRequests.clear();
        heroCache.evictAll();
        thumbnailCache.evictAll();
        profilePhoto = null;
    }
    private void loadCatalogue(Runnable done) {
        if (titles != null) { done.run(); return; }
        activity.load(() -> {
            JSONArray saved = source.browserLibraries();
            Map<String, String> names = new LinkedHashMap<>();
            for (int i = 0; i < saved.length(); i++) {
                JSONObject entry = saved.optJSONObject(i);
                if (entry != null && !entry.optString("id").isEmpty()) names.put(entry.optString("id"), entry.optString("name"));
            }
            List<JSONObject> entries = source.browserTitles();
            return (Runnable)() -> {
                libraries.putAll(names);
                titles = entries;
                done.run();
            };
        }, result -> ((Runnable)result).run());
    }

    private void section(String name) {
        section = name;
        search = "";
        if ("Search".equals(name)) openSearch();
        else {
            screen("", this::focusPrimarySidebar);
            loadCatalogue(this::resetPage);
        }
    }

    private void openSearch() {
        section = "Search";
        screen("", this::focusPrimarySidebar);
        activity.hideEmptyBrowserStatus();
        long generation = pageGeneration;
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setHint("Search by title");
        field.setText(search);
        field.setTextColor(TvTheme.primary());
        field.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout controls = row();
        controls.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        action(controls, "Filters", false, () -> {
            search = field.getText().toString().trim();
            cancelSearch();
            loadCatalogue(this::resetPage);
        });
        activity.addSetupControl(controls);
        TextView status = label("", 15, TvTheme.secondary());
        activity.addSetupControl(status);
        FrameLayout results = new FrameLayout(activity);
        activity.mountBrowserCatalogue(results);
        Runnable submit = () -> {
            if (generation != pageGeneration || !field.isAttachedToWindow()) return;
            String query = field.getText().toString().trim();
            search = query;
            results.removeAllViews();
            if (query.isEmpty()) {
                status.setText("");
                return;
            }
            String key = query.toLowerCase(Locale.ROOT);
            Catalogue catalogue = new Catalogue(offset -> {
                DirectProvider.LibraryPage response = source.provider.browserSearch(query, offset, 24);
                return new CatalogueBatch(response.items, response.next);
            });
            CachedSearch cached = searchCache.get(key);
            if (cached != null && android.os.SystemClock.elapsedRealtime() - cached.savedAt() < 60_000) {
                catalogue.append(cached.firstPage());
                showSearchResults(results, status, key, catalogue);
                return;
            }
            status.setText("Searching…");
            DirectProvider.PlaybackRequest connection = new DirectProvider.PlaybackRequest();
            searchConnection = connection;
            searchRequest = activity.loadBrowserSearch(() -> {
                if (!connection.begin()) return null;
                try { return catalogue.page.load(0); }
                catch (Exception unavailable) { return null; }
                finally { connection.end(); }
            }, response -> {
                if (searchConnection != connection || generation != pageGeneration ||
                    !query.equals(field.getText().toString().trim()) ||
                    !field.isAttachedToWindow()) return;
                if (!(response instanceof CatalogueBatch batch)) {
                    status.setText("Search is temporarily unavailable");
                    return;
                }
                catalogue.append(batch);
                searchCache.put(key, new CachedSearch(batch, android.os.SystemClock.elapsedRealtime()));
                showSearchResults(results, status, key, catalogue);
            });
        };
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                cancelSearch();
                results.removeAllViews();
                field.removeCallbacks(submit);
                field.postDelayed(submit, 350);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            cancelSearch();
            field.removeCallbacks(submit);
            submit.run();
            return true;
        });
        field.requestFocus();
        field.post(submit);
    }

    private void showSearchResults(FrameLayout results, TextView status, String key, Catalogue catalogue) {
        status.setText(catalogue.items.isEmpty() ? "No matching titles" : "");
        if (!catalogue.items.isEmpty())
            catalogueGrid("search:" + key, catalogue, null, this::openSearch, results);
    }
    private void cancelSearch() {
        if (searchRequest != null) searchRequest.cancel(true);
        if (searchConnection != null) activity.disconnectBrowserRequest(searchConnection);
        searchRequest = null;
        searchConnection = null;
    }

    private void screen(String title, Runnable previous) {
        pageGeneration++;
        cancelSearch();
        cancelHomeLoads();
        portraitRequests.values().forEach(Runnable::run);
        portraitRequests.clear();
        landingKey = null;
        highlightedArtwork = null;
        shelves.clear();
        activeShelf = -1;
        shelfHeading = null;
        carousel = null;
        seriesRequest++;
        stopFeatured();
        featureControl = null;
        libraryContentFocus = null;
        libraryFeatured = null;
        directoryFocus = null;
        if (directoryRequest != null) directoryRequest.cancel(true);
        shownFeature = null;
        if (heroRequest != null) heroRequest.cancel(true);
        lastContentFocus = null;
        accountAvatar = null;
        if (libraryTabAnimation != null) libraryTabAnimation.cancel();
        currentLibraryTabs = null;
        libraryTabsVisible = true;
        currentLibraryTab = null;
        LinearLayout bar = new LinearLayout(activity);
        bar.setTag("media.sidebar");
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(7), dp(12), dp(7), dp(12));
        bar.setBackgroundColor(TvTheme.background());
        bar.setClipChildren(true);
        bar.setElevation(dp(10));
        ImageView brand = new ImageView(activity);
        brand.setImageResource(R.drawable.startup_mark);
        brand.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brand.setContentDescription("ChannelCast");
        LinearLayout.LayoutParams brandSize = new LinearLayout.LayoutParams(dp(30), dp(30));
        brandSize.leftMargin = dp(9);
        brandSize.bottomMargin = dp(12);
        bar.addView(brand, brandSize);
        List<SidebarEntry> entries = sidebarEntries(bar);
        View initial = null;
        List<TextView> labels = new ArrayList<>();
        List<TextView> collapsedIcons = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            SidebarEntry entry = entries.get(i);
            LinearLayout button = row();
            button.setTag("media.sidebar.entry." + entry.id());
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setFocusable(true);
            if (initial == null || entry.id().equals(section)) initial = button;
            boolean selected = entry.id().equals(section);
            int activeGold = TvTheme.current().light() ? 0xff76591f : TvTheme.Preset.ORIGINAL.accent;
            TextView icon = label(entry.icon(), 23, selected ? TvTheme.primary() : TvTheme.secondary());
            icon.setGravity(Gravity.CENTER);
            icon.setTag("media.sidebar.icon");
            collapsedIcons.add(icon);
            button.addView(icon, new LinearLayout.LayoutParams(dp(48), -1));
            TextView name = label(entry.label(), 18, selected ? TvTheme.primary() : TvTheme.secondary());
            name.setTag("media.sidebar.label");
            name.setSingleLine(true);
            name.setPadding(dp(14), 0, 0, 0);
            name.setVisibility(View.GONE);
            button.addView(name, new LinearLayout.LayoutParams(dp(120), -2));
            labels.add(name);
            button.setContentDescription(entry.label());
            icon.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            button.setOnFocusChangeListener((view, focused) -> {
                view.setBackground(focused ? TvTheme.panel(activity, TvTheme.tint(activeGold, 0x20), activeGold, 6) : null);
                name.setTextColor(focused ? activeGold : selected ? TvTheme.primary() : TvTheme.secondary());
                icon.setTextColor(focused ? activeGold : selected ? TvTheme.primary() : TvTheme.secondary());
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(48));
            size.bottomMargin = dp(6);
            bar.addView(button, size);
            Runnable action = entry.open();
            int position = i;
            button.setOnClickListener(view -> action.run());
            button.setOnKeyListener((view, key, event) -> {
                if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return true;
                if (key == android.view.KeyEvent.KEYCODE_DPAD_UP || key == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                    int next = position + (key == android.view.KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                    if (next >= 0 && next < entries.size()) bar.getChildAt(next + 1).requestFocus();
                    return true;
                }
                return key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && lastContentFocus != null &&
                    lastContentFocus.isShown() && lastContentFocus.requestFocus();
            });
        }
        sidebarTarget = initial;
        android.widget.ScrollView rail = new android.widget.ScrollView(activity);
        rail.setFocusable(false);
        rail.setVerticalScrollBarEnabled(false);
        rail.setFillViewport(true);
        rail.setBackgroundColor(TvTheme.background());
        rail.addView(bar, new android.widget.ScrollView.LayoutParams(-1, -2));
        FrameLayout frame = activity.mediaBrowserScreen(title, previous, rail);
        activity.watchBrowserArtwork(frame, () -> refreshArtwork(frame));
        View contentPane = frame.getChildAt(0);
        View contentScrim = new View(activity);
        contentScrim.setBackgroundColor(TvTheme.background());
        contentScrim.setAlpha(0f);
        contentScrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(contentScrim, 1, new FrameLayout.LayoutParams(-1, -1));
        android.animation.ValueAnimator[] animation = new android.animation.ValueAnimator[1];
        android.view.ViewTreeObserver.OnGlobalFocusChangeListener focus = (oldFocus, newFocus) -> {
            if (newFocus == null || !frame.isAttachedToWindow()) return;
            boolean inSidebar = bar.hasFocus();
            if (!inSidebar && frame.hasFocus()) lastContentFocus = newFocus;
            boolean wasSidebar = oldFocus != null && oldFocus.getParent() == bar;
            if (inSidebar == wasSidebar) return;
            if (animation[0] != null) animation[0].cancel();
            contentScrim.animate().alpha(inSidebar ? 0.25f : 0f).setDuration(170).start();
            animation[0] = android.animation.ValueAnimator.ofInt(rail.getLayoutParams().width, dp(inSidebar ? 190 : 62));
            animation[0].setDuration(170);
            animation[0].setInterpolator(new android.view.animation.DecelerateInterpolator());
            animation[0].addUpdateListener(value -> {
                rail.getLayoutParams().width = (int)value.getAnimatedValue();
                contentPane.setTranslationX(rail.getLayoutParams().width - dp(62));
                rail.requestLayout();
            });
            if (inSidebar) {
                for (TextView icon : collapsedIcons) icon.setVisibility(View.GONE);
            } else {
                for (TextView name : labels) name.setVisibility(View.GONE);
                for (TextView icon : collapsedIcons) icon.setVisibility(View.VISIBLE);
            }
            animation[0].addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator ended) {
                    if (!inSidebar || !bar.hasFocus() || rail.getLayoutParams().width != dp(190)) return;
                    for (TextView name : labels) {
                        name.setAlpha(0f);
                        name.setVisibility(View.VISIBLE);
                        name.animate().alpha(1f).setDuration(100).start();
                    }
                }
            });
            animation[0].start();
        };
        frame.getViewTreeObserver().addOnGlobalFocusChangeListener(focus);
        frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) { }
            @Override public void onViewDetachedFromWindow(View view) {
                if (frame.getViewTreeObserver().isAlive()) frame.getViewTreeObserver().removeOnGlobalFocusChangeListener(focus);
                if (animation[0] != null) animation[0].cancel();
            }
        });
    }

    private JSONArray homeRows;
    private record SidebarEntry(String id, String label, String icon, Runnable open) {}

    private JSONArray sidebarPreference(String suffix) {
        try { return new JSONArray(libraryOrderPrefs().getString(libraryOrderKey() + ":" + suffix, "[]")); }
        catch (org.json.JSONException invalid) { return new JSONArray(); }
    }

    private void saveSidebarPreference(String suffix, JSONArray value) {
        libraryOrderPrefs().edit().putString(libraryOrderKey() + ":" + suffix, value.toString()).apply();
    }

    private List<SidebarEntry> sidebarEntries(LinearLayout bar) {
        Map<String, SidebarEntry> available = new LinkedHashMap<>();
        available.put("Home", new SidebarEntry("Home", "Home", "⌂", this::homeFromSidebar));
        available.put("Library", new SidebarEntry("Library", "Libraries", "▤", this::openLibrary));
        available.put("Watchlist", new SidebarEntry("Watchlist", "Watchlist", "☆", this::showWatchlist));
        available.put("Search", new SidebarEntry("Search", "Search", "⌕", () -> section("Search")));
        available.put("Settings", new SidebarEntry("Settings", "Settings", "⚙", () -> {
            android.app.Dialog settings = activity.showMediaBrowserSettings();
            settings.setOnDismissListener(dialog -> {
                if (sidebarChanged) {
                    sidebarChanged = false;
                    home();
                    View settingsButton = activity.findViewById(android.R.id.content).findViewWithTag("media.sidebar.entry.Settings");
                    if (settingsButton != null) settingsButton.requestFocus();
                    return;
                }
                if (bar == null) return;
                View button = bar.findViewWithTag("media.sidebar.entry.Settings");
                if (button != null && button.isAttachedToWindow()) button.requestFocus();
            });
        }));
        available.put("What’s On", new SidebarEntry("What’s On", "What’s On", "▶", () -> {
            cancelHomeLoads();
            exit.run();
        }));
        JSONArray pins = sidebarPreference("sidebar-pins");
        for (int i = 0; i < pins.length(); i++) {
            JSONObject library = pins.optJSONObject(i);
            if (library == null || library.optString("id").isEmpty()) continue;
            String id = "pin:" + library.optString("id");
            available.putIfAbsent(id, new SidebarEntry(id, library.optString("name"),
                library.optBoolean("tv") ? "▣" : "▤", () -> selectLibrary(library)));
        }
        List<SidebarEntry> ordered = new ArrayList<>();
        JSONArray preference = sidebarPreference("sidebar-order");
        for (int i = 0; i < preference.length(); i++) {
            SidebarEntry selected = available.remove(preference.optString(i));
            if (selected != null) ordered.add(selected);
        }
        ordered.addAll(available.values());
        if (bar != null) ordered.removeIf(entry -> !"Settings".equals(entry.id()) && sidebarHidden(entry.id()));
        return ordered;
    }


    private boolean sidebarHidden(String id) {
        JSONArray hidden = sidebarPreference("sidebar-hidden");
        for (int i = 0; i < hidden.length(); i++) if (id.equals(hidden.optString(i))) return true;
        return false;
    }

    private boolean sidebarChanged;

    void sidebarSettings(MainActivity.SettingsPanels panel) {
        panel.row("Pin a library", () -> panel.open("Pin a library", () -> {
            panel.text("Choose a connected library.");
            panel.loadPage(source::browserLibraries, result -> {
                JSONArray libraries = (JSONArray) result;
                List<SidebarEntry> entries = sidebarEntries(null);
                for (int i = 0; i < libraries.length(); i++) {
                    JSONObject library = libraries.optJSONObject(i);
                    if (library == null || entries.stream().anyMatch(entry ->
                        entry.id().equals("pin:" + library.optString("id")))) continue;
                    panel.row(library.optString("name"), () -> {
                        saveSidebarPreference("sidebar-pins", sidebarPreference("sidebar-pins").put(library));
                        sidebarChanged = true;
                        panel.onBackPressed();
                    });
                }
            });
        }));
        panel.row("Restore Defaults", () -> {
            var preferences = libraryOrderPrefs().edit();
            for (String key : new String[]{"sidebar-order", "sidebar-pins", "sidebar-hidden"})
                preferences.remove(libraryOrderKey() + ":" + key);
            preferences.apply();
            sidebarChanged = true;
            panel.redraw(true);
        });
        List<SidebarEntry> entries = sidebarEntries(null);
        for (int i = 0; i < entries.size(); i++) {
            int index = i;
            SidebarEntry entry = entries.get(i);
            String id = entry.id();
            boolean protectedEntry = "Settings".equals(id);
            boolean hidden = !protectedEntry && sidebarHidden(id);
            panel.row(entry.label() + (protectedEntry ? " · Always visible" : hidden ? " · Hidden" : " · Visible"),
                () -> panel.open(entry.label(), () -> {
                    if (index > 0) panel.row("Move up", () -> moveSidebarEntry(panel, entries, index, index - 1));
                    if (index + 1 < entries.size())
                        panel.row("Move down", () -> moveSidebarEntry(panel, entries, index, index + 1));
                    if (id.startsWith("pin:")) panel.row("Unpin library", () -> {
                        JSONArray pins = sidebarPreference("sidebar-pins");
                        for (int j = pins.length() - 1; j >= 0; j--) {
                            JSONObject pin = pins.optJSONObject(j);
                            if (pin != null && id.equals("pin:" + pin.optString("id"))) pins.remove(j);
                        }
                        saveSidebarPreference("sidebar-pins", pins);
                        sidebarChanged = true;
                        panel.onBackPressed();
                    });
                    else if (!protectedEntry) panel.row(hidden ? "Show in sidebar" : "Hide from sidebar", () -> {
                        setSidebarHidden(id, !hidden);
                        panel.onBackPressed();
                    });
                }));
        }
    }

    private void setSidebarHidden(String id, boolean hide) {
        if ("Settings".equals(id)) return;
        JSONArray hidden = sidebarPreference("sidebar-hidden");
        for (int i = hidden.length() - 1; i >= 0; i--) if (id.equals(hidden.optString(i))) hidden.remove(i);
        if (hide) hidden.put(id);
        saveSidebarPreference("sidebar-hidden", hidden);
        sidebarChanged = true;
    }

    private void moveSidebarEntry(MainActivity.SettingsPanels panel, List<SidebarEntry> entries, int index, int target) {
        java.util.Collections.swap(entries, index, target);
        JSONArray ordered = new JSONArray();
        for (SidebarEntry entry : entries) ordered.put(entry.id());
        saveSidebarPreference("sidebar-order", ordered);
        sidebarChanged = true;
        panel.onBackPressed();
    }
    private java.util.concurrent.Future<?> homeRemoteTask;
    private boolean watchedHomeRefreshPending;
    private final Object homeSnapshotLock = new Object();
    private long homeMutationVersion;
    private TextView heroTitle, heroEpisode, heroMeta, heroSummary, heroDirector;
    private LinearLayout heroReviews;
    private ImageView heroArt, heroLogo;
    private FrameLayout heroVisual;
    private FrameLayout heroFrame;
    private View accountAvatar;
    private Bitmap profilePhoto;
    private boolean profilePhotoLoaded;
    private java.util.concurrent.Future<?> heroRequest;
    private long heroSelection;
    private static final class Shelf {
        final String title;
        JSONArray items;
        final boolean continuing;
        final List<View> cards = new ArrayList<>();
        final java.util.Set<String> ids = new java.util.HashSet<>();
        final String route;
        int offset, rendered;
        boolean loading;
        LinearLayout row;
        HorizontalScrollView view;

        Shelf(JSONObject row) {
            title = row.optString("title");
            items = DirectProvider.array(row, "items");
            route = row.optString("route");
            offset = route.isEmpty() ? -1 : row.optInt("offset");
            continuing = row.optBoolean("continuing") || title.equalsIgnoreCase("Continue Watching");
        }
    }

    private final List<Shelf> shelves = new ArrayList<>();
    private FrameLayout carousel;
    private TextView shelfHeading;
    private int activeShelf = -1;
    private String shelfContext;

    private void homeFromSidebar() {
        activeRows.remove("home");
        activeItems.keySet().removeIf(key -> key.startsWith("home/"));
        home();
    }

    private void focusPrimarySidebar() {
        if (sidebarTarget != null) sidebarTarget.requestFocus();
    }

    private void cancelHomeLoads() {
        if (homeRemoteTask != null) homeRemoteTask.cancel(true);
        homeRemoteTask = null;
    }

    private void home() {
        section = "Home";
        screen("", this::focusPrimarySidebar);
        buildHero("");
        addAccountAvatar();
        if (homeRows != null) {
            showShelves(applyWatchedEdits(homeRows), this::refreshHome, "No video rows are available. Open Library to browse titles.");
            if (watchedHomeRefreshPending) reloadHomeRows(null);
        }
        else {
            FrameLayout loading = placeholders();
            long generation = pageGeneration;
            homeRemoteTask = activity.loadBrowserHome(() -> {
                try { return new JSONArray(source.cache.value("browserHomeSnapshot", "[]")); }
                catch (Exception unavailable) { return new JSONArray(); }
            }, result -> {
                if (generation != pageGeneration || !isHomePage()) return;
                JSONArray cached = (JSONArray)result;
                if (cached.length() > 0) {
                    loading.setVisibility(View.GONE);
                    homeRows = applyWatchedEdits(cached);
                    showShelves(homeRows, this::refreshHome, "");
                }
                reloadHomeRows(loading);
            });
        }
    }

    private void addAccountAvatar() {
        FrameLayout avatar = new FrameLayout(activity);
        avatar.setTag("media.account");
        accountAvatar = avatar;
        avatar.setFocusable(true);
        String profileName = activity.browserProfileName(source);
        avatar.setContentDescription("Accounts · " + profileName);
        avatar.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 26));
        avatar.setClipToOutline(true);
        String name = profileName.strip();
        String first = name.isEmpty() ? "C" : new String(Character.toChars(name.codePointAt(0)));
        TextView initial = label(first.toUpperCase(Locale.ROOT), 20, TvTheme.primary());
        initial.setGravity(Gravity.CENTER);
        avatar.addView(initial, new FrameLayout.LayoutParams(-1, -1));
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.addView(image, new FrameLayout.LayoutParams(-1, -1));
        Runnable updatePhoto = () -> {
            image.setImageBitmap(profilePhoto);
            image.setVisibility(profilePhoto == null ? View.GONE : View.VISIBLE);
        };
        updatePhoto.run();
        avatar.setOnFocusChangeListener((view, focused) -> {
            avatar.setForeground(focused ? TvTheme.panel(activity, TvTheme.transparent(), mediaGold(), 26) : null);
        });
        avatar.setOnClickListener(view -> activity.openBrowserAccounts(source));
        avatar.setOnKeyListener((view, key, event) -> {
            if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
            return switch (key) {
                case android.view.KeyEvent.KEYCODE_DPAD_DOWN -> focusActiveShelf() || sidebarTarget.requestFocus();
                case android.view.KeyEvent.KEYCODE_DPAD_LEFT -> sidebarTarget.requestFocus();
                default -> false;
            };
        });
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        bounds.topMargin = dp(10);
        bounds.setMarginEnd(dp(24));
        heroFrame.addView(avatar, bounds);
        String plexPhoto = activity.browserProfilePhoto(source);
        if (!profilePhotoLoaded && (!source.provider.plex() || !plexPhoto.isEmpty())) avatar.postDelayed(() -> {
            if (!avatar.isAttachedToWindow()) return;
            activity.loadBrowserHome(() -> {
                try { return source.provider.browserProfilePhoto(plexPhoto); }
                catch (Exception unavailable) { return null; }
            }, result -> {
                profilePhotoLoaded = true;
                profilePhoto = (Bitmap)result;
                if (avatar.isAttachedToWindow()) updatePhoto.run();
            });
        }, 500);
    }
    private JSONArray fetchHomeRows() throws Exception {
        activity.awaitBrowserProgress(source);
        long snapshotVersion;
        synchronized (homeSnapshotLock) { snapshotVersion = homeMutationVersion; }
        JSONArray rows = source.provider.plex() ? source.provider.plexHomeRows() : jellyfinHomeRows();
        String snapshot = compactHomeSnapshot(rows).toString();
        synchronized (homeSnapshotLock) {
            if (homeMutationVersion == snapshotVersion && snapshot.length() < 384_000 && !Thread.currentThread().isInterrupted()) {
                try { source.cache.set("browserHomeSnapshot", snapshot); }
                catch (android.database.sqlite.SQLiteException unavailable) { /* Keep the live response. */ }
            }
        }
        return rows;
    }

    static JSONArray compactHomeSnapshot(JSONArray rows) throws org.json.JSONException {
        JSONArray snapshot = new JSONArray();
        for (int index = 0; index < rows.length(); index++) {
            JSONObject shelf = rows.optJSONObject(index);
            if (shelf == null) continue;
            JSONArray items = DirectProvider.array(shelf, "items");
            // Preserve full Continue Watching and provider-owned paging offsets.
            if (items.length() <= 36 || !shelf.optString("route").isEmpty() ||
                shelf.optBoolean("continuing") || "Continue Watching".equalsIgnoreCase(shelf.optString("title"))) {
                snapshot.put(shelf);
                continue;
            }
            JSONObject preview = new JSONObject();
            for (var keys = shelf.keys(); keys.hasNext();) {
                String key = keys.next();
                if (!"items".equals(key)) preview.put(key, shelf.opt(key));
            }
            JSONArray first = new JSONArray();
            for (int item = 0; item < 36; item++) first.put(items.opt(item));
            preview.put("items", first);
            snapshot.put(preview);
        }
        return snapshot;
    }
    private JSONArray jellyfinHomeRows() throws Exception {
        JSONArray rows = new JSONArray();
        List<JSONObject> progress;
        try { progress = source.provider.jellyfinBrowserResume(); }
        catch (Exception unavailable) { progress = source.browserInProgress(); }
        try { progress = source.provider.jellyfinContinueWatching(progress); }
        catch (InterruptedException cancelled) { throw cancelled; }
        catch (Exception unavailable) { /* Keep authenticated resume items if Next Up is unavailable. */ }
        if (!progress.isEmpty()) rows.put(DirectProvider.json("title", "Continue Watching", "items", new JSONArray(progress)));
        List<JSONObject> recent = new ArrayList<>(source.browserTitles());
        recent.sort((left, right) -> Long.compare(right.optLong("added"), left.optLong("added")));
        if (!recent.isEmpty()) rows.put(DirectProvider.json("title", "Recently Added",
            "items", new JSONArray(recent)));
        return rows;
    }

    private void refreshHome() {
        home();
        if (homeRows != null && !watchedHomeRefreshPending) reloadHomeRows(null);
    }

    private void reloadHomeRows(FrameLayout loading) {
        if (homeRemoteTask != null) homeRemoteTask.cancel(true);
        long generation = pageGeneration;
        homeRemoteTask = activity.loadBrowserHome(() -> {
            try { return fetchHomeRows(); }
            catch (InterruptedException cancelled) { throw cancelled; }
            catch (Exception unavailable) { return null; }
        }, result -> {
            if (generation != pageGeneration || !isHomePage()) return;
            if (loading != null) loading.setVisibility(View.GONE);
            if (result == null) {
                if (homeRows == null) activity.button("Retry Home", this::home);
                return;
            }
            JSONArray fresh = applyWatchedEdits((JSONArray)result);
            homeRows = fresh;
            watchedHomeRefreshPending = false;
            if (updateUnchangedHomeShelves(fresh)) return;
            if (shelfContext != null && activeShelf >= 0) activeRows.put(shelfContext, activeShelf);
            if (shelfHeading != null && shelfHeading.getParent() instanceof ViewGroup parent) parent.removeView(shelfHeading);
            if (carousel != null && carousel.getParent() instanceof ViewGroup parent) parent.removeView(carousel);
            showShelves(fresh, this::refreshHome, "No video rows are available. Open Library to browse titles.");
        });
    }

    private boolean updateUnchangedHomeShelves(JSONArray fresh) {
        List<JSONArray> replacements = new ArrayList<>();
        for (int i = 0; i < fresh.length(); i++) {
            JSONObject row = fresh.optJSONObject(i);
            if (row == null || row.optBoolean("featuredOnly")) continue;
            JSONArray items = DirectProvider.array(row, "items");
            if (items.length() == 0) continue;
            if (replacements.size() >= shelves.size()) return false;
            Shelf shelf = shelves.get(replacements.size());
            if (!shelf.title.equals(row.optString("title")) || !shelf.route.equals(row.optString("route")) ||
                shelf.items.length() != items.length()) return false;
            for (int n = 0; n < Math.min(shelf.rendered, items.length()); n++) {
                if (!DirectProvider.field(shelf.items.optJSONObject(n), "itemId")
                    .equals(DirectProvider.field(items.optJSONObject(n), "itemId"))) return false;
            }
            replacements.add(items);
        }
        if (replacements.size() != shelves.size() || shelves.isEmpty()) return false;
        for (int i = 0; i < shelves.size(); i++) {
            Shelf shelf = shelves.get(i);
            shelf.items = replacements.get(i);
            for (int j = 0; j < shelf.cards.size(); j++) {
                PosterTile card = (PosterTile)shelf.cards.get(j);
                JSONObject next = shelf.items.optJSONObject(j);
                if (next != null && card.item.optString("itemId").equals(next.optString("itemId")))
                    card.updateProgress(next);
            }
        }
        return true;
    }
    private void showShelves(JSONArray rows, Runnable previous, String emptyMessage) {
        shelves.clear();
        activeShelf = -1;
        shelfContext = "Home".equals(section) ? "home" : "Watchlist".equals(section) ? "watchlist" : "library:" + selectedLibrary.optString("id") + (rows.optJSONObject(0) == null ? "" : "/" + rows.optJSONObject(0).optString("title"));
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.optBoolean("featuredOnly")) continue;
            Shelf shelf = new Shelf(row);
            if (shelf.items.length() > 0) shelves.add(shelf);
        }
        if (shelves.isEmpty()) { activity.message(emptyMessage); return; }
        shelfHeading = label("", TvTheme.EPISODE, TvTheme.primary());
        shelfHeading.setPadding(0, dp(13), 0, dp(4));
        activity.addSetupControl(shelfHeading);
        carousel = new FrameLayout(activity);
        carousel.setTag("media.carousel");
        carousel.setClipChildren(false);
        activity.addSetupControl(carousel);
        int index = Math.min(shelves.size() - 1, activeRows.getOrDefault(shelfContext, 0));
        activateShelf(index, previous);
    }

    private void activateShelf(int index, Runnable previous) {
        if (index < 0 || index >= shelves.size() || index == activeShelf) return;
        Shelf next = shelves.get(index);
        Shelf old = activeShelf < 0 ? null : shelves.get(activeShelf);
        int direction = index < activeShelf ? -1 : 1;
        activeShelf = index;
        activeRows.put(shelfContext, index);
        shelfHeading.setText(next.title);
        showLibraryTabs(index == 0);
        boolean firstLayout = next.view == null;
        if (firstLayout) createShelf(next, index, previous);
        if (next.continuing) for (int i = 0; i < Math.min(8, next.cards.size()); i++)
            ((PosterTile)next.cards.get(i)).loadArt();
        next.view.setVisibility(View.VISIBLE);
        int column = Math.min(next.cards.size() - 1, activeItems.getOrDefault(positionKey(next), 0));
        View target = column < 0 ? null : next.cards.get(column);
        boolean enterFeature = featureControl != null && old == null && index == 0;
        if (enterFeature) featureControl.requestFocus();
        else if (target != null && !accountHasFocus()) target.requestFocus();
        if (old != null) old.view.setVisibility(View.INVISIBLE);
        if (firstLayout && target != null) {
            Integer x = shelfScroll.get(positionKey(next));
            if (x != null) next.view.post(() -> {
                if (!target.hasFocus()) return;
                next.view.scrollTo(x, 0);
                reveal(target);
            });
        }
        if (!enterFeature && target != null && !target.hasFocus() && !accountHasFocus()) target.post(() -> {
            if (activeShelf == index && carousel != null && carousel.isAttachedToWindow() && !target.hasFocus() && !accountHasFocus()) target.requestFocus();
        });
        if (old != null) {
            animateShelf(next.view, direction);
            animateShelf(shelfHeading, direction);
        }
    }

    private boolean accountHasFocus() {
        return accountAvatar != null && accountAvatar.hasFocus();
    }

    private void animateShelf(View view, int direction) {
        view.animate().cancel();
        view.setTranslationY(direction * dp(15));
        view.setAlpha(0.82f);
        view.animate().translationY(0).alpha(1).setDuration(170)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    private void createShelf(Shelf shelf, int index, Runnable previous) {
        HorizontalScrollView scroll = new BrowserStrip();
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        shelf.view = scroll;
        String key = positionKey(shelf);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (scroll.hasFocus()) shelfScroll.put(key, x);
        });
        LinearLayout row = row();
        row.setGravity(Gravity.TOP);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(dp(3), dp(5), dp(4), dp(5));
        scroll.addView(row);
        carousel.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
        shelf.row = row;
        int remembered = activeItems.getOrDefault(positionKey(shelf), 0);
        appendShelf(shelf, index, previous, Math.max(24, remembered + 8));
    }

    private String positionKey(Shelf shelf) {
        return shelfContext + "/" + shelf.title;
    }

    private void appendShelf(Shelf shelf, int index, Runnable previous, int limit) {
        LinearLayout row = shelf.row;
        int height = shelfPosterHeight;
        int width = height * 2 / 3;
        while (shelf.rendered < shelf.items.length() && limit-- > 0) {
            JSONObject item = shelf.items.optJSONObject(shelf.rendered++);
            if (item == null || !shelf.ids.add(item.optString("itemId", item.optString("id")))) continue;
            int column = shelf.cards.size();
            boolean landscape = false;
            PosterTile tile = new PosterTile(item, width, height, landscape, shelf.continuing);
            tile.setOnClickListener(view -> {
                JSONObject selected = tile.item;
                if (selected.optBoolean("watchlistUnavailable")) { watchlist(selected); return; }
                long resume = selected.optLong("resumeMs"), duration = selected.optLong("durationMs");
                if (shelf.continuing && ("episode".equals(selected.optString("mediaType")) ||
                    resume > 0 && duration > resume))
                    activity.playBrowserMedia(source, selected, false, "Home".equals(section) ? this::refreshHome : previous);
                else openTitle(selected, "Home".equals(section) ? this::home : previous);
            });
            tile.setOnLongClickListener(view -> {
                if (tile.item.optBoolean("watchlistUnavailable")) watchlist(tile.item);
                else contextOptions(tile.item, previous);
                return true;
            });
            shelf.cards.add(tile);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, -2);
            size.setMarginEnd(dp(13 * 1.7f));
            row.addView(tile, size);
            tile.setOnFocusChangeListener((view, focused) -> {
                tile.showFocus(focused);
                if (!focused) return;
                activeItems.put(positionKey(shelf), column);
                if (column + 5 >= shelf.cards.size() && shelf.rendered < shelf.items.length())
                    appendShelf(shelf, index, previous, 24);
                reveal(tile);
                if (libraryFeatured == null || index > 0) {
                    if (libraryFeatured != null && featureCommands.getVisibility() == View.VISIBLE) {
                        stopFeatured();
                        featureCommands.setVisibility(View.GONE);
                    }
                    highlight(tile.item, shelf.title);
                } else if (featureCommands.getVisibility() != View.VISIBLE) {
                    featureCommands.setVisibility(View.VISIBLE);
                    featureManual = false;
                    if (shownFeature == null) loadFeature(featureControl, libraryFeatured, 0, false);
                    else {
                        highlight(shownFeature, libraryFeatured.label());
                        scheduleFeature(featureControl, libraryFeatured);
                    }
                }
                for (int nearby = Math.max(0, column - 2); nearby < Math.min(shelf.cards.size(), column + 8); nearby++)
                    ((PosterTile)shelf.cards.get(nearby)).loadArt();
            });
            tile.setOnKeyListener((view, key, event) -> {
                if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                switch (key) {
                    case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                        return column == 0 ? sidebarTarget.requestFocus() : shelf.cards.get(column - 1).requestFocus();
                    case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                        if (column + 1 < shelf.cards.size()) shelf.cards.get(column + 1).requestFocus();
                        else loadShelfPage(shelf, index, previous, tile);
                        return true;
                    case android.view.KeyEvent.KEYCODE_DPAD_UP:
                        if (index == 0 && featureControl != null) return featureControl.requestFocus();
                        if (index == 0 && currentLibraryTab != null) return currentLibraryTab.requestFocus();
                        if (index == 0 && accountAvatar != null) return accountAvatar.requestFocus();
                        activateShelf(index - 1, previous);
                        return true;
                    case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                        activateShelf(index + 1, previous);
                        return true;
                    default: return false;
                }
            });
        }
    }

    private void loadShelfPage(Shelf shelf, int index, Runnable previous, View from) {
        if (shelf.offset < 0 || shelf.loading) return;
        int next = shelf.cards.size();
        shelf.loading = true;
        activity.load(() -> {
            try { return source.provider.plexShelfPage(shelf.route, shelf.offset); }
            catch (Exception unavailable) { return new DirectProvider.LibraryPage(java.util.Collections.emptyList(), -1); }
        }, data -> {
            DirectProvider.LibraryPage page = (DirectProvider.LibraryPage)data;
            shelf.loading = false;
            shelf.offset = page.items.stream().anyMatch(item -> !shelf.ids.contains(item.optString("itemId"))) ? page.next : -1;
            for (JSONObject item : page.items) shelf.items.put(item);
            appendShelf(shelf, index, previous, 24);
            if (from.hasFocus() && next < shelf.cards.size()) shelf.cards.get(next).requestFocus();
        });
    }

    private final class BrowserStrip extends HorizontalScrollView {
        private android.animation.ValueAnimator motion;
        private int destination = -1;

        BrowserStrip() { super(activity); }

        @Override public void requestChildFocus(View child, View focused) {
            int before = getScrollX();
            super.requestChildFocus(child, focused);
            int after = getScrollX();
            if (before != after && isLaidOut()) {
                scrollTo(before, 0);
                glideTo(after);
            }
        }

        void reveal(View tile) {
            if (!isLaidOut() || getChildCount() == 0) return;
            android.graphics.Rect area = new android.graphics.Rect(0, 0, tile.getWidth(), tile.getHeight());
            offsetDescendantRectToMyCoords(tile, area);
            int current = motion != null && motion.isRunning() ? destination : getScrollX();
            if (area.left - dp(3) < current) glideTo(area.left - dp(3));
            else if (area.right + dp(4) > current + getWidth()) glideTo(area.right + dp(4) - getWidth());
        }

        private void glideTo(int position) {
            int limit = Math.max(0, getChildAt(0).getWidth() + getPaddingLeft() + getPaddingRight() - getWidth());
            int target = Math.max(0, Math.min(limit, position));
            if (motion != null && motion.isRunning() && target == destination) return;
            if (motion != null) motion.cancel();
            destination = target;
            if (getScrollX() == target) return;
            motion = android.animation.ValueAnimator.ofInt(getScrollX(), target);
            motion.setDuration(160);
            motion.setInterpolator(new android.view.animation.DecelerateInterpolator());
            motion.addUpdateListener(frame -> scrollTo((int)frame.getAnimatedValue(), 0));
            motion.start();
        }

        void rewind() {
            if (motion != null) motion.cancel();
            destination = -1;
            scrollTo(0, 0);
        }

        @Override protected void onDetachedFromWindow() {
            if (motion != null) motion.cancel();
            super.onDetachedFromWindow();
        }
    }

    private void reveal(View tile) {
        tile.post(() -> {
            if (!tile.hasFocus()) return;
            for (android.view.ViewParent parent = tile.getParent(); parent != null; parent = parent.getParent()) {
                if (parent instanceof BrowserStrip strip) {
                    strip.reveal(tile);
                    return;
                }
            }
            tile.requestRectangleOnScreen(new android.graphics.Rect(0, 0, tile.getWidth(), tile.getHeight()), false);
        });
    }

    private void openTitle(JSONObject title, Runnable previous) {
        String id = title.optString("itemId", title.optString("artId"));
        String art = artId(title);
        if ("collection".equals(title.optString("mediaType"))) openCollection(title, previous);
        else if (title.optBoolean("tv")) {
            showTabs.remove(art);
            activeItems.keySet().removeIf(key -> key.startsWith("show:" + art + "/"));
            series(title, previous);
        }
        else if ("episode".equals(title.optString("mediaType")) && !title.optString("seriesId").isEmpty() &&
                title.optInt("season", -1) >= 0) {
            String show = title.optString("seriesId");
            int season = title.optInt("season");
            showTabs.put(show, season);
            requestedEpisodes.put(show, id);
            series(DirectProvider.json("itemId", show, "artId", show, "title", title.optString("seriesTitle"),
                "mediaType", "show", "tv", true), previous);
        } else details(title, art, previous);
    }

    private String artId(JSONObject item) {
        String series = item.optString("seriesId");
        return item.optString("artId", series.isEmpty() ? item.optString("itemId") : series);
    }

    private String displayTitle(JSONObject item) {
        return item.has("title") ? WhatsOnPage.programmeTitle(item) : item.optString("label");
    }

    private final class PosterTile extends LinearLayout {
        private JSONObject item;
        private final FrameLayout art;
        private final ImageView image;
        private final TextView title;
        private final boolean landscape;
        private final boolean continuing;
        private long requestedDay = -1;
        private android.widget.ProgressBar watchProgress;
        private TextView episodeStatus;
        private TextView watchedBadge;

        PosterTile(JSONObject item, int width, int height, boolean landscape, boolean continuing) {
            super(activity);
            this.item = item;
            this.landscape = landscape;
            this.continuing = continuing;
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            setFocusable(true);
            String name = "episode".equals(item.optString("mediaType")) ? displayTitle(item) : item.optString("label", displayTitle(item));
            setContentDescription(name);
            art = new FrameLayout(activity);
            art.setClipToOutline(true);
            art.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 4));
            addView(art, new LinearLayout.LayoutParams(Math.round(width * 0.9f), Math.round(height * 0.9f)));
            image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            art.addView(image, new FrameLayout.LayoutParams(-1, -1));
            if (continuing) {
                watchProgress = new android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
                watchProgress.setTag("media.progress");
                watchProgress.setMax(1000);
                watchProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(TvTheme.accent()));
                watchProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x806c7075));
                art.addView(watchProgress, new FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM));
            }
            if (landscape && "episode".equals(item.optString("mediaType"))) {
                String number = Integer.toString(item.optInt("episode"));
                TextView status = label(number, 13, 0xffffffff);
                episodeStatus = status;
                status.setPadding(dp(6), dp(2), dp(6), dp(2));
                status.setBackground(TvTheme.panel(activity, 0xb0000000, 0, 4));
                art.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
            }
            title = label(name, 14, TvTheme.primary());
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(0, dp(6), 0, 0);
            addView(title);
            updateProgress(item);
        }

        void updateProgress(JSONObject next) {
            item = next;
            boolean watched = next.optBoolean("watched");
            if (watched && watchedBadge == null) {
                watchedBadge = label("\u2713", 18, android.graphics.Color.WHITE);
                watchedBadge.setTag("media.watched");
                watchedBadge.setGravity(Gravity.CENTER);
                watchedBadge.setTypeface(TvTheme.MEDIUM);
                watchedBadge.setShadowLayer(dp(3), 0, dp(1), android.graphics.Color.BLACK);
                watchedBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                FrameLayout.LayoutParams badgeBounds = new FrameLayout.LayoutParams(dp(24), dp(24),
                    Gravity.TOP | Gravity.RIGHT);
                badgeBounds.topMargin = dp(3);
                badgeBounds.rightMargin = dp(4);
                art.addView(watchedBadge, badgeBounds);
            }
            if (watchedBadge != null) watchedBadge.setVisibility(watched ? View.VISIBLE : View.GONE);
            if (episodeStatus != null) {
                episodeStatus.setText(Integer.toString(next.optInt("episode")));
                var bounds = (FrameLayout.LayoutParams)episodeStatus.getLayoutParams();
                int inset = watched ? dp(29) : 0;
                if (bounds.getMarginEnd() != inset) {
                    bounds.setMarginEnd(inset);
                    episodeStatus.setLayoutParams(bounds);
                }
            }
            setContentDescription(next.optString("label", displayTitle(next)) + (watched ? " · Watched" : ""));
            if (watchProgress == null) return;
            long position = next.optLong("resumeMs"), duration = next.optLong("durationMs");
            boolean partial = position > 0 && duration > position;
            watchProgress.setVisibility(partial ? View.VISIBLE : View.GONE);
            if (!partial) return;
            int progress = (int)Math.round(1000d * position / duration);
            watchProgress.setProgress(progress);
            watchProgress.setContentDescription(Math.round(progress / 10f) + "% watched");
        }

        void bindPortrait(JSONObject next) {
            if (item == next) return;
            requestedDay = -1;
            image.setImageDrawable(null);
            title.setText(next.optString("label", displayTitle(next)));
            updateProgress(next);
        }

        void showFocus(boolean focused) {
            title.setTextColor(focused ? mediaGold() : TvTheme.primary());
            art.setForeground(focused || isSelected() ? TvTheme.panel(activity, android.graphics.Color.TRANSPARENT,
                focused ? mediaGold() : TvTheme.secondary(), 4) : null);
            art.animate().cancel();
            art.setScaleX(1f);
            art.setScaleY(1f);
            setElevation(focused ? dp(2) : 0);
        }

        void loadArt() {
            long now = System.currentTimeMillis();
            long day = artworkDay(now);
            if (requestedDay == day) return;
            requestedDay = day;
            String id = artId(item);
            String itemId = item.optString("itemId", id);
            boolean episode = "episode".equals(item.optString("mediaType"));
            String key = day + ":" + (landscape && episode ? itemId : id) + ":" + landscape;
            Bitmap stored = thumbnailCache.get(key);
            if (stored != null) { image.setImageBitmap(stored); return; }
            JSONObject binding = item;
            activity.loadBrowserThumbnail(source, id, itemId, landscape, episode, continuing, bitmap -> {
                if (bitmap == null) {
                    if (item == binding) requestedDay = -1;
                    return;
                }
                thumbnailCache.put(key, bitmap);
                if (item == binding || continuing && itemId.equals(item.optString("itemId"))) image.setImageBitmap(bitmap);
            });
        }
    }

    private void buildHero(String title) {
        boolean library = section.equals("Library");
        int screenHeight = activity.getResources().getConfiguration().screenHeightDp;
        float original = library ? 0.43f : 0.46f;
        int originalHeight = Math.max(148, Math.round(screenHeight * original));
        shelfPosterHeight = Math.min((browserWidth() - dp(80)) / 4,
            dp(Math.max(110, screenHeight - originalHeight - (library ? 122 : 80))));
        float posterDp = Math.round(shelfPosterHeight * 0.9f) / activity.getResources().getDisplayMetrics().density;
        float target = (screenHeight - posterDp - (library ? 115 : 73)) / screenHeight;
        buildHero(title, Math.max(original, target), false, true);
    }

    private void buildHero(String title, float fraction) {
        buildHero(title, fraction, false);
    }

    private LinearLayout buildHero(String title, float fraction, boolean landing) {
        return buildHero(title, fraction, landing, landing);
    }

    private LinearLayout buildHero(String title, float fraction, boolean landing, boolean extended) {
        heroSelection++;
        heroHeight = Math.max(148, Math.round(activity.getResources().getConfiguration().screenHeightDp * fraction));
        FrameLayout frame = new FrameLayout(activity);
        frame.setTag("media.hero");
        heroFrame = frame;
        if (landing) heroHeight = Math.max(310, heroHeight);
        FrameLayout backdrop = extended ? new FrameLayout(activity) : frame;
        backdrop.setBackgroundColor(TvTheme.background());
        heroVisual = new FrameLayout(activity);
        backdrop.addView(heroVisual, new FrameLayout.LayoutParams(-1, -1));
        heroArt = new ImageView(activity);
        heroVisual.addView(heroArt, new FrameLayout.LayoutParams(-1, -1));
        View horizontalShade = new View(activity);
        horizontalShade.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] {TvTheme.background(), TvTheme.tint(TvTheme.background(), 0x89),
                TvTheme.tint(TvTheme.background(), 0x20), TvTheme.transparent(), TvTheme.transparent()}));
        backdrop.addView(horizontalShade, heroImageBounds());
        shade(backdrop, android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            TvTheme.transparent(), TvTheme.transparent(), TvTheme.tint(TvTheme.background(), extended ? 0xb0 : 0x10),
            TvTheme.background());
        if (extended) activity.mountBrowserBackdrop(backdrop, heroHeight + (landing ? 88 : 155), landing);

        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(26), dp(10), dp(22), dp(12));
        int width = Math.max(dp(250), activity.getResources().getDisplayMetrics().widthPixels * 54 / 100);
        frame.addView(copy, new FrameLayout.LayoutParams(width, -2, Gravity.BOTTOM | Gravity.START));
        heroTitle = label(title, 36, TvTheme.primary());
        heroTitle.setTag("media.hero.title");
        heroTitle.setTypeface(TvTheme.MEDIUM);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroLogo = new ImageView(activity);
        heroLogo.setTag("media.hero.logo");
        heroLogo.setScaleType(ImageView.ScaleType.FIT_START);
        heroLogo.setVisibility(View.GONE);
        heroMeta = label("", TvTheme.META, TvTheme.secondary());
        heroMeta.setTag("media.hero.meta");
        heroSummary = label("", TvTheme.DESCRIPTION, TvTheme.primary());
        heroEpisode = landing ? label("", TvTheme.EPISODE, TvTheme.primary()) : null;
        heroDirector = landing ? label("", TvTheme.DESCRIPTION, TvTheme.secondary()) : null;
        heroReviews = row();
        if (!landing) {
            heroSummary.setMaxLines(3);
            heroSummary.setEllipsize(TextUtils.TruncateAt.END);
        }
        copy.addView(heroLogo, new LinearLayout.LayoutParams(Math.min(dp(320), width - dp(42)), dp(66)));
        copy.addView(heroTitle);
        if (heroEpisode != null) {
            heroEpisode.setTag("media.hero.episode");
            copy.addView(heroEpisode);
            heroEpisode.setVisibility(View.GONE);
        }
        copy.addView(heroMeta);
        if (heroReviews != null) copy.addView(heroReviews);
        copy.addView(heroSummary);
        if (heroDirector != null) {
            copy.addView(heroDirector);
            heroDirector.setVisibility(View.GONE);
        }
        if (landing) {
            heroSummary.setMaxLines(3);
            heroSummary.setEllipsize(TextUtils.TruncateAt.END);
            heroMeta.setMaxLines(2);
            heroMeta.setEllipsize(TextUtils.TruncateAt.END);
            copy.setPadding(dp(22), dp(12), dp(22), dp(69));
            for (TextView text : new TextView[]{heroTitle, heroMeta, heroSummary})
                text.setShadowLayer(dp(3), 0, dp(1), TvTheme.current().light() ? 0xffeeeeee : 0xff000000);
            activity.addSetupControl(frame);
            frame.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(heroHeight)));
            frame.setAlpha(0.88f);
            frame.animate().alpha(1f).setDuration(165).start();
        } else activity.pinBrowserHero(frame, heroHeight);
        return copy;
    }

    private void highlight(JSONObject item, String row) {
        highlightedArtwork = item;
        highlightedArtworkRow = row;
        boolean episodeLanding = heroEpisode != null && "episode".equals(item.optString("mediaType"));
        String suppliedTitle = item.optString(episodeLanding ? "seriesTitle" : "title");
        String title = heroEpisode != null && !suppliedTitle.isEmpty() ? suppliedTitle : displayTitle(item);
        String episodeTitle = episodeLanding ? item.optString("title") : "";
        List<String> metadata = new ArrayList<>();
        if (heroEpisode != null && !row.isEmpty()) metadata.add(row);
        int year = item.optInt("year");
        String airDate = item.optString("airDate");
        if (heroEpisode != null && airDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
            year = Integer.parseInt(airDate.substring(0, 4));
        if (year > 0) metadata.add(Integer.toString(year));
        if (!item.optString("rating").isEmpty()) metadata.add(item.optString("rating"));
        if (heroEpisode != null && "episode".equals(item.optString("mediaType")) && item.optInt("episode") > 0) {
            if (item.optInt("season", -1) >= 0) metadata.add(String.format(Locale.ROOT, "S%02d E%02d", item.optInt("season"), item.optInt("episode")));
            if (!episodeLanding && !item.optString("title").isEmpty()) metadata.add(item.optString("title"));
        }
        boolean movie = "movie".equals(item.optString("mediaType")) || item.optString("key").startsWith("movie:");
        long duration = item.optLong("durationMs");
        if ((movie || heroEpisode != null) && duration >= 60_000) metadata.add(duration / 60_000 + " min");
        if (heroEpisode != null) {
            if (!item.optString("genres").isEmpty()) metadata.add(item.optString("genres"));
            if (!item.optString("format").isEmpty()) metadata.add(item.optString("format"));
        }
        String resolution = item.optString("resolution");
        if ((heroEpisode == null || item.optString("format").isEmpty()) && !resolution.isEmpty()) metadata.add(resolution);
        String summary = item.optString("summary");
        String meta = TextUtils.join("  \u00b7  ", metadata);
        String art = artId(item);
        String still = row.isEmpty() && "episode".equals(item.optString("mediaType")) ? item.optString("itemId") : "";
        String key = artworkDay(System.currentTimeMillis()) + ":" + (still.isEmpty() ? art : art + "/" + still);
        long selection = ++heroSelection;
        FrameLayout visual = heroVisual;
        if (heroRequest != null) heroRequest.cancel(true);
        DirectProvider.BrowserArtwork cached = heroCache.get(key);
        if (cached != null) {
            displayHero(title, episodeTitle, meta, summary, cached, item);
            return;
        }
        if (art.isEmpty()) {
            displayHero(title, episodeTitle, meta, summary, new DirectProvider.BrowserArtwork(null, null, ""), item);
            return;
        }
        heroRequest = activity.loadBrowserHero(source, art, still, artwork -> {
            if (visual != heroVisual || selection != heroSelection || !visual.isAttachedToWindow()) return;
            heroCache.put(key, artwork);
            displayHero(title, episodeTitle, meta, summary, artwork, item);
        });
    }

    private void displayHero(String title, String episode, String metadata, String summary,
                             DirectProvider.BrowserArtwork artwork, JSONObject item) {
        heroTitle.setText(title);
        if (heroEpisode != null) {
            heroEpisode.setText(episode);
            heroEpisode.setVisibility(episode.isEmpty() ? View.GONE : View.VISIBLE);
        }
        heroMeta.setText(metadata);
        boolean episodeMetadata = "episode".equals(item.optString("mediaType"));
        heroSummary.setText(artwork.summary.isEmpty() || episodeMetadata && !summary.isEmpty() ? summary : artwork.summary);
        if (heroDirector != null) {
            String director = "movie".equals(item.optString("mediaType")) ? item.optString("director") : "";
            heroDirector.setText(director.isEmpty() ? "" : "Directed by " + director);
            heroDirector.setVisibility(director.isEmpty() ? View.GONE : View.VISIBLE);
        }
        showReviews(item);
        showHeroArt(artwork, title);
    }

    private void showReviews(JSONObject item) {
        heroReviews.removeAllViews();
        var matches = java.util.regex.Pattern.compile("IMDb ([0-9]+(?:\\.[0-9]+)?)/10|Rotten Tomatoes ([0-9]+)%")
            .matcher(item.optString("reviewScores"));
        while (matches.find()) {
            if (matches.group(1) != null) reviewBadge("IMDb", matches.group(1) + "/10", 0);
            else {
                int score = Integer.parseInt(matches.group(2));
                if (score <= 100) reviewBadge("Rotten Tomatoes critics", score + "%", score >= 60 ? 1 : 2);
            }
        }
        int audience = item.optInt("tomatometerAudience", -1);
        if (audience >= 0 && audience <= 100) reviewBadge("Rotten Tomatoes audience", audience + "%", 3);
        heroReviews.setVisibility(heroReviews.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void reviewBadge(String name, String score, int style) {
        LinearLayout badge = row();
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(0, 0, dp(14), dp(6));
        if (style == 0) {
            TextView logo = label("IMDb", 12, 0xff17120a);
            logo.setTypeface(Typeface.DEFAULT_BOLD);
            logo.setPadding(dp(5), dp(2), dp(5), dp(2));
            logo.setBackground(TvTheme.panel(activity, 0xfff5c518, 0, 3));
            badge.addView(logo);
        } else {
            View icon = new View(activity) {
                final android.graphics.Paint paint = new android.graphics.Paint(3);
                @Override protected void onDraw(android.graphics.Canvas canvas) {
                    float unit = getWidth() / 24f;
                    canvas.scale(unit, unit);
                    if (style == 3) {
                        paint.setColor(0xffffe1a4);
                        canvas.drawCircle(8, 8, 4, paint); canvas.drawCircle(13, 6, 4, paint);
                        canvas.drawCircle(17, 9, 4, paint);
                        paint.setColor(0xffd94243); canvas.drawRoundRect(5, 10, 19, 22, 2, 2, paint);
                        paint.setColor(0xffffede1); canvas.drawRect(10, 11, 14, 22, paint);
                    } else {
                        paint.setColor(style == 1 ? 0xffea4548 : 0xff7fb759);
                        canvas.drawOval(3, 7, 22, 21, paint);
                        paint.setColor(0xff83ae55); canvas.drawOval(8, 5, 16, 10, paint);
                        canvas.drawRect(11, 2, 13, 7, paint);
                    }
                }
            };
            badge.addView(icon, new LinearLayout.LayoutParams(dp(23), dp(23)));
        }
        TextView value = label(score, TvTheme.META, TvTheme.primary());
        value.setPadding(dp(5), 0, 0, 0);
        badge.addView(value);
        badge.setContentDescription(name + " " + score);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        heroReviews.addView(badge);
    }

    private void showHeroArt(DirectProvider.BrowserArtwork artwork, String title) {
        FrameLayout visual = heroVisual;
        ImageView previous = heroArt;
        if (artwork.background != null) {
            ImageView image = new ImageView(activity);
            image.setTag("media.hero.background");
            image.setScaleType(ImageView.ScaleType.MATRIX);
            image.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right <= left || bottom <= top) return;
                float scale = Math.max((right - left) / (float)artwork.background.getWidth(),
                    (bottom - top) / (float)artwork.background.getHeight());
                android.graphics.Matrix matrix = new android.graphics.Matrix();
                matrix.setScale(scale, scale);
                matrix.postTranslate(right - left - artwork.background.getWidth() * scale, 0);
                image.setImageMatrix(matrix);
            });
            FrameLayout.LayoutParams bounds = heroImageBounds();
            image.setImageBitmap(artwork.background);
            image.setAlpha(0f);
            visual.addView(image, bounds);
            heroArt = image;
            image.animate().alpha(1f).setDuration(featureControl != null ? 500 : 170)
                .withEndAction(() -> visual.removeView(previous)).start();
        } else {
            previous.animate().alpha(0f).setDuration(170).start();
        }
        heroLogo.setImageBitmap(artwork.logo);
        heroLogo.setContentDescription(title);
        heroLogo.setVisibility(artwork.logo == null ? View.GONE : View.VISIBLE);
        heroTitle.setVisibility(artwork.logo == null ? View.VISIBLE : View.GONE);
    }

    private FrameLayout.LayoutParams heroImageBounds() {
        return new FrameLayout.LayoutParams(-1, -1, Gravity.END | Gravity.TOP);
    }

    private void shade(FrameLayout parent, android.graphics.drawable.GradientDrawable.Orientation direction, int... colors) {
        View overlay = new View(activity);
        overlay.setBackground(new android.graphics.drawable.GradientDrawable(direction, colors));
        parent.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private void openLibrary() {
        section = "Library";
        if (libraryDirectory != null) {
            showLibraryDirectory();
            return;
        }
        screen("Libraries", this::home);
        activity.load(() -> source.provider.plex() ? source.provider.libraries() : source.browserLibraries(), result -> {
            libraryDirectory = orderedLibraries((JSONArray)result);
            showLibraryDirectory();
        });
    }

    private void showLibraryDirectory() {
        section = "Library";
        screen("", () -> {
            if (movingLibrary == null) sidebarTarget.requestFocus();
            else { movingLibrary = null; showLibraryDirectory(); }
        });
        activity.hideEmptyBrowserStatus();
        int screenDp = activity.getResources().getConfiguration().screenHeightDp;
        int baseWidth = Math.max(dp(110), Math.min(dp((int)(screenDp * .34f)), (browserWidth() - dp(54)) / 5));
        int width = Math.min(Math.round(baseWidth * 1.6f), dp(Math.max(baseWidth / dp(1), (screenDp - 194) * 4 / 5)));
        int tileHeight = width * 5 / 4;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        activity.addSetupControl(content);

        LandingRow libraries = new LandingRow(content, "Connected libraries");
        LandingRow trending = new LandingRow(content, "");
        libraries.strip.setTag("media.library.directory");
        trending.strip.setTag("media.library.trending");
        trending.panel.setPadding(dp(12), dp(5), dp(12), dp(14));
        trending.up = () -> {
            boolean restored = libraries.requestSelected();
            if (restored) activity.restoreBrowserScroll(0);
            return restored;
        };
        libraries.scroll.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int gutter = Math.max(dp(8), (right - left - width) / 2);
            libraries.strip.setPadding(gutter, dp(10), gutter, dp(10));
            if (libraries.selected < libraries.tiles.size())
                centreLibrary(libraries, libraries.tiles.get(libraries.selected), false);
        });
        String selectedId = selectedLibrary == null ? "" : selectedLibrary.optString("id");
        int posterWidth = dp(Math.max(72, Math.min(110, (int)((screenDp - 180) * .36f))));
        int libraryRowHeight = tileHeight + dp(20);
        int posterRowHeight = posterWidth * 3 / 2 + dp(52);
        libraries.scroll.setLayoutParams(new LinearLayout.LayoutParams(-1, libraryRowHeight));
        libraries.strip.setLayoutParams(new FrameLayout.LayoutParams(-2, libraryRowHeight));
        trending.scroll.setLayoutParams(new LinearLayout.LayoutParams(-1, posterRowHeight));
        trending.strip.setLayoutParams(new FrameLayout.LayoutParams(-2, posterRowHeight));
        TextView reorderStatus = (TextView)libraries.panel.getChildAt(0);
        reorderStatus.setVisibility(View.GONE);
        List<JSONObject> displayOrder = new ArrayList<>();
        View initial = null;
        for (int i = 0; i < libraryDirectory.length(); i++) {
            JSONObject entry = libraryDirectory.optJSONObject(i);
            if (entry == null) continue;
            displayOrder.add(entry);
            FrameLayout tile = new FrameLayout(activity);
            tile.setFocusable(true);
            tile.setContentDescription(entry.optString("name"));
            tile.setFocusableInTouchMode(true);
            tile.setBackground(TvTheme.panel(activity, TvTheme.background(), 0, 8));
            tile.setClipToOutline(true);
            ImageView artwork = new ImageView(activity);
            artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(artwork, new FrameLayout.LayoutParams(-1, -1));
            TextView category = label(entry.optBoolean("tv") ? "\u25a4" : "\u25b6", 32, TvTheme.secondary());
            category.setGravity(Gravity.CENTER);
            tile.addView(category, new FrameLayout.LayoutParams(-1, -1));
            shade(tile, android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                TvTheme.transparent(), TvTheme.tint(TvTheme.background(), 0xec));
            TextView name = label(entry.optString("name"), 17, TvTheme.primary());
            name.setGravity(Gravity.CENTER);
            name.setPadding(dp(8), 0, dp(8), dp(14));
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            tile.setMinimumHeight(tileHeight);
            String id = entry.optString("id");
            libraries.add(tile, width, () -> {
                if (movingLibrary == tile) {
                    libraryDirectory = new JSONArray(displayOrder);
                    JSONArray ids = new JSONArray();
                    for (JSONObject library : displayOrder) ids.put(library.optString("id"));
                    libraryOrderPrefs().edit().putString(libraryOrderKey(), ids.toString()).apply();
                    movingLibrary = null;
                    reorderStatus.setVisibility(View.GONE);
                    tile.setForeground(null);
                    populateDirectoryRow(entry, tile, trending, posterWidth);
                } else if (movingLibrary == null) selectLibrary(entry);
            }, () -> {});
            tile.setOnLongClickListener(view -> {
                if (movingLibrary != null) return true;
                movingLibrary = tile;
                selectedLibrary = entry;
                reorderStatus.setVisibility(View.VISIBLE);
                reorderStatus.setText("Moving " + entry.optString("name") + " · Left or Right · OK to save · Back to cancel");
                tile.setForeground(TvTheme.panel(activity, TvTheme.transparent(), mediaGold(), 8));
                return true;
            });
            tile.setOnKeyListener((view, key, event) -> {
                if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                boolean left = key == android.view.KeyEvent.KEYCODE_DPAD_LEFT;
                if (key == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (movingLibrary == null && !trending.requestSelected() && !trending.tiles.isEmpty())
                        trending.panel.post(() -> { if (tile.hasFocus()) trending.requestSelected(); });
                    return true;
                }
                if (!left && key != android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                    return key == android.view.KeyEvent.KEYCODE_DPAD_UP;
                int index = libraries.tiles.indexOf(tile);
                int next = index + (left ? -1 : 1);
                if (next >= 0 && next < libraries.tiles.size()) {
                    if (movingLibrary == tile) {
                        java.util.Collections.swap(displayOrder, index, next);
                        java.util.Collections.swap(libraries.tiles, index, next);
                        View other = libraries.tiles.get(index);
                        // Move the neighbour so the selected tile remains attached and owns focus.
                        libraries.strip.removeView(other);
                        libraries.strip.addView(other, index);
                        libraries.selected = next;
                        centreLibrary(libraries, tile, true);
                    } else libraries.tiles.get(next).requestFocus();
                } else if (left && movingLibrary == null) focusPrimarySidebar();
                return true;
            });
            tile.setOnFocusChangeListener((view, focused) -> {
                name.setTextColor(focused ? mediaGold() : TvTheme.primary());
                if (focused) {
                    libraries.selected = libraries.tiles.indexOf(tile);
                    centreLibrary(libraries, tile, true);
                    populateDirectoryRow(entry, tile, trending, posterWidth);
                }
            });
            if (initial == null || selectedId.equals(id)) initial = tile;
            libraries.lazy(tile, () -> activity.load(() -> {
                String sampleKey = id + "/" + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new java.util.Date());
                String cached = librarySamples.get(sampleKey);
                if (cached != null) return cached;
                try {
                    JSONArray rows = directoryRows(id);
                    FeaturedShelf featured = libraryFeatures(rows);
                    String art = featured.items().isEmpty() ? "" : artId(featured.items().get(0));
                    if (!art.isEmpty()) librarySamples.put(sampleKey, art);
                    return art;
                } catch (Exception ignored) { return ""; }
            }, result -> {
                String art = (String)result;
                if (art.isEmpty()) return;
                activity.loadBrowserThumbnail(source, art, "", false, false, bitmap -> {
                    if (bitmap != null) {
                        artwork.setImageBitmap(bitmap);
                        category.setVisibility(View.GONE);
                    }
                });
            }));
        }
        if (initial != null) {
            View first = initial;
            JSONObject entry = displayOrder.get(libraries.tiles.indexOf(first));
            content.post(() -> {
                if (!first.isAttachedToWindow()) return;
                if (!libraries.scroll.hasFocus() && !trending.scroll.hasFocus()) first.requestFocus();
                if (directoryFocus == null) populateDirectoryRow(entry, first, trending, posterWidth);
            });
        } else activity.message("No film or TV libraries are available.");
    }

    private java.util.concurrent.Future<?> directoryRequest;
    private View movingLibrary;

    private android.content.SharedPreferences libraryOrderPrefs() {
        return activity.getSharedPreferences("media-browser-library-order", android.content.Context.MODE_PRIVATE);
    }

    private String libraryOrderKey() {
        return source.provider.kind + ":" + source.provider.origin + ":" + source.provider.user + activity.browserProfileScope(source);
    }

    private JSONArray orderedLibraries(JSONArray current) {
        Map<String, JSONObject> available = new LinkedHashMap<>();
        for (int i = 0; i < current.length(); i++) {
            JSONObject library = current.optJSONObject(i);
            if (library != null) available.put(library.optString("id"), library);
        }
        JSONArray result = new JSONArray();
        try {
            JSONArray saved = new JSONArray(libraryOrderPrefs().getString(libraryOrderKey(), "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject library = available.remove(saved.optString(i));
                if (library != null) result.put(library);
            }
        } catch (org.json.JSONException ignored) { }
        for (JSONObject library : available.values()) result.put(library);
        return result;
    }

    private void centreLibrary(LandingRow shelf, View tile, boolean animate) {
        int index = shelf.tiles.indexOf(tile);
        for (int i = 0; i < shelf.tiles.size(); i++) {
            View card = shelf.tiles.get(i);
            int distance = Math.min(3, Math.abs(index - i));
            float scale = 1f - distance * .15f;
            card.setTranslationZ(dp(4 - distance));
            card.animate().cancel();
            card.setForeground(distance == 0 ? TvTheme.panel(activity, TvTheme.transparent(), mediaGold(), 8) : null);
            card.animate().scaleX(scale).scaleY(scale).alpha(1f - distance * .17f)
                .rotationY(distance == 0 ? 0 : (i < index ? 13 : -13)).setDuration(animate ? 170 : 0).start();
        }
        int target = Math.max(0, tile.getLeft() + tile.getWidth() / 2 - shelf.scroll.getWidth() / 2);
        if (animate) shelf.scroll.glideTo(target);
        else shelf.scroll.scrollTo(target, 0);
    }

    private JSONArray directoryRows(String id) throws Exception {
        String key = id + "/" + artworkDay(System.currentTimeMillis());
        JSONArray cached = directoryFeatures.get(key);
        if (cached != null) return cached;
        JSONArray fresh = source.provider.plex() ? source.provider.plexLibraryRows(id) : localLibraryRows(id);
        directoryFeatures.put(key, fresh);
        return fresh;
    }

    private void populateDirectoryRow(JSONObject entry, View tile, LandingRow row, int width) {
        if (directoryFocus == tile) return;
        if (directoryRequest != null) directoryRequest.cancel(true);
        directoryFocus = tile;
        selectedLibrary = entry;
        row.clear();
        TextView title = (TextView)row.panel.getChildAt(0);
        String name = entry.optString("name");
        title.setText(name);
        tile.postDelayed(() -> {
            if (directoryFocus != tile || !tile.isAttachedToWindow()) return;
            directoryRequest = activity.loadBrowserHome(() -> directoryRows(entry.optString("id")), result -> {
                if (directoryFocus != tile || !tile.isAttachedToWindow()) return;
                JSONArray shelves = (JSONArray)result;
                var choices = new ArrayList<FeaturedShelf>();
                for (String category : new String[]{"trending", "recently added", "recently released"}) {
                    for (int i = 0; i < shelves.length(); i++) {
                        JSONObject shelf = shelves.optJSONObject(i);
                        if (shelf == null || !(category.equals("trending") ? isTrendingShelf(shelf) :
                                shelf.optString("title").toLowerCase(Locale.ROOT).contains(category))) continue;
                        FeaturedShelf match = libraryFeatures(new JSONArray().put(shelf));
                        if (!match.items().isEmpty()) { choices.add(match); break; }
                    }
                }
                if (choices.isEmpty()) {
                    var alternative = libraryFeatures(shelves);
                    if (!alternative.items().isEmpty()) choices.add(alternative);
                }
                if (!choices.isEmpty()) renderDirectoryShelf(choices, 0, entry, tile, row, width, false);
            });
        }, 100);
    }

    private void renderDirectoryShelf(List<FeaturedShelf> choices, int index, JSONObject entry, View tile,
            LandingRow row, int width, boolean focus) {
        if (directoryFocus != tile || !tile.isAttachedToWindow()) return;
        // Keep focus in this library while removing focused posters from the previous shelf.
        if (row.panel.hasFocus()) tile.requestFocus();
        row.clear();
        FeaturedShelf choice = choices.get(index);
        ((TextView)row.panel.getChildAt(0)).setText(choice.label() + " in " + entry.optString("name"));
        row.up = () -> {
            if (index > 0) renderDirectoryShelf(choices, index - 1, entry, tile, row, width, true);
            else { tile.requestFocus(); activity.restoreBrowserScroll(0); }
            return true;
        };
        row.down = () -> {
            if (index + 1 < choices.size()) renderDirectoryShelf(choices, index + 1, entry, tile, row, width, true);
            return true;
        };
        for (JSONObject item : choice.items()) {
            PosterTile poster = new PosterTile(item, width, width * 3 / 2, false, false);
            poster.setFocusableInTouchMode(true);
            row.add(poster, width, () -> openTitle(item, this::showLibraryDirectory), () -> {});
            ViewGroup.LayoutParams bounds = poster.getLayoutParams();
            bounds.height = width * 3 / 2 + dp(28);
            poster.setLayoutParams(bounds);
            poster.setOnLongClickListener(view -> { contextOptions(item, this::showLibraryDirectory); return true; });
            row.lazy(poster, poster::loadArt);
        }
        if (focus) {
            row.strip.setAlpha(.65f);
            row.strip.animate().alpha(1f).setDuration(150).start();
            row.panel.post(() -> {
                if (directoryFocus == tile && tile.hasFocus()) row.requestSelected();
            });
        }
    }

    private boolean direction(int key, android.view.KeyEvent event, int wanted) {
        return key == wanted && event.getAction() == android.view.KeyEvent.ACTION_DOWN;
    }

    private void selectLibrary(JSONObject selection) {
        selectedLibrary = selection;
        librarySearch = "";
        selectedTitle = "";
        librarySort = Math.max(0, Math.min(3, libraryOrderPrefs().getInt(
            libraryOrderKey() + ":sort:" + selection.optString("id"), 0)));
        String prefix = "library:" + selection.optString("id");
        activeRows.keySet().removeIf(key -> key != null && (key.equals(prefix) || key.startsWith(prefix + "/")));
        activeItems.keySet().removeIf(key -> key.startsWith(prefix + "/"));
        shelfScroll.keySet().removeIf(key -> key.startsWith(prefix + "/"));
        libraryHome();
    }

    private void libraryHome() {
        section = "Library";
        String id = selectedLibrary.optString("id");
        String name = selectedLibrary.optString("name");
        screen("", this::openLibrary);
        buildHero(name);
        libraryTabs("Recommended");
        if (libraryShelves.containsKey(id)) {
            showLibraryRecommendations(libraryShelves.get(id));
            return;
        }
        long generation = pageGeneration;
        FrameLayout pending = placeholders();
        activity.load(() -> {
            activity.awaitBrowserProgress(source);
            JSONArray rows = source.provider.plex() ? source.provider.plexLibraryRows(id) : localLibraryRows(id);
            return addLibraryTrendingCollection(id, rows);
        }, data -> {
            pending.setVisibility(View.GONE);
            JSONArray rows = (JSONArray)data;
            libraryShelves.put(id, rows);
            if (generation == pageGeneration) showLibraryRecommendations(rows);
        });
    }

    private JSONArray addLibraryTrendingCollection(String libraryId, JSONArray shelves) throws Exception {
        for (int i = 0; i < shelves.length(); i++) {
            JSONObject shelf = shelves.optJSONObject(i);
            if (shelf != null && isTrendingShelf(shelf) && DirectProvider.array(shelf, "items").length() > 0)
                return shelves;
        }
        try {
            java.util.Set<String> available = new java.util.HashSet<>();
            for (JSONObject title : libraryItems(source.browserTitles(), libraryId, "")) {
                String id = title.optString("itemId", artId(title));
                if (!id.isEmpty()) available.add(id);
            }
            if (available.isEmpty()) return shelves;
            JSONArray trending = new JSONArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int offset = 0; offset >= 0 && trending.length() < 10;) {
                DirectProvider.LibraryPage page = source.provider.browserLibraryCollections(libraryId, offset, 36);
                for (JSONObject collection : page.items) {
                    if (!isTrendingShelf(collection)) continue;
                    String id = collection.optString("itemId");
                    List<JSONObject> members = source.provider.plex() ? source.provider.plexBrowserCollection(id) :
                        source.provider.jellyfinBrowserCollection(id);
                    for (JSONObject title : members) {
                        String memberId = title.optString("itemId");
                        String type = title.optString("mediaType");
                        if (available.contains(memberId) && (type.equals("movie") || type.equals("show")) && seen.add(memberId))
                            trending.put(title);
                        if (trending.length() == 10) break;
                    }
                    if (trending.length() == 10) break;
                }
                offset = page.next > offset ? page.next : -1;
            }
            if (trending.length() == 0) return shelves;
            JSONArray result = new JSONArray().put(DirectProvider.json("title", "Trending",
                "hubIdentifier", "library.trending", "items", trending, "featuredOnly", true));
            for (int i = 0; i < shelves.length(); i++) result.put(shelves.getJSONObject(i));
            return result;
        } catch (InterruptedException cancelled) {
            throw cancelled;
        } catch (Exception unavailable) {
            return shelves;
        }
    }

    private static boolean isTrendingShelf(JSONObject row) {
        return row.optString("hubIdentifier").toLowerCase(Locale.ROOT).contains("trending") ||
            row.optString("title").toLowerCase(Locale.ROOT).matches("trending(?:\\s.*)?");
    }

    private record FeaturedShelf(List<JSONObject> items, String label) {}

    private FeaturedShelf libraryFeatures(JSONArray rows) {
        FeaturedShelf best = new FeaturedShelf(List.of(), "");
        int priority = -1;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject shelf = rows.optJSONObject(i);
            if (shelf == null) continue;
            String name = shelf.optString("title");
            String lower = name.toLowerCase(Locale.ROOT);
            if (shelf.optBoolean("continuing") || lower.contains("continue watching") || lower.contains("on deck")) continue;
            int score = isTrendingShelf(shelf) ? 3 : lower.contains("popular") ? 2 :
                lower.contains("recently added") ? 1 : 0;
            if (score <= priority) continue;
            JSONArray items = DirectProvider.array(shelf, "items");
            List<JSONObject> choices = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int j = 0; j < items.length() && choices.size() < 10; j++) {
                JSONObject item = items.optJSONObject(j);
                if (item == null || artId(item).isEmpty()) continue;
                String type = item.optString("mediaType");
                if ((item.optBoolean("tv") || type.equals("show") || type.equals("movie") ||
                    type.isEmpty()) && seen.add(artId(item))) choices.add(item);
            }
            if (choices.isEmpty()) continue;
            best = new FeaturedShelf(choices, name);
            priority = score;
            if (score == 3) break;
        }
        return best;
    }

    private String libraryHeroKey() {
        return libraryOrderKey() + ":hero:" + selectedLibrary.optString("id");
    }

    private String heroDefaultKey() { return libraryOrderKey() + ":hero-default"; }

    private void showLibraryRecommendations(JSONArray rows) {
        var candidates = new LinkedHashMap<String, FeaturedShelf>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject shelf = rows.optJSONObject(i);
            if (shelf == null) continue;
            FeaturedShelf capability = libraryFeatures(new JSONArray().put(shelf));
            if (!capability.items().isEmpty()) candidates.putIfAbsent(capability.label(), capability);
        }
        String global = libraryOrderPrefs().getString(heroDefaultKey(), "");
        String local = libraryOrderPrefs().getString(libraryHeroKey(), "");
        FeaturedShelf features = candidates.get(local);
        if (features == null) features = candidates.get(global);
        if (features == null) features = libraryFeatures(rows);
        if (!features.items().isEmpty()) bindFeatures(features);
        showShelves(rows, this::libraryHome, "No recommendations are available. Use Library to browse titles.");
    }


    void heroSettings(MainActivity.SettingsPanels panel) {
        panel.row("Global default", () -> panel.open("Global default", () -> heroChoices(panel, null)));
        panel.loadPage(source::browserLibraries, result -> {
            JSONArray libraries = (JSONArray) result;
            for (int i = 0; i < libraries.length(); i++) {
                JSONObject library = libraries.optJSONObject(i);
                if (library == null || library.optString("id").isEmpty()) continue;
                panel.row(library.optString("name"), () -> panel.open(library.optString("name"),
                    () -> heroChoices(panel, library)));
            }
        });
    }

    private void heroChoices(MainActivity.SettingsPanels panel, JSONObject library) {
        String key = library == null ? heroDefaultKey() : libraryOrderKey() + ":hero:" + library.optString("id");
        String current = libraryOrderPrefs().getString(key, "");
        String automatic = library == null ? "Automatic" : "Inherit global default";
        panel.row(current.isEmpty() ? automatic + " · Selected" : automatic, () -> {
            libraryOrderPrefs().edit().remove(key).apply();
            panel.onBackPressed();
        });
        Map<String, JSONArray> available = new LinkedHashMap<>(libraryShelves);
        var cached = heroCapabilityCache.get(key);
        long now = android.os.SystemClock.elapsedRealtime();
        if (cached != null && now - cached.checkedAt() < 300_000) {
            showHeroChoices(panel, cached.labels(), key, current);
            return;
        }
        panel.loadPage(() -> {
            JSONArray libraries = library == null ? source.browserLibraries() : new JSONArray().put(library);
            java.util.Set<String> choices = new java.util.TreeSet<>();
            for (int i = 0; i < libraries.length(); i++) {
                JSONObject entry = libraries.optJSONObject(i);
                if (entry == null) continue;
                String id = entry.optString("id");
                try {
                    JSONArray rows = available.get(id);
                    if (rows == null) {
                        rows = source.provider.plex() ? source.provider.plexLibraryRows(id) : localLibraryRows(id);
                        rows = addLibraryTrendingCollection(id, rows);
                    }
                    for (int j = 0; j < rows.length(); j++) {
                        JSONObject shelf = rows.optJSONObject(j);
                        if (shelf == null) continue;
                        FeaturedShelf option = libraryFeatures(new JSONArray().put(shelf));
                        if (!option.items().isEmpty()) choices.add(option.label());
                    }
                } catch (InterruptedException cancelled) {
                    throw cancelled;
                } catch (Exception unavailable) {
                    if (library != null) throw unavailable;
                }
            }
            return new ArrayList<>(choices);
        }, result -> {
            @SuppressWarnings("unchecked") var labels = (List<String>) result;
            if (!labels.isEmpty()) heroCapabilityCache.put(key, new HeroCapabilities(now, labels));
            showHeroChoices(panel, labels, key, current);
        });
    }

    private record HeroCapabilities(long checkedAt, List<String> labels) {}
    private final android.util.LruCache<String, HeroCapabilities> heroCapabilityCache = new android.util.LruCache<>(24);

    private void showHeroChoices(MainActivity.SettingsPanels panel, List<String> labels, String key, String current) {
        for (String label : labels) panel.row(label.equals(current) ? label + " · Selected" : label, () -> {
            libraryOrderPrefs().edit().putString(key, label).apply();
            panel.onBackPressed();
        });
    }
    private TextView featurePlay;
    private LinearLayout featureCommands;
    private TextView featurePosition;
    private int featureIndex;
    private long featureRequest;
    private long seriesRequest;
    private int pendingFeatureIndex;
    private boolean featureManual;
    private View directoryFocus;

    private void bindFeatures(FeaturedShelf choices) {
        FrameLayout control = heroFrame;
        featureControl = control;
        libraryFeatured = choices;
        featureIndex = 0;
        featureManual = false;
        control.setFocusable(true);
        control.setContentDescription("Featured titles");
        LinearLayout commands = row();
        TextView position = label("", 14, TvTheme.primary());
        position.setPadding(0, 0, dp(10), 0);
        commands.addView(position);
        featurePosition = position;
        featurePlay = landingAction(commands, "Play", true, () -> {
            JSONObject item = shownFeature;
            if (item != null) playFeature(item);
        });
        featurePlay.setEnabled(false);
        featureCommands = commands;
        control.getViewTreeObserver().addOnGlobalFocusChangeListener(new android.view.ViewTreeObserver.OnGlobalFocusChangeListener() {
            @Override public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                if (!control.isAttachedToWindow()) {
                    if (control.getViewTreeObserver().isAlive())
                        control.getViewTreeObserver().removeOnGlobalFocusChangeListener(this);
                    return;
                }
                if (control != featureControl) return;
                boolean parkedOnHero = newFocus == control;
                featurePlay.setBackground(parkedOnHero
                    ? TvTheme.panel(activity, TvTheme.tint(mediaGold(), 0x20), mediaGold(), 6) : focus(true));
                featurePlay.setTextColor(parkedOnHero
                    ? android.content.res.ColorStateList.valueOf(mediaGold()) : menuText(true));
                if (shownFeature == null) return;
                if (control.hasFocus() && (featureTimer != null || featureArtwork != null) &&
                    oldFocus != control && oldFocus != featurePlay) stopFeatured();
                if (!control.hasFocus() && (oldFocus == control || oldFocus == featurePlay)) {
                    featureManual = false;
                    scheduleFeature(control, choices);
                }
            }
        });
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM);
        bounds.setMargins(dp(12), 0, dp(18), dp(13));
        control.addView(commands, bounds);
        control.setOnFocusChangeListener((view, focused) -> {
            if (focused && shownFeature == null && featureArtwork == null && featureTimer == null) loadFeature(control, choices, 0, false);
            if (focused && shownFeature != null) {
                highlight(shownFeature, choices.label());
                if (!featureManual && featureTimer == null) scheduleFeature(control, choices);
            }
        });
        control.setOnClickListener(view -> {
            JSONObject item = shownFeature;
            if (item != null) openTitle(item, this::libraryHome);
        });
        View.OnKeyListener keys = (view, key, event) -> {
            if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
            switch (key) {
                case android.view.KeyEvent.KEYCODE_DPAD_UP:
                    return currentLibraryTab != null && currentLibraryTab.requestFocus();
                case android.view.KeyEvent.KEYCODE_DPAD_DOWN:
                    if (view == control && featurePlay.isEnabled()) return featurePlay.requestFocus();
                    focusActiveShelf();
                    return true;
                case android.view.KeyEvent.KEYCODE_DPAD_LEFT:
                case android.view.KeyEvent.KEYCODE_DPAD_RIGHT:
                    featureManual = true;
                    if (shownFeature != null) {
                        int next = Math.floorMod(pendingFeatureIndex + (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1),
                            choices.items().size());
                        loadFeature(control, choices, next, false);
                    }
                    return true;
                default: return false;
            }
        };
        control.setOnKeyListener(keys);
        featurePlay.setOnKeyListener(keys);
        loadFeature(control, choices, 0, false);
    }

    private boolean focusActiveShelf() {
        if (activeShelf < 0 || activeShelf >= shelves.size()) return false;
        Shelf shelf = shelves.get(activeShelf);
        int column = Math.min(shelf.cards.size() - 1, activeItems.getOrDefault(positionKey(shelf), 0));
        return column >= 0 && shelf.cards.get(column).requestFocus();
    }

    private void playFeature(JSONObject item) {
        if (item.optBoolean("tv") || "show".equals(item.optString("mediaType")) ||
            "episode".equals(item.optString("mediaType"))) {
            openTitle(item, this::libraryHome);
            return;
        }
        Runnable reopen = () -> {
            libraryShelves.remove(selectedLibrary.optString("id"));
            libraryHome();
        };
        if (item.optString("id").startsWith("media/")) {
            activity.playBrowserMedia(source, withBrowserTracks(item), false, reopen);
        } else {
            activity.load(() -> source.browserProgramme(artId(item)), result -> {
                if (result instanceof JSONObject programme)
                    activity.playBrowserMedia(source, withBrowserTracks(programme), false, reopen);
                else activity.message("No playable programme is available.");
            });
        }
    }

    private void stopFeatured() {
        if (featureControl != null && featureTimer != null) featureControl.removeCallbacks(featureTimer);
        if (featureArtwork != null) featureArtwork.cancel(true);
        featureTimer = null;
        featureArtwork = null;
        featureRequest++;
    }

    private void scheduleFeature(View control, FeaturedShelf choices) {
        if (featureManual || (directoryFocus == null && (control.hasFocus() || activeShelf > 0)) || choices.items().size() < 2) return;
        loadFeature(control, choices, (featureIndex + 1) % choices.items().size(), true);
    }

    private void loadFeature(View control, FeaturedShelf choices, int index, boolean wait) {
        stopFeatured();
        long request = featureRequest;
        pendingFeatureIndex = wait ? featureIndex : index;
        JSONObject item = choices.items().get(index);
        String art = artId(item);
        String cacheKey = artworkDay(System.currentTimeMillis()) + ":" + art;
        long readyAt = android.os.SystemClock.uptimeMillis() + (wait ? 3500 : 0);
        java.util.function.Consumer<DirectProvider.BrowserArtwork> ready = artwork -> {
            if (request != featureRequest || control != featureControl || !control.isAttachedToWindow()) return;
            featureArtwork = null;
            heroCache.put(cacheKey, artwork);
            featureTimer = () -> {
                featureTimer = null;
                if (request != featureRequest || control != featureControl || !control.isAttachedToWindow()) return;
                if (directoryFocus != null && !directoryFocus.hasFocus()) return;
                if (wait && directoryFocus == null && control.hasFocus()) return;
                featureIndex = index;
                pendingFeatureIndex = index;
                shownFeature = item;
                if (directoryFocus == null) {
                    control.setContentDescription(displayTitle(item) + " · Featured title · OK for details");
                    featurePlay.setEnabled(true);
                    featurePosition.setText((index + 1) + " / " + choices.items().size());
                }
                highlight(item, choices.label());
                scheduleFeature(control, choices);
            };
            control.postDelayed(featureTimer, Math.max(0, readyAt - android.os.SystemClock.uptimeMillis()));
        };
        DirectProvider.BrowserArtwork cached = heroCache.get(cacheKey);
        if (cached != null) ready.accept(cached);
        else featureArtwork = activity.loadBrowserHero(source, art, "", ready);
    }

    private JSONArray localLibraryRows(String id) throws Exception {
        List<JSONObject> items = libraryItems(source.browserTitles(), id, "");
        JSONArray rows = new JSONArray();
        if (items.isEmpty()) return rows;
        items.sort(java.util.Comparator.comparingLong((JSONObject item) -> item.optLong("added")).reversed());
        rows.put(DirectProvider.json("title", "Recently Added",
            "items", new JSONArray(items)));
        items.removeIf(item -> item.optInt("year") <= 0);
        items.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("year")).reversed());
        if (!items.isEmpty())
            rows.put(DirectProvider.json("title", "Recently Released",
                "items", new JSONArray(items)));
        return rows;
    }

    private List<JSONObject> libraryItems(List<JSONObject> catalogue, String id, String query) {
        List<JSONObject> items = new ArrayList<>();
        String needle = query.toLowerCase(Locale.ROOT);
        for (JSONObject item : catalogue) {
            if (!needle.isEmpty() && !item.optString("label").toLowerCase(Locale.ROOT).contains(needle)) continue;
            JSONArray ids = DirectProvider.array(item, "libraries");
            for (int i = 0; i < ids.length(); i++) if (id.equals(ids.optString(i))) {
                items.add(item);
                break;
            }
        }
        return items;
    }

    private void libraryTabs(String active) {
        LinearLayout tabs = row();
        tabs.setGravity(Gravity.CENTER);
        tabs.setTag("media.library.tabs");
        activity.pinBrowserTabs(tabs);
        currentLibraryTabs = tabs;
        for (String name : new String[]{"Recommended", "Library", "Playlists", "Collections", "Categories"}) {
            Runnable open = switch (name) {
                case "Library" -> this::browseLibrary;
                case "Collections" -> this::libraryCollections;
                case "Playlists" -> this::libraryPlaylists;
                case "Categories" -> this::libraryCategories;
                default -> this::libraryHome;
            };
            TextView entry = tab(tabs, name, active.equals(name), open);
            if (active.equals(name)) currentLibraryTab = entry;
            entry.setOnFocusChangeListener((view, focused) -> {
                if (!focused || libraryFeatured == null || shownFeature == null || activeShelf > 0) return;
                featureManual = false;
                highlight(shownFeature, libraryFeatured.label());
                scheduleFeature(featureControl, libraryFeatured);
            });
            entry.setOnKeyListener((view, key, event) -> {
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_UP)) return true;
                if (!direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN)) return false;
                if (featureControl != null && featureControl.isFocusable()) featureControl.requestFocus();
                else if (libraryContentFocus != null) libraryContentFocus.requestFocus();
                else focusActiveShelf();
                return true;
            });
        }
        currentLibraryTab.requestFocus();
    }

    private record LibraryTile(String name, String art, String playlist, Runnable select) {}
    private record LibraryTileBinding(LibraryTile card, String cover) {}

    private void bindLibraryTile(PosterTile tile, LibraryTile card, String cover) {
        LibraryTileBinding binding = new LibraryTileBinding(card, cover);
        if (!binding.equals(tile.getTag())) {
            tile.setTag(binding);
            tile.bindPortrait(DirectProvider.json("title", card.name(), "artId", cover == null ? "" : cover));
        }
        if (cover != null && !cover.isEmpty()) tile.loadArt();
    }
    private final android.util.LruCache<String, Map<String, List<JSONObject>>> categoryDirectory = new android.util.LruCache<>(8);
    private final android.util.LruCache<String, String> playlistCovers = new android.util.LruCache<>(40);
    private JSONArray playlistDirectory;
    private final java.util.Set<String> playlistCoverPending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void libraryCategories() {
        screen("", this::libraryHome);
        String id = selectedLibrary.optString("id");
        buildHero(selectedLibrary.optString("name"), 0.28f);
        libraryTabs("Categories");
        java.util.function.Consumer<Map<String, List<JSONObject>>> display = categories -> {
            List<LibraryTile> tiles = new ArrayList<>();
            categories.forEach((name, items) -> tiles.add(new LibraryTile(name, artId(items.get(0)), "",
                () -> librarySubset("Categories", id + ":category:" + name, name, this::libraryCategories, () -> items))));
            libraryTileGrid(id + ":categories", tiles, "This library has no categories.");
        };
        String cacheKey = id + "/" + artworkDay(System.currentTimeMillis());
        var cached = categoryDirectory.get(cacheKey);
        if (cached != null) { display.accept(cached); return; }
        activity.load(() -> {
            Map<String, List<JSONObject>> categories = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (JSONObject item : libraryItems(source.browserTitles(), id, "")) {
                for (String raw : item.optString("genre").split("\\|")) {
                    String name = raw.trim();
                    if (!name.isEmpty()) categories.computeIfAbsent(name, ignored -> new ArrayList<>()).add(item);
                }
            }
            return categories;
        }, result -> {
            @SuppressWarnings("unchecked") Map<String, List<JSONObject>> categories = (Map<String, List<JSONObject>>)result;
            categoryDirectory.put(cacheKey, categories);
            display.accept(categories);
        });
    }

    private void libraryPlaylists() {
        screen("", this::libraryHome);
        String id = selectedLibrary.optString("id");
        buildHero(selectedLibrary.optString("name"), 0.28f);
        libraryTabs("Playlists");
        java.util.function.Consumer<JSONArray> display = entries -> {
            List<LibraryTile> tiles = new ArrayList<>();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                String name = entry.optString("name"), playlist = entry.optString("id");
                tiles.add(new LibraryTile(name, "", playlist, () ->
                    librarySubset("Playlists", id + ":playlist:" + playlist, name, this::libraryPlaylists, () -> {
                        java.util.Set<String> titles = new java.util.HashSet<>();
                        for (JSONObject item : libraryItems(source.browserTitles(), id, "")) titles.add(item.optString("artId"));
                        titles.remove("");
                        return source.provider.browserPlaylist(playlist, titles);
                    })));
            }
            libraryTileGrid(id + ":playlists", tiles, "This account has no video playlists.");
        };
        if (playlistDirectory != null) { display.accept(playlistDirectory); return; }
        activity.load(source.provider::videoPlaylists, result -> {
            playlistDirectory = (JSONArray)result;
            display.accept(playlistDirectory);
        });
    }

    private void libraryTileGrid(String key, List<LibraryTile> cards, String empty) {
        if (cards.isEmpty()) { activity.message(empty); return; }
        android.widget.GridView grid = new android.widget.GridView(activity);
        grid.setTag("media.library.tiles");
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setSelector(android.R.color.transparent);
        int width = Math.max(dp(110), (browserWidth() - dp(32)) / 3);
        android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override public int getCount() { return cards.size(); }
            @Override public LibraryTile getItem(int position) { return cards.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                LibraryTile card = getItem(position);
                PosterTile tile = recycled instanceof PosterTile poster ? poster :
                    new PosterTile(DirectProvider.json("title", card.name()), width, width * 9 / 16, true, false);
                String cover = card.playlist().isEmpty() ? card.art() : playlistCovers.get(card.playlist());
                bindLibraryTile(tile, card, cover);
                tile.setFocusable(false);
                tile.showFocus(grid.hasFocus() && position == grid.getSelectedItemPosition());
                if (cover == null && playlistCoverPending.add(card.playlist())) activity.load(() -> {
                    String art;
                    try { art = source.provider.browserPlaylistCover(card.playlist()); }
                    catch (Exception unavailable) { art = ""; }
                    playlistCovers.put(card.playlist(), art);
                    playlistCoverPending.remove(card.playlist());
                    return art;
                }, result -> {
                    if (!grid.isAttachedToWindow()) return;
                    for (int i = 0; i < grid.getChildCount(); i++) {
                        if (grid.getChildAt(i) instanceof PosterTile visible &&
                            visible.getTag() instanceof LibraryTileBinding bound &&
                            bound.card().playlist().equals(card.playlist())) {
                            bindLibraryTile(visible, bound.card(), (String) result);
                        }
                    }
                });
                return tile;
            }
        };
        grid.setAdapter(adapter);
        libraryContentFocus = grid;
        activity.mountBrowserCatalogue(grid);
        grid.setOnItemClickListener((parent, view, position, id) -> {
            cataloguePositions.put(key, position);
            cards.get(position).select().run();
        });
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View child, int position, long id) {
                cataloguePositions.put(key, position);
                for (int i = 0; i < grid.getChildCount(); i++) if (grid.getChildAt(i) instanceof PosterTile tile)
                    tile.showFocus(tile == child && grid.hasFocus());
            }
        });
        grid.setOnFocusChangeListener((view, focused) -> {
            if (grid.getSelectedView() instanceof PosterTile tile) tile.showFocus(focused);
        });
        grid.setSelection(Math.min(cards.size() - 1, cataloguePositions.getOrDefault(key, 0)));
        grid.setOnKeyListener((view, keyCode, event) -> {
            int index = grid.getSelectedItemPosition();
            if (direction(keyCode, event, android.view.KeyEvent.KEYCODE_DPAD_UP) && index < 3)
                return currentLibraryTab.requestFocus();
            return direction(keyCode, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT) && index % 3 == 0 &&
                sidebarTarget.requestFocus();
        });
    }

    private interface Subset { List<JSONObject> load() throws Exception; }

    private void librarySubset(String tab, String key, String name, Runnable back, Subset subset) {
        screen("", back);
        buildHero(name, 0.28f);
        libraryTabs(tab);
        Catalogue catalogue = new Catalogue(offset -> new CatalogueBatch(subset.load(), -1));
        Runnable reopen = () -> librarySubset(tab, key, name, back, subset);
        Catalogue cached = catalogueCache.get(key);
        if (cached != null) { catalogueGrid(key, cached, null, reopen); return; }
        activity.load(() -> catalogue.page.load(0), result -> {
            catalogue.append((CatalogueBatch)result);
            if (!tab.equals("Playlists")) catalogueCache.put(key, catalogue);
            catalogueGrid(key, catalogue, null, reopen);
        });
    }

    private void showLibraryTabs(boolean visible) {
        LinearLayout tabs = currentLibraryTabs;
        if (tabs == null || libraryTabsVisible == visible) return;
        libraryTabsVisible = visible;
        if (libraryTabAnimation != null) libraryTabAnimation.cancel();
        ViewGroup.LayoutParams size = tabs.getLayoutParams();
        int full = dp(36);
        int start = tabs.getVisibility() == View.GONE ? 0 : size.height < 0 ? full : size.height;
        tabs.setVisibility(View.VISIBLE);
        libraryTabAnimation = android.animation.ValueAnimator.ofInt(start, visible ? full : 0);
        libraryTabAnimation.setDuration(145);
        libraryTabAnimation.addUpdateListener(animation -> {
            size.height = (int)animation.getAnimatedValue();
            tabs.setAlpha(size.height / (float)full);
            tabs.requestLayout();
            if (size.height == 0 && !libraryTabsVisible) tabs.setVisibility(View.GONE);
        });
        libraryTabAnimation.start();
    }

    private record CatalogueBatch(List<JSONObject> items, int next) {}
    private interface CataloguePage { CatalogueBatch load(int offset) throws Exception; }
    private static final class Catalogue {
        final List<JSONObject> items = new ArrayList<>();
        final CataloguePage page;
        final java.util.Set<String> uniqueItems;
        int next;
        boolean loading;

        Catalogue(CataloguePage page) { this(page, false); }

        Catalogue(CataloguePage page, boolean unique) {
            this.page = page;
            uniqueItems = unique ? new java.util.HashSet<>() : null;
        }

        void append(CatalogueBatch batch) {
            if (uniqueItems == null) items.addAll(batch.items());
            else for (JSONObject item : batch.items()) {
                if (uniqueItems.add(item.optString("itemId"))) items.add(item);
            }
            next = batch.next();
        }
    }
    private final android.util.LruCache<String, Catalogue> catalogueCache = new android.util.LruCache<>(10);
    private final Map<String, Integer> cataloguePositions = new LinkedHashMap<>();
    private final Map<String, Integer> catalogueTopOffsets = new LinkedHashMap<>();

    private void libraryCollections() {
        openCatalogue(true, null, this::libraryHome);
    }

    private void browseLibrary() {
        openCatalogue(false, null, this::libraryHome);
    }

    private void openCatalogue(boolean collections, JSONObject collection, Runnable back) {
        boolean isContents = collection != null;
        if (!isContents) section = "Library";
        String id = isContents ? "" : selectedLibrary.optString("id");
        String key = isContents ? "items:" + collection.optString("itemId") :
            id + (collections ? ":collections" : ":library:" + librarySort + ":" + libraryOrderPrefs().getString(libraryOrderKey() + ":sort-field:" + id, "") +
                ":" + libraryOrderPrefs().getBoolean(libraryOrderKey() + ":sort-desc:" + id, false) + ":" + librarySearch);
        Runnable reopen = () -> openCatalogue(collections, collection, back);
        screen("", back);
        if (isContents || collections)
            buildHero(isContents ? displayTitle(collection) : selectedLibrary.optString("name"), 0.28f);
        else activity.hideEmptyBrowserStatus();
        if (isContents) highlight(collection, "Collection");
        else libraryTabs(collections ? "Collections" : "Library");

        LinearLayout filters = row();
        activity.addSetupControl(filters);
        TextView jump = null;
        boolean television = !isContents && selectedLibrary.optBoolean("tv");
        int sort = librarySort;
        String fieldPreference = libraryOrderKey() + ":sort-field:" + id;
        String directionPreference = libraryOrderKey() + ":sort-desc:" + id;
        String serverSort = libraryOrderPrefs().getString(fieldPreference, "");
        boolean descending = libraryOrderPrefs().getBoolean(directionPreference, false);
        String query = librarySearch;
        if (!collections && !isContents) {
            jump = tab(filters, query.isEmpty() ? "Search library" : "Search: " + query, false,
                () -> search(query, value -> { librarySearch = value; browseLibrary(); }));
            if (!query.isEmpty()) tab(filters, "Clear search", false, () -> { librarySearch = ""; browseLibrary(); });
            tab(filters, "Sort by", false, () -> {
                long generation = pageGeneration;
                List<DirectProvider.LibrarySort> cached = availableLibrarySorts.get(id);
                if (cached != null) {
                    chooseLibrarySort(cached, fieldPreference, directionPreference);
                    return;
                }
                activity.load(() -> source.provider.librarySorts(id, television), result -> {
                    @SuppressWarnings("unchecked") var options = (List<DirectProvider.LibrarySort>) result;
                    availableLibrarySorts.put(id, options);
                    if (generation == pageGeneration) chooseLibrarySort(options, fieldPreference, directionPreference);
                });
            });
        }
        TextView filtersEntry = jump;
        Catalogue cached = catalogueCache.get(key);
        if (cached != null) {
            catalogueGrid(key, cached, filtersEntry, reopen);
            return;
        }
        FrameLayout pending = placeholders();
        Catalogue catalogue = new Catalogue(offset -> {
            if (isContents) return new CatalogueBatch(source.provider.plex()
                ? source.provider.plexBrowserCollection(collection.optString("itemId"))
                : source.provider.jellyfinBrowserCollection(collection.optString("itemId")), -1);
            if (collections) {
                DirectProvider.LibraryPage batch = source.provider.browserLibraryCollections(id, offset, 36);
                return new CatalogueBatch(batch.items, batch.next);
            }
            if (!serverSort.isEmpty()) {
                DirectProvider.LibraryPage batch = source.provider.browserSortedLibraryPage(id, television, query,
                    offset, 36, serverSort, descending);
                return new CatalogueBatch(batch.items, batch.next);
            }
            if (source.provider.plex()) {
                DirectProvider.LibraryPage batch = source.provider.plexLibraryPage(id, television, query, offset, 36, sort);
                return new CatalogueBatch(batch.items, batch.next);
            }
            String field = switch (sort) {
                case 1 -> "ProductionYear";
                case 2 -> "DateCreated";
                default -> "SortName";
            };
            try {
                DirectProvider.LibraryPage batch = source.provider.browserSortedLibraryPage(
                    id, television, query, offset, 36, field, sort != 0);
                return new CatalogueBatch(batch.items, batch.next);
            } catch (java.net.SocketTimeoutException | java.net.ConnectException |
                     java.net.UnknownHostException | java.net.NoRouteToHostException offline) {
                if (offset != 0) throw offline;
                // Keep the previously authenticated local catalogue usable on connection failures.
                List<JSONObject> items = libraryItems(source.browserTitles(), id, query);
                items.sort(java.util.Comparator.comparing(item -> item.optString("label"), String.CASE_INSENSITIVE_ORDER));
                switch (sort) {
                    case 1 -> items.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("year")).reversed());
                    case 2 -> items.sort(java.util.Comparator.comparingLong((JSONObject item) -> item.optLong("added")).reversed());
                    case 3 -> java.util.Collections.reverse(items);
                    default -> { }
                }
                return new CatalogueBatch(items, -1);
            }
        }, !isContents);
        activity.load(() -> catalogue.page.load(0), data -> {
            pending.setVisibility(View.GONE);
            catalogue.append((CatalogueBatch)data);
            catalogueCache.put(key, catalogue);
            catalogueGrid(key, catalogue, filtersEntry, reopen);
        });
    }

    private void chooseLibrarySort(List<DirectProvider.LibrarySort> options, String field, String direction) {
        String selected = libraryOrderPrefs().getString(field, "");
        String[] names = options.stream().map(DirectProvider.LibrarySort::label).toArray(String[]::new);
        int checked = -1;
        for (int i = 0; i < options.size(); i++) if (options.get(i).key().equals(selected)) checked = i;
        TvTheme.dialog(activity).setTitle("Sort by").setSingleChoiceItems(names, checked, (picker, index) -> {
            picker.dismiss();
            TvTheme.dialog(activity).setTitle(names[index])
                .setItems(new String[]{"Ascending", "Descending"}, (order, choice) -> {
                    libraryOrderPrefs().edit().putString(field, options.get(index).key())
                        .putBoolean(direction, choice == 1).apply();
                    browseLibrary();
                }).setNegativeButton("Back", null).show();
        }).setNegativeButton("Back", null).show();
    }
    private void catalogueGrid(String key, Catalogue catalogue, TextView jump, Runnable reopen) {
        catalogueGrid(key, catalogue, jump, reopen, null);
    }

    private void catalogueGrid(String key, Catalogue catalogue, TextView jump, Runnable reopen, FrameLayout host) {
        List<JSONObject> items = catalogue.items;
        if (items.isEmpty()) {
            activity.message("No matching titles.");
            return;
        }
        boolean watchlistGrid = key.startsWith("watchlist:");
        int columns = watchlistGrid ? 6 : browserColumns();
        int width = Math.max(dp(70), browserWidth() / columns - dp(12));
        android.widget.GridView grid = new android.widget.GridView(activity);
        grid.setTag("media.catalogue");
        grid.setNumColumns(columns);
        grid.setColumnWidth(width);
        grid.setStretchMode(android.widget.GridView.STRETCH_SPACING);
        grid.setVerticalSpacing(dp(12));
        grid.setPadding(0, dp(5), 0, dp(14));
        grid.setClipToPadding(false);
        grid.setSelector(android.R.color.transparent);
        android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public JSONObject getItem(int position) { return items.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                PosterTile tile = recycled instanceof PosterTile poster ? poster :
                    new PosterTile(getItem(position), width, width * 3 / 2, false, false);
                tile.bindPortrait(getItem(position));
                tile.setFocusable(false);
                tile.showFocus(position == grid.getSelectedItemPosition() && grid.hasFocus());
                tile.loadArt();
                return tile;
            }
        };
        grid.setAdapter(adapter);
        libraryContentFocus = jump == null ? grid : jump;
        LinearLayout body = row();
        body.setGravity(Gravity.TOP);
        body.addView(grid, new LinearLayout.LayoutParams(0, -1, 1));
        TextView[] alphabet = jump == null ? new TextView[0] : mountAlphabet(body, grid, catalogue, adapter);
        if (host == null) activity.mountBrowserCatalogue(body);
        else host.addView(body, new FrameLayout.LayoutParams(-1, -1));
        grid.setOnItemClickListener((parent, child, position, id) -> {
            cataloguePositions.put(key, position);
            int safeTop = Math.max(grid.getPaddingTop(),
                Math.min(child.getTop(), grid.getHeight() - grid.getPaddingBottom() - child.getHeight()));
            catalogueTopOffsets.put(key, safeTop - grid.getPaddingTop());
            JSONObject selected = items.get(position);
            if (selected.optBoolean("watchlistUnavailable")) watchlist(selected);
            else openTitle(selected, reopen);
        });
        grid.setOnItemLongClickListener((parent, child, position, id) -> {
            JSONObject selected = items.get(position);
            if (selected.optBoolean("watchlistUnavailable")) watchlist(selected);
            else contextOptions(selected, reopen);
            return true;
        });
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View child, int position, long id) {
                cataloguePositions.put(key, position);
                for (int i = 0; i < grid.getChildCount(); i++) if (grid.getChildAt(i) instanceof PosterTile tile)
                    tile.showFocus(tile == child && grid.hasFocus());
                if (!key.contains(":library:") && !key.startsWith("search:")) highlight(items.get(position), "");
                if (position >= items.size() - columns * (watchlistGrid ? 1 : 2)) {
                    if (host == null) loadCataloguePage(catalogue, grid, adapter, "");
                    else loadSearchPage(catalogue, grid, adapter);
                }
            }
        });
        grid.setOnFocusChangeListener((view, focused) -> {
            if (grid.getSelectedView() instanceof PosterTile tile) tile.showFocus(focused);
        });
        grid.setOnKeyListener((view, pressed, event) -> {
            if (alphabet.length > 0 && (direction(pressed, event, android.view.KeyEvent.KEYCODE_MENU) ||
                direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_RIGHT) &&
                (grid.getSelectedItemPosition() % columns == columns - 1 || grid.getSelectedItemPosition() == items.size() - 1))) {
                int selected = Math.max(0, grid.getSelectedItemPosition());
                String group = alphabetGroup(items.get(selected));
                return alphabet[group.equals("#") ? 0 : group.charAt(0) - 'A' + 1].requestFocus();
            }
            if (direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT) &&
                grid.getSelectedItemPosition() % columns == 0) return watchlistGrid || sidebarTarget.requestFocus();
            if (direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_UP) &&
                grid.getSelectedItemPosition() < columns) {
                if (jump != null) jump.requestFocus();
                else if (currentLibraryTab != null) currentLibraryTab.requestFocus();
                return true;
            }
            return false;
        });
        if (jump != null) jump.setOnKeyListener((view, pressed, event) -> {
            if (direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_UP) && currentLibraryTab != null)
                return currentLibraryTab.requestFocus();
            return direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN) && grid.requestFocus();
        });
        if (host == null) grid.requestFocus();
        int position = Math.min(items.size() - 1, cataloguePositions.getOrDefault(key, 0));
        grid.setSelectionFromTop(position, catalogueTopOffsets.getOrDefault(key, 0));
        grid.post(() -> {
            View selected = grid.getSelectedView();
            if (selected == null) return;
            int top = selected.getTop() - grid.getPaddingTop();
            int bottom = selected.getBottom() - grid.getHeight() + grid.getPaddingBottom();
            if (top < 0 || bottom > 0) grid.smoothScrollBy(top < 0 ? top : bottom, 160);
        });
    }

    private TextView[] mountAlphabet(LinearLayout body, android.widget.GridView grid, Catalogue catalogue,
                                     android.widget.BaseAdapter adapter) {
        android.widget.ScrollView rail = new android.widget.ScrollView(activity);
        rail.setTag("media.alphabet");
        rail.setVerticalScrollBarEnabled(false);
        rail.setFocusable(false);
        LinearLayout letters = new LinearLayout(activity);
        letters.setOrientation(LinearLayout.VERTICAL);
        rail.addView(letters);
        body.addView(rail, new LinearLayout.LayoutParams(dp(38), -1));
        TextView[] entries = new TextView[27];
        for (int i = 0; i < entries.length; i++) {
            String letter = i == 0 ? "#" : Character.toString((char)('A' + i - 1));
            TextView tile = label(letter, 14, TvTheme.primary());
            tile.setTextColor(menuText(false));
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(0, 0, 0, 0);
            tile.setBackground(focus(false));
            tile.setFocusable(true);
            tile.setContentDescription("Jump to " + letter);
            letters.addView(tile, new LinearLayout.LayoutParams(-1, dp(23)));
            entries[i] = tile;
            tile.setOnClickListener(view -> {
                grid.requestFocus();
                int position = firstInGroup(catalogue.items, letter);
                if (position >= 0) grid.setSelectionFromTop(position, 0);
                else loadCataloguePage(catalogue, grid, adapter, letter);
            });
            int index = i;
            tile.setOnKeyListener((view, key, event) -> {
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT)) { grid.requestFocus(); return true; }
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) return true;
                boolean up = direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_UP);
                if (!up && !direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN)) return false;
                int next = index + (up ? -1 : 1);
                if (next >= 0 && next < entries.length) entries[next].requestFocus();
                return true;
            });
        }
        return entries;
    }

    private int firstInGroup(List<JSONObject> titles, String group) {
        for (int i = 0; i < titles.size(); i++) if (alphabetGroup(titles.get(i)).equals(group)) return i;
        return -1;
    }

    private void loadSearchPage(Catalogue catalogue, android.widget.GridView grid, android.widget.BaseAdapter adapter) {
        if (catalogue.loading || catalogue.next < 0 || !grid.isAttachedToWindow()) return;
        catalogue.loading = true;
        int offset = catalogue.next;
        DirectProvider.PlaybackRequest connection = new DirectProvider.PlaybackRequest();
        class PageAttachment implements View.OnAttachStateChangeListener {
            java.util.concurrent.Future<?> request;

            @Override public void onViewAttachedToWindow(View view) {}

            @Override public void onViewDetachedFromWindow(View view) {
                request.cancel(true);
                activity.disconnectBrowserRequest(connection);
                catalogue.loading = false;
                view.removeOnAttachStateChangeListener(this);
            }
        }
        PageAttachment attachment = new PageAttachment();
        attachment.request = activity.loadBrowserSearch(() -> {
            if (!connection.begin()) return null;
            try { return catalogue.page.load(offset); }
            catch (Exception unavailable) { return null; }
            finally { connection.end(); }
        }, response -> {
            grid.removeOnAttachStateChangeListener(attachment);
            catalogue.loading = false;
            if (!grid.isAttachedToWindow()) return;
            if (response instanceof CatalogueBatch batch) {
                catalogue.append(batch);
                adapter.notifyDataSetChanged();
            } else activity.message("Could not load more search results.");
        });
        grid.addOnAttachStateChangeListener(attachment);
    }
    private void loadCataloguePage(Catalogue catalogue, android.widget.GridView grid,
                                   android.widget.BaseAdapter adapter, String group) {
        if (catalogue.loading) {
            if (!group.isEmpty()) grid.postDelayed(() -> {
                if (!grid.isAttachedToWindow()) return;
                int found = firstInGroup(catalogue.items, group);
                if (found >= 0) grid.setSelection(found);
                else loadCataloguePage(catalogue, grid, adapter, group);
            }, 180);
            return;
        }
        if (catalogue.next < 0) {
            if (!group.isEmpty()) activity.message("No titles under " + group + ".");
            return;
        }
        catalogue.loading = true;
        int start = catalogue.next;
        java.util.Set<String> seen = catalogue.uniqueItems == null ? null : java.util.Set.copyOf(catalogue.uniqueItems);
        activity.load(() -> {
            try {
                CatalogueBatch batch = catalogue.page.load(start);
                if (group.isEmpty()) {
                    for (int skipped = 0; seen != null && skipped < 8 && batch.next() >= 0 &&
                            grid.isAttachedToWindow() && batch.items().stream().allMatch(item -> seen.contains(item.optString("itemId"))); skipped++) {
                        batch = catalogue.page.load(batch.next());
                    }
                    return batch;
                }
                List<JSONObject> result = new ArrayList<>(batch.items());
                int next = batch.next();
                while (next >= 0 && firstInGroup(result, group) < 0 && grid.isAttachedToWindow()) {
                    batch = catalogue.page.load(next);
                    result.addAll(batch.items());
                    next = batch.next();
                }
                return new CatalogueBatch(result, next);
            } catch (Exception unavailable) { return null; }
            finally { activity.runOnUiThread(() -> catalogue.loading = false); }
        }, data -> {
            if (!(data instanceof CatalogueBatch batch)) {
                activity.message("Could not load more titles.");
                return;
            }
            catalogue.append(batch);
            adapter.notifyDataSetChanged();
            if (!group.isEmpty()) {
                int position = firstInGroup(catalogue.items, group);
                if (position >= 0) grid.setSelection(position);
                else activity.message("No titles under " + group + ".");
            }
        });
    }

    private String alphabetGroup(JSONObject item) {
        String name = java.text.Normalizer.normalize(item.optString("label", displayTitle(item)).strip(),
            java.text.Normalizer.Form.NFD).toUpperCase(Locale.ROOT);
        return name.isEmpty() || name.charAt(0) < 'A' || name.charAt(0) > 'Z' ? "#" : name.substring(0, 1);
    }

    private void browse() {
        screen("", this::focusPrimarySidebar);
        activity.hideEmptyBrowserStatus();
        LinearLayout filters = row();
        filters.setPadding(dp(4), dp(5), dp(4), dp(5));
        filters.setClipChildren(false);
        activity.addSetupControl(filters);
        action(filters, library.isEmpty() ? "All libraries" : libraries.get(library), !library.isEmpty(), this::chooseLibrary);
        action(filters, type == 1 ? "Films" : type == 2 ? "TV shows" : "All media", type != 0, this::chooseType);
        action(filters, genre.isEmpty() ? "Genre" : genre, !genre.isEmpty(), this::chooseGenre);
        action(filters, "Search", !search.isEmpty(), this::search);
        action(filters, ascending ? "A–Z" : "Z–A", false, () -> {
            ascending = !ascending;
            resetPage();
        });
        if (!search.isEmpty()) activity.button("Clear search · " + search, () -> { search = ""; resetPage(); });

        List<JSONObject> results = new ArrayList<>();
        for (JSONObject title : titles) if (matches(title)) results.add(title);
        if (!ascending) java.util.Collections.reverse(results);
        int columns = browserColumns();
        int pageSize = columns * PAGE_ROWS;
        int pages = Math.max(1, (results.size() + pageSize - 1) / pageSize);
        page = Math.min(page, pages - 1);
        if (results.isEmpty()) {
            activity.heading("No matching titles", TvTheme.EPISODE, TvTheme.secondary());
            filters.getChildAt(0).requestFocus();
            return;
        }
        activity.heading(results.size() + (results.size() == 1 ? " title" : " titles") +
            (pages > 1 ? "  ·  Page " + (page + 1) + " of " + pages : ""), TvTheme.META, TvTheme.secondary());
        int start = page * pageSize;
        View initial = grid(results.subList(start, Math.min(start + pageSize, results.size())), columns, this::browse);
        if (pages > 1) {
            LinearLayout pager = row();
            activity.addSetupControl(pager);
            if (page > 0) action(pager, "Previous page", false, () -> { page--; selectedTitle = ""; browse(); });
            if (page + 1 < pages) action(pager, "Next page", false, () -> { page++; selectedTitle = ""; browse(); });
        }
        if (initial != null) initial.requestFocus();
    }

    private int browserWidth() {
        return activity.getResources().getDisplayMetrics().widthPixels - dp(142);
    }

    private int browserColumns() {
        return Math.max(3, Math.min(8, browserWidth() / dp(138)));
    }

    private View grid(List<JSONObject> items, int columns, Runnable previous) {
        View initial = null;
        int width = Math.max(dp(70), browserWidth() / columns - dp(12));
        int height = width * 3 / 2;
        for (int start = 0; start < items.size(); start += columns) {
            LinearLayout tiles = row();
            tiles.setClipChildren(false);
            tiles.setClipToPadding(false);
            activity.addSetupControl(tiles);
            for (int column = 0; column < columns; column++) {
                int index = start + column;
                JSONObject entry = index < items.size() ? items.get(index) : null;
                View tile = new View(activity);
                if (entry != null) {
                    boolean landscape = "episode".equals(entry.optString("mediaType"));
                    PosterTile poster = new PosterTile(entry, width, landscape ? width * 9 / 16 : height, landscape, false);
                    poster.loadArt();
                    poster.setOnFocusChangeListener((view, focused) -> poster.showFocus(focused));
                    poster.setOnClickListener(view -> {
                        selectedTitle = entry.optString("key");
                        openTitle(entry, previous);
                    });
                    poster.setOnLongClickListener(view -> { contextOptions(entry, previous); return true; });
                    if (column == 0) poster.setOnKeyListener((view, key, event) ->
                        key == android.view.KeyEvent.KEYCODE_DPAD_LEFT && event.getAction() == android.view.KeyEvent.ACTION_DOWN &&
                            sidebarTarget.requestFocus());
                    tile = poster;
                }
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                size.setMarginEnd(dp(9));
                size.bottomMargin = dp(10);
                tiles.addView(tile, size);
                if (entry != null && (initial == null || entry.optString("key").equals(selectedTitle))) initial = tile;
            }
        }
        return initial;
    }

    private boolean matches(JSONObject title) {
        boolean television = title.optBoolean("tv");
        if ((type == 1 && television) || (type == 2 && !television) ||
            !title.optString("label").toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT)) ||
            (!genre.isEmpty() && !title.optString("genre").toLowerCase(Locale.ROOT)
                .contains("|" + genre.toLowerCase(Locale.ROOT) + "|"))) return false;
        if (library.isEmpty()) return true;
        JSONArray ids = DirectProvider.array(title, "libraries");
        for (int i = 0; i < ids.length(); i++) if (library.equals(ids.optString(i))) return true;
        return false;
    }

    private void openCollection(JSONObject item, Runnable previous) {
        openCatalogue(true, item, previous);
    }

    private final android.util.LruCache<String, JSONObject> episodeDetails = new android.util.LruCache<>(16);
    private final Map<String, Map<Integer, List<JSONObject>>> showSeasons = new LinkedHashMap<>();
    private final Map<String, Integer> showTabs = new LinkedHashMap<>();
    private final Map<String, String> requestedEpisodes = new LinkedHashMap<>();

    private void series(JSONObject title, Runnable previous) {
        String id = artId(title);
        Map<Integer, List<JSONObject>> cached = showSeasons.get(id);
        if (cached != null) {
            screen("", previous);
            landingKey = "series:" + id;
            new EpisodeLanding(title, cached, previous, buildHero(displayTitle(title), 0.56f, true)).render();
            return;
        }
        long request = ++seriesRequest;
        activity.load(() -> {
            Map<Integer, List<JSONObject>> seasons = new TreeMap<>();
            activity.awaitBrowserProgress(source);
            List<JSONObject> entries;
            if (source.provider.plex()) entries = source.provider.plexBrowserEpisodes(id);
            else {
                try { entries = source.provider.jellyfinBrowserEpisodes(id); }
                catch (Exception unavailable) { entries = source.seriesEpisodes(id); }
            }
            for (JSONObject episode : entries) {
                int season = episode.optInt("season", -1);
                if (season >= 0) seasons.computeIfAbsent(season, key -> new ArrayList<>()).add(episode);
            }
            return seasons;
        }, result -> {
            @SuppressWarnings("unchecked")
            Map<Integer, List<JSONObject>> seasons = (Map<Integer, List<JSONObject>>)result;
            showSeasons.put(id, seasons);
            if (request == seriesRequest) series(title, previous);
        });
    }

    private FrameLayout placeholders() {
        FrameLayout placeholder = new FrameLayout(activity);
        LinearLayout shapes = row();
        int width = Math.max(dp(55), (browserWidth() - dp(90)) / 7);
        for (int i = 0; i < 7; i++) {
            View shape = new View(activity);
            shape.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 4));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, width * 3 / 2);
            size.setMarginEnd(dp(12));
            shapes.addView(shape, size);
        }
        placeholder.addView(shapes);
        activity.addSetupControl(placeholder);
        return placeholder;
    }

    private int initialSeason(Map<Integer, List<JSONObject>> seasons) {
        int first = seasons.containsKey(1) ? 1 : seasons.keySet().stream().filter(season -> season > 0)
            .findFirst().orElse(seasons.keySet().iterator().next());
        boolean history = false;
        for (Map.Entry<Integer, List<JSONObject>> season : seasons.entrySet()) {
            if (season.getKey() == 0 && first > 0) continue;
            for (JSONObject episode : season.getValue()) {
                if (episode.optLong("resumeMs") > 0 && !episode.optBoolean("watched")) {
                    String position = "show:" + artId(episode) + "/" + season.getKey();
                    activeItems.put(position, season.getValue().indexOf(episode));
                    return season.getKey();
                }
                history |= episode.optBoolean("watched");
            }
        }
        if (history) for (Map.Entry<Integer, List<JSONObject>> season : seasons.entrySet()) {
            if (season.getKey() == 0 && first > 0) continue;
            for (int i = 0; i < season.getValue().size(); i++) {
                JSONObject episode = season.getValue().get(i);
                if (episode.optBoolean("watched")) continue;
                activeItems.put("show:" + artId(episode) + "/" + season.getKey(), i);
                return season.getKey();
            }
        }
        return first;
    }

    private void playSeriesEpisode(JSONObject episode, List<JSONObject> queue, Runnable reopen) {
        int index = -1;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).optString("itemId").equals(episode.optString("itemId"))) {
                index = i;
                break;
            }
        }
        JSONObject following = index >= 0 && index + 1 < queue.size() ? queue.get(index + 1) : null;
        activity.playBrowserMedia(source, withBrowserTracks(episode), false, reopen,
            following == null ? null : () -> playSeriesEpisode(following, queue, reopen));
    }


    private final class LandingRow {
        final LinearLayout panel = new LinearLayout(activity);
        final LinearLayout strip = row();
        final BrowserStrip scroll = new BrowserStrip();
        final List<View> tiles = new ArrayList<>();
        final Map<View, Runnable> artwork = new LinkedHashMap<>();
        final Map<View, Runnable> portraits = new LinkedHashMap<>();
        Runnable moreTiles;
        int selected;
        java.util.function.BooleanSupplier up;
        java.util.function.BooleanSupplier down;

        LandingRow(LinearLayout parent, String name) {
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(12), dp(18), dp(12), dp(8));
            panel.setClipChildren(false);
            panel.setClipToPadding(false);
            panel.addView(label(name, TvTheme.EPISODE, TvTheme.primary()));
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setFocusable(false);
            scroll.setClipToPadding(false);
            strip.setGravity(Gravity.TOP);
            strip.setClipChildren(false);
            strip.setPadding(dp(10), dp(10), dp(12), dp(8));
            scroll.addView(strip);
            panel.addView(scroll);
            panel.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                loadVisible());
            android.view.ViewTreeObserver.OnScrollChangedListener load = this::loadVisible;
            panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    view.getViewTreeObserver().addOnScrollChangedListener(load);
                }
                @Override public void onViewDetachedFromWindow(View view) {
                    view.getViewTreeObserver().removeOnScrollChangedListener(load);
                }
            });
            parent.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        }

        void clear() {
            scroll.rewind();
            strip.removeAllViews();
            tiles.clear();
            artwork.clear();
            portraits.clear();
            moreTiles = null;
            selected = 0;
        }

        boolean requestSelected() {
            return !tiles.isEmpty() && tiles.get(Math.min(selected, tiles.size() - 1)).requestFocus();
        }

        void lazy(View tile, Runnable loader) {
            artwork.put(tile, loader);
            if (artwork.size() == 1) panel.post(this::loadVisible);
        }

        void loadVisible() {
            if ((artwork.isEmpty() && portraits.isEmpty()) || !scroll.getGlobalVisibleRect(new android.graphics.Rect())) return;
            int left = scroll.getScrollX();
            int right = left + scroll.getWidth();
            portraits.forEach((tile, load) -> {
                if (!(tile.getTag() instanceof ImageView photo)) return;
                if (tile.getRight() <= left || tile.getLeft() >= right) releasePersonPhoto(photo);
                else load.run();
            });
            java.util.Iterator<Map.Entry<View, Runnable>> pending = artwork.entrySet().iterator();
            while (pending.hasNext()) {
                Map.Entry<View, Runnable> entry = pending.next();
                View tile = entry.getKey();
                if (tile.getRight() <= left || tile.getLeft() >= right) continue;
                Runnable work = entry.getValue();
                pending.remove();
                work.run();
            }
        }

        void add(View tile, int width, Runnable click, Runnable focus) {
            int index = tiles.size();
            tiles.add(tile);
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(width, -2);
            bounds.setMarginEnd(dp(20));
            strip.addView(tile, bounds);
            tile.setFocusable(true);
            tile.setOnClickListener(view -> click.run());
            tile.setOnFocusChangeListener((view, hasFocus) -> {
                if (view instanceof PosterTile poster) poster.showFocus(hasFocus);
                else if (view.getTag() instanceof View portrait) {
                    portrait.setForeground(hasFocus
                        ? TvTheme.panel(activity, TvTheme.transparent(), mediaGold(), 50) : null);
                } else view.setBackground(hasFocus ? TvTheme.panel(activity, TvTheme.surface(), TvTheme.focus(), 4) : null);
                if (!hasFocus) return;
                selected = index;
                reveal(tile);
                activity.revealBrowserArea(panel, false);
                focus.run();
            });
            tile.setOnKeyListener((view, key, event) -> {
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_UP) && up != null)
                    { up.getAsBoolean(); return true; }
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN) && down != null)
                    { down.getAsBoolean(); return true; }
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT))
                    return index == 0 ? sidebarTarget.requestFocus() : tiles.get(index - 1).requestFocus();
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    if (index + 1 >= tiles.size() && moreTiles != null) moreTiles.run();
                    if (index + 1 < tiles.size()) tiles.get(index + 1).requestFocus();
                    return true;
                }
                return false;
            });
        }

        void restore(View tile, int vertical) {
            if (tile.isAttachedToWindow()) {
                tile.requestFocus();
                activity.restoreBrowserScroll(vertical);
            }
        }
    }

    private static void selectedPoster(PosterTile tile, boolean selected) {
        tile.setSelected(selected);
        String description = tile.getContentDescription().toString();
        String suffix = " · Selected";
        if (selected && !description.endsWith(suffix)) tile.setContentDescription(description + suffix);
        else if (!selected && description.endsWith(suffix))
            tile.setContentDescription(description.substring(0, description.length() - suffix.length()));
        tile.showFocus(tile.hasFocus());
    }

    private final class EpisodeLanding {
        final JSONObject show;
        final Map<Integer, List<JSONObject>> seasons;
        final Runnable previous;
        final String id;
        final LandingRow episodes;
        final LandingRow seasonRow;
        final LandingRow cast;
        final LandingRow crew;
        final TextView play;
        final boolean plexWatchlist;
        final List<JSONObject> queue = new ArrayList<>();
        JSONObject episode;
        int selected;
        long selection;

        EpisodeLanding(JSONObject show, Map<Integer, List<JSONObject>> seasons, Runnable previous, LinearLayout hero) {
            this.show = show;
            this.seasons = seasons;
            this.previous = previous;
            id = artId(show);
            plexWatchlist = activity.browserHasPlexWatchlist(source);
            LinearLayout controls = landingControls(hero);
            play = landingAction(controls, "▶  Play Episode", true, () -> {
                if (episode != null) playSeriesEpisode(episode, queue, this::refresh);
            });
            landingAction(controls, "⋯", false, () -> {
                if (episode != null) contextOptions(episode, this::refresh);
            }).setContentDescription("More Options");
            LinearLayout rows = new LinearLayout(activity);
            rows.setOrientation(LinearLayout.VERTICAL);
            activity.addSetupControl(rows);
            episodes = new LandingRow(rows, "Episodes");
            seasonRow = new LandingRow(rows, "Seasons");
            cast = new LandingRow(rows, "Cast");
            crew = new LandingRow(rows, "Crew");
            cast.panel.setVisibility(View.GONE);
            crew.panel.setVisibility(View.GONE);
            episodes.up = play::requestFocus;
            episodes.down = seasonRow::requestSelected;
            seasonRow.up = () -> {
                boolean focused = episodes.requestSelected();
                if (focused) activity.revealBrowserArea(episodes.panel, true);
                return focused;
            };
            seasonRow.down = () -> cast.requestSelected() || crew.requestSelected();
            cast.up = seasonRow::requestSelected;
            cast.down = crew::requestSelected;
            crew.up = () -> cast.requestSelected() || seasonRow.requestSelected();
            linkActionsDown(controls, episodes::requestSelected);
            new TreeMap<>(seasons).forEach((number, list) -> { if (number > 0) queue.addAll(list); });
        }

        void refresh() {
            showSeasons.remove(id);
            homeRows = null;
            if (episode != null) episodeDetails.remove(episode.optString("itemId"));
            series(show, previous);
        }

        void render() {
            if (seasons.isEmpty()) {
                play.setEnabled(false);
                episodes.panel.setVisibility(View.GONE);
                seasonRow.panel.setVisibility(View.GONE);
                activity.message("No numbered episodes are available.");
                return;
            }
            int remember = showTabs.computeIfAbsent(id, ignored -> initialSeason(seasons));
            selected = seasons.containsKey(remember) ? remember : initialSeason(seasons);
            String requested = requestedEpisodes.remove(id);
            if (requested != null) {
                List<JSONObject> list = seasons.get(selected);
                for (int i = 0; i < list.size(); i++)
                    if (requested.equals(list.get(i).optString("itemId"))) activeItems.put(position(), i);
            }
            int width = dp(110);
            for (Map.Entry<Integer, List<JSONObject>> season : seasons.entrySet()) {
                int number = season.getKey();
                String name = number == 0 ? "Specials" : "Season " + number;
                String seasonArt = season.getValue().get(0).optString("seasonArtId");
                if (seasonArt.isEmpty()) seasonArt = id;
                PosterTile tile = new PosterTile(DirectProvider.json("title", name, "label", name,
                    "itemId", seasonArt, "artId", seasonArt, "mediaType", "season", "seriesId", id, "season", number,
                    "watched", allEpisodesWatched(season.getValue())),
                    width, width * 3 / 2, false, false);
                tile.setOnLongClickListener(view -> { contextOptions(tile.item, this::refresh); return true; });
                seasonRow.add(tile, width, () -> {
                    selected = number;
                    showTabs.put(id, number);
                    for (View view : seasonRow.tiles) selectedPoster((PosterTile)view, view == tile);
                    populateEpisodes();
                }, tile::loadArt);
                if (number == selected) {
                    selectedPoster(tile, true);
                    seasonRow.selected = seasonRow.tiles.size() - 1;
                }
                lazyPoster(tile, seasonRow);
            }
            populateEpisodes();
            if (!resumeEpisodeFocus.remove(id) || !episodes.requestSelected()) play.requestFocus();
        }

        String position() { return "show:" + id + "/" + selected; }

        void populateEpisodes() {
            episodes.clear();
            List<JSONObject> list = seasons.get(selected);
            int width = Math.max(dp(136), (browserWidth() - dp(110)) / 4);
            String position = position();
            for (int i = 0; i < list.size(); i++) {
                JSONObject entry = list.get(i);
                int index = i;
                PosterTile tile = new PosterTile(entry, width, width * 9 / 16, true, true);
                long minutes = entry.optLong("durationMs") / 60000;
                tile.title.setText(entry.optString("title", displayTitle(entry)) + (minutes > 0 ? " · " + minutes + " min" : ""));
                episodes.add(tile, width, () -> {
                    selectEpisode(entry, index);
                    resumeEpisodeFocus.add(id);
                    playSeriesEpisode(entry, queue, this::refresh);
                }, () -> {
                    selectEpisode(entry, index);
                    tile.loadArt();
                });
                tile.setOnLongClickListener(view -> { contextOptions(entry, this::refresh); return true; });
                lazyPoster(tile, episodes);
            }
            episodes.selected = Math.min(list.size() - 1, activeItems.getOrDefault(position, 0));
            selectEpisode(list.get(episodes.selected), episodes.selected);
        }

        void selectEpisode(JSONObject entry, int index) {
            activeItems.put(position(), index);
            for (int i = 0; i < episodes.tiles.size(); i++) selectedPoster((PosterTile)episodes.tiles.get(i), i == index);
            if (episode != null && entry.optString("itemId").equals(episode.optString("itemId"))) return;
            long current = ++selection;
            episode = entry;
            setEpisodeHero(entry);
            if (cast.strip.hasFocus() || crew.strip.hasFocus()) play.requestFocus();
            cast.clear();
            crew.clear();
            cast.panel.setVisibility(View.GONE);
            crew.panel.setVisibility(View.GONE);
            String episodeId = entry.optString("itemId");
            JSONObject saved = episodeDetails.get(episodeId);
            if (saved != null) {
                setEpisodeDetails(saved);
                return;
            }
            episodes.scroll.postDelayed(() -> {
                if (current != selection || !episodes.scroll.isAttachedToWindow()) return;
                activity.load(() -> {
                    try { return source.provider.browserEpisodeDetails(id, episodeId); }
                    catch (Exception unavailable) { return null; }

                }, result -> {
                    if (!(result instanceof JSONObject details)) return;
                    episodeDetails.put(episodeId, details);
                    if (current == selection) setEpisodeDetails(details);
                });
            }, 150);
        }

        void setEpisodeHero(JSONObject item) {
            episode = item;
            play.setText(item.optLong("resumeMs") > 0 ? "▶  Resume Episode" : "▶  Play Episode");
            highlight(item, "");
        }

        void setEpisodeDetails(JSONObject details) {
            setEpisodeHero(details);
            populateCredits(cast, crew, DirectProvider.array(details, "cast"), () -> series(show, previous));
        }
    }

    private void populateCredits(LandingRow cast, LandingRow crew, JSONArray people, Runnable reopen) {
        JSONArray actors = new JSONArray(), production = new JSONArray();
        for (int i = 0; i < people.length(); i++) {
            JSONObject person = people.optJSONObject(i);
            if (person != null) (person.optString("credit").equals("actor") ? actors : production).put(person);
        }
        populateCast(cast, actors, reopen);
        populateCast(crew, production, reopen);
    }

    private void lazyPoster(PosterTile tile, LandingRow row) {
        row.lazy(tile, tile::loadArt);
    }

    private void populateCast(LandingRow cast, JSONArray people, Runnable reopen) {
        cast.clear();
        cast.panel.setVisibility(people.length() == 0 ? View.GONE : View.VISIBLE);
        cast.moreTiles = () -> appendPortraits(cast, people, reopen);
        LandingPosition saved = landingPositions.get(landingKey);
        int restoreIndex = 0;
        if (saved != null && saved.row().contentEquals(((TextView)cast.panel.getChildAt(0)).getText())) {
            for (int i = 0; i < people.length(); i++) {
                JSONObject person = people.optJSONObject(i);
                if (saved.tile().equals(person.optString("name") + " · " + person.optString("role"))) { restoreIndex = i; break; }
            }
        }
        do { cast.moreTiles.run(); } while (cast.moreTiles != null && cast.tiles.size() <= restoreIndex);
    }

    private void appendPortraits(LandingRow cast, JSONArray people, Runnable reopen) {
        int start = cast.tiles.size();
        int end = Math.min(start + 12, people.length());
        for (int i = start; i < end; i++) {
            JSONObject person = people.optJSONObject(i);
            LinearLayout tile = new LinearLayout(activity);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.TOP);
            tile.setPadding(dp(4), dp(4), dp(4), dp(4));
            ImageView photo = new ImageView(activity);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photo.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 50));
            photo.setClipToOutline(true);
            tile.addView(photo, new LinearLayout.LayoutParams(dp(100), dp(100)));
            tile.setTag(photo);
            TextView name = label(person.optString("name"), 15, TvTheme.primary());
            TextView role = label(person.optString("role"), 13, TvTheme.secondary());
            name.setMaxLines(2);
            role.setMaxLines(2);
            name.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            role.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            name.setEllipsize(TextUtils.TruncateAt.END);
            role.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(name, new LinearLayout.LayoutParams(-1, dp(42)));
            tile.addView(role, new LinearLayout.LayoutParams(-1, dp(38)));
            tile.setContentDescription(person.optString("name") + " · " + person.optString("role"));
            cast.add(tile, dp(108), () -> {
                rememberLanding(cast, tile);
                personPage(person, reopen);
            }, () -> requestPersonPhoto(person, photo));
            cast.portraits.put(tile, () -> requestPersonPhoto(person, photo));
            restoreLanding(cast, tile);
        }
        if (end >= people.length()) cast.moreTiles = null;
        cast.panel.post(cast::loadVisible);
    }

    private record LandingPosition(String row, String tile, int vertical) {}
    private final Map<String, LandingPosition> landingPositions = new LinkedHashMap<>();
    private final android.util.LruCache<String, JSONObject> personPages = new android.util.LruCache<>(12);
    private final android.util.LruCache<String, JSONObject> personBiographies = new android.util.LruCache<>(24);
    private String landingKey;

    private void rememberLanding(LandingRow row, View tile) {
        if (landingKey != null) landingPositions.put(landingKey,
            new LandingPosition(((TextView)row.panel.getChildAt(0)).getText().toString(),
                tile.getContentDescription().toString(), activity.browserScrollPosition()));
    }

    private void restoreLanding(LandingRow row, View tile) {
        LandingPosition position = landingPositions.get(landingKey);
        if (position == null || !position.tile().contentEquals(tile.getContentDescription()) ||
            !position.row().contentEquals(((TextView)row.panel.getChildAt(0)).getText())) return;
        landingPositions.remove(landingKey);
        tile.post(() -> row.restore(tile, position.vertical()));
    }

    private void requestPersonPhoto(JSONObject person, ImageView target) {
        if (!target.isAttachedToWindow()) { target.post(() -> { if (target.isAttachedToWindow()) requestPersonPhoto(person, target); }); return; }
        personArtwork.put(target, person);
        String key = artworkDay(System.currentTimeMillis()) + ":person:" + person.optString("id") + "/" + person.optString("thumb");
        if (key.equals(target.getTag())) return;
        target.setTag(key);
        Bitmap stored = thumbnailCache.get(key);
        if (stored != null) { target.setImageBitmap(stored); return; }
        Runnable cancel = activity.loadBrowserPersonPhoto(source, person, bitmap -> {
            portraitRequests.remove(target);
            if (bitmap == null) { if (key.equals(target.getTag())) target.setTag(null); return; }
            thumbnailCache.put(key, bitmap);
            if (target.isAttachedToWindow() && key.equals(target.getTag())) target.setImageBitmap(bitmap);
        });
        portraitRequests.put(target, cancel);
        if (watchedPortraits.add(target)) {
            target.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {}
                @Override public void onViewDetachedFromWindow(View view) { releasePersonPhoto(target); }
            });
        }
    }

    private void releasePersonPhoto(ImageView photo) {
        if (photo.getTag() == null) return;
        Runnable cancel = portraitRequests.remove(photo);
        if (cancel != null) cancel.run();
        photo.setTag(null);
        photo.setImageDrawable(null);
    }

    private void refreshArtwork(View root) {
        long day = artworkDay(System.currentTimeMillis());
        if (artworkMountedDay == day) return;
        artworkMountedDay = day;
        thumbnailCache.evictAll();
        heroCache.evictAll();
        if (highlightedArtwork != null) highlight(highlightedArtwork, highlightedArtworkRow);
        refreshVisiblePosters(root, new android.graphics.Rect());
        for (var entry : new ArrayList<>(personArtwork.entrySet())) {
            ImageView photo = entry.getKey();
            if (photo != null && photo.isAttachedToWindow() && photo.getGlobalVisibleRect(new android.graphics.Rect()))
                requestPersonPhoto(entry.getValue(), photo);
        }
    }

    private void refreshVisiblePosters(View view, android.graphics.Rect bounds) {
        if (!view.getGlobalVisibleRect(bounds)) return;
        if (view instanceof PosterTile poster) poster.loadArt();
        else if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) refreshVisiblePosters(group.getChildAt(i), bounds);
    }

    private void personPage(JSONObject person, Runnable previous) {
        screen("", previous);
        landingKey = "credit:" + person.optString("id") + "/" + person.optString("name");
        String key = landingKey + "/" + person.optString("originId");
        LinearLayout header = row();
        header.setPadding(dp(12), dp(8), dp(20), dp(4));
        ImageView photo = new ImageView(activity);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 5));
        photo.setClipToOutline(true);
        header.addView(photo, new LinearLayout.LayoutParams(dp(105), dp(158)));
        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(24), 0, 0, 0);
        header.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = label(person.optString("name"), TvTheme.HEADING, TvTheme.primary());
        copy.addView(name);
        TextView facts = label("", TvTheme.DESCRIPTION, TvTheme.secondary());
        facts.setMaxLines(1);
        facts.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(facts);
        TextView knownFor = label("", TvTheme.DESCRIPTION, TvTheme.secondary());
        knownFor.setVisibility(View.GONE);
        knownFor.setMaxLines(1);
        knownFor.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(knownFor);
        TextView biography = label("", TvTheme.DESCRIPTION, TvTheme.primary());
        biography.setMaxLines(2);
        biography.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(biography);
        LinearLayout personControls = row();
        copy.addView(personControls);
        TextView back = tab(personControls, "Back", false, previous);
        String[] biographySource = {""};
        TextView read = tab(personControls, "Read biography", false, () ->
            TvTheme.dialog(activity).setTitle(person.optString("name"))
                .setMessage(biography.getText() + biographySource[0])
                .setPositiveButton("Close", null).show());
        read.setVisibility(View.GONE);
        activity.addSetupControl(header);
        TextView creditStatus = label("Loading library credits…", TvTheme.DESCRIPTION, TvTheme.secondary());
        activity.addSetupControl(creditStatus);
        back.requestFocus();
        requestPersonPhoto(person, photo);
        Runnable reopen = () -> personPage(person, previous);
        java.util.function.Consumer<JSONObject> showBiography = data -> {
            String born = data.optString("born"), birthplace = data.optString("birthplace");
            facts.setText(born.isEmpty() ? birthplace : birthplace.isEmpty() ? "Born " + born : "Born " + born + " · " + birthplace);
            facts.setVisibility(facts.length() == 0 ? View.GONE : View.VISIBLE);
            biography.setText(data.optString("biography", person.optString("biography")));
            String article = data.optString("wikipedia");
            biographySource[0] = article.isEmpty() ? "" : "\n\nExcerpt from Wikipedia · CC BY-SA 4.0\n" + article;
            read.setVisibility(biography.length() == 0 ? View.GONE : View.VISIBLE);
            biography.setVisibility(biography.length() == 0 ? View.GONE : View.VISIBLE);
        };
        JSONObject biographyCached = personBiographies.get(key);
        showBiography.accept(biographyCached == null ? DirectProvider.json("biography", person.optString("biography")) : biographyCached);
        if (biographyCached == null) cancelWhenDetached(header, activity.loadBrowserBiography(source, person, data -> {
            if (!data.optBoolean("failed")) personBiographies.put(key, data);
            showBiography.accept(data);
        }));
        java.util.function.Consumer<JSONObject> display = data -> {
            JSONArray films = DirectProvider.array(data, "movies");
            JSONArray shows = DirectProvider.array(data, "shows");
            List<String> highlights = new ArrayList<>();
            for (JSONArray credits : new JSONArray[]{films, shows})
                for (int i = 0; i < credits.length() && i < 2; i++)
                    highlights.add(displayTitle(credits.optJSONObject(i)));
            knownFor.setText(highlights.isEmpty() ? "" : "Library highlights · " + TextUtils.join(" · ", highlights));
            knownFor.setVisibility(highlights.isEmpty() ? View.GONE : View.VISIBLE);
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            activity.addSetupControl(content);
            LandingRow movies = films.length() == 0 ? null : new LandingRow(content, "Movies");
            LandingRow television = shows.length() == 0 ? null : new LandingRow(content, "TV Series");
            if (movies != null) populateTitles(movies, films, reopen);
            if (television != null) populateTitles(television, shows, reopen);
            LandingRow first = movies == null ? television : movies;
            if (first != null) {
                first.up = () -> {
                    boolean focused = back.requestFocus();
                    if (focused) activity.revealBrowserArea(header, true);
                    return focused;
                };
                View.OnKeyListener creditsDown = (view, code, event) ->
                    direction(code, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN) && first.requestSelected();
                back.setOnKeyListener(creditsDown);
                read.setOnKeyListener(creditsDown);
            }
            if (movies != null && television != null) {
                movies.down = television::requestSelected;
                television.up = movies::requestSelected;
            }
            if (data.optBoolean("failed")) creditStatus.setText("Library credits could not be loaded.");
            else if (data.optBoolean("incomplete")) creditStatus.setText("Some library credits could not be loaded.");
            else if (films.length() + shows.length() == 0)
                creditStatus.setText("No matching credits in your connected libraries.");
            else creditStatus.setVisibility(View.GONE);
        };
        JSONObject cached = personPages.get(key);
        if (cached != null) display.accept(cached);
        else cancelWhenDetached(header, activity.loadBrowserCredits(source, person, data -> {
            if (!data.optBoolean("failed") && !data.optBoolean("incomplete")) personPages.put(key, data);
            display.accept(data);
        }));
    }

    private void cancelWhenDetached(View view, Runnable cancel) {
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View attached) {}
            @Override public void onViewDetachedFromWindow(View detached) { cancel.run(); }
        });
    }

    private void populateTitles(LandingRow row, JSONArray items, Runnable reopen) {
        int width = Math.max(dp(92), (browserWidth() - dp(145)) / 7);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            PosterTile tile = new PosterTile(item, width, width * 3 / 2, false, false);
            String role = item.optString("creditRole");
            if (!role.isEmpty()) tile.addView(label(role, TvTheme.META, TvTheme.secondary()));
            row.add(tile, width, () -> {
                rememberLanding(row, tile);
                openTitle(item, reopen);
            }, tile::loadArt);
            tile.setOnLongClickListener(view -> { contextOptions(item, reopen); return true; });
            lazyPoster(tile, row);
            restoreLanding(row, tile);
        }
    }

    static String remainingMovieTime(long duration, long position) {
        if (position <= 0 || duration <= position) return "";
        long remaining = duration - position;
        if (remaining < 60000) return " · Less than 1 min left";
        return " · " + ((remaining - 1) / 60000 + 1) + " min left";
    }

    private void details(JSONObject initial, String artwork, Runnable previous) {
        String id = initial.optString("itemId", artwork);
        screen("", previous);
        landingKey = "title:" + id;
        LinearLayout hero = buildHero(initial.optString("title", displayTitle(initial)), 0.60f, true);
        JSONObject[] current = {initial};
        LinearLayout controls = landingControls(hero);
        Runnable reopen = () -> details(current[0], artwork, previous);
        Runnable played = () -> { homeRows = null; reopen.run(); };
        boolean episode = "episode".equals(initial.optString("mediaType"));
        String kind = episode ? " Episode" : " Movie";
        TextView play = landingAction(controls, "▶  Play" + kind, true, () ->
            activity.playBrowserMedia(source, withBrowserTracks(current[0]), false, played));
        landingAction(controls, "⋯", false, () -> moreActions(current[0], reopen)).setContentDescription("More Options");
        java.util.function.Consumer<JSONObject> display = item -> {
            current[0] = item;
            boolean resume = item.optLong("resumeMs") > 0;
            boolean playable = item.optString("id").startsWith("media/");
            play.setText((resume ? "▶  Resume" : "▶  Play") + kind +
                (episode ? "" : remainingMovieTime(item.optLong("durationMs"), item.optLong("resumeMs"))));
            play.setEnabled(playable);
            highlight(item, "");
        };
        display.accept(initial);
        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        activity.addSetupControl(rows);
        LandingRow cast = new LandingRow(rows, "Cast");
        cast.panel.setVisibility(View.GONE);
        LandingRow crew = new LandingRow(rows, "Crew");
        crew.panel.setVisibility(View.GONE);
        LandingRow similarMovies = new LandingRow(rows, "Similar Movies");
        similarMovies.panel.setVisibility(View.GONE);
        linkActionsDown(controls, () -> cast.requestSelected() || crew.requestSelected() || similarMovies.requestSelected());
        cast.up = play::requestFocus;
        cast.down = () -> crew.requestSelected() || similarMovies.requestSelected();
        crew.up = () -> cast.requestSelected() || play.requestFocus();
        crew.down = similarMovies::requestSelected;
        similarMovies.up = () -> crew.requestSelected() || cast.requestSelected() || play.requestFocus();
        play.requestFocus();
        activity.load(() -> {
            try { return source.provider.browserLandingDetails(id, initial.optString("seriesId")); }
            catch (DirectProvider.Rejected unavailable) {
                if (unavailable.status != 404) throw unavailable;
                return source.browserProgramme(id);
            }
        }, result -> {
            JSONObject item = (JSONObject)result;
            display.accept(item);
            populateCredits(cast, crew, DirectProvider.array(item, "cast"), reopen);
        });
        if (!episode) activity.load(() -> {
            try {
                List<JSONObject> similar = source.provider.browserSimilarMovies(id);
                if (!similar.isEmpty()) return similar;
            } catch (Exception ignored) { }
            JSONObject item = source.provider.browserLandingDetails(id, "");
            java.util.Set<String> genres = new java.util.HashSet<>(java.util.Arrays.asList(
                item.optString("genres").toLowerCase(Locale.ROOT).split(" · ")));
            genres.remove("");
            List<JSONObject> similar = new ArrayList<>();
            if (genres.isEmpty()) return similar;
            for (JSONObject title : source.browserTitles()) {
                if (title.optBoolean("tv") || id.equals(artId(title))) continue;
                int count = 0;
                for (String genre : title.optString("genre").toLowerCase(Locale.ROOT).split("\\|"))
                    if (genres.contains(genre.trim())) count++;
                if (count > 0) {
                    JSONObject ranked = new JSONObject(title.toString());
                    ranked.put("similarity", count);
                    similar.add(ranked);
                }
            }
            similar.sort(java.util.Comparator.comparingInt((JSONObject title) -> title.optInt("similarity")).reversed());
            return new ArrayList<>(similar.subList(0, Math.min(24, similar.size())));
        }, result -> {
            @SuppressWarnings("unchecked") List<JSONObject> movies = (List<JSONObject>)result;
            if (!movies.isEmpty()) {
                similarMovies.panel.setVisibility(View.VISIBLE);
                populateTitles(similarMovies, new JSONArray(movies), reopen);
            }
        });
    }

    private void chooseLibrary() {
        List<String> ids = new ArrayList<>(libraries.keySet());
        ids.add(0, "");
        String[] names = ids.stream().map(key -> key.isEmpty() ? "All libraries" : libraries.get(key)).toArray(String[]::new);
        TvTheme.dialog(activity).setTitle("Media library").setSingleChoiceItems(names, ids.indexOf(library), (dialog, which) -> {
            dialog.dismiss();
            library = ids.get(which);
            resetPage();
        }).show();
    }

    private void chooseType() {
        String[] types = {"All media", "Films", "TV shows"};
        TvTheme.dialog(activity).setTitle("Media type").setSingleChoiceItems(types, type, (dialog, which) -> {
            dialog.dismiss();
            type = which;
            resetPage();
        }).show();
    }

    private void chooseGenre() {
        TreeSet<String> available = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (JSONObject title : titles)
            for (String name : title.optString("genre").split("\\|")) if (!name.trim().isEmpty()) available.add(name);
        List<String> choices = new ArrayList<>(available);
        choices.add(0, "All genres");
        TvTheme.dialog(activity).setTitle("Genre").setSingleChoiceItems(choices.toArray(new String[0]),
            genre.isEmpty() ? 0 : choices.indexOf(genre), (dialog, which) -> {
                dialog.dismiss();
                genre = which == 0 ? "" : choices.get(which);
                resetPage();
            }).show();
    }

    private void search() {
        search(search, query -> {
            search = query;
            if (titles != null) { resetPage(); return; }
            long generation = pageGeneration;
            loadCatalogue(() -> {
                if (generation == pageGeneration && "Search".equals(section)) resetPage();
            });
        });
    }

    private void search(String initial, java.util.function.Consumer<String> submit) {
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setHint("Search by title");
        field.setText(initial);
        field.selectAll();
        android.app.AlertDialog dialog = TvTheme.dialog(activity).setTitle("Search media").setView(field)
            .setNegativeButton("Cancel", null).setPositiveButton("Search", (ignored, which) -> submit.accept(field.getText().toString().trim())).create();
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            dialog.dismiss();
            submit.accept(field.getText().toString().trim());
            return true;
        });
        dialog.show();
        field.requestFocus();
    }

    private void resetPage() {
        page = 0;
        selectedTitle = "";
        browse();
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView tab(LinearLayout parent, String text, boolean selected, Runnable action) {
        TextView view = label(text, 17, selected ? mediaGold() : TvTheme.primary());
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setPadding(dp(14), 0, dp(14), 0);
        view.setFocusable(true);
        view.setOnClickListener(ignored -> action.run());
        view.setTypeface(selected ? TvTheme.MEDIUM : Typeface.DEFAULT, Typeface.NORMAL);
        view.setTextColor(menuText(selected));
        if (selected) view.setPaintFlags(view.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        view.setBackground(focus(false));
        parent.addView(view, new LinearLayout.LayoutParams(-2, dp(36)));
        return view;
    }

    private int mediaGold() {
        return TvTheme.current().light() ? 0xff76591f : TvTheme.Preset.ORIGINAL.accent;
    }

    private android.content.res.ColorStateList menuText(boolean selected) {
        return new android.content.res.ColorStateList(
            new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{android.R.attr.state_focused}, new int[0]},
            new int[]{TvTheme.tint(TvTheme.secondary(), 0x70), mediaGold(), selected ? TvTheme.primary() : TvTheme.secondary()});
    }

    private Button action(LinearLayout parent, String text, boolean selected, Runnable action) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextColor(menuText(selected));
        button.setTextSize(17);
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            button.setMaxWidth(dp(150));
            button.setMaxLines(1);
            button.setEllipsize(TextUtils.TruncateAt.END);
        }
        button.setTypeface(TvTheme.MEDIUM, Typeface.NORMAL);
        button.setPadding(dp(14), dp(7), dp(14), dp(7));
        button.setMinHeight(dp(44));
        button.setBackground(focus(selected));
        button.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, -2);
        bounds.setMarginEnd(dp(8));
        bounds.bottomMargin = dp(6);
        parent.addView(button, bounds);
        return button;
    }

    private StateListDrawable focus(boolean selected) {
        StateListDrawable background = new StateListDrawable();
        int color = selected ? TvTheme.selection() : TvTheme.surface();
        background.addState(new int[]{android.R.attr.state_focused}, TvTheme.panel(activity, color, TvTheme.Preset.ORIGINAL.accent, 11));
        background.addState(new int[0], selected ? TvTheme.panel(activity, color, 0, 11) :
            new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        return background;
    }

    private LinearLayout landingControls(LinearLayout hero) {
        HorizontalScrollView scroll = new BrowserStrip();
        scroll.setFocusable(false);
        scroll.setFocusableInTouchMode(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setPadding(dp(2), dp(12), dp(2), 0);
        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER_VERTICAL);
        scroll.addView(controls);
        FrameLayout.LayoutParams stripBounds = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        stripBounds.setMarginStart(dp(20));
        stripBounds.setMarginEnd(dp(20));
        stripBounds.bottomMargin = dp(12);
        ((FrameLayout)hero.getParent()).addView(scroll, stripBounds);
        return controls;
    }

    private TextView landingAction(LinearLayout parent, String name, boolean primary, Runnable action) {
        TextView button = tab(parent, name, false, action);
        button.setTextSize(16);
        button.setTypeface(TvTheme.MEDIUM, Typeface.NORMAL);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, dp(39));
        bounds.setMarginEnd(dp(10));
        button.setLayoutParams(bounds);
        button.setPadding(dp(11), 0, dp(11), 0);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, TvTheme.panel(activity, TvTheme.tint(mediaGold(), 0x25), 0, 6));
        background.addState(new int[0], TvTheme.panel(activity, primary ? TvTheme.tint(TvTheme.primary(), 0x12) : TvTheme.transparent(), 0, 6));
        button.setBackground(background);
        button.setTextColor(menuText(primary));
        return button;
    }

    private void linkActionsDown(LinearLayout actions, java.util.function.BooleanSupplier down) {
        for (int i = 0; i < actions.getChildCount(); i++) {
            View button = actions.getChildAt(i);
            final int index = i;
            button.setOnFocusChangeListener((view, focused) -> {
                if (!focused) return;
                reveal(view);
                activity.revealBrowserArea(actions, true);
            });
            button.setOnKeyListener((view, key, event) -> {
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN)) { down.getAsBoolean(); return true; }
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_UP)) return true;
                boolean left = direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT);
                if (!left && !direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) return false;
                int step = left ? -1 : 1;
                for (int next = index + step; next >= 0 && next < actions.getChildCount(); next += step) {
                    View candidate = actions.getChildAt(next);
                    if (candidate.getVisibility() == View.VISIBLE && candidate.isEnabled() && candidate.requestFocus()) return true;
                }
                if (left) sidebarTarget.requestFocus();
                return true;
            });
        }
    }

    private final android.util.LruCache<String, JSONObject> browserTracks = new android.util.LruCache<>(64);
    private final android.util.LruCache<String, DirectProvider.BrowserActions> browserActions = new android.util.LruCache<>(16);

    private JSONObject withBrowserTracks(JSONObject item) {
        JSONObject tracks = browserTracks.get(item.optString("itemId"));
        if (tracks == null || tracks.length() == 0) return item;
        try { return new JSONObject(item.toString()).put("browserTracks", tracks); }
        catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
    }

    private void trackDialog(String id, String key, String title, JSONArray options) {
        JSONObject selection = browserTracks.get(id);
        if (selection == null) selection = new JSONObject();
        JSONObject tracks = selection;
        JSONObject previous = tracks.optJSONObject(key);
        boolean captions = key.equals("subtitle");
        int offset = captions ? 2 : 1;
        String[] choices = new String[options.length() + offset];
        choices[0] = "Automatic";
        if (captions) choices[1] = "Off";
        int checked = previous != null && previous.optBoolean("off") ? 1 : 0;
        for (int i = 0; i < options.length(); i++) {
            choices[i + offset] = options.optJSONObject(i).optString("name");
            if (previous != null && previous.optInt("ordinal", -1) == i) checked = i + offset;
        }
        TvTheme.dialog(activity).setTitle(title).setSingleChoiceItems(choices, checked, (dialog, index) -> {
            if (index == 0) tracks.remove(key);
            else try {
                tracks.put(key, captions && index == 1 ? DirectProvider.json("off", true) : options.optJSONObject(index - offset));
            } catch (org.json.JSONException invalid) { throw new IllegalStateException(invalid); }
            browserTracks.put(id, tracks);
            dialog.dismiss();
            activity.message(title + " · " + choices[index]);
        }).setNegativeButton("Cancel", null).show();
    }

    private TextView menuOption(LinearLayout panel, String title, Runnable action) {
        TextView option = landingAction(panel, title, false, action);
        option.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-1, dp(48));
        bounds.bottomMargin = dp(4);
        option.setLayoutParams(bounds);
        return option;
    }

    private void providerActions(LinearLayout panel, android.app.Dialog dialog, JSONObject item, Runnable reopen) {
        String id = item.optString("itemId");
        if (!item.optString("id").startsWith("media/") || id.isEmpty()) return;
        java.util.function.Consumer<DirectProvider.BrowserActions> display = actions -> {
            if (!dialog.isShowing()) return;
            if (actions.audio().length() > 0) menuOption(panel, "Audio stream", () -> {
                trackDialog(id, "audio", "Audio stream", actions.audio());
            });
            if (actions.subtitles().length() > 0) menuOption(panel, "Subtitle stream", () -> {
                trackDialog(id, "subtitle", "Subtitle stream", actions.subtitles());
            });
        };
        DirectProvider.BrowserActions cached = browserActions.get(id);
        if (cached != null) display.accept(cached);
        else activity.load(() -> source.provider.browserActions(id), result -> {
            var actions = (DirectProvider.BrowserActions)result;
            browserActions.put(id, actions);
            display.accept(actions);
        });
    }

    private void contextOptions(JSONObject item, Runnable reopen) {
        if (item != null) moreActions(item, reopen);
    }

    private record WatchedEdit(boolean watched, long expiresAt) {}
    private final android.util.LruCache<String, WatchedEdit> watchedEdits = new android.util.LruCache<>(256);

    private JSONArray applyWatchedEdits(JSONArray rows) {
        long now = android.os.SystemClock.elapsedRealtime();
        for (int row = 0; row < rows.length(); row++) {
            JSONObject shelf = rows.optJSONObject(row);
            if (shelf == null) continue;
            JSONArray items = DirectProvider.array(shelf, "items");
            boolean continuing = shelf.optBoolean("continuing") ||
                "Continue Watching".equalsIgnoreCase(shelf.optString("title"));
            for (int i = items.length() - 1; i >= 0; i--) {
                JSONObject card = items.optJSONObject(i);
                if (card == null) continue;
                WatchedEdit edit = watchedEdits.get(card.optString("itemId"));
                if (edit == null || edit.expiresAt() < now) continue;
                if (continuing) items.remove(i);
                else try { card.put("watched", edit.watched()).put("resumeMs", 0); }
                catch (org.json.JSONException ignored) { }
            }
        }
        return rows;
    }

    private void setWatched(JSONObject item, boolean watched) {
        String type = item.optString("mediaType");
        boolean season = "season".equals(type);
        boolean series = "show".equals(type) || "series".equals(type) || item.optBoolean("tv") && !season;
        String id = item.optString("itemId", artId(item));
        String seriesId = season ? item.optString("seriesId") : id;
        int seasonNumber = item.optInt("season", -1);
        View focus = activity.getCurrentFocus();
        activity.load(() -> {
            java.util.Set<String> changed = new java.util.HashSet<>();
            List<JSONObject> targets = series || season ? (source.provider.plex()
                ? source.provider.plexBrowserEpisodes(seriesId) : source.provider.jellyfinBrowserEpisodes(seriesId))
                : java.util.Collections.singletonList(item);
            try {
                for (JSONObject target : targets) {
                    if (season && target.optInt("season", -2) != seasonNumber) continue;
                    String targetId = target.optString("itemId", artId(target));
                    if (targetId.isEmpty()) continue;
                    try {
                        source.provider.setBrowserWatched(targetId, watched);
                        changed.add(targetId);
                        source.cache.progress(targetId, 0);
                    } catch (Exception failed) {
                        if (changed.isEmpty()) throw failed;
                        return (Runnable)() -> updateWatched(item, changed, watched, focus, false);
                    }
                }
                if (changed.isEmpty()) throw new IllegalStateException("No episodes are available to update.");
                return (Runnable)() -> updateWatched(item, changed, watched, focus, true);
            } finally {
                if (!changed.isEmpty()) rememberWatchedMutation(changed, watched);
            }
        }, work -> ((Runnable)work).run());
    }

    private void rememberWatchedMutation(java.util.Set<String> changed, boolean watched) {
        synchronized (homeSnapshotLock) {
            homeMutationVersion++;
            long expiresAt = android.os.SystemClock.elapsedRealtime() + 120000;
            for (String id : changed) watchedEdits.put(id, new WatchedEdit(watched, expiresAt));
            try { source.cache.set("browserHomeSnapshot", "[]"); }
            catch (android.database.sqlite.SQLiteException unavailable) { /* Keep the in-memory edits. */ }
        }
    }
    private void updateWatched(JSONObject item, java.util.Set<String> changed, boolean watched, View focus, boolean complete) {
        try {
            if (complete) item.put("watched", watched).put("resumeMs", 0);
            for (var seasons : showSeasons.values()) for (var episodes : seasons.values()) for (var episode : episodes) {
                if (changed.contains(episode.optString("itemId"))) episode.put("watched", watched).put("resumeMs", 0);
            }
            for (String id : changed) episodeDetails.remove(id);
            refreshVisibleWatched(activity.findViewById(android.R.id.content), changed, watched, item, complete);
        } catch (org.json.JSONException invalid) { activity.message("Some watched indicators could not refresh."); }
        watchedHomeRefreshPending = true;
        if (isHomePage()) reloadHomeRows(null);
        if (focus != null && focus.isAttachedToWindow()) focus.requestFocus();
        android.widget.Toast.makeText(activity, complete ? (watched ? "Marked as watched" : "Marked as unwatched") :
            "Some episodes could not be updated", android.widget.Toast.LENGTH_SHORT).show();
    }

    private static boolean allEpisodesWatched(List<JSONObject> episodes) {
        return !episodes.isEmpty() && episodes.stream().allMatch(episode -> episode.optBoolean("watched"));
    }

    private void refreshVisibleWatched(View view, java.util.Set<String> changed, boolean watched, JSONObject selected,
            boolean complete) throws org.json.JSONException {
        if (view instanceof PosterTile tile) {
            if ("season".equals(tile.item.optString("mediaType"))) {
                var seasons = showSeasons.get(tile.item.optString("seriesId"));
                var episodes = seasons == null ? null : seasons.get(tile.item.optInt("season", -1));
                if (episodes != null && episodes.stream().anyMatch(episode -> changed.contains(episode.optString("itemId")))) {
                    tile.item.put("watched", allEpisodesWatched(episodes));
                    tile.updateProgress(tile.item);
                }
            } else if (changed.contains(tile.item.optString("itemId")) || complete && tile.item == selected) {
                tile.item.put("watched", watched).put("resumeMs", 0);
                tile.updateProgress(tile.item);
            }
        }
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) refreshVisibleWatched(group.getChildAt(i), changed, watched, selected, complete);
    }

    private void moreActions(JSONObject item, Runnable reopen) {
        android.app.Dialog dialog = new android.app.Dialog(activity);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        TvTheme.styleDialog(dialog);
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(24), dp(20), dp(24));
        panel.setBackgroundColor(TvTheme.surface());
        panel.addView(label("More Options", TvTheme.HEADING, TvTheme.primary()));
        boolean playable = item.optString("id").startsWith("media/");
        Runnable played = () -> { homeRows = null; reopen.run(); };
        if (playable) {
            boolean resume = item.optLong("resumeMs") > 0;
            menuOption(panel, resume ? "Resume playback" : "Play", () -> {
                dialog.dismiss();
                activity.playBrowserMedia(source, withBrowserTracks(item), false, played);
            });
            if (resume) menuOption(panel, "Play from beginning", () -> {
                dialog.dismiss();
                activity.playBrowserMedia(source, withBrowserTracks(item), true, played);
            });
        }
        if ("movie".equals(item.optString("mediaType")) || "show".equals(item.optString("mediaType")) ||
                "series".equals(item.optString("mediaType")) || !source.provider.plex() && "episode".equals(item.optString("mediaType")))
            if (activity.browserHasPlexWatchlist(source) || !source.provider.plex() && !"series".equals(item.optString("mediaType")) &&
                    !"show".equals(item.optString("mediaType"))) menuOption(panel, "Watchlist", () -> watchlist(item));
        if (playable && !source.provider.plex())
            menuOption(panel, item.optBoolean("favourite") ? "Remove favourite" : "Favourite", () -> {
                dialog.dismiss();
                boolean next = !item.optBoolean("favourite");
                activity.load(() -> {
                    source.provider.setBrowserFavourite(item.optString("itemId"), next);
                    return item.put("favourite", next);
                }, result -> reopen.run());
            });
        TextView[] settingsOrigin = new TextView[1];
        TextView settings = menuOption(panel, "Playback settings", () -> {
            var child = activity.showMediaBrowserSettings();
            child.setOnDismissListener(closed -> {
                if (dialog.isShowing()) settingsOrigin[0].requestFocus();
            });
        });
        settingsOrigin[0] = settings;
        String mediaType = item.optString("mediaType");
        if (!"collection".equals(mediaType) && (item.optString("id").startsWith("media/") ||
                item.optBoolean("tv") || "show".equals(mediaType) || "series".equals(mediaType) ||
                "season".equals(mediaType) || item.optString("key").startsWith("movie:"))) {
            menuOption(panel, "Mark as watched", () -> { dialog.dismiss(); setWatched(item, true); });
            menuOption(panel, "Mark as unwatched", () -> { dialog.dismiss(); setWatched(item, false); });
        }
        if (item.optString("id").startsWith("media/"))
            menuOption(panel, "Add to playlist", () -> {
                selectPlaylist(item.optString("itemId"));
            });
        if (playable) menuOption(panel, "File and media information", () ->
            activity.load(() -> source.provider.browserFileVersions(item.optString("itemId")), result -> {
                if (!dialog.isShowing() || !(result instanceof List<?> files)) return;
                showFileVersions(files);
            }));
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.addView(panel);
        dialog.setContentView(scroll);
        dialog.show();
        providerActions(panel, dialog, item, reopen);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(TvTheme.panel(activity, TvTheme.surface(), TvTheme.tile(), 12));
            window.setGravity(Gravity.END | Gravity.TOP);
            window.setLayout(dp(340), -1);
        }
        settings.requestFocus();
    }


    private void showFileVersions(List<?> files) {
        if (files.isEmpty()) {
            activity.message("This server did not provide source file information.");
            return;
        }
        if (files.size() == 1 && files.get(0) instanceof DirectProvider.FileVersion version) {
            showFileVersion(version);
            return;
        }
        String[] choices = files.stream().map(file -> ((DirectProvider.FileVersion)file).label())
            .toArray(String[]::new);
        var picker = TvTheme.dialog(activity).setTitle("File and media information")
            .setNegativeButton("Back", null).create();
        picker.setView(fileVersionChoices(files, choices));
        picker.show();
    }

    private View fileVersionChoices(List<?> files, String[] choices) {
        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < choices.length; i++) {
            var file = (DirectProvider.FileVersion)files.get(i);
            menuOption(rows, choices[i], () -> showFileVersion(file));
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(rows);
        return scroll;
    }

    private void showFileVersion(DirectProvider.FileVersion version) {
        TvTheme.dialog(activity).setTitle(version.label()).setMessage(version.report())
            .setPositiveButton("Back", null).show();
    }

    private Catalogue plexWatchlist;
    private void refreshWatchlist() { showWatchlist(); }

    private void showWatchlist() { showWatchlist("", null); }

    private void showWatchlist(String restoredPlaylist, Catalogue restored) {
        section = "Watchlist";
        screen("", this::focusPrimarySidebar);
        buildHero("Watchlist", .32f);
        if (!source.provider.plex()) {
            showJellyfinWatchlist(restoredPlaylist, restored);
            return;
        }
        String account = activity.browserPlexAccount(source);
        if (account == null) {
            activity.button("Reconnect Plex to use your Watchlist.", this::focusPrimarySidebar);
            return;
        }
        JSONArray legacy = sidebarPreference("watchlist");
        if (legacy.length() > 0) activity.button("Review legacy Watchlist", () -> previewLegacyWatchlist(legacy, account));
        if ("plex".equals(restoredPlaylist) && restored != null) {
            renderProviderWatchlist("plex", restored, "Your Plex Watchlist is empty.");
            return;
        }
        Catalogue catalogue = new Catalogue(offset -> {
            DirectProvider.LibraryPage page = source.provider.plexWatchlistPage(account, offset, 12, null);
            return new CatalogueBatch(page.items, page.next);
        }, true);
        loadWatchlistCatalogue(catalogue, ready -> {
            plexWatchlist = ready;
            renderProviderWatchlist("plex", ready, "Your Plex Watchlist is empty.");
        }, () -> {
            activity.button("Plex Watchlist could not refresh · Retry", this::showWatchlist);
            if (plexWatchlist != null) renderProviderWatchlist("plex", plexWatchlist, "Your Plex Watchlist is empty.");
        });
    }

    private void loadWatchlistCatalogue(Catalogue catalogue, java.util.function.Consumer<Catalogue> ready, Runnable failed) {
        long generation = pageGeneration;
        FrameLayout loading = placeholders();
        activity.load(() -> {
            try {
                CatalogueBatch batch = catalogue.page.load(0);
                for (int skipped = 0; skipped < 8 && batch.items().isEmpty() && batch.next() >= 0 &&
                        !Thread.currentThread().isInterrupted(); skipped++) batch = catalogue.page.load(batch.next());
                return batch;
            } catch (InterruptedException cancelled) { throw cancelled; }
            catch (Exception unavailable) { return null; }
        }, result -> {
            if (generation != pageGeneration) return;
            loading.setVisibility(View.GONE);
            if (!(result instanceof CatalogueBatch batch)) { failed.run(); return; }
            catalogue.append(batch);
            ready.accept(catalogue);
        });
    }

    private void renderProviderWatchlist(String playlist, Catalogue catalogue, String emptyMessage) {
        if (catalogue.items.isEmpty()) { activity.message(emptyMessage); return; }
        catalogueGrid("watchlist:" + libraryOrderKey() + ":playlist:" + playlist, catalogue, null,
            () -> showWatchlist(playlist, catalogue));
    }
    private record LegacyWatchlistEntry(String label, String ratingKey, String status) {}

    private void previewLegacyWatchlist(JSONArray legacy, String account) {
        long generation = pageGeneration;
        activity.load(() -> {
            JSONArray nativeItems = source.provider.browserWatchlist(account);
            var seen = new java.util.HashSet<String>();
            for (int i = 0; i < nativeItems.length(); i++) {
                JSONObject item = nativeItems.optJSONObject(i);
                if (item != null) seen.add(item.optString("watchlistKey"));
            }
            var entries = new ArrayList<LegacyWatchlistEntry>();
            for (int i = 0; i < legacy.length(); i++) {
                JSONObject item = legacy.optJSONObject(i);
                if (item == null) continue;
                String label = displayTitle(item);
                try {
                    String key = source.provider.plexWatchlistRatingKey(item.optString("itemId", artId(item)));
                    entries.add(seen.add(key) ? new LegacyWatchlistEntry(label, key, "Ready") :
                        new LegacyWatchlistEntry(label, "", "Already listed or duplicate"));
                } catch (InterruptedException cancelled) {
                    throw cancelled;
                } catch (Exception unavailable) {
                    entries.add(new LegacyWatchlistEntry(label, "", "Could not match"));
                }
            }
            return entries;
        }, result -> {
            if (generation != pageGeneration || !account.equals(activity.browserPlexAccount(source))) return;
            @SuppressWarnings("unchecked") var entries = (List<LegacyWatchlistEntry>) result;
            StringBuilder preview = new StringBuilder();
            for (var entry : entries) preview.append(entry.label()).append(" · ").append(entry.status()).append('\n');
            var dialog = TvTheme.dialog(activity).setTitle("Review legacy Watchlist")
                .setMessage(preview.toString()).setNegativeButton("Cancel", null);
            if (entries.stream().anyMatch(entry -> !entry.ratingKey().isEmpty()))
                dialog.setPositiveButton("Migrate ready items", (clicked, button) -> migrateLegacyWatchlist(entries, account, generation));
            dialog.show();
        });
    }

    private void migrateLegacyWatchlist(List<LegacyWatchlistEntry> entries, String account, long generation) {
        if (generation != pageGeneration || !activity.usesDirect(source) ||
                !account.equals(activity.browserPlexAccount(source))) return;
        activity.load(() -> {
            var report = new StringBuilder();
            for (var entry : entries) {
                if (entry.ratingKey().isEmpty()) continue;
                if (!account.equals(activity.browserPlexAccount(source))) break;
                try {
                    source.provider.setBrowserWatchlist(entry.ratingKey(), account, true);
                    report.append(entry.label()).append(" · Added\n");
                } catch (InterruptedException cancelled) {
                    throw cancelled;
                } catch (Exception unavailable) {
                    report.append(entry.label()).append(" · Failed · retry from Review legacy Watchlist\n");
                }
            }
            return report.toString();
        }, result -> {
            if (generation != pageGeneration) return;
            showWatchlist();
            TvTheme.dialog(activity).setTitle("Watchlist migration results")
                .setMessage((String)result).setPositiveButton("Done", null).show();
        });
    }
    private String jellyfinWatchlistKey() { return libraryOrderKey() + ":jellyfin-watchlist-playlist"; }

    private String jellyfinWatchlistId() { return libraryOrderPrefs().getString(jellyfinWatchlistKey(), ""); }

    private void showJellyfinWatchlist(String restoredPlaylist, Catalogue restored) {
        String playlist = jellyfinWatchlistId();
        activity.button("Choose Jellyfin Watchlist playlist", () -> chooseJellyfinWatchlist(this::showWatchlist));
        if (playlist.isEmpty()) return;
        String empty = "Your selected playlist is empty.";
        if (restored != null && playlist.equals(restoredPlaylist)) {
            renderProviderWatchlist(playlist, restored, empty);
            return;
        }
        Catalogue catalogue = new Catalogue(offset -> {
            DirectProvider.LibraryPage page = source.provider.jellyfinWatchlistPage(playlist, offset, 24);
            return new CatalogueBatch(page.items, page.next);
        }, true);
        loadWatchlistCatalogue(catalogue, ready -> renderProviderWatchlist(playlist, ready, empty),
            () -> activity.button("Playlist could not refresh · Retry", this::showWatchlist));
    }
    private void chooseJellyfinWatchlist(Runnable changed) {
        long generation = pageGeneration;
        activity.load(source.provider::videoPlaylists, result -> {
            if (generation != pageGeneration) return;
            JSONArray playlists = (JSONArray) result;
            List<String> names = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < playlists.length(); i++) {
                JSONObject playlist = playlists.optJSONObject(i);
                if (playlist == null) continue;
                names.add(playlist.optString("name"));
                ids.add(playlist.optString("id"));
            }
            boolean canCreate = names.stream().noneMatch("Watchlist"::equalsIgnoreCase);
            if (canCreate) names.add("Create private Watchlist playlist");
            TvTheme.dialog(activity).setTitle("Jellyfin Watchlist playlist")
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    if (generation != pageGeneration) return;
                    if (index < ids.size()) selectJellyfinWatchlist(ids.get(index), changed);
                    else activity.load(source.provider::createJellyfinWatchlist, id -> {
                        if (generation == pageGeneration) selectJellyfinWatchlist((String) id, changed);
                    });
                }).setNegativeButton("Back", null).show();
        });
    }

    private void selectJellyfinWatchlist(String id, Runnable changed) {
        libraryOrderPrefs().edit().putString(jellyfinWatchlistKey(), id).apply();
        changed.run();
    }

    private void editJellyfinWatchlist(JSONObject item) {
        String playlist = jellyfinWatchlistId();
        if (playlist.isEmpty()) {
            chooseJellyfinWatchlist(() -> editJellyfinWatchlist(item));
            return;
        }
        String id = item.optString("itemId");
        String kind = item.optString("mediaType");
        if (id.isEmpty() || !"movie".equals(kind) && !"episode".equals(kind)) return;
        long generation = pageGeneration;
        TvTheme.dialog(activity).setTitle("Jellyfin Watchlist playlist")
            .setItems(new String[]{"Add to Watchlist", "Remove from Watchlist"}, (dialog, option) ->
                activity.load(() -> {
                    source.provider.setJellyfinWatchlist(playlist, id, option == 0);
                    return true;
                }, result -> {
                    if (generation == pageGeneration && "Watchlist".equals(section) && landingKey == null)
                        refreshWatchlist();
                    android.widget.Toast.makeText(activity, option == 0 ? "Added to playlist" : "Removed from playlist",
                        android.widget.Toast.LENGTH_SHORT).show();
                })).setNegativeButton("Back", null).show();
    }
    private void watchlist(JSONObject item) {
        if (!source.provider.plex()) {
            editJellyfinWatchlist(item);
            return;
        }
        boolean unavailable = item.optBoolean("watchlistUnavailable");
        String id = item.optString("watchlistKey", artId(item));
        if (!activity.browserHasPlexWatchlist(source) || id.isEmpty()) return;
        TvTheme.dialog(activity).setTitle(unavailable ? "Title unavailable in connected libraries" : "Watchlist")
            .setItems(unavailable ? new String[]{"Remove from Watchlist"} :
                new String[]{"Add to Watchlist", "Remove from Watchlist"}, (dialog, position) -> {
                boolean add = !unavailable && position == 0;
                long generation = pageGeneration;
                activity.load(() -> {
                    activity.setBrowserPlexWatchlist(source, id, add);
                    return add;
                }, result -> {
                    if (generation == pageGeneration && "Watchlist".equals(section) && landingKey == null)
                        refreshWatchlist();
                    android.widget.Toast.makeText(activity, add ? "Added to Plex Watchlist" :
                        "Removed from Plex Watchlist", android.widget.Toast.LENGTH_SHORT).show();
                });
            }).setNegativeButton("Cancel", null).show();
    }
    private void selectPlaylist(String id) {
        activity.load(() -> {
            JSONArray available = source.provider.videoPlaylists();
            JSONArray writable = new JSONArray();
            for (int i = 0; i < available.length(); i++) {
                JSONObject playlist = available.optJSONObject(i);
                if (playlist != null && !playlist.optBoolean("smart")) writable.put(playlist);
            }
            return writable;
        }, result -> {
            JSONArray playlists = (JSONArray)result;
            if (playlists.length() == 0) {
                activity.message("No video playlists available.");
                return;
            }
            String[] names = new String[playlists.length()];
            for (int i = 0; i < names.length; i++) names[i] = playlists.optJSONObject(i).optString("name");
            TvTheme.dialog(activity).setTitle("Add to playlist").setItems(names, (dialog, index) ->
                activity.load(() -> {
                    source.provider.addBrowserPlaylistItem(playlists.optJSONObject(index).optString("id"), id);
                    return names[index];
                }, name -> activity.message("Added to " + name + "."))).setNegativeButton("Cancel", null).show();
        });
    }

    private TextView label(String value, int size, int color) {
        TextView label = new TextView(activity);
        label.setText(value);
        label.setTextColor(color);
        label.setTextSize(size);
        label.setPadding(0, 0, 0, dp(8));
        return label;
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
