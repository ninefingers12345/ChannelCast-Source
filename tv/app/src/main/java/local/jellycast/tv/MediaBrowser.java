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
    private JSONObject selectedLibrary;
    private JSONArray libraryDirectory;
    private final Map<String, JSONArray> libraryShelves = new LinkedHashMap<>();
    private LinearLayout currentLibraryTabs;
    private TextView currentLibraryTab;
    private android.animation.ValueAnimator libraryTabAnimation;
    private boolean libraryTabsVisible;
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
        if (libraryTabAnimation != null) libraryTabAnimation.cancel();
        currentLibraryTabs = null;
        libraryTabsVisible = true;
        currentLibraryTab = null;
        LinearLayout bar = new LinearLayout(activity);
        bar.setTag("media.sidebar");
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(7), dp(36), dp(7), dp(12));
        bar.setBackgroundColor(TvTheme.background());
        bar.setClipChildren(true);
        bar.setElevation(dp(10));
        String[] names = {"Home", "Library", "Search", "What’s On"};
        String[] icons = {"⌂", "▤", "⌕", "◀"};
        Runnable[] actions = {this::home, this::openLibrary, () -> section("Search"), exit};
        View initial = null;
        List<TextView> labels = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            LinearLayout button = row();
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setFocusable(true);
            if (initial == null || names[i].equals(section)) initial = button;
            boolean selected = names[i].equals(section);
            TextView icon = label(icons[i], 23, selected ? TvTheme.accent() : TvTheme.secondary());
            icon.setGravity(Gravity.CENTER);
            button.addView(icon, new LinearLayout.LayoutParams(dp(48), -1));
            TextView name = label(names[i], 16, TvTheme.primary());
            name.setTag("media.sidebar.label");
            name.setSingleLine(true);
            name.setVisibility(View.GONE);
            button.addView(name, new LinearLayout.LayoutParams(dp(120), -2));
            labels.add(name);
            button.setContentDescription(names[i]);
            button.setOnFocusChangeListener((view, focused) ->
                view.setBackground(focused ? TvTheme.panel(activity, TvTheme.surface(), 0, 6) : null));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(48));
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
            contentScrim.animate().alpha(inSidebar ? 0.80f : 0f).setDuration(170).start();
            animation[0] = android.animation.ValueAnimator.ofInt(bar.getLayoutParams().width, dp(inSidebar ? 190 : 62));
            animation[0].setDuration(170);
            animation[0].setInterpolator(new android.view.animation.DecelerateInterpolator());
            animation[0].addUpdateListener(value -> {
                bar.getLayoutParams().width = (int)value.getAnimatedValue();
                bar.requestLayout();
            });
            if (!inSidebar) for (TextView name : labels) name.setVisibility(View.GONE);
            animation[0].addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator ended) {
                    if (!inSidebar || !bar.hasFocus() || bar.getLayoutParams().width != dp(190)) return;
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
            "items", new JSONArray(recent)));
        return rows;
    }

    private void refreshHome() {
        homeRows = null;
        home();
    }

    private void showShelves(JSONArray rows, Runnable previous, String emptyMessage) {
        shelves.clear();
        activeShelf = -1;
        shelfContext = "Home".equals(section) ? "home" : "library:" + selectedLibrary.optString("id") + (rows.optJSONObject(0) == null ? "" : "/" + rows.optJSONObject(0).optString("title"));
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
        showLibraryTabs(index == 0);
        boolean firstLayout = next.view == null;
        if (firstLayout) createShelf(next, index, previous);
        next.view.setVisibility(View.VISIBLE);
        int column = Math.min(next.cards.size() - 1, activeItems.getOrDefault(positionKey(next), 0));
        View target = column < 0 ? null : next.cards.get(column);
        if (target != null) target.requestFocus();
        if (old != null) old.view.setVisibility(View.INVISIBLE);
        if (firstLayout && target != null) {
            Integer x = shelfScroll.get(positionKey(next));
            if (x != null) next.view.post(() -> {
                if (!target.hasFocus()) return;
                next.view.scrollTo(x, 0);
                reveal(target);
            });
        }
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
        int height = Math.min((browserWidth() - dp(80)) / 4,
            dp(Math.max(110, activity.getResources().getConfiguration().screenHeightDp - heroHeight -
                (section.equals("Library") ? 122 : 80))));
        int width = height * 2 / 3;
        while (shelf.rendered < shelf.items.length() && limit-- > 0) {
            JSONObject item = shelf.items.optJSONObject(shelf.rendered++);
            if (item == null || !shelf.ids.add(item.optString("itemId", item.optString("id")))) continue;
            int column = shelf.cards.size();
            boolean landscape = false;
            PosterTile tile = new PosterTile(item, width, height, landscape, shelf.continuing);
            tile.setOnClickListener(view -> {
                long resume = item.optLong("resumeMs"), duration = item.optLong("durationMs");
                if (shelf.continuing && resume > 0 && duration > resume)
                    activity.playBrowserMedia(source, item, false, "Home".equals(section) ? this::refreshHome : previous);
                else openTitle(item, "Home".equals(section) ? this::home : previous);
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
                        else loadShelfPage(shelf, index, previous, tile);
                        return true;
                    case android.view.KeyEvent.KEYCODE_DPAD_UP:
                        if (index == 0 && currentLibraryTab != null) return currentLibraryTab.requestFocus();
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

    private void reveal(View tile) {
        tile.post(() -> {
            if (tile.hasFocus()) tile.requestRectangleOnScreen(
                new android.graphics.Rect(-dp(3), 0, tile.getWidth() + dp(4), tile.getHeight()), false);
        });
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
        private JSONObject item;
        private final FrameLayout art;
        private final ImageView image;
        private final TextView title;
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
            if (landscape && "episode".equals(item.optString("mediaType"))) {
                String number = Integer.toString(item.optInt("episode"));
                TextView status = label(item.optBoolean("watched") ? number + "  \u2713" : number, 13, 0xffffffff);
                status.setPadding(dp(6), dp(2), dp(6), dp(2));
                status.setBackground(TvTheme.panel(activity, 0xb0000000, 0, 4));
                art.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
            }
            title = label(name, 14, TvTheme.primary());
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(0, dp(6), 0, 0);
            addView(title);
        }

        void bindPortrait(JSONObject next) {
            if (item == next) return;
            item = next;
            requested = false;
            image.setImageDrawable(null);
            String name = next.optString("label", displayTitle(next));
            setContentDescription(name);
            title.setText(name);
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
            JSONObject binding = item;
            activity.loadBrowserThumbnail(source, id, itemId, landscape, episode, bitmap -> {
                if (bitmap == null) return;
                thumbnailCache.put(key, bitmap);
                if (item == binding) image.setImageBitmap(bitmap);
            });
        }
    }

    private void buildHero(String title) {
        buildHero(title, section.equals("Library") ? 0.43f : 0.46f);
    }

    private void buildHero(String title, float fraction) {
        highlightedArt = "";
        heroHeight = Math.max(148, Math.round(activity.getResources().getConfiguration().screenHeightDp * fraction));
        FrameLayout frame = new FrameLayout(activity);
        frame.setTag("media.hero");
        frame.setBackgroundColor(TvTheme.background());
        heroVisual = new FrameLayout(activity);
        frame.addView(heroVisual, new FrameLayout.LayoutParams(-1, -1));
        heroArt = new ImageView(activity);
        heroVisual.addView(heroArt, new FrameLayout.LayoutParams(-1, -1));
        View horizontalShade = new View(activity);
        horizontalShade.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] {TvTheme.background(), TvTheme.tint(TvTheme.background(), 0xb5),
                TvTheme.tint(TvTheme.background(), 0x39), TvTheme.transparent(), TvTheme.transparent()}));
        frame.addView(horizontalShade, heroImageBounds());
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
        if (!row.isEmpty()) metadata.add(row);
        if (item.optInt("year") > 0) metadata.add(item.optString("year"));
        if (!item.optString("rating").isEmpty()) metadata.add(item.optString("rating"));
        if ("episode".equals(item.optString("mediaType")) && item.optInt("episode") > 0) {
            if (item.optInt("season", -1) >= 0) metadata.add(String.format(Locale.ROOT, "S%02d E%02d", item.optInt("season"), item.optInt("episode")));
            if (!item.optString("title").isEmpty()) metadata.add(item.optString("title"));
        }
        if (item.optLong("durationMs") >= 60000) metadata.add(item.optLong("durationMs") / 60000 + " min");
        String summary = item.optString("summary");
        if (!item.optString("airDate").isEmpty()) metadata.add(item.optString("airDate"));
        if (!item.optString("reviewScores").isEmpty()) metadata.add(item.optString("reviewScores"));
        if (!item.optString("director").isEmpty()) metadata.add("Directed by " + item.optString("director"));
        heroMeta.setText(TextUtils.join("  \u00b7  ", metadata));
        heroSummary.setText(summary);
        String art = artId(item);
        String still = row.isEmpty() && "episode".equals(item.optString("mediaType")) ? item.optString("itemId") : "";
        String key = still.isEmpty() ? art : art + "/" + still;
        boolean changed = !key.equals(highlightedArt);
        highlightedArt = key;
        DirectProvider.BrowserArtwork cached = heroCache.get(key);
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
            if (visual != heroVisual || !visual.isAttachedToWindow() || !highlightedArt.equals(key)) return;
            heroRequest = activity.loadBrowserHero(source, art, still, artwork -> {
                if (visual != heroVisual || !highlightedArt.equals(key) || !visual.isAttachedToWindow()) return;
                heroCache.put(key, artwork);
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
            image.setTag("media.hero.background");
            image.setScaleType(ImageView.ScaleType.MATRIX);
            image.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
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
            image.animate().alpha(1f).setDuration(170).withEndAction(() -> visual.removeView(previous)).start();
        } else {
            previous.animate().alpha(0f).setDuration(170).start();
        }
        heroLogo.setImageBitmap(artwork.logo);
        heroLogo.setContentDescription(title);
        heroLogo.setVisibility(artwork.logo == null ? View.GONE : View.VISIBLE);
        heroTitle.setVisibility(artwork.logo == null ? View.VISIBLE : View.GONE);
    }

    private FrameLayout.LayoutParams heroImageBounds() {
        return new FrameLayout.LayoutParams(browserWidth() * 3 / 4, -1, Gravity.END | Gravity.TOP);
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
            libraryDirectory = (JSONArray)result;
            if (libraryDirectory.length() == 1 && libraryDirectory.optJSONObject(0) != null) {
                selectLibrary(libraryDirectory.optJSONObject(0));
            } else showLibraryDirectory();
        });
    }

    private void showLibraryDirectory() {
        section = "Library";
        screen("Libraries", this::home);
        View initial = null;
        LinearLayout tiles = null;
        int columns = Math.max(2, Math.min(4, browserWidth() / dp(190)));
        int width = (browserWidth() - dp(16) * (columns - 1)) / columns;
        for (int i = 0; i < libraryDirectory.length(); i++) {
            JSONObject entry = libraryDirectory.optJSONObject(i);
            if (entry == null) continue;
            if (tiles == null || tiles.getChildCount() == columns) {
                tiles = row();
                activity.addSetupControl(tiles);
            }
            FrameLayout tile = new FrameLayout(activity);
            tile.setFocusable(true);
            tile.setContentDescription(entry.optString("name"));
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
            name.setPadding(dp(12), 0, dp(12), dp(10));
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(width, width * 9 / 16);
            bounds.setMarginEnd(dp(16));
            bounds.bottomMargin = dp(14);
            tiles.addView(tile, bounds);
            tile.setOnFocusChangeListener((view, focused) -> tile.setForeground(focused
                ? TvTheme.panel(activity, TvTheme.transparent(), TvTheme.focus(), 8) : null));
            tile.setOnClickListener(view -> selectLibrary(entry));
            if (tiles.getChildCount() == 1) tile.setOnKeyListener((view, key, event) ->
                direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT) && sidebarTarget.requestFocus());
            if (initial == null || selectedLibrary == entry) initial = tile;
            String id = entry.optString("id");
            activity.load(() -> {
                try {
                    if (source.provider.plex()) {
                        List<JSONObject> sample = source.provider.plexLibraryPage(id, entry.optBoolean("tv"), "", 0, 1, 2).items;
                        return sample.isEmpty() ? "" : artId(sample.get(0));
                    }
                    List<JSONObject> sample = libraryItems(source.browserTitles(), id, "");
                    return sample.isEmpty() ? "" : artId(sample.get(0));
                } catch (Exception ignored) { return ""; }
            }, result -> {
                if (!((String)result).isEmpty()) activity.loadBrowserThumbnail(source, (String)result, "", true, false, bitmap -> {
                    if (bitmap != null) {
                        artwork.setImageBitmap(bitmap);
                        category.setVisibility(View.GONE);
                    }
                });
            });
        }
        if (initial != null) initial.requestFocus();
        else activity.message("No film or TV libraries are available.");
    }

    private boolean direction(int key, android.view.KeyEvent event, int wanted) {
        return key == wanted && event.getAction() == android.view.KeyEvent.ACTION_DOWN;
    }

    private void selectLibrary(JSONObject selection) {
        selectedLibrary = selection;
        librarySearch = "";
        selectedTitle = "";
        librarySort = 0;

        libraryHome();
    }

    private void libraryHome() {
        section = "Library";
        String id = selectedLibrary.optString("id");
        String name = selectedLibrary.optString("name");
        screen("", this::showLibraryDirectory);
        buildHero(name);
        libraryTabs("Recommended");
        if (libraryShelves.containsKey(id)) {
            showShelves(libraryShelves.get(id), this::libraryHome, "No recommendations are available. Use Browse to see this library.");
            return;
        }
        FrameLayout pending = placeholders();
        activity.load(() -> {
            activity.awaitBrowserProgress(source);
            return source.provider.plex() ? source.provider.plexLibraryRows(id) : localLibraryRows(id);
        }, data -> {
            pending.setVisibility(View.GONE);
            JSONArray rows = (JSONArray)data;
            libraryShelves.put(id, rows);
            showShelves(rows, this::libraryHome, "No recommendations are available. Use Browse to see this library.");
        });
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
            if (!item.optString("label").toLowerCase(Locale.ROOT).contains(needle)) continue;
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
        tabs.setTag("media.library.tabs");
        activity.addSetupControl(tabs);
        currentLibraryTabs = tabs;
        for (String name : new String[]{"Recommended", "Library", "Collections"}) {
            Runnable open = switch (name) {
                case "Library" -> this::browseLibrary;
                case "Collections" -> this::libraryCollections;
                default -> this::libraryHome;
            };
            TextView entry = tab(tabs, name, active.equals(name), open);
            if (active.equals(name)) currentLibraryTab = entry;
        }
        currentLibraryTab.requestFocus();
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
        int next;
        boolean loading;

        Catalogue(CataloguePage page) {
            this.page = page;
        }

        void append(CatalogueBatch batch) {
            items.addAll(batch.items());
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
            id + (collections ? ":collections" : ":library:" + librarySort + ":" + librarySearch);
        Runnable reopen = () -> openCatalogue(collections, collection, back);
        screen("", back);
        buildHero(isContents ? displayTitle(collection) : selectedLibrary.optString("name"), 0.28f);
        if (isContents) highlight(collection, "Collection");
        else libraryTabs(collections ? "Collections" : "Library");

        LinearLayout filters = row();
        activity.addSetupControl(filters);
        TextView jump = !collections && !isContents ? tab(filters, "A–Z", false, () -> {}) : null;
        boolean television = !isContents && selectedLibrary.optBoolean("tv");
        int sort = librarySort;
        String query = librarySearch;
        if (jump != null) {
            tab(filters, query.isEmpty() ? "Search library" : "Search: " + query, false,
                () -> search(query, value -> { librarySearch = value; browseLibrary(); }));
            if (!query.isEmpty()) tab(filters, "Clear search", false, () -> { librarySearch = ""; browseLibrary(); });
            String[] order = {"Title A–Z", "Recently released", "Recently added", "Title Z–A"};
            tab(filters, order[sort], false, () -> TvTheme.dialog(activity).setTitle("Sort library")
                .setSingleChoiceItems(order, sort, (dialog, index) -> {
                    dialog.dismiss();
                    librarySort = index;
                    browseLibrary();
                }).show());
        }

        Catalogue cached = catalogueCache.get(key);
        if (cached != null) {
            catalogueGrid(key, cached, jump, reopen);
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
            if (source.provider.plex()) {
                DirectProvider.LibraryPage batch = source.provider.plexLibraryPage(id, television, query, offset, 36, sort);
                return new CatalogueBatch(batch.items, batch.next);
            }
            List<JSONObject> items = libraryItems(source.browserTitles(), id, query);
            items.sort(java.util.Comparator.comparing(item -> item.optString("label"), String.CASE_INSENSITIVE_ORDER));
            switch (sort) {
                case 1 -> items.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("year")).reversed());
                case 2 -> items.sort(java.util.Comparator.comparingLong((JSONObject item) -> item.optLong("added")).reversed());
                case 3 -> java.util.Collections.reverse(items);
                default -> { }
            }
            return new CatalogueBatch(items, -1);
        });
        activity.load(() -> catalogue.page.load(0), data -> {
            pending.setVisibility(View.GONE);
            catalogue.append((CatalogueBatch)data);
            catalogueCache.put(key, catalogue);
            catalogueGrid(key, catalogue, jump, reopen);
        });
    }

    private void catalogueGrid(String key, Catalogue catalogue, TextView jump, Runnable reopen) {
        List<JSONObject> items = catalogue.items;
        if (items.isEmpty()) {
            activity.message("No matching titles.");
            return;
        }
        int columns = browserColumns();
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
        activity.mountBrowserCatalogue(grid);
        grid.setOnItemClickListener((parent, child, position, id) -> {
            cataloguePositions.put(key, position);
            int safeTop = Math.max(grid.getPaddingTop(),
                Math.min(child.getTop(), grid.getHeight() - grid.getPaddingBottom() - child.getHeight()));
            catalogueTopOffsets.put(key, safeTop - grid.getPaddingTop());
            openTitle(items.get(position), reopen);
        });
        grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View child, int position, long id) {
                cataloguePositions.put(key, position);
                for (int i = 0; i < grid.getChildCount(); i++) if (grid.getChildAt(i) instanceof PosterTile tile)
                    tile.showFocus(tile == child && grid.hasFocus());
                if (jump != null) jump.setText("A–Z  ·  " + alphabetGroup(items.get(position)));
                highlight(items.get(position), "");
                if (position >= items.size() - columns * 2) loadCataloguePage(catalogue, grid, adapter, "");
            }
        });
        grid.setOnFocusChangeListener((view, focused) -> {
            if (grid.getSelectedView() instanceof PosterTile tile) tile.showFocus(focused);
        });
        grid.setOnKeyListener((view, pressed, event) -> {
            if (jump != null && direction(pressed, event, android.view.KeyEvent.KEYCODE_MENU))
                return jump.performClick();
            if (direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT) &&
                grid.getSelectedItemPosition() % columns == 0) return sidebarTarget.requestFocus();
            if (direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_UP) &&
                grid.getSelectedItemPosition() < columns && jump != null) return jump.requestFocus();
            return false;
        });
        if (jump != null) {
            String[] labels = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ".split("");
            jump.setOnClickListener(view -> TvTheme.dialog(activity).setTitle("Jump to title")
                .setSingleChoiceItems(labels, java.util.Arrays.asList(labels).indexOf(alphabetGroup(items.get(
                    Math.max(0, grid.getSelectedItemPosition())))), (dialog, index) -> {
                    dialog.dismiss();
                    grid.requestFocus();
                    String group = labels[index];
                    int position = firstInGroup(items, group);
                    if (position >= 0) grid.setSelection(position);
                    else loadCataloguePage(catalogue, grid, adapter, group);
                }).show());
            jump.setOnKeyListener((view, pressed, event) ->
                direction(pressed, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN) && grid.requestFocus());
        }
        grid.requestFocus();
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

    private int firstInGroup(List<JSONObject> titles, String group) {
        for (int i = 0; i < titles.size(); i++) if (alphabetGroup(titles.get(i)).equals(group)) return i;
        return -1;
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
        activity.load(() -> {
            try {
                CatalogueBatch batch = catalogue.page.load(start);
                if (group.isEmpty()) return batch;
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
        openCatalogue(true, item, previous);
    }

    private final android.util.LruCache<String, JSONObject> episodeDetails = new android.util.LruCache<>(16);
    private final Map<String, Map<Integer, List<JSONObject>>> showSeasons = new LinkedHashMap<>();
    private final Map<String, Integer> showTabs = new LinkedHashMap<>();

    private void series(JSONObject title, Runnable previous) {
        String id = artId(title);
        screen("", previous);
        buildHero(displayTitle(title));
        highlight(title, "TV show");
        Map<Integer, List<JSONObject>> cached = showSeasons.get(id);
        if (cached != null) {
            renderSeasons(title, cached, previous);
            return;
        }
        FrameLayout pending = placeholders();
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
            pending.setVisibility(View.GONE);
            @SuppressWarnings("unchecked")
            Map<Integer, List<JSONObject>> seasons = (Map<Integer, List<JSONObject>>)result;
            showSeasons.put(id, seasons);
            renderSeasons(title, seasons, previous);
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

    private void renderSeasons(JSONObject title, Map<Integer, List<JSONObject>> seasons, Runnable previous) {
        String id = artId(title);
        if (seasons.isEmpty()) {
            activity.message("No numbered episodes are available.");
            return;
        }
        int selected = showTabs.computeIfAbsent(id, ignored -> initialSeason(seasons));
        HorizontalScrollView tabs = new HorizontalScrollView(activity);
        tabs.setHorizontalScrollBarEnabled(false);
        tabs.setFocusable(false);
        LinearLayout options = row();
        tabs.addView(options);
        activity.addSetupControl(tabs);
        View[] currentTab = {null};
        View[] episodeFocus = {null};
        for (int number : seasons.keySet()) {
            TextView entry = tab(options, number == 0 ? "Specials" : "Season " + number, number == selected, () -> {
                if (number == selected) {
                    if (episodeFocus[0] != null) episodeFocus[0].requestFocus();
                } else {
                    showTabs.put(id, number);
                    series(title, previous);
                }
            });
            if (number == selected) currentTab[0] = entry;
            int index = options.getChildCount() - 1;
            entry.setOnKeyListener((view, key, event) -> {
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
                    return episodeFocus[0] != null && episodeFocus[0].requestFocus();
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT))
                    return (index == 0 ? sidebarTarget : options.getChildAt(index - 1)).requestFocus();
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    if (index + 1 < options.getChildCount()) options.getChildAt(index + 1).requestFocus();
                    return true;
                }
                return false;
            });
        }
        List<JSONObject> episodeList = seasons.get(selected);
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        LinearLayout strip = row();
        strip.setPadding(dp(4), dp(6), dp(6), dp(6));
        strip.setClipChildren(false);
        scroll.addView(strip);
        activity.addSetupControl(scroll);
        LinearLayout controls = row();
        activity.addSetupControl(controls);
        TextView format = label("", 14, TvTheme.secondary());
        activity.addSetupControl(format);
        HorizontalScrollView people = new HorizontalScrollView(activity);
        people.setHorizontalScrollBarEnabled(false);
        people.setFocusable(false);
        LinearLayout cast = row();
        people.addView(cast);
        activity.addSetupControl(people);
        JSONObject[] focused = {episodeList.get(0)};
        View[] focusedTile = {null};
        Runnable reopen = () -> {
            showSeasons.remove(id);
            homeRows = null;
            episodeDetails.remove(focused[0].optString("itemId"));
            series(title, previous);
        };
        TextView play = tab(controls, "Play", false, () -> activity.playBrowserMedia(source, focused[0], false, reopen));
        TextView watched = tab(controls, "Mark watched", false, () -> {
            JSONObject item = focused[0];
            boolean value = !item.optBoolean("watched");
            activity.load(() -> {
                source.provider.setBrowserWatched(item.optString("itemId"), value);
                return item.put("watched", value);
            }, result -> {
                episodeDetails.remove(item.optString("itemId"));
                showSeasons.remove(id);
                homeRows = null;
                ((TextView)controls.getChildAt(1)).setText(value ? "Mark unwatched" : "Mark watched");
            });
        });
        TextView favourite = source.provider.plex() ? null : tab(controls, "Favourite", false, () -> {
            JSONObject item = focused[0];
            boolean value = !item.optBoolean("favourite");
            activity.load(() -> {
                source.provider.setBrowserFavourite(item.optString("itemId"), value);
                return item.put("favourite", value);
            }, result -> episodeDetails.remove(item.optString("itemId")));
        });
        tab(controls, "Information", false, () ->
            details(focused[0].optString("itemId"), id, () -> series(title, previous)));
        int width = Math.max(dp(110), (browserWidth() - dp(55)) / 4);
        List<PosterTile> tiles = new ArrayList<>();
        String position = "show:" + id + "/" + selected;
        for (JSONObject episode : episodeList) {
            int index = tiles.size();
            PosterTile tile = new PosterTile(episode, width, width * 9 / 16, true, true);
            tiles.add(tile);
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(width, -2);
            bounds.setMarginEnd(dp(12 * 1.7f));
            strip.addView(tile, bounds);
            tile.setOnClickListener(view -> activity.playBrowserMedia(source, episode, false, reopen));
            tile.setOnKeyListener((view, key, event) -> {
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_UP))
                    return currentTab[0].requestFocus();
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_LEFT))
                    return (index == 0 ? sidebarTarget : tiles.get(index - 1)).requestFocus();
                if (direction(key, event, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    if (index + 1 < tiles.size()) tiles.get(index + 1).requestFocus();
                    return true;
                }
                return false;
            });
            tile.setOnFocusChangeListener((view, hasFocus) -> {
                tile.showFocus(hasFocus);
                if (!hasFocus) return;
                activeItems.put(position, index);
                episodeFocus[0] = tile;
                focused[0] = episode;
                focusedTile[0] = tile;
                play.setText(episode.optLong("resumeMs") > 0 ? "Resume" : "Play");
                format.setText(episode.optString("resolution"));
                highlight(episode, "");
                watched.setText(episode.optBoolean("watched") ? "Mark unwatched" : "Mark watched");
                if (favourite != null) favourite.setText(episode.optBoolean("favourite") ? "Remove favourite" : "Favourite");
                cast.removeAllViews();
                String episodeId = episode.optString("itemId");
                java.util.function.Consumer<JSONObject> display = data -> {
                    if (focusedTile[0] != tile || !scroll.isAttachedToWindow()) return;
                    focused[0] = data;
                    watched.setText(data.optBoolean("watched") ? "Mark unwatched" : "Mark watched");
                    if (favourite != null) favourite.setText(data.optBoolean("favourite") ? "Remove favourite" : "Favourite");
                    highlight(data, "");
                    format.setText(data.optString("format"));
                    renderCast(cast, DirectProvider.array(data, "cast"), data.optString("director"));
                };
                JSONObject cached = episodeDetails.get(episodeId);
                if (cached != null) display.accept(cached);
                else tile.postDelayed(() -> {
                    if (focusedTile[0] != tile || !scroll.isAttachedToWindow()) return;
                    activity.load(() -> {
                        try { return source.provider.browserEpisodeDetails(id, episodeId); }
                        catch (Exception unavailable) { return null; }
                    }, data -> {
                        if (!(data instanceof JSONObject details)) return;
                        episodeDetails.put(episodeId, details);
                        display.accept(details);
                    });
                }, 220);
                reveal(tile);
                for (int nearby = Math.max(0, index - 2); nearby < Math.min(tiles.size(), index + 5); nearby++)
                    tiles.get(nearby).loadArt();
            });
        }
        View target = tiles.get(Math.min(tiles.size() - 1, activeItems.getOrDefault(position, 0)));
        episodeFocus[0] = target;
        target.requestFocus();
        target.post(() -> { if (!scroll.hasFocus() && !tabs.hasFocus()) target.requestFocus(); });
    }

    private void renderCast(LinearLayout row, JSONArray people, String director) {
        row.removeAllViews();
        if (people.length() == 0 && director.isEmpty()) return;
        TextView heading = label("Cast & Crew", 17, TvTheme.primary());
        heading.setPadding(0, dp(12), dp(18), 0);
        row.addView(heading);
        for (int i = 0; i < people.length(); i++) {
            JSONObject person = people.optJSONObject(i);
            if (person == null) continue;
            LinearLayout tile = new LinearLayout(activity);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(dp(5), dp(8), dp(5), dp(8));
            tile.setFocusable(true);
            tile.setOnFocusChangeListener((view, focused) -> {
                view.setBackground(focused ? TvTheme.panel(activity, TvTheme.surface(), 0, 6) : null);
                if (focused) reveal(view);
            });
            ImageView photo = new ImageView(activity);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photo.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 28));
            photo.setClipToOutline(true);
            String image = person.optString("image");
            int split = image.indexOf(',');
            if (split >= 0) {
                byte[] bytes = android.util.Base64.decode(image.substring(split + 1), android.util.Base64.DEFAULT);
                photo.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length));
            }
            tile.addView(photo, new LinearLayout.LayoutParams(dp(56), dp(56)));
            tile.addView(label(person.optString("name"), 15, TvTheme.primary()));
            tile.addView(label(person.optString("role"), 12, TvTheme.secondary()));
            row.addView(tile, new LinearLayout.LayoutParams(dp(118), -2));
        }
        if (!director.isEmpty()) row.addView(label("Directed by " + director, 16, TvTheme.secondary()));
    }

    private void details(String id, String artwork, Runnable previous) {
        screen("Media Browser", previous);
        activity.message("Loading title…");
        activity.load(() -> source.browserProgramme(id), result -> {
            JSONObject programme = (JSONObject)result;
            screen("", previous);
            buildHero(WhatsOnPage.programmeTitle(programme));
            try {
                if (programme.optString("artId").isEmpty()) programme.put("artId", artwork);
            } catch (org.json.JSONException ignored) { }
            highlight(programme, "");
            LinearLayout info = new LinearLayout(activity);
            info.setOrientation(LinearLayout.VERTICAL);
            activity.addSetupControl(info);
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
            Runnable reopen = () -> {
                homeRows = null;
                details(id, artwork, previous);
            };
            boolean resume = programme.optLong("resumeMs") > 0;
            action(controls, resume ? "▶  Resume" : "▶  Play", true,
                () -> activity.playBrowserMedia(source, programme, !resume, reopen)).requestFocus();
            if (resume) action(controls, "Play from start", false, () -> activity.playBrowserMedia(source, programme, true, reopen));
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

    private TextView tab(LinearLayout parent, String text, boolean selected, Runnable action) {
        TextView view = label(text, 16, selected ? TvTheme.accent() : TvTheme.primary());
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setPadding(dp(14), 0, dp(14), 0);
        view.setFocusable(true);
        view.setOnClickListener(ignored -> action.run());
        view.setOnFocusChangeListener((item, focused) -> item.setBackground(focused
            ? TvTheme.panel(activity, TvTheme.surface(), 0, 14) : null));
        parent.addView(view, new LinearLayout.LayoutParams(-2, dp(36)));
        return view;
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

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
