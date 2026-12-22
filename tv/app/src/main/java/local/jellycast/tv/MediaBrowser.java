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

    MediaBrowser(MainActivity activity, DirectGuide source, Runnable exit) {
        this.activity = activity;
        this.source = source;
        this.exit = exit;
    }

    void open() {
        activity.screen("Media Browser", exit);
        activity.message("Opening your media library…");
        activity.button("Back to What’s On", exit).requestFocus();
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
                home();
            };
        }, result -> ((Runnable)result).run());
    }

    private void screen(String title, Runnable previous) {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(7), dp(18), dp(7), dp(12));
        bar.setBackgroundColor(TvTheme.surface());
        String[] names = {"Menu", "Home", "Library", "Search", "What’s On"};
        String[] icons = {"☰", "⌂", "▤", "⌕", "◀"};
        Runnable[] actions = {null, this::home, () -> { section = "Library"; search = ""; resetPage(); },
            () -> { section = "Search"; search = ""; resetPage(); search(); }, exit};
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

    private void home() {
        section = "Home";
        screen("Media Browser", exit);
        activity.message("Opening Home…");
        activity.load(() -> {
            long now = System.currentTimeMillis();
            List<JSONObject> progress = source.browserInProgress();
            JSONArray channels = source.discoveryWindow(now, now + 30 * 60000L);
            return (Runnable)() -> showHome(progress, channels);
        }, result -> ((Runnable)result).run());
    }

    private void showHome(List<JSONObject> progress, JSONArray channels) {
        List<JSONObject> recent = new ArrayList<>(titles);
        recent.sort((left, right) -> Long.compare(right.optLong("added"), left.optLong("added")));
        if (!recent.isEmpty()) {
            JSONObject featured = recent.get(0);
            hero(featured.optString("label"), featured.optBoolean("tv") ? "TV show" : "Film",
                featured.optString("artId"), "View details", () -> openTitle(featured, this::home));
        }
        activity.heading("Continue Watching", TvTheme.EPISODE, TvTheme.primary());
        if (progress.isEmpty()) activity.heading("Unfinished titles on this TV appear here.", TvTheme.DESCRIPTION, TvTheme.secondary());
        else {
            LinearLayout row = shelf();
            for (JSONObject entry : progress.subList(0, Math.min(8, progress.size()))) {
                String id = entry.optString("itemId"), art = entry.optString("seriesId");
                addShelfTile(row, WhatsOnPage.programmeTitle(entry), art.isEmpty() ? id : art,
                    () -> details(id, art.isEmpty() ? id : art, this::home));
            }
        }

        List<JSONObject> recommended = new ArrayList<>();
        for (int i = 0; i < channels.length(); i++) {
            JSONObject station = channels.optJSONObject(i);
            if (station != null && DirectProvider.array(station, "programmes").length() > 0) recommended.add(station);
        }
        recommended.sort((left, right) -> Boolean.compare(right.optBoolean("favourite"), left.optBoolean("favourite")));
        if (!recommended.isEmpty()) {
            activity.heading("Recommended Channels", TvTheme.EPISODE, TvTheme.primary());
            LinearLayout row = shelf();
            for (JSONObject station : recommended.subList(0, Math.min(8, recommended.size()))) {
                JSONObject item = DirectProvider.array(station, "programmes").optJSONObject(0);
                if (item == null) continue;
                String series = item.optString("seriesId");
                String art = series.isEmpty() ? item.optString("itemId") : series;
                addShelfTile(row, station.optString("name"), art, () -> activity.tuneBrowserChannel(station));
            }
        }
        if (!recent.isEmpty()) {
            activity.heading("Recently Added", TvTheme.EPISODE, TvTheme.primary());
            LinearLayout row = shelf();
            for (JSONObject title : recent.subList(0, Math.min(12, recent.size())))
                addShelfTile(row, title.optString("label"), title.optString("artId"), () -> openTitle(title, this::home));
        }
    }

    private void openTitle(JSONObject title, Runnable previous) {
        if (title.optBoolean("tv")) series(title, previous);
        else details(title.optString("artId"), title.optString("artId"), previous);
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

    private void addShelfTile(LinearLayout row, String title, String art, Runnable open) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(5), dp(5), dp(5), 0);
        card.setFocusable(true);
        card.setBackground(focus(false));
        card.setOnClickListener(view -> open.run());
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(TvTheme.panel(activity, TvTheme.background(), 0, 7));
        image.setClipToOutline(true);
        card.addView(image, new LinearLayout.LayoutParams(-1, dp(96)));
        if (!art.isEmpty()) activity.loadBrowserBackdrop(source, art, image::setImageBitmap);
        TextView name = label(title, 15, TvTheme.primary());
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(170), dp(150));
        size.setMarginEnd(dp(10));
        row.addView(card, size);
    }

    private void hero(String title, String type, String art, String actionLabel, Runnable open) {
        FrameLayout frame = new FrameLayout(activity);
        frame.setBackground(TvTheme.panel(activity, TvTheme.surface(), 0, 14));
        frame.setClipToOutline(true);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(activity);
        shade.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.BL_TR,
            new int[]{TvTheme.background(), TvTheme.tint(TvTheme.background(), 194), TvTheme.transparent()}));
        frame.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(22), dp(16), dp(22), dp(12));
        frame.addView(copy, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        copy.addView(label(type, TvTheme.META, TvTheme.secondary()));
        TextView name = label(title, TvTheme.TITLE, TvTheme.primary());
        name.setMaxLines(2);
        copy.addView(name);
        action(copy, actionLabel, true, open);
        frame.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(236)));
        activity.addSetupControl(frame);
        activity.loadBrowserBackdrop(source, art, image::setImageBitmap);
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
        int width = activity.getResources().getDisplayMetrics().widthPixels - dp(sidebarExpanded ? 236 : 143);
        int columns = Math.max(3, Math.min(8, width / dp(138)));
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
        View initial = null;
        LinearLayout tiles = null;
        for (int i = 0; i < pageSize; i++) {
            int index = page * pageSize + i;
            if (index >= results.size() && i % columns == 0) break;
            if (i % columns == 0) {
                tiles = row();
                activity.addSetupControl(tiles);
            }
            View card = index < results.size() ? card(results.get(index), Math.min(dp(230), (width / columns - dp(19)) * 3 / 2)) : new View(activity);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            size.setMarginEnd(dp(9));
            size.bottomMargin = dp(10);
            tiles.addView(card, size);
            if (index < results.size() && (initial == null || results.get(index).optString("key").equals(selectedTitle))) initial = card;
        }
        if (pages > 1) {
            LinearLayout pager = row();
            activity.addSetupControl(pager);
            if (page > 0) action(pager, "Previous page", false, () -> { page--; selectedTitle = ""; browse(); });
            if (page + 1 < pages) action(pager, "Next page", false, () -> { page++; selectedTitle = ""; browse(); });
        }
        if (initial != null) initial.requestFocus();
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

    private View card(JSONObject title, int posterHeight) {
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
            openTitle(title, this::browse);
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
            for (JSONObject episode : source.seriesEpisodes(id))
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
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setHint("Search by title");
        field.setText(search);
        field.selectAll();
        android.app.AlertDialog dialog = TvTheme.dialog(activity).setTitle("Search media").setView(field)
            .setNegativeButton("Cancel", null).setPositiveButton("Search", (ignored, which) -> submitSearch(field)).create();
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            dialog.dismiss();
            submitSearch(field);
            return true;
        });
        dialog.show();
        field.requestFocus();
    }

    private void submitSearch(EditText field) {
        search = field.getText().toString().trim();
        resetPage();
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
