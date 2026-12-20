package local.jellycast.tv;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.JSONArray;
import org.json.JSONObject;

/** A full-screen station editor that leaves the activity's guide and player attached. */
@androidx.media3.common.util.UnstableApi
final class StationStudio extends Dialog {
    private static final int[] PALETTES = {0xff143454, 0xff2c234a, 0xff143e43, 0xff392a46, 0xff263854, 0xff293841};
    private final MainActivity activity;
    private final DirectGuide guide;
    private final ExecutorService data = Executors.newSingleThreadExecutor();
    private final ExecutorService art = new java.util.concurrent.ThreadPoolExecutor(2, 2, 0,
        java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(24),
        new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private final android.util.LruCache<String, Bitmap> posters = new android.util.LruCache<String, Bitmap>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };
    private final LinkedHashMap<String,String> selected = new LinkedHashMap<>();
    private LinearLayout body;
    private TextView status;
    private Runnable back;
    private int generation;
    private boolean saving;
    private boolean tv;
    private boolean ascending = true;
    private int offset;
    private String search = "";
    private String genre = "";
    private String focused = "Choose your content";
    private String editing;
    private JSONObject original;

    private interface Work<T> { T get() throws Exception; }
    private interface Result<T> { void show(T value); }
    private final int entryPage;

    StationStudio(MainActivity activity, DirectGuide guide) {
        this(activity, guide, 0);
    }

    StationStudio(MainActivity activity, DirectGuide guide, int entryPage) {
        super(activity);
        this.activity = activity;
        this.guide = guide;
        this.entryPage = entryPage;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setOnDismissListener(dialog -> {
            data.shutdownNow();
            art.shutdownNow();
            posters.evictAll();
        });
        if (entryPage == 1) recommend();
        else if (entryPage == 2) manage();
        else landing();
    }

