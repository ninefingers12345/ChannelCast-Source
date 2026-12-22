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
    private final android.util.LruCache<String, Bitmap> posters = new android.util.LruCache<>(40);
    private final Map<String, String> libraries = new LinkedHashMap<>();
    private List<JSONObject> titles;
    private String library = "";
    private String search = "";
    private String genre = "";
    private String selectedTitle = "";
    private int type;
    private int page;
    private boolean ascending = true;
    private View sidebarTarget;
    private View lastContentFocus;
    private int heroHeight;
    private final Map<String, Integer> activeRows = new LinkedHashMap<>();
    private final Map<String, Integer> activeItems = new LinkedHashMap<>();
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
    private JSONObject selectedLibrary;
    private JSONArray libraryDirectory;
    private final Map<String, JSONArray> libraryShelves = new LinkedHashMap<>();
    private final List<Integer> libraryOffsets = new ArrayList<>();
    private int librarySort;
    private String librarySearch = "";

    MediaBrowser(MainActivity activity, DirectGuide source, Runnable exit) {
        this.activity = activity;
        this.source = source;
        this.exit = exit;
    }

    void open() {
        home();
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
        screen(name, this::home);
        loadCatalogue(() -> {
            resetPage();
            if ("Search".equals(section)) search();
        });
    }

    private void screen(String title, Runnable previous) {
        if (heroRequest != null) heroRequest.cancel(true);
        lastContentFocus = null;
        LinearLayout bar = new LinearLayout(activity);
        bar.setTag("media.sidebar");
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(7), dp(36), dp(7), dp(12));
        bar.setBackgroundColor(TvTheme.surface());
        bar.setClipChildren(true);
        bar.setElevation(dp(10));
        String[] names = {"Home", "Library", "Search", "What’s On"};
        String[] icons = {"⌂", "▤", "⌕", "◀"};
        Runnable[] actions = {this::home, this::openLibrary, () -> section("Search"), exit};
        Button initial = null;
        for (int i = 0; i < names.length; i++) {
            Button button = new Button(activity);
            if (initial == null || names[i].equals(section)) initial = button;
            button.setAllCaps(false);
            button.setTextColor(TvTheme.primary());
            button.setTextSize(16);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setPadding(dp(12), 0, dp(8), 0);
            button.setText(activity.getString(R.string.media_sidebar_label, icons[i], names[i]));
            button.setContentDescription(names[i]);
            button.setBackground(focus(section.equals(names[i])));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(172), dp(48));
            size.bottomMargin = dp(6);
            bar.addView(button, size);
            Runnable action = actions[i];
            button.setOnClickListener(view -> action.run());
            button.setOnKeyListener((view, key, event) -> {
                if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                if (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return true;
                return key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && lastContentFocus != null &&
                    lastContentFocus.isShown() && lastContentFocus.requestFocus();
            });
        }
        sidebarTarget = initial;
        FrameLayout frame = activity.mediaBrowserScreen(title, previous, bar);
        android.animation.ValueAnimator[] animation = new android.animation.ValueAnimator[1];
        android.view.ViewTreeObserver.OnGlobalFocusChangeListener focus = (oldFocus, newFocus) -> {
            if (newFocus == null || !frame.isAttachedToWindow()) return;
            boolean inSidebar = bar.hasFocus();
            if (!inSidebar && frame.hasFocus()) lastContentFocus = newFocus;
            boolean wasSidebar = oldFocus != null && oldFocus.getParent() == bar;
            if (inSidebar == wasSidebar) return;
            if (animation[0] != null) animation[0].cancel();
            animation[0] = android.animation.ValueAnimator.ofInt(bar.getLayoutParams().width, dp(inSidebar ? 190 : 62));
            animation[0].setDuration(170);
            animation[0].setInterpolator(new android.view.animation.DecelerateInterpolator());
            animation[0].addUpdateListener(value -> {
                bar.getLayoutParams().width = (int)value.getAnimatedValue();
                bar.requestLayout();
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
    private TextView heroTitle, heroMeta, heroSummary;
    private ImageView heroArt, heroLogo;
    private FrameLayout heroVisual;
    private java.util.concurrent.Future<?> heroRequest;
    private String highlightedArt = "";
    private Runnable updateHeroArtwork;
    private static final class Shelf {
        final String title;
        final JSONArray items;
        final boolean continuing;
        final List<View> cards = new ArrayList<>();
        HorizontalScrollView view;

        Shelf(JSONObject row) {
            title = row.optString("title");
            items = DirectProvider.array(row, "items");
            continuing = row.optBoolean("continuing") || title.equalsIgnoreCase("Continue Watching");
        }
    }

    private final List<Shelf> shelves = new ArrayList<>();
    private FrameLayout carousel;
    private TextView shelfHeading;
    private int activeShelf = -1;
    private String shelfContext;

    private void home() {
        section = "Home";
        screen("", exit);
        buildHero("Media Browser");
        if (homeRows != null) showShelves(homeRows, this::refreshHome, "No video rows are available. Open Library to browse titles.");
        else {
            android.widget.ProgressBar loading = new android.widget.ProgressBar(activity);
            loading.setContentDescription("Loading Home");
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(24), dp(24));
            size.topMargin = dp(8);
            activity.addSetupControl(loading);
            loading.setLayoutParams(size);
            activity.load(() -> {
                try {
                    activity.awaitBrowserProgress(source);
                    JSONArray rows = source.provider.plex() ? source.provider.plexHomeRows() : jellyfinHomeRows();
                    return (Runnable)() -> {
                        loading.setVisibility(View.GONE);
                        homeRows = rows;
                        showShelves(rows, this::refreshHome, "No video rows are available. Open Library to browse titles.");
                    };
                } catch (Exception unavailable) {
                    return (Runnable)() -> {
                        loading.setVisibility(View.GONE);
                        activity.message("Home is unavailable. Try again or open Library.");
                        activity.button("Retry", this::home).requestFocus();
                    };
                }
            }, result -> ((Runnable)result).run());
        }
    }

    private JSONArray jellyfinHomeRows() throws Exception {
        JSONArray rows = new JSONArray();
        List<JSONObject> progress;
        try { progress = source.provider.jellyfinBrowserResume(); }
        catch (Exception unavailable) { progress = source.browserInProgress(); }
        if (!progress.isEmpty()) rows.put(DirectProvider.json("title", "Continue Watching", "items", new JSONArray(progress)));
        List<JSONObject> recent = new ArrayList<>(source.browserTitles());
        recent.sort((left, right) -> Long.compare(right.optLong("added"), left.optLong("added")));
        if (!recent.isEmpty()) rows.put(DirectProvider.json("title", "Recently Added",
            "items", new JSONArray(recent.subList(0, Math.min(16, recent.size())))));
        return rows;
    }

    private void refreshHome() {
        homeRows = null;
        home();
    }

    private void showShelves(JSONArray rows, Runnable previous, String emptyMessage) {
        shelves.clear();
        activeShelf = -1;
        shelfContext = "Home".equals(section) ? "home" : "library:" + selectedLibrary.optString("id");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            Shelf shelf = new Shelf(row);
            if (shelf.items.length() > 0) shelves.add(shelf);
        }
        if (shelves.isEmpty()) { activity.message(emptyMessage); return; }
        shelfHeading = label("", TvTheme.EPISODE, TvTheme.primary());
        shelfHeading.setPadding(0, dp(3), 0, dp(4));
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
        activeShelf = index;
        activeRows.put(shelfContext, index);
        shelfHeading.setText(next.title);
        if (next.view == null) createShelf(next, index, previous);
        next.view.setVisibility(View.VISIBLE);
        int column = Math.min(next.cards.size() - 1, activeItems.getOrDefault(shelfContext + "/" + index, 0));
        View target = column < 0 ? null : next.cards.get(column);
        if (target != null) target.requestFocus();
        if (old != null) old.view.setVisibility(View.INVISIBLE);
        if (target != null && !target.hasFocus()) target.post(() -> {
            if (activeShelf == index && carousel.isAttachedToWindow() && !target.hasFocus()) target.requestFocus();
        });
        next.view.animate().cancel();
        next.view.setAlpha(0.85f);
        next.view.animate().alpha(1f).setDuration(135).start();
    }

    private void createShelf(Shelf shelf, int index, Runnable previous) {
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        shelf.view = scroll;
        LinearLayout row = row();
        row.setGravity(Gravity.TOP);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(dp(3), dp(5), dp(4), dp(5));
        scroll.addView(row);
        carousel.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
        int usableHeight = Math.max(96, activity.getResources().getConfiguration().screenHeightDp - heroHeight -
            (section.equals("Library") ? 132 : 82));
        int posterHeight = Math.min(dp(194), dp(usableHeight));
        int posterWidth = posterHeight * 2 / 3;
        for (int i = 0; i < shelf.items.length(); i++) {
            JSONObject item = shelf.items.optJSONObject(i);
            if (item == null) continue;
            int column = shelf.cards.size();
            boolean landscape = shelf.continuing || "episode".equals(item.optString("mediaType"));
            int width = landscape ? Math.min(dp(222), Math.max(dp(148), browserWidth() / 5)) : posterWidth;
            int height = landscape ? width * 9 / 16 : posterHeight;
            PosterTile tile = new PosterTile(item, width, height, landscape, shelf.continuing);
            tile.setOnClickListener(view -> {
                long resume = item.optLong("resumeMs"), duration = item.optLong("durationMs");
                if (shelf.continuing && resume > 0 && duration > resume)
                    activity.playBrowserMedia(source, item, false, previous);
                else openTitle(item, previous);
            });
            shelf.cards.add(tile);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, -2);
            size.setMarginEnd(dp(13));
            row.addView(tile, size);
            tile.setOnFocusChangeListener((view, focused) -> {
                tile.showFocus(focused);
                if (!focused) return;
                activeItems.put(shelfContext + "/" + index, column);
                highlight(item, shelf.title);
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
                        return true;
                    case android.view.KeyEvent.KEYCODE_DPAD_UP:
                        if (index == 0 && section.equals("Library")) return false;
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

    private void openTitle(JSONObject title, Runnable previous) {
        String id = title.optString("itemId", title.optString("artId"));
        String art = artId(title);
        if ("collection".equals(title.optString("mediaType"))) openCollection(title, previous);
        else if (title.optBoolean("tv")) series(title, previous);
        else details(id, art, previous);
    }

    private String artId(JSONObject item) {
        String series = item.optString("seriesId");
        return item.optString("artId", series.isEmpty() ? item.optString("itemId") : series);
    }

    private String displayTitle(JSONObject item) {
        return item.has("title") ? WhatsOnPage.programmeTitle(item) : item.optString("label");
    }

    private final class PosterTile extends LinearLayout {
        private final JSONObject item;
        private final FrameLayout art;
        private final ImageView image;
        private final boolean landscape;
        private boolean requested;

        PosterTile(JSONObject item, int width, int height, boolean landscape, boolean continuing) {
            super(activity);
            this.item = item;
            this.landscape = landscape;
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            setFocusable(true);
            String name = "episode".equals(item.optString("mediaType")) ? displayTitle(item) : item.optString("label", displayTitle(item));
            setContentDescription(name);
            art = new FrameLayout(activity);
            art.setClipToOutline(true);
            art.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 4));
            addView(art, new LinearLayout.LayoutParams(width, height));
            image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            art.addView(image, new FrameLayout.LayoutParams(-1, -1));
            long position = item.optLong("resumeMs");
            long duration = item.optLong("durationMs");
            if (continuing && position > 0 && duration > position) {
                int watched = (int)Math.round(1000d * position / duration);
                android.widget.ProgressBar progress = new android.widget.ProgressBar(activity, null,
                    android.R.attr.progressBarStyleHorizontal);
                progress.setTag("media.progress");
                progress.setMax(1000);
                progress.setProgress(watched);
                progress.setProgressTintList(android.content.res.ColorStateList.valueOf(TvTheme.accent()));
                progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x806c7075));
                progress.setContentDescription(Math.round(watched / 10f) + "% watched");
                art.addView(progress, new FrameLayout.LayoutParams(-1, dp(4), Gravity.BOTTOM));
            }
            TextView title = label(name, 14, TvTheme.primary());
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(0, dp(6), 0, 0);
            addView(title);
        }

        void showFocus(boolean focused) {
            art.setForeground(focused ? TvTheme.panel(activity, android.graphics.Color.TRANSPARENT, TvTheme.focus(), 4) : null);
            art.animate().scaleX(focused ? 1.035f : 1f).scaleY(focused ? 1.035f : 1f).setDuration(130).start();
            setElevation(focused ? dp(2) : 0);
        }

        void loadArt() {
            if (requested) return;
            requested = true;
            String id = artId(item);
            String itemId = item.optString("itemId", id);
            boolean episode = "episode".equals(item.optString("mediaType"));
            String key = (landscape && episode ? itemId : id) + ":" + landscape;
            Bitmap stored = thumbnailCache.get(key);
            if (stored != null) { image.setImageBitmap(stored); return; }
            activity.loadBrowserThumbnail(source, id, itemId, landscape, episode, bitmap -> {
                if (bitmap == null) return;
                thumbnailCache.put(key, bitmap);
                image.setImageBitmap(bitmap);
            });
        }
    }

    private void buildHero(String title) {
        highlightedArt = "";
        heroHeight = Math.max(160, Math.round(activity.getResources().getConfiguration().screenHeightDp *
            (section.equals("Library") ? 0.47f : 0.55f)));
        FrameLayout frame = new FrameLayout(activity);
        frame.setTag("media.hero");
        frame.setBackgroundColor(TvTheme.background());
        heroVisual = new FrameLayout(activity);
        frame.addView(heroVisual, new FrameLayout.LayoutParams(-1, -1));
        heroArt = new ImageView(activity);
        heroVisual.addView(heroArt, new FrameLayout.LayoutParams(-1, -1));
        shade(frame, android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            TvTheme.tint(TvTheme.background(), 0xec), TvTheme.tint(TvTheme.background(), 0x87), TvTheme.transparent());
        shade(frame, android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            TvTheme.transparent(), TvTheme.tint(TvTheme.background(), 0x12), TvTheme.background());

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
        heroSummary = label("", TvTheme.DESCRIPTION, TvTheme.primary());
        heroSummary.setMaxLines(3);
        heroSummary.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(heroLogo, new LinearLayout.LayoutParams(Math.min(dp(320), width - dp(42)), dp(66)));
        copy.addView(heroTitle);
        copy.addView(heroMeta);
        copy.addView(heroSummary);
        activity.pinBrowserHero(frame, heroHeight);
    }

    private void highlight(JSONObject item, String row) {
        String title = displayTitle(item);
        heroTitle.setText(title);
        List<String> metadata = new ArrayList<>();
        metadata.add(row);
        if (item.optInt("year") > 0) metadata.add(item.optString("year"));
        if (!item.optString("rating").isEmpty()) metadata.add(item.optString("rating"));
        if ("episode".equals(item.optString("mediaType")) && item.optInt("episode") > 0) {
            if (item.optInt("season", -1) >= 0) metadata.add(String.format(Locale.ROOT, "S%02d E%02d", item.optInt("season"), item.optInt("episode")));
            if (!item.optString("title").isEmpty()) metadata.add(item.optString("title"));
        }
        if (item.optLong("durationMs") >= 60000) metadata.add(item.optLong("durationMs") / 60000 + " min");
        heroMeta.setText(TextUtils.join("  ·  ", metadata));
        String summary = item.optString("summary");
        heroSummary.setText(summary);
        String art = artId(item);
        boolean changed = !art.equals(highlightedArt);
        highlightedArt = art;
        DirectProvider.BrowserArtwork cached = heroCache.get(art);
        if (cached != null) {
            if (changed) showHeroArt(cached, title);
            if (summary.isEmpty()) heroSummary.setText(cached.summary);
            return;
        }
        heroTitle.setVisibility(View.VISIBLE);
        heroLogo.setVisibility(View.GONE);
        FrameLayout visual = heroVisual;
        if (updateHeroArtwork != null) visual.removeCallbacks(updateHeroArtwork);
        if (heroRequest != null) heroRequest.cancel(true);
        if (art.isEmpty()) return;
        updateHeroArtwork = () -> {
            if (visual != heroVisual || !visual.isAttachedToWindow() || !highlightedArt.equals(art)) return;
            heroRequest = activity.loadBrowserHero(source, art, artwork -> {
                if (visual != heroVisual || !highlightedArt.equals(art) || !visual.isAttachedToWindow()) return;
                heroCache.put(art, artwork);
                showHeroArt(artwork, heroTitle.getText().toString());
                if (heroSummary.length() == 0) heroSummary.setText(artwork.summary);
            });
        };
        visual.postDelayed(updateHeroArtwork, 110);
    }

    private void showHeroArt(DirectProvider.BrowserArtwork artwork, String title) {
        FrameLayout visual = heroVisual;
        ImageView previous = heroArt;
        if (artwork.background != null) {
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-1, -1, Gravity.END | Gravity.TOP);
            image.setImageBitmap(artwork.background);
            image.setAlpha(0f);
            visual.addView(image, bounds);
            heroArt = image;
            image.animate().alpha(1f).setDuration(170).withEndAction(() -> visual.removeView(previous)).start();
        } else {
            previous.animate().alpha(0f).setDuration(170).start();
        }
        heroLogo.setImageBitmap(artwork.logo);
        heroLogo.setContentDescription(title);
        heroLogo.setVisibility(artwork.logo == null ? View.GONE : View.VISIBLE);
        heroTitle.setVisibility(artwork.logo == null ? View.VISIBLE : View.GONE);
    }

    private void shade(FrameLayout parent, android.graphics.drawable.GradientDrawable.Orientation direction, int... colors) {
        View overlay = new View(activity);
        overlay.setBackground(new android.graphics.drawable.GradientDrawable(direction, colors));
        parent.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private void openLibrary() {
        section = "Library";
        if (libraryDirectory != null && selectedLibrary != null) {
            libraryHome();
            return;
        }
        if (libraryDirectory != null) {
            showLibraryDirectory();
            return;
        }
        screen("Libraries", this::home);
        activity.load(() -> source.provider.plex() ? source.provider.libraries() : source.browserLibraries(), result -> {
            libraryDirectory = (JSONArray)result;
            if (libraryDirectory.length() == 1 && libraryDirectory.optJSONObject(0) != null) {
                selectLibrary(libraryDirectory.optJSONObject(0));
            } else showLibraryDirectory();
        });
    }

    private void showLibraryDirectory() {
        section = "Library";
        screen("Libraries", this::home);
        Button first = null;
        for (int i = 0; i < libraryDirectory.length(); i++) {
            JSONObject entry = libraryDirectory.optJSONObject(i);
            if (entry == null) continue;
            Button button = activity.button(entry.optString("name"), () -> selectLibrary(entry));
            if (first == null || selectedLibrary == entry) first = button;
        }
        if (first != null) first.requestFocus();
        else activity.message("No film or TV libraries are available.");
    }

    private void selectLibrary(JSONObject selection) {
        selectedLibrary = selection;
        librarySearch = "";
        selectedTitle = "";
        librarySort = 0;
        libraryOffsets.clear();
        libraryOffsets.add(0);
        libraryHome();
    }

    private void libraryHome() {
        section = "Library";
        String id = selectedLibrary.optString("id");
        String name = selectedLibrary.optString("name");
        screen("", this::showLibraryDirectory);
        buildHero(name);
        libraryTabs(true);
        if (libraryShelves.containsKey(id)) {
            showShelves(libraryShelves.get(id), this::refreshLibrary, "No recommendations are available. Use Browse to see this library.");
            return;
        }
        activity.load(() -> {
            activity.awaitBrowserProgress(source);
            return source.provider.plex() ? source.provider.plexLibraryRows(id) : localLibraryRows(id);
        }, data -> {
            JSONArray rows = (JSONArray)data;
            libraryShelves.put(id, rows);
            showShelves(rows, this::refreshLibrary, "No recommendations are available. Use Browse to see this library.");
        });
    }

    private void refreshLibrary() {
        libraryShelves.remove(selectedLibrary.optString("id"));
        libraryHome();
    }

    private JSONArray localLibraryRows(String id) throws Exception {
        List<JSONObject> items = libraryItems(source.browserTitles(), id, "");
        JSONArray rows = new JSONArray();
        if (items.isEmpty()) return rows;
        items.sort(java.util.Comparator.comparingLong((JSONObject item) -> item.optLong("added")).reversed());
        rows.put(DirectProvider.json("title", "Recently Added",
            "items", new JSONArray(items.subList(0, Math.min(16, items.size())))));
        items.removeIf(item -> item.optInt("year") <= 0);
        items.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("year")).reversed());
        if (!items.isEmpty())
            rows.put(DirectProvider.json("title", "Recently Released",
                "items", new JSONArray(items.subList(0, Math.min(16, items.size())))));
        return rows;
    }

    private List<JSONObject> libraryItems(List<JSONObject> catalogue, String id, String query) {
        List<JSONObject> items = new ArrayList<>();
        String needle = query.toLowerCase(Locale.ROOT);
        for (JSONObject item : catalogue) {
            if (!item.optString("label").toLowerCase(Locale.ROOT).contains(needle)) continue;
            JSONArray ids = DirectProvider.array(item, "libraries");
            for (int i = 0; i < ids.length(); i++) if (id.equals(ids.optString(i))) {
                items.add(item);
                break;
            }
        }
        return items;
    }

    private LinearLayout libraryTabs(boolean recommended) {
        LinearLayout tabs = row();
        activity.addSetupControl(tabs);
        action(tabs, "Change library", false, this::showLibraryDirectory);
        Button selected = action(tabs, "Recommended", recommended, this::libraryHome);
        Button browse = action(tabs, "Browse", !recommended, this::browseLibrary);
        (recommended ? selected : browse).requestFocus();
        return tabs;
    }

    private void browseLibrary() {
        section = "Library";
        screen(selectedLibrary.optString("name"), this::libraryHome);
        libraryTabs(false);
        LinearLayout controls = row();
        activity.addSetupControl(controls);
        String[] order = {"Title A–Z", "Recently released", "Recently added", "Title Z–A"};
        action(controls, order[librarySort], false, () -> TvTheme.dialog(activity).setTitle("Sort library")
            .setSingleChoiceItems(order, librarySort, (dialog, index) -> {
                dialog.dismiss();
                librarySort = index;
                resetLibraryBrowse();
            }).show());
        action(controls, librarySearch.isEmpty() ? "Search library" : "Search · " + librarySearch,
            !librarySearch.isEmpty(), () -> search(librarySearch, query -> { librarySearch = query; resetLibraryBrowse(); }));
        if (!librarySearch.isEmpty()) action(controls, "Clear search", false, () -> { librarySearch = ""; resetLibraryBrowse(); });

        String id = selectedLibrary.optString("id");
        boolean television = selectedLibrary.optBoolean("tv");
        int offset = libraryOffsets.get(libraryOffsets.size() - 1);
        int columns = browserColumns();
        int limit = columns * PAGE_ROWS;
        String query = librarySearch;
        int sort = librarySort;
        activity.load(() -> {
            if (source.provider.plex()) return source.provider.plexLibraryPage(id, television, query, offset, limit, sort);
            List<JSONObject> items = libraryItems(source.browserTitles(), id, query);
            switch (sort) {
                case 1 -> items.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("year")).reversed());
                case 2 -> items.sort(java.util.Comparator.comparingLong((JSONObject item) -> item.optLong("added")).reversed());
                case 3 -> java.util.Collections.reverse(items);
                default -> { }
            }
            int end = Math.min(items.size(), offset + limit);
            return new DirectProvider.LibraryPage(items.subList(Math.min(offset, end), end), end < items.size() ? end : -1);
        }, data -> {
            DirectProvider.LibraryPage result = (DirectProvider.LibraryPage)data;
            if (result.items.isEmpty()) activity.message("No matching titles in this library.");
            View first = grid(result.items, columns, this::browseLibrary);
            if (result.next >= 0 || libraryOffsets.size() > 1) {
                LinearLayout pager = row();
                activity.addSetupControl(pager);
                if (libraryOffsets.size() > 1) action(pager, "Previous page", false, () -> {
                    libraryOffsets.remove(libraryOffsets.size() - 1);
                    selectedTitle = "";
                    browseLibrary();
                });
                if (result.next >= 0) action(pager, "Next page", false, () -> {
                    libraryOffsets.add(result.next);
                    selectedTitle = "";
                    browseLibrary();
                });
            }
            if (first != null) first.requestFocus();
        });
    }

    private void resetLibraryBrowse() {
        selectedTitle = "";
        libraryOffsets.clear();
        libraryOffsets.add(0);
        browseLibrary();
    }

    private void browse() {
        screen(section, this::home);
        LinearLayout filters = row();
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
        screen(displayTitle(item), previous);
        activity.load(() -> source.provider.plexBrowserCollection(item.optString("itemId")), data -> {
            List<?> entries = (List<?>)data;
            List<JSONObject> items = new ArrayList<>();
            for (Object entry : entries) items.add((JSONObject)entry);
            collectionPage(item, items, 0, previous);
        });
    }

    private void collectionPage(JSONObject item, List<JSONObject> entries, int page, Runnable previous) {
        screen(displayTitle(item), previous);
        if (entries.isEmpty()) { activity.message("No titles are available in this collection."); return; }
        int columns = browserColumns(), count = columns * PAGE_ROWS;
        int begin = page * count, end = Math.min(begin + count, entries.size());
        View focus = grid(entries.subList(begin, end), columns, () -> collectionPage(item, entries, page, previous));
        if (page > 0 || end < entries.size()) {
            LinearLayout pager = row();
            activity.addSetupControl(pager);
            if (page > 0) action(pager, "Previous page", false, () -> collectionPage(item, entries, page - 1, previous));
            if (end < entries.size()) action(pager, "Next page", false, () -> collectionPage(item, entries, page + 1, previous));
        }
        if (focus != null) focus.requestFocus();
    }

    private void series(JSONObject title, Runnable previous) {
        String name = title.optString("label");
        String id = title.optString("artId");
        screen(name, previous);
        LinearLayout content = detailsLayout(id);
        if (title.optInt("year") > 0) content.addView(label(title.optInt("year") + "  ·  TV show", 16, TvTheme.secondary()));
        activity.message("Loading seasons…");
        activity.load(() -> {
            Map<Integer, List<JSONObject>> seasons = new TreeMap<>();
            List<JSONObject> entries = source.provider.plex() ? source.provider.plexBrowserEpisodes(id) : source.seriesEpisodes(id);
            for (JSONObject episode : entries)
                seasons.computeIfAbsent(episode.optInt("season"), key -> new ArrayList<>()).add(episode);
            return (Runnable)() -> {
                Button first = null;
                for (Map.Entry<Integer, List<JSONObject>> season : seasons.entrySet()) {
                    String seasonName = season.getKey() == 0 ? "Specials" : "Season " + season.getKey();
                    Button button = action(content, seasonName + "  ·  " + season.getValue().size() + " episodes", false,
                        () -> episodes(title, seasonName, season.getValue(), previous));
                    if (first == null) first = button;
                }
                if (first != null) first.requestFocus();
                else activity.message("No numbered episodes are available.");
            };
        }, result -> ((Runnable)result).run());
    }

    private void episodes(JSONObject series, String season, List<JSONObject> episodes, Runnable previous) {
        screen(series.optString("label") + "  ·  " + season, () -> series(series, previous));
        Button first = null;
        for (JSONObject episode : episodes) {
            Button button = activity.button(episode.optInt("episode") + "  ·  " + episode.optString("title"),
                () -> details(episode.optString("itemId"), series.optString("artId"), () -> episodes(series, season, episodes, previous)));
            if (first == null) first = button;
        }
        if (first != null) first.requestFocus();
    }

    private void details(String id, String artwork, Runnable previous) {
        screen("Media Browser", previous);
        activity.message("Loading title…");
        activity.load(() -> source.browserProgramme(id), result -> {
            JSONObject programme = (JSONObject)result;
            screen(WhatsOnPage.programmeTitle(programme), previous);
            LinearLayout info = detailsLayout(artwork);
            if ("episode".equals(programme.optString("mediaType")))
                info.addView(label(programme.optString("title"), TvTheme.EPISODE, TvTheme.primary()));
            List<String> metadata = new ArrayList<>();
            if (programme.optInt("year") > 0) metadata.add(programme.optString("year"));
            if (programme.optLong("durationMs") > 0) metadata.add(programme.optLong("durationMs") / 60000 + " min");
            if (!programme.optString("rating").isEmpty()) metadata.add(programme.optString("rating"));
            if (!programme.optString("resolution").isEmpty()) metadata.add(programme.optString("resolution"));
            if (!metadata.isEmpty()) info.addView(label(TextUtils.join("  ·  ", metadata), 16, TvTheme.secondary()));
            String summary = programme.optString("summary");
            if (!summary.isEmpty()) info.addView(label(summary, 17, TvTheme.primary()));
            LinearLayout controls = row();
            info.addView(controls);
            Runnable reopen = () -> details(id, artwork, previous);
            boolean resume = programme.optLong("resumeMs") > 0;
            action(controls, resume ? "▶  Resume" : "▶  Play", true,
                () -> activity.playBrowserMedia(source, programme, !resume, reopen)).requestFocus();
            if (resume) action(controls, "Play from start", false, () -> activity.playBrowserMedia(source, programme, true, reopen));
        });
    }

    private LinearLayout detailsLayout(String artwork) {
        LinearLayout frame = row();
        frame.setPadding(dp(4), dp(10), dp(4), dp(12));
        activity.addSetupControl(frame);
        ImageView poster = new ImageView(activity);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 12));
        poster.setClipToOutline(true);
        frame.addView(poster, new LinearLayout.LayoutParams(dp(164), dp(246)));
        cover(artwork, poster);
        LinearLayout text = new LinearLayout(activity);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(0, -2, 1);
        bounds.setMarginStart(dp(24));
        frame.addView(text, bounds);
        return text;
    }

    private void cover(String id, ImageView image) {
        Bitmap cached = posters.get(id);
        if (cached != null) image.setImageBitmap(cached);
        else if (!id.isEmpty()) activity.loadBrowserArtwork(source, id, bitmap -> {
            posters.put(id, bitmap);
            image.setImageBitmap(bitmap);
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
        search(search, query -> { search = query; resetPage(); });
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

    private Button action(LinearLayout parent, String text, boolean selected, Runnable action) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextColor(TvTheme.primary());
        button.setTextSize(15);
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
        background.addState(new int[]{android.R.attr.state_focused}, TvTheme.panel(activity, color, TvTheme.focus(), 11));
        background.addState(new int[0], TvTheme.panel(activity, color, 0, 11));
        return background;
    }

    private TextView label(String value, int size, int color) {
        TextView label = new TextView(activity);
        label.setText(value);
        label.setTextColor(color);
        label.setTextSize(size);
        label.setPadding(0, 0, 0, dp(8));
        return label;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
