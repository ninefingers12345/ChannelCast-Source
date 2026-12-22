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
    private boolean sidebarExpanded;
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
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(7), dp(18), dp(7), dp(12));
        bar.setBackgroundColor(TvTheme.surface());
        String[] names = {"Menu", "Home", "Library", "Search", "What’s On"};
        String[] icons = {"☰", "⌂", "▤", "⌕", "◀"};
        Runnable[] actions = {null, this::home, this::openLibrary, () -> section("Search"), exit};
        Button[] navigation = new Button[names.length];
        for (int i = 0; i < names.length; i++) {
            int index = i;
            Button button = new Button(activity);
            navigation[i] = button;
            button.setAllCaps(false);
            button.setTextColor(TvTheme.primary());
            button.setTextSize(16);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setPadding(dp(11), 0, dp(7), 0);
            button.setBackground(focus(section.equals(names[i])));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, dp(49));
            size.bottomMargin = dp(6);
            bar.addView(button, size);
            button.setOnClickListener(view -> {
                if (index == 0) {
                    sidebarExpanded = !sidebarExpanded;
                    updateSidebar(navigation, names, icons);
                } else actions[index].run();
            });
        }
        updateSidebar(navigation, names, icons);
        activity.mediaBrowserScreen(title, previous, bar);
        navigation[0].requestFocus();
    }

    private void updateSidebar(Button[] buttons, String[] names, String[] icons) {
        for (int i = 0; i < buttons.length; i++) {
            Button button = buttons[i];
            button.getLayoutParams().width = dp(sidebarExpanded ? 142 : 49);
            button.setText(sidebarExpanded ? icons[i] + "  " + names[i] : icons[i]);
            button.setContentDescription(i == 0 ? (sidebarExpanded ? "Collapse menu" : "Expand menu") : names[i]);
            button.requestLayout();
        }
    }

    private JSONArray homeRows;
    private TextView heroTitle, heroMeta, heroSummary;
    private ImageView heroArt;
    private String highlightedArt = "";
    private Runnable updateHeroArtwork;
    private final List<List<View>> homeCards = new ArrayList<>();
    private final List<Integer> rowPositions = new ArrayList<>();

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
        List<JSONObject> progress = source.browserInProgress();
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
        for (int i = 0; i < rows.length(); i++) {
            JSONObject rowData = rows.optJSONObject(i);
            if (rowData == null) continue;
            JSONArray items = DirectProvider.array(rowData, "items");
            if (items.length() == 0) continue;
            String title = rowData.optString("title");
            activity.heading(title, TvTheme.EPISODE, TvTheme.primary());
            LinearLayout shelf = shelf();
            List<View> cards = new ArrayList<>();
            int row = homeCards.size();
            homeCards.add(cards);
            rowPositions.add(0);
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                int column = cards.size();
                View card = addShelfTile(shelf, item, previous);
                cards.add(card);
                card.setOnFocusChangeListener((view, focused) -> {
                    if (!focused) return;
                    rowPositions.set(row, column);
                    highlight(item, title);
                });
                card.setOnKeyListener((view, key, event) -> {
                    if (event.getAction() != android.view.KeyEvent.ACTION_DOWN) return false;
                    int next = key == android.view.KeyEvent.KEYCODE_DPAD_UP ? row - 1 :
                        key == android.view.KeyEvent.KEYCODE_DPAD_DOWN ? row + 1 : row;
                    if (next == row || next < 0) return false;
                    if (next >= 0 && next < homeCards.size() && !homeCards.get(next).isEmpty())
                        homeCards.get(next).get(rowPositions.get(next)).requestFocus();
                    return true;
                });
            }
        }
        if (!homeCards.isEmpty() && !homeCards.get(0).isEmpty()) homeCards.get(0).get(0).requestFocus();
        else activity.message(emptyMessage);
    }

    private void openTitle(JSONObject title, Runnable previous) {
        String id = title.optString("itemId", title.optString("artId"));
        String art = artId(title);
        if (title.optBoolean("tv")) series(title, previous);
        else details(id, art, previous);
    }

    private String artId(JSONObject item) {
        String series = item.optString("seriesId");
        return item.optString("artId", series.isEmpty() ? item.optString("itemId") : series);
    }

    private String displayTitle(JSONObject item) {
        return item.has("title") ? WhatsOnPage.programmeTitle(item) : item.optString("label");
    }

    private LinearLayout shelf() {
        HorizontalScrollView scroll = new HorizontalScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        LinearLayout row = row();
        scroll.addView(row);
        activity.addSetupControl(scroll);
        return row;
    }

    private View addShelfTile(LinearLayout row, JSONObject item, Runnable previous) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(5), dp(5), dp(5), 0);
        card.setFocusable(true);
        card.setBackground(focus(false));
        card.setOnClickListener(view -> openTitle(item, previous));
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(TvTheme.panel(activity, TvTheme.background(), 0, 7));
        image.setClipToOutline(true);
        card.addView(image, new LinearLayout.LayoutParams(-1, dp(96)));
        cover(artId(item), image);
        TextView name = label(displayTitle(item), 15, TvTheme.primary());
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(170), dp(146));
        size.setMarginEnd(dp(10));
        row.addView(card, size);
        return card;
    }

    private void buildHero(String title) {
        homeCards.clear();
        rowPositions.clear();
        highlightedArt = "";
        FrameLayout frame = new FrameLayout(activity);
        frame.setBackgroundColor(TvTheme.background());
        heroArt = new ImageView(activity);
        heroArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(heroArt, new FrameLayout.LayoutParams(-1, -1));
        shade(frame, android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            TvTheme.tint(TvTheme.background(), 0xfa), TvTheme.tint(TvTheme.background(), 0x9c), TvTheme.transparent());
        shade(frame, android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            TvTheme.tint(TvTheme.background(), 0x10), TvTheme.tint(TvTheme.background(), 0x16), TvTheme.background());

        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(32), dp(14), dp(24), dp(12));
        frame.addView(copy, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        heroMeta = label("", TvTheme.META, TvTheme.secondary());
        heroTitle = label(title, TvTheme.TITLE, TvTheme.primary());
        heroTitle.setTypeface(TvTheme.MEDIUM);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroSummary = label("", TvTheme.DESCRIPTION, TvTheme.primary());
        heroSummary.setMaxLines(3);
        heroSummary.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams textBounds = (FrameLayout.LayoutParams)copy.getLayoutParams();
        textBounds.width = Math.max(dp(270), activity.getResources().getDisplayMetrics().widthPixels * 3 / 5);
        copy.setLayoutParams(textBounds);
        copy.addView(heroMeta);
        copy.addView(heroTitle);
        copy.addView(heroSummary);
        activity.pinBrowserHero(frame);
    }

    private void highlight(JSONObject item, String row) {
        heroTitle.setText(displayTitle(item));
        List<String> metadata = new ArrayList<>();
        metadata.add(row);
        if (item.optInt("year") > 0) metadata.add(item.optString("year"));
        if (!item.optString("rating").isEmpty()) metadata.add(item.optString("rating"));
        if (item.optLong("durationMs") >= 60000) metadata.add(item.optLong("durationMs") / 60000 + " min");
        heroMeta.setText(TextUtils.join("  ·  ", metadata));
        heroSummary.setText(item.optString("summary"));
        String art = artId(item);
        if (art.equals(highlightedArt)) return;
        highlightedArt = art;
        heroArt.setImageDrawable(null);
        ImageView image = heroArt;
        if (updateHeroArtwork != null) image.removeCallbacks(updateHeroArtwork);
        updateHeroArtwork = () -> activity.loadBrowserBackdrop(source, art, bitmap -> {
            if (heroArt != image || !highlightedArt.equals(art) || !image.isAttachedToWindow()) return;
            image.setAlpha(0f);
            image.setImageBitmap(bitmap);
            image.animate().alpha(1f).setDuration(150).start();
        });
        image.postDelayed(updateHeroArtwork, 100);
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
            showShelves(libraryShelves.get(id), this::libraryHome, "No recommendations are available. Use Browse to see this library.");
            return;
        }
        activity.load(() -> source.provider.plex() ? source.provider.plexLibraryRows(id) : localLibraryRows(id), data -> {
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
        return activity.getResources().getDisplayMetrics().widthPixels - dp(sidebarExpanded ? 236 : 143);
    }

    private int browserColumns() {
        return Math.max(3, Math.min(8, browserWidth() / dp(138)));
    }

    private View grid(List<JSONObject> items, int columns, Runnable previous) {
        View initial = null;
        int height = Math.min(dp(230), (browserWidth() / columns - dp(19)) * 3 / 2);
        for (int start = 0; start < items.size(); start += columns) {
            LinearLayout tiles = row();
            activity.addSetupControl(tiles);
            for (int column = 0; column < columns; column++) {
                int index = start + column;
                JSONObject entry = index < items.size() ? items.get(index) : null;
                View tile = entry == null ? new View(activity) : card(entry, height, previous);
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

    private View card(JSONObject title, int posterHeight, Runnable previous) {
        String name = title.optString("label");
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(5), dp(5), dp(5), dp(6));
        card.setBackground(focus(false));
        card.setFocusable(true);
        card.setContentDescription(name);
        ImageView cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(TvTheme.panel(activity, TvTheme.background(), 0, 7));
        cover.setClipToOutline(true);
        card.addView(cover, new LinearLayout.LayoutParams(-1, posterHeight));
        cover(title.optString("artId"), cover);
        TextView label = label(name, 15, TvTheme.primary());
        label.setMaxLines(2);
        label.setMinLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(dp(5), dp(5), dp(5), 0);
        card.addView(label);
        card.setOnClickListener(view -> {
            selectedTitle = title.optString("key");
            openTitle(title, previous);
        });
        return card;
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