    @Override protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setWindowAnimations(0);
            window.setLayout(-1, -1);
        }
    }

    @Override public void onBackPressed() {
        if (!saving && back != null) back.run();
    }

    private int dp(int n) { return Math.round(getContext().getResources().getDisplayMetrics().density * n); }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(getContext());
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout view = new LinearLayout(getContext());
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private TextView text(String content, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(content);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(size >= 16 ? TvTheme.MEDIUM : TvTheme.REGULAR);
        return view;
    }

    private GradientDrawable surface(int color, boolean focus) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(10));
        shape.setStroke(dp(focus ? 3 : 1), focus ? TvTheme.accent() : TvTheme.selection());
        return shape;
    }

    private StateListDrawable states(int color) {
        StateListDrawable draw = new StateListDrawable();
        draw.addState(new int[]{android.R.attr.state_focused}, surface(TvTheme.selection(), true));
        draw.addState(new int[]{}, surface(color, false));
        return draw;
    }

    private LinearLayout actionPanel;

    private void screen(String section, String title, String subtitle, Runnable previous) {
        screen(section, title, subtitle, previous, false);
    }

    private void screen(String section, String title, String subtitle, Runnable previous, boolean fixedActions) {
        generation++;
        back = previous;
        LinearLayout root = column();
        root.setBackgroundColor(TvTheme.background());
        root.setPadding(dp(34), dp(20), dp(34), dp(15));
        TextView brand = text("", 14, TvTheme.secondary());
        TvTheme.setWordmark(brand, "  /  " + section);
        root.addView(brand);
        TextView heading = text(title, 32, TvTheme.primary());
        heading.setPadding(0, dp(4), 0, dp(4));
        root.addView(heading);
        if (!subtitle.isEmpty()) root.addView(text(subtitle, 15, TvTheme.secondary()));
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFocusable(false);
        body = column();
        body.setPadding(0, dp(14), 0, dp(8));
        scroll.addView(body);
        actionPanel = null;
        if (fixedActions) {
            LinearLayout columns = new LinearLayout(getContext());
            columns.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
            actionPanel = column();
            actionPanel.setPadding(dp(16), dp(14), 0, 0);
            columns.addView(actionPanel, new LinearLayout.LayoutParams(dp(230), -1));
            root.addView(columns, new LinearLayout.LayoutParams(-1, 0, 1));
        } else root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        status = text("", 14, TvTheme.secondary());
        status.setVisibility(View.GONE);
        root.addView(status);
        setContentView(root);
    }

    private void notice(String value) {
        status.setText(value);
        status.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private <T> void load(String message, Work<T> work, Result<T> result) {
        int screen = generation;
        notice(message);
        data.execute(() -> {
            try {
                T value = work.get();
                activity.runOnUiThread(() -> {
                    if (!isShowing() || screen != generation) return;
                    saving = false;
                    notice("");
                    result.show(value);
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    if (!isShowing() || screen != generation) return;
                    saving = false;
                    notice(error instanceof IllegalStateException ? error.getMessage() : "Could not load station data. Try again.");
                });
            }
        });
    }

    private Button button(LinearLayout parent, String name, boolean primary, Runnable run) {
        Button button = new Button(getContext());
        button.setAllCaps(false);
        button.setText(name);
        button.setTextSize(14);
        button.setTextColor(TvTheme.primary());
        button.setBackground(states(primary ? (TvTheme.current() == TvTheme.Preset.ORIGINAL ? 0xff164b80 : TvTheme.selection()) : TvTheme.tile()));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setOnClickListener(view -> { if (!saving) run.run(); });
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(parent.getOrientation() == LinearLayout.HORIZONTAL ? -2 : -1, dp(38));
        size.setMargins(0, dp(3), dp(8), dp(4));
        parent.addView(button, size);
        return button;
    }

    private View card(LinearLayout row, String icon, String name, String description,
                      int color, int height, String poster, Runnable run) {
        LinearLayout view = column();
        view.setPadding(dp(12), dp(8), dp(12), dp(8));
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setBackground(states(color));
        view.setFocusable(true);
        view.setContentDescription(name);
        view.setOnClickListener(tile -> { if (!saving) run.run(); });
        FrameLayout visual = new FrameLayout(getContext());
        TextView mark = text(icon, 25, TvTheme.accent());
        mark.setGravity(poster.isEmpty() ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER);
        visual.addView(mark, new FrameLayout.LayoutParams(-1, -1));
        if (!poster.isEmpty()) {
            ImageView image = new ImageView(getContext());
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            visual.addView(image, new FrameLayout.LayoutParams(-1, -1));
            loadPoster(poster, image);
        }
        if (!icon.isEmpty() || !poster.isEmpty())
            view.addView(visual, new LinearLayout.LayoutParams(-1, poster.isEmpty() ? dp(30) : 0, poster.isEmpty() ? 0 : 1));
        TextView label = text(name, 16, TvTheme.primary());
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.addView(label);
        if (!description.isEmpty()) {
            TextView detail = text(description, 12, TvTheme.secondary());
            detail.setMaxLines(description.contains("\n") ? 5 : 2);
            view.addView(detail);
        }
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(height), 1);
        size.setMargins(0, dp(4), dp(9), dp(5));
        row.addView(view, size);
        return view;
    }

    private void loadPoster(String id, ImageView image) {
        image.setTag(id);
        Bitmap cached = posters.get(id);
        if (cached != null) { image.setImageBitmap(cached); return; }
        int screen = generation;
        art.execute(() -> {
            try {
                Bitmap bitmap = guide.provider.stationPoster(id);
                if (bitmap == null) return;
                activity.runOnUiThread(() -> {
                    if (!isShowing()) return;
                    posters.put(id, bitmap);
                    if (screen == generation && id.equals(image.getTag())) image.setImageBitmap(bitmap);
                });
            } catch (Exception ignored) { }
        });
    }

    private void landing() {
        screen("Channel Builder", "Build a channel",
            "Turn your favourite movies and television shows into personalised channels that are always playing.", this::dismiss);
        if (guide == null) {
            body.addView(text("Stations on this connection are managed in the ChannelCast web portal.", 17, TvTheme.secondary()));
            button(body, "Return to TV", false, this::dismiss).requestFocus();
            return;
        }
        String[] titles = {"Choose your content", "Recommended Channels", "Filter by metadata", "Public lists", "Import a playlist", DirectSchedule.SMART_CHANNELS_LABEL, "Manage Generated Channels"};
        String[] details = {"Handpick your movies and shows", "Discover ideas inspired by your library",
            "Build around genres, countries and decades", "No public-list provider configured",
            "Use a Plex or Jellyfin video playlist", "Keep dynamic channels in sync with your library.", "Edit the channels generated from your library."};
        Runnable[] actions = {this::newManual, this::recommend, () -> metadata(null, DirectProvider.json("mode","filter")),
            () -> unavailable("Public lists", "There are no authorised public-list providers configured."), this::playlists, this::dynamic, () -> activity.manageGeneratedChannels(guide)};
        for (int i = 0; i < titles.length;) {
            LinearLayout cards = row(body);
            for (int col = 0; col < 3 && i < titles.length; col++, i++) {
                int index = i;
                View tile = card(cards, "", titles[i], details[i], TvTheme.surface(), 108, "", () -> {
                    focused = titles[index];
                    actions[index].run();
                });
                if (focused.equals(titles[i])) tile.requestFocus();
            }
        }
        LinearLayout footer = row(body);
        button(footer, "Audio stations", false, () -> unavailable("Audio stations", "The station catalogue currently supports movies and television programmes."));
        Button manage = button(footer, "Manage created channels", false, this::manage);
        if (focused.equals("Manage created channels")) manage.requestFocus();
    }

    private void unavailable(String name, String explanation) {
        screen("Channel Builder", name, explanation, this::landing);
        button(body, "Back to Channel Builder", false, this::landing).requestFocus();
    }

    private void newManual() {
        selected.clear();
        editing = null;
        original = null;
        offset = 0;
        browse();
    }

    private void leaveManual() {
        Runnable exit = editing == null ? this::landing : this::manage;
        if (selected.isEmpty()) { exit.run(); return; }
        screen("Choose content", "Discard this selection?", "Your selections have not been saved.", this::browse);
        button(body, "Keep selecting", true, this::browse).requestFocus();
        button(body, "Discard changes", false, exit);
    }

    private void browse() {
        screen("Choose content  ·  1 of 3", "Choose your content", "Browse the libraries enabled on this connection.", this::leaveManual, true);
        ScrollView scroller = (ScrollView)body.getParent();
        LinearLayout columns = (LinearLayout)scroller.getParent();
        ViewGroup.LayoutParams viewport = scroller.getLayoutParams();
        int viewportIndex = columns.indexOfChild(scroller);
        scroller.removeView(body);
        columns.removeViewAt(viewportIndex);
        columns.addView(body, viewportIndex, viewport);
        LinearLayout filters = row(body);
        button(filters, "Movies", !tv, () -> { tv = false; offset = 0; browse(); });
        button(filters, "TV Shows", tv, () -> { tv = true; offset = 0; browse(); });
        button(filters, search.isEmpty() ? "Search" : "Search · " + search, false,
            () -> input("Search by title", search, value -> { search = value; offset = 0; browse(); }, this::browse));
        button(filters, genre.isEmpty() ? "Genre" : "Genre · " + genre, false,
            () -> load("Reading genres…", () -> guide.metadataValues("genre"), entries -> {
                java.util.List<String> genres = new java.util.ArrayList<>();
                genres.add("All genres");
                genres.addAll(entries.keySet());
                new android.app.AlertDialog.Builder(getContext()).setTitle("Filter by genre")
                    .setItems(genres.toArray(new String[0]), (popup, position) -> {
                        genre = position == 0 ? "" : genres.get(position).toLowerCase(java.util.Locale.ROOT);
                        offset = 0;
                        browse();
                    }).show();
            }));
        button(filters, ascending ? "A–Z" : "Z–A", false, () -> { ascending = !ascending; offset = 0; browse(); });
        Button review = button(actionPanel, "Review selection · " + selected.size(), true, this::review);
        review.setId(View.generateViewId());
        review.setEnabled(!selected.isEmpty());
        android.widget.GridView grid = new android.widget.GridView(getContext());
        grid.setNumColumns(5);
        grid.setSelector(surface(0x225CB5FF, true));
        grid.setDrawSelectorOnTop(true);
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(8));
        grid.setStretchMode(android.widget.GridView.STRETCH_COLUMN_WIDTH);
        grid.setId(View.generateViewId());
        grid.setNextFocusRightId(review.getId());
        review.setNextFocusLeftId(grid.getId());
        grid.setOnKeyListener((view, key, event) -> {
            int index = grid.getSelectedItemPosition();
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && key == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                    && review.isEnabled() && index >= 0 && (index % 5 == 4 || index + 1 == grid.getCount())) {
                review.requestFocus();
                return true;
            }
            return false;
        });
        body.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        button(filters, "Jump to letter", false, () -> {
            EditText letter = new EditText(getContext());
            letter.setSingleLine(true);
            new android.app.AlertDialog.Builder(getContext()).setTitle("Jump to letter").setView(letter)
                .setNegativeButton("Cancel", null).setPositiveButton("Go", (popup, choice) -> {
            String value = letter.getText().toString().trim();
            android.widget.ListAdapter adapter = grid.getAdapter();
            if (value.isEmpty() || adapter == null) return;
            for (int i = 0; i < adapter.getCount(); i++) {
                JSONObject item = (JSONObject)adapter.getItem(i);
                if (item.optString("label").regionMatches(true, 0, value, 0, value.length())) {
                    grid.requestFocus();
                    grid.setSelection(i);
                    break;
                }
            }
                }).show();
        });
        load("Finding titles…", () -> guide.stationTitles(tv ? "tv" : "movie", search, genre, ascending), titles -> {
            grid.setAdapter(new android.widget.BaseAdapter() {
                @Override public int getCount() { return titles.length(); }
                @Override public JSONObject getItem(int index) { return titles.optJSONObject(index); }
                @Override public long getItemId(int index) { return index; }
                @Override public View getView(int index, View recycled, ViewGroup parent) {
                    LinearLayout tile = recycled == null ? column() : (LinearLayout)recycled;
                    if (recycled == null) {
                        tile.setPadding(dp(5), dp(5), dp(5), dp(5));
                        ImageView poster = new ImageView(getContext());
                        poster.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        poster.setBackgroundColor(TvTheme.background());
                        tile.addView(poster, -1, dp(138));
                        TextView name = text("", 14, TvTheme.primary());
                        name.setSingleLine(true);
                        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        tile.addView(name);
                        tile.addView(text("", 12, TvTheme.secondary()));
                    }
                    JSONObject entry = getItem(index);
                    boolean checked = selected.containsKey(entry.optString("key"));
                    tile.setBackground(states(checked ? TvTheme.selection() : TvTheme.tile()));
                    ImageView poster = (ImageView)tile.getChildAt(0);
                    String id = entry.optString("artId");
                    if (!id.equals(poster.getTag())) {
                        poster.setImageDrawable(null);
                        loadPoster(id, poster);
                    }
                    ((TextView)tile.getChildAt(1)).setText((checked ? "✓  " : "") + entry.optString("label"));
                    ((TextView)tile.getChildAt(2)).setText(entry.optInt("year") > 0 ? entry.optString("year") : "");
                    return tile;
                }
            });
            grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int index, long id) { offset = index; }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            });
            grid.setOnItemClickListener((parent, view, index, id) -> {
                JSONObject item = titles.optJSONObject(index);
                String key = item.optString("key");
                if (selected.remove(key) == null) selected.put(key, item.optString("label"));
                review.setText("Review selection · " + selected.size());
                review.setEnabled(!selected.isEmpty());
                ((android.widget.BaseAdapter)grid.getAdapter()).notifyDataSetChanged();
            });
            if (titles.length() == 0) notice("No titles match these filters.");
            else { grid.setSelection(Math.min(offset, titles.length() - 1)); grid.requestFocus(); }
        });
    }

    private EditText field(String label, String value, int kind) {
        body.addView(text(label, 13, TvTheme.secondary()));
        EditText input = new EditText(getContext());
        input.setSingleLine();
        input.setInputType(kind);
        input.setText(value);
        input.setTextColor(TvTheme.primary());
        input.setPadding(dp(10), 0, dp(10), 0);
        input.setBackground(states(TvTheme.surface()));
        body.addView(input, new LinearLayout.LayoutParams(-1, dp(42)));
        return input;
    }

    private void input(String label, String value, Result<String> apply, Runnable previous) {
        screen("Choose content", label, "", previous);
        EditText field = field(label, value, InputType.TYPE_CLASS_TEXT);
        button(body, "Apply", true, () -> {
            keyboard(field);
            apply.show(field.getText().toString().trim());
        }).requestFocus();
    }

    private void keyboard(View view) {
        android.view.inputmethod.InputMethodManager manager = (android.view.inputmethod.InputMethodManager)
            getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (manager != null) manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void review() {
        screen("Choose content  ·  1 of 3", "Review selection", selected.size() + " titles selected", this::browse, true);
        button(actionPanel == null ? body : actionPanel, "Personalise station", true, () -> {
            if (selected.isEmpty()) { notice("Choose at least one movie or series."); return; }
            JSONObject definition = original == null ? DirectProvider.json("mode","manual") : original;
            put(definition, "selected", new JSONArray(selected.keySet()));
            put(definition, "labels", new JSONObject(selected));
            customise(editing, definition, this::review);
        }).requestFocus();
        for (String key : selected.keySet()) button(body, "Remove  ·  " + selected.get(key), false, () -> {
            selected.remove(key);
            review();
        });
    }

    private void recommend() {
        Runnable previous = entryPage == 1 ? this::dismiss : this::landing;
        screen("Choose content  ·  1 of 3", "Recommended Channels", "Based on titles available in your selected libraries.", previous);
        load("Checking your library…", guide::recommendations, choices -> {
            LinearLayout cards = null;
            String group = "";
            int column = 0;
            for (int i = 0; i < choices.length(); i++) {
                JSONObject item = choices.optJSONObject(i);
                if (!group.equals(item.optString("group"))) {
                    group = item.optString("group");
                    body.addView(text(group, 19, TvTheme.focus()));
                    column = 0;
                }
                if (column++ % 2 == 0) cards = row(body);
                long minutes = item.optLong("duration") / 60000;
                String summary = item.optInt("movies") + " films · " + item.optInt("series") + " series · " +
                    item.optInt("episodes") + " episodes · " + minutes / 60 + " h " + minutes % 60 + " min";
                String details = item.optString("reason") + "\n" + summary + "\n" +
                    (item.optBoolean("automatic") ? "Updates with your library" : "Uses the current source lineup");
                View tile = card(cards, "✦", item.optString("name"), details,
                    PALETTES[i % 6], 175, item.optString("artId"), () -> preview(null, item, this::recommend, true));
                if (i == 0) tile.requestFocus();
            }
            if (choices.length() == 0) notice("No recommendations have enough matching titles yet.");
            button(body, entryPage == 1 ? "Back to Channel management" : "Back to Channel Builder", false, previous);
        });
    }

    private void metadata(String id, JSONObject definition) {
        screen("Choose content  ·  1 of 3", "Filter by metadata", "Review the matches before creating your station.", this::landing);
        LinearLayout columns = row(body);
        LinearLayout filters = column();
        LinearLayout results = column();
        columns.addView(filters, new LinearLayout.LayoutParams(0, -2, 1));
        columns.addView(results, new LinearLayout.LayoutParams(0, -2, 2));
        String[] keys = {"genre", "country", "decade", "studio", "rating"};
        String[] labels = {"Genre", "Country", "Decade", "Studio", "Age rating"};
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i], label = labels[i];
            JSONArray saved = definition.optJSONArray(key);
            String current = saved == null ? definition.optString(key) : saved.length() == 0 ? "" : saved.length() + " selected";
            View filter = button(filters, current.isEmpty() ? label : label + "  ·  " + current, false,
                () -> load("Reading " + label.toLowerCase(java.util.Locale.ROOT) + "…", () -> guide.metadataValues(key), entries -> {
                    String[] values = entries.keySet().toArray(new String[0]);
                    String[] choices = new String[values.length];
                    boolean[] checked = new boolean[values.length];
                    for (int value = 0; value < values.length; value++) {
                        String name = values[value];
                        choices[value] = (key.equals("decade") ? name + "s" : name) + "  ·  " + entries.get(name);
                        if (saved == null) checked[value] = name.equalsIgnoreCase(current);
                        else for (int j = 0; j < saved.length(); j++) checked[value] |= name.equalsIgnoreCase(saved.optString(j));
                    }
                    if (values.length == 0) { notice("No matching metadata is available."); return; }
                    TvSelection.show(getContext(), label, choices, checked, "Apply", false, selection -> {
                        JSONArray next = new JSONArray();
                        for (int j = 0; j < values.length; j++) if (selection[j]) next.put(values[j]);
                        put(definition, key, next);
                        metadata(id, definition);
                    }, null);
                }));
            if (i == 0) filter.requestFocus();
        }
        load("Counting matches…", () -> guide.stationPreview(definition), summary -> {
            showSummary(results, summary);
            button(results, "Personalise station", true, () -> customise(id, definition, () -> metadata(id, definition)));
        });
    }

    private void playlists() {
        screen("Choose content  ·  1 of 3", "Import a playlist", "Choose a video playlist on the connected server.", this::landing);
        load("Loading playlists…", guide.provider::videoPlaylists, entries -> {
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                View choice = button(body, entry.optString("name"), false, () -> {
                    String id = entry.optString("id");
                    load("Matching playlist titles…", () -> guide.provider.videoPlaylistItems(id), ids ->
                        customise(null, DirectProvider.json("name",entry.optString("name"),"mode","playlist",
                            "playlist",id,"selected",new JSONArray(ids),"order","random"), this::playlists));
                });
                if (i == 0) choice.requestFocus();
            }
            if (entries.length() == 0) notice("No video playlists are available.");
        });
    }

    private void dynamic() {
        screen("Choose content  ·  1 of 3", DirectSchedule.SMART_CHANNELS_LABEL, "Schedule programmes recently added to your library.", this::landing);
        button(body, "Recently added movies", true, () -> period(false)).requestFocus();
        button(body, "Recently added TV", false, () -> period(true));
        button(body, "Recent movie releases", false, () -> customise(null,
            DirectProvider.json("name","Recent movie releases","mode","recentReleases"), this::dynamic));
        button(body, "Seasonal and existing smart channels", false, () -> activity.showGeneratedSmartChannels(guide));
    }

    private void period(boolean television) {
        input("Days to include", "30", value -> {
            if (!value.matches("[1-9][0-9]{0,2}") || Integer.parseInt(value) > 365) {
                notice("Enter a number between 1 and 365."); return;
            }
            customise(null, DirectProvider.json("name",television ? "Recently added TV" : "Recently added movies",
                "mode",television ? "recentTV" : "recentFilms","days",Integer.parseInt(value)), this::dynamic);
        }, this::dynamic);
    }

    private static final String[] ORDERS = {"shuffle", "sequential", "chronological", "random", "source"};
    private static final String[] LABELS = {"Shuffle series and episodes", "Shuffle series, sequential episodes", "Chronological", "Fully random", "Source order"};

    private String orderLabel(String order) {
        return LABELS[Math.max(0, java.util.Arrays.asList(ORDERS).indexOf(order))];
    }

    private void customise(String id, JSONObject definition, Runnable previous) {
        screen("Personalise  ·  2 of 3", "Make it your station", "Choose how your station will appear in the guide.", previous);
        String proposed = definition.optString("name", definition.optString("genre"));
        if (proposed.isEmpty() && selected.size() == 1 && "manual".equals(definition.optString("mode")))
            proposed = selected.values().iterator().next();
        EditText name = field("Station name", proposed, InputType.TYPE_CLASS_TEXT);
        int[] order = {Math.max(0, java.util.Arrays.asList(ORDERS).indexOf(definition.optString("order")))};
        LinearLayout choices = row(body);
        Button schedule = button(choices, LABELS[order[0]], false, () -> {});
        schedule.setOnClickListener(view -> {
            order[0] = (order[0] + 1) % ORDERS.length;
            schedule.setText(LABELS[order[0]]);
        });
        String[] styles = {"Library artwork", "Blue logo", "Violet logo", "Teal logo"};
        int[] style = {Math.max(0, Math.min(3, definition.optInt("artStyle")))};
        Button logo = button(choices, styles[style[0]], false, () -> {});
        logo.setOnClickListener(view -> { style[0] = (style[0] + 1) % styles.length; logo.setText(styles[style[0]]); });
        button(body, "Preview station", true, () -> {
            String title = name.getText().toString().trim();
            if (title.isEmpty() || title.length() > 100) { notice("Enter a station name of up to 100 characters."); return; }
            keyboard(name);
            put(definition, "name", title);
            put(definition, "order", ORDERS[order[0]]);
            put(definition, "artStyle", style[0]);
            preview(id, definition, previous, false);
        }).requestFocus();
    }

    private void preview(String id, JSONObject definition, Runnable previous, boolean recommendation) {
        Runnable personalise = () -> customise(id, definition, previous);
        screen("Preview  ·  3 of 3", definition.optString("name"), orderLabel(definition.optString("order", "shuffle")),
            recommendation ? previous : personalise, recommendation);
        load("Preparing your station preview…", () -> guide.stationPreview(definition), summary -> {
            LinearLayout columns = row(body);
            LinearLayout hero = new LinearLayout(getContext());
            columns.addView(hero, new LinearLayout.LayoutParams(0, -2, 1));
            int style = Math.min(3, Math.max(0, definition.optInt("artStyle")));
            card(hero, "▣", definition.optString("name"), "", PALETTES[style], 208,
                style == 0 ? summary.optString("artId") : "", personalise);
            LinearLayout details = column();
            columns.addView(details, new LinearLayout.LayoutParams(0, -2, 2));
            showSummary(details, summary);
            LinearLayout choices = recommendation ? actionPanel : row(body);
            if (summary.optLong("duration") > 0) button(choices, id == null ? "Create Station" : "Save Station",
                true, () -> save(id, definition)).requestFocus();
            else notice("There are no playable programmes for this selection.");
            button(choices, "Personalise station", false, personalise);
            if (recommendation) button(choices, "Dismiss recommendation", false, () ->
                load("Saving your preference…", () -> {
                    guide.dismissRecommendation(definition.optString("recommendationId"));
                    return null;
                }, ignored -> previous.run()));
        });
    }

    private void showSummary(LinearLayout parent, JSONObject summary) {
        long minutes = summary.optLong("duration") / 60000;
        parent.addView(text(summary.optInt("movies") + " movies  ·  " + summary.optInt("series") + " series  ·  " +
            summary.optInt("episodes") + " episodes\n" + minutes / 60 + " h " + minutes % 60 + " min of programming", 19, TvTheme.primary()));
        JSONArray samples = DirectProvider.array(summary, "sample");
        for (int i = 0; i < samples.length(); i++) {
            TextView sample = text(samples.optString(i), 14, TvTheme.secondary());
            sample.setPadding(0, dp(4), 0, 0);
            parent.addView(sample);
        }
    }

    private void save(String id, JSONObject definition) {
        String key = id == null ? UUID.randomUUID().toString() : id;
        saving = true;
        load("Generating your station schedule…", () -> { guide.saveCustom(key, definition); return key; }, saved -> {
            activity.studioStationChanged(saved);
            complete(saved, definition);
        });
    }

    private void complete(String id, JSONObject definition) {
        String name = definition.optString("name");
        screen("Channel Builder", "Your station is ready", name + " is scheduled and available in the programme guide.", this::landing);
        LinearLayout options = row(body);
        button(options, "Watch station now", true, () -> { dismiss(); activity.openStudioStation(id, name, true); }).requestFocus();
        button(options, "View in programme guide", false, () -> { dismiss(); activity.openStudioStation(id, name, false); });
        button(options, "Create another station", false, this::landing);
        button(options, "Manage station", false, () -> manageOne(id, definition));
    }

    private void manage() {
        focused = "Manage created channels";
        Runnable previous = entryPage == 2 ? this::dismiss : this::landing;
        screen("Channel Builder", "Manage created channels", "Channels you created on this connection.", previous);
        load("Loading stations…", guide::customDirectory, entries -> {
            LinearLayout cards = null;
            for (int i = 0; i < entries.length(); i++) {
                if (i % 3 == 0) cards = row(body);
                JSONObject entry = entries.optJSONObject(i);
                JSONObject rule = entry.optJSONObject("definition");
                JSONObject summary = entry.optJSONObject("summary");
                String id = entry.optString("id");
                int number = activity.studioStationNumber(id);
                View tile = card(cards, "▣", rule.optString("name"), (number > 0 ? "Channel " + number + "  ·  " : "") +
                    summary.optInt("movies") + " movies  ·  " + summary.optInt("series") + " series", PALETTES[i % 6], 132,
                    rule.optInt("artStyle") == 0 ? summary.optString("artId") : "", () -> manageOne(id, rule));
                if (i == 0) tile.requestFocus();
            }
            if (entries.length() == 0) notice("You have no created channels yet.");
            button(body, entryPage == 2 ? "Back to Channel management" : "Back to Channel Builder", false, previous);
        });
    }

    private void manageOne(String id, JSONObject definition) {
        screen("Manage stations", definition.optString("name"), "", this::manage);
        button(body, "Rename, change artwork or scheduling", true,
            () -> customise(id, definition, () -> manageOne(id, definition))).requestFocus();
        String mode = definition.optString("mode");
        if (mode.equals("manual")) button(body, "Add or remove titles", false, () -> {
            editing = id;
            original = definition;
            selected.clear();
            JSONArray keys = DirectProvider.array(definition, "selected");
            JSONObject labels = definition.optJSONObject("labels");
            for (int i = 0; i < keys.length(); i++) {
                String key = keys.optString(i);
                selected.put(key, labels == null ? key : labels.optString(key, key));
            }
            offset = 0;
            browse();
        });
        if (mode.equals("filter")) button(body, "Edit filters", false, () -> metadata(id, definition));
        if (mode.equals("playlist") && !definition.optString("playlist").isEmpty())
            button(body, "Reload playlist contents", false, () ->
            load("Reloading playlist…", () -> guide.provider.videoPlaylistItems(definition.optString("playlist")), ids -> {
                put(definition, "selected", new JSONArray(ids));
                preview(id, definition, () -> manageOne(id, definition), false);
            }));
        button(body, "Refresh schedule", false, () -> {
            saving = true;
            load("Refreshing your station schedule…", () -> {
                guide.refreshSchedules(id, definition.optString("order", guide.channelOrder(id)));
                return id;
            }, value -> { activity.studioStationChanged(id); notice("Future schedule refreshed."); });
        });
        button(body, activity.studioStationHidden(id) ? "Show station" : "Hide station", false, () -> {
            activity.toggleStudioStation(id);
            manageOne(id, definition);
        });
        button(body, "Move station to top", false, () -> {
            activity.moveStudioStationFirst(id);
            notice("Station moved to the top of the guide.");
        });
        button(body, "Delete station", false, () -> confirmDelete(id, definition));
    }

    private void confirmDelete(String id, JSONObject definition) {
        Runnable previous = () -> manageOne(id, definition);
        screen("Manage stations", "Delete " + definition.optString("name") + "?", "This removes its schedule from the guide.", previous);
        button(body, "Keep station", true, previous).requestFocus();
        button(body, "Delete station", false, () -> {
            saving = true;
            load("Deleting station…", () -> { guide.saveCustom(id, null); return id; }, deleted -> {
                activity.studioStationChanged(deleted);
                manage();
            });
        });
    }

    private static void put(JSONObject object, String key, Object value) {
        try { object.put(key, value); }
        catch (org.json.JSONException error) { throw new IllegalArgumentException(error); }
    }
}
