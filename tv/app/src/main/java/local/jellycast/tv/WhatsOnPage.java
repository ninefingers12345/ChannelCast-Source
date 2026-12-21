package local.jellycast.tv;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Window;
import android.view.View;
import android.widget.TextClock;
import android.widget.ProgressBar;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Date;


/** A browse-only view of the current authorised guide window. */
final class WhatsOnPage extends Dialog {
    interface Tune { void programme(JSONObject channel, JSONObject entry); }
    interface ArtworkResult { void accept(Bitmap bitmap); }
    interface Artwork { void load(JSONObject channel, JSONObject entry, ArtworkResult result); }
    private interface ProgrammeAction { void accept(Programme programme); }

    private final LinearLayout body;
    private final String tunedChannel;
    private final List<ProgrammeCard> artworkCandidates = new ArrayList<>();
    private View first;
    private LinearLayout applicationRow;
    private View featured;
    private ImageView backdrop;
    private TextView status, title, timing, summary;
    private static final int INSET = 36;

    WhatsOnPage(Activity activity, JSONArray guide, long now, String tunedChannel, Tune tune, Artwork artwork,
            Runnable openGuide, java.util.Map<String, Runnable> actions) {
        super(activity);
        this.tunedChannel = tunedChannel;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout opening = new LinearLayout(activity);
        opening.setOrientation(LinearLayout.VERTICAL);
        opening.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // Keep the spotlight and On Now together in the opening viewport.
                opening.getLayoutParams().height = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
                    ? MeasureSpec.getSize(heightSpec) : LayoutParams.WRAP_CONTENT;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        scroll.setFillViewport(true);
        scroll.setOnScrollChangeListener((view, x, y, previousX, previousY) -> loadVisibleArtwork());
        scroll.setFocusable(false);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBackgroundColor(TvTheme.background());
        body.setPadding(0, 0, 0, dp(24));
        scroll.addView(body);
        body.addView(opening);
        addFeature(opening);
        setContentView(scroll);
        List<Programme> current = new ArrayList<>();
        List<Programme> films = new ArrayList<>();
        List<Programme> upcoming = new ArrayList<>();
        for (int i = 0; i < guide.length(); i++) {
            JSONObject channel = guide.optJSONObject(i);
            if (channel == null) continue;
            JSONArray entries = DirectProvider.array(channel, "programmes");
            for (int j = 0; j < entries.length(); j++) {
                JSONObject entry = entries.optJSONObject(j);
                if (entry == null || entry.optString("id").isEmpty()) continue;
                long start = entry.optLong("startsAt");
                if (start <= now && now < entry.optLong("endsAt")) {
                    Programme programme = new Programme(channel, entry);
                    current.add(programme);
                    if ("movie".equalsIgnoreCase(entry.optString("mediaType"))) films.add(programme);
                } else if (start > now && start - now <= 30 * 60000L) {
                    upcoming.add(new Programme(channel, entry));
                    break;
                }
            }
        }
        Collections.sort(upcoming, (a, b) -> Long.compare(a.entry.optLong("startsAt"), b.entry.optLong("startsAt")));
        ProgrammeAction play = item -> { dismiss(); tune.programme(item.channel, item.entry); };
        addActions(actions);
        addRow(opening, "On Now", current, true, now, artwork, play);
        if (!actions.isEmpty() && !current.isEmpty()) {
            ImageView down = new ImageView(activity);
            down.setImageDrawable(themedIcon(PlayerActionIcon.DOWN, 18, TvTheme.secondary()));
            down.setScaleType(ImageView.ScaleType.CENTER);
            down.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams cue = new LinearLayout.LayoutParams(dp(18), dp(18));
            cue.gravity = Gravity.CENTER_HORIZONTAL;
            cue.bottomMargin = dp(5);
            opening.addView(down, cue);
        }
        if (first == null) first = applicationRow.getChildAt(0);
        addRow(body, "Starting Soon", upcoming, false, now, artwork, item -> { dismiss(); openGuide.run(); });
        addRow(body, "Films On Now", films, true, now, artwork, play);
        if (current.isEmpty() && upcoming.isEmpty()) {
            title.setText("What’s On");
            summary.setText("No programmes are available in this guide window.");
        }
    }

    @Override protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setWindowAnimations(0);
            window.setLayout(-1, -1);
            window.getDecorView().post(this::loadVisibleArtwork);
            if (first != null) window.getDecorView().post(first::requestFocusFromTouch);
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && getCurrentFocus() == null && first != null) first.requestFocus();
    }

    private void addActions(java.util.Map<String, Runnable> actions) {
        TextView heading = text("Application", 18, TvTheme.primary());
        heading.setPadding(dp(INSET), dp(12), 0, dp(8));
        body.addView(heading);
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        LinearLayout row = new LinearLayout(getContext());
        applicationRow = row;
        row.setPadding(dp(INSET), 0, dp(INSET), 0);
        scroll.addView(row);
        body.addView(scroll);
        for (java.util.Map.Entry<String, Runnable> entry : actions.entrySet()) {
            Button tile = new Button(getContext());
            tile.setAllCaps(false);
            tile.setText(entry.getKey());
            tile.setTextSize(15);
            tile.setTypeface(TvTheme.MEDIUM);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(8), dp(16), dp(8), dp(16));
            tile.setCompoundDrawablePadding(dp(9));
            tile.setIncludeFontPadding(false);
            int icon = switch (entry.getKey()) {
                case "TV Guide" -> 7;
                case "Channel Builder" -> 8;
                case "Settings" -> 9;
                case "Server and Libraries" -> PlayerActionIcon.SERVER;
                case "Favourite channels", "All visible channels" -> PlayerActionIcon.FAVOURITE;
                default -> PlayerActionIcon.CHANNEL_LIST;
            };
            tile.setCompoundDrawables(null, themedIcon(icon, 29, TvTheme.primary()), null, null);
            tile.setTextColor(TvTheme.primary());
            StateListDrawable focus = new StateListDrawable();
            focus.addState(new int[]{android.R.attr.state_focused}, panel(TvTheme.surface(), TvTheme.focus()));
            focus.addState(new int[0], panel(TvTheme.surface(), TvTheme.surface()));
            tile.setBackground(focus);
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(dp(216), dp(122));
            bounds.setMarginEnd(dp(12));
            addHorizontalCard(row, tile, bounds);
            tile.setOnClickListener(view -> { dismiss(); entry.getValue().run(); });
        }
    }

    private PlayerActionIcon themedIcon(int icon, int size, int color) {
        PlayerActionIcon drawable = new PlayerActionIcon(icon, dp(size));
        drawable.setColorFilter(new android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN));
        return drawable;
    }

    private void addHorizontalCard(LinearLayout row, View card, LinearLayout.LayoutParams bounds) {
        card.setId(View.generateViewId());
        int previous = row.getChildCount() - 1;
        card.setNextFocusLeftId(card.getId());
        card.setNextFocusRightId(card.getId());
        if (previous >= 0) {
            View left = row.getChildAt(previous);
            left.setNextFocusRightId(card.getId());
            card.setNextFocusLeftId(left.getId());
        }
        row.addView(card, bounds);
    }

    private void addFeature(LinearLayout page) {
        FrameLayout feature = new FrameLayout(getContext());
        feature.setMinimumHeight(dp(210));
        page.addView(feature, new LinearLayout.LayoutParams(-1, 0, 1));
        backdrop = image();
        feature.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        shade(feature, GradientDrawable.Orientation.LEFT_RIGHT, TvTheme.tint(TvTheme.background(), 0xfa), TvTheme.tint(TvTheme.background(), 0x9c), TvTheme.transparent());
        shade(feature, GradientDrawable.Orientation.TOP_BOTTOM, TvTheme.tint(TvTheme.background(), 0x10), TvTheme.tint(TvTheme.background(), 0x16), TvTheme.background());

        TextView brand = new TextView(getContext());
        brand.setTextSize(16);
        brand.setTypeface(TvTheme.MEDIUM);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        TvTheme.setWordmark(brand, "");
        android.graphics.drawable.Drawable mark = getContext().getDrawable(R.drawable.startup_mark);
        mark.setBounds(0, 0, dp(22), dp(22));
        brand.setCompoundDrawables(mark, null, null, null);
        brand.setCompoundDrawablePadding(dp(6));
        FrameLayout.LayoutParams brandBounds = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        brandBounds.setMargins(dp(INSET), dp(16), 0, 0);
        feature.addView(brand, brandBounds);

        TextClock clock = new TextClock(getContext());
        clock.setTextColor(TvTheme.primary());
        clock.setTextSize(16);
        FrameLayout.LayoutParams clockBounds = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        clockBounds.setMargins(0, dp(16), dp(INSET), 0);
        feature.addView(clock, clockBounds);

        LinearLayout details = new LinearLayout(getContext());
        details.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams detailBounds = new FrameLayout.LayoutParams(dp(455), -2, Gravity.BOTTOM | Gravity.START);
        detailBounds.setMargins(dp(INSET), 0, dp(INSET), dp(10));
        feature.addView(details, detailBounds);
        status = caption("", 12, TvTheme.accent(), 1, details);
        title = caption("", 31, TvTheme.primary(), 1, details);
        title.setTypeface(TvTheme.MEDIUM);
        timing = caption("", 14, TvTheme.secondary(), 1, details);
        summary = caption("", 13, TvTheme.secondary(), 2, details);
    }

    private void addRow(LinearLayout parent, String label, List<Programme> items, boolean live, long now,
            Artwork artwork, ProgrammeAction action) {
        if (items.isEmpty()) return;
        TextView section = text(label, 18, TvTheme.primary());
        section.setTypeface(TvTheme.MEDIUM);
        section.setPadding(dp(INSET), dp(12), 0, dp(8));
        parent.addView(section);
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        LinearLayout row = new LinearLayout(getContext());
        row.setPadding(dp(INSET), dp(2), dp(INSET), dp(4));
        scroll.addView(row);
        parent.addView(scroll);
        appendCards(row, items, live, now, artwork, action, parent != body);
    }

    private void appendCards(LinearLayout row, List<Programme> items, boolean live, long now,
            Artwork artwork, ProgrammeAction action, boolean openingRow) {
        int end = Math.min(items.size(), row.getChildCount() + 16);
        for (int i = row.getChildCount(); i < end; i++) {
            ProgrammeCard card = new ProgrammeCard(items.get(i), live, now, artwork, action);
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(dp(216), dp(122));
            bounds.setMarginEnd(dp(12));
            addHorizontalCard(row, card, bounds);
            if (openingRow && applicationRow.getChildCount() > 0) {
                View shortcut = applicationRow.getChildAt(Math.min(i, applicationRow.getChildCount() - 1));
                card.setNextFocusDownId(shortcut.getId());
                card.setOnKeyListener((view, key, event) -> {
                    if (key != android.view.KeyEvent.KEYCODE_DPAD_DOWN) return false;
                    if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) shortcut.requestFocus();
                    return true;
                });
                if (i < applicationRow.getChildCount()) shortcut.setNextFocusUpId(card.getId());
            }
            if (first == null) {
                first = card;
                card.showInFeature();
            }
            if (i < 4) artworkCandidates.add(card);
            if (i == end - 1 && end < items.size()) {
                View.OnFocusChangeListener details = card.getOnFocusChangeListener();
                card.setOnFocusChangeListener((view, focused) -> {
                    details.onFocusChange(view, focused);
                    if (focused && row.getChildCount() == end) appendCards(row, items, live, now, artwork, action, openingRow);
                });
            }
        }
    }

    private void loadVisibleArtwork() {
        android.graphics.Rect visible = new android.graphics.Rect();
        for (java.util.Iterator<ProgrammeCard> cards = artworkCandidates.iterator(); cards.hasNext();) {
            ProgrammeCard card = cards.next();
            if (card.getGlobalVisibleRect(visible)) {
                cards.remove();
                card.load();
            }
        }
    }

    private final class ProgrammeCard extends FrameLayout {
        private final Programme item;
        private final Artwork artwork;
        private final ImageView art;
        private Bitmap bitmap;
        private boolean requested;
        private final boolean live;

        ProgrammeCard(Programme item, boolean live, long now, Artwork artwork, ProgrammeAction action) {
            super(WhatsOnPage.this.getContext());
            this.item = item;
            this.artwork = artwork;
            this.live = live;
            String name = item.entry.optString("title", "Programme");
            String channel = item.channel.optString("name");
            boolean playing = live && item.channel.optString("id").equals(tunedChannel);
            long starts = item.entry.optLong("startsAt");
            long ends = item.entry.optLong("endsAt");
            setFocusable(true);
            setClickable(true);
            setContentDescription(name + ", " + channel + ", " + (live ? "on now" : time(starts)) +
                (item.channel.optBoolean("favourite") ? ", favourite" : "") + (playing ? ", currently playing channel" : ""));
            setBackground(panel(TvTheme.surface(), TvTheme.surface()));
            setClipToOutline(true);

            art = image();
            addView(art, new FrameLayout.LayoutParams(-1, -1));
            shade(this, GradientDrawable.Orientation.TOP_BOTTOM, TvTheme.transparent(), TvTheme.tint(TvTheme.background(), 0x22), TvTheme.background());
            if (!live) {
                TextView badge = text(time(starts), 12, TvTheme.primary());
                badge.setPadding(dp(7), dp(3), dp(7), dp(3));
                badge.setBackground(panel(TvTheme.tint(TvTheme.surface(), 0xcc), TvTheme.tint(TvTheme.surface(), 0xcc)));
                FrameLayout.LayoutParams badgeBounds = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
                badgeBounds.setMargins(dp(9), dp(7), 0, 0);
                addView(badge, badgeBounds);
            }

            LinearLayout captions = new LinearLayout(getContext());
            captions.setOrientation(LinearLayout.VERTICAL);
            caption(name, 15, TvTheme.primary(), 1, captions).setTypeface(TvTheme.MEDIUM);
            caption((item.channel.optBoolean("favourite") ? "★  " : "") + channel,
                12, TvTheme.secondary(), 1, captions);
            if (live) {
                ProgressBar elapsed = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
                elapsed.setMax(1000);
                elapsed.setProgress((int) (1000 * (now - starts) / (ends - starts)));
                elapsed.setProgressTintList(android.content.res.ColorStateList.valueOf(TvTheme.focus()));
                LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, dp(4));
                bar.topMargin = dp(4);
                captions.addView(elapsed, bar);
            }
            FrameLayout.LayoutParams captionBounds = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            captionBounds.setMargins(dp(10), 0, dp(10), dp(9));
            addView(captions, captionBounds);

            StateListDrawable focus = new StateListDrawable();
            int gold = TvTheme.Preset.ORIGINAL.focus;
            int focusColour = tunedChannel == null ? TvTheme.focus() : TvTheme.primary();
            focus.addState(new int[]{android.R.attr.state_focused}, panel(0, playing ? gold : focusColour));
            focus.addState(new int[0], panel(0, playing ? gold : 0));
            setForeground(focus);
            setOnClickListener(view -> action.accept(item));
            setOnFocusChangeListener((view, focused) -> {
                if (!focused) return;
                showInFeature();
                load();
            });
        }

        void showInFeature() {
            featured = this;
            backdrop.setImageBitmap(bitmap);
            status.setText(live ? "ON NOW" : "STARTING SOON");
            title.setText(item.entry.optString("title", "Programme"));
            timing.setText(time(item.entry.optLong("startsAt")) + " – " +
                time(item.entry.optLong("endsAt")) + " · " + item.channel.optString("name"));
            summary.setText(item.entry.optString("summary"));
        }

        void load() {
            if (requested) return;
            requested = true;
            artwork.load(item.channel, item.entry, result -> {
                bitmap = result;
                art.setImageBitmap(result);
                if (featured == this) backdrop.setImageBitmap(result);
            });
        }
    }

    private ImageView image() {
        ImageView view = new ImageView(getContext());
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return view;
    }

    private void shade(FrameLayout parent, GradientDrawable.Orientation direction, int... colours) {
        View layer = new View(getContext());
        layer.setBackground(new GradientDrawable(direction, colours));
        parent.addView(layer, new FrameLayout.LayoutParams(-1, -1));
    }

    private TextView caption(String value, int size, int colour, int lines, LinearLayout parent) {
        TextView view = text(value, size, colour);
        view.setMaxLines(lines);
        view.setEllipsize(TextUtils.TruncateAt.END);
        parent.addView(view);
        return view;
    }

    private String time(long timestamp) {
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(timestamp));
    }

    private GradientDrawable panel(int fill, int border) {
        return TvTheme.panel(getContext(), fill, fill == border ? 0 : border, TvTheme.ART_RADIUS);
    }

    private TextView text(String value, int size, int colour) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(colour);
        view.setTypeface(TvTheme.REGULAR);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }

    private static final class Programme {
        final JSONObject channel, entry;
        Programme(JSONObject channel, JSONObject entry) { this.channel = channel; this.entry = entry; }
    }
}
