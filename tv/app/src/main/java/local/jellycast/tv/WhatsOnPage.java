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
    interface Details { void load(JSONObject entry, boolean expanded, java.util.function.Consumer<JSONObject> result); }
    private Details detailsLoader;
    void setDetailsLoader(Details loader) { detailsLoader = loader; }

    private interface ProgrammeAction { void accept(Programme programme); }

    private final LinearLayout body;
    private final String tunedChannel;
    private final List<ProgrammeCard> artworkCandidates = new ArrayList<>();
    private View first;
    private LinearLayout applicationRow;
    private View featured;
    private ImageView backdrop;
    private ScrollView pageScroll;
    private LinearLayout expanded;
    private View detailsShade;
    private boolean closingDetails, consumedDetailsDown;
    private FrameLayout banner;
    private LinearLayout spotlight;
    private ProgrammeCard expandedCard;
    private TextView status, title, episodeTitle, timing, summary;
    private static final int INSET = 36;

    WhatsOnPage(Activity activity, JSONArray guide, long now, String tunedChannel, Tune tune, Artwork artwork,
            Runnable openGuide, java.util.Map<String, Runnable> actions, Runnable manageFavourites) {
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
        pageScroll = scroll;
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
        var favourites = new ArrayList<Programme>();
        for (Programme item : current) if (item.channel.optBoolean("favourite")) favourites.add(item);
        boolean hasFavouriteChannel = false;
        for (int i = 0; i < guide.length(); i++) {
            JSONObject channel = guide.optJSONObject(i);
            if (channel != null && channel.optBoolean("favourite")) hasFavouriteChannel = true;
        }
        if (hasFavouriteChannel) addRow(body, "Favourite channels", favourites, false, now, artwork, play);
        else {
            LinearLayout empty = new LinearLayout(activity);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setPadding(dp(INSET), dp(12), dp(INSET), dp(12));
            empty.addView(text("Make ChannelCast your own", 20, TvTheme.primary()));
            empty.addView(text("Add your favourite channels for quick access to the programmes you enjoy most.", 15, TvTheme.secondary()));
            TextView add = text("Add Favourite Channels", 17, TvTheme.primary());
            add.setPadding(dp(12), dp(10), dp(12), dp(10));
            add.setFocusable(true);
            add.setOnFocusChangeListener((view, focused) -> add.setTextColor(focused ? TvTheme.accent() : TvTheme.primary()));
            add.setOnClickListener(view -> { dismiss(); manageFavourites.run(); });
            empty.addView(add);
            body.addView(empty);
        }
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
                case "Media Browser" -> 6;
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
            tile.setOnClickListener(view -> {
                if ("TV Guide".equals(entry.getKey())) dismiss();
                entry.getValue().run();
            });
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
        banner = feature;
        feature.setMinimumHeight(dp(210));
        page.addView(feature, new LinearLayout.LayoutParams(-1, 0, 1));
        backdrop = new ImageView(getContext()) {
            @Override protected boolean setFrame(int left, int top, int right, int bottom) {
                boolean changed = super.setFrame(left, top, right, bottom);
                updateCrop();
                return changed;
            }

            @Override public void setImageBitmap(Bitmap image) {
                super.setImageBitmap(image);
                updateCrop();
            }

            private void updateCrop() {
                android.graphics.drawable.Drawable image = getDrawable();
                if (image == null || image.getIntrinsicWidth() < 1 || image.getIntrinsicHeight() < 1 ||
                    getWidth() < 1 || getHeight() < 1) return;
                float scale = Math.max(getWidth() / (float)image.getIntrinsicWidth(),
                    getHeight() / (float)image.getIntrinsicHeight());
                android.graphics.Matrix crop = new android.graphics.Matrix();
                crop.setScale(scale, scale);
                crop.postTranslate((getWidth() - image.getIntrinsicWidth() * scale) / 2, 0);
                setImageMatrix(crop);
            }
        };
        backdrop.setScaleType(ImageView.ScaleType.MATRIX);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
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
        spotlight = details;
        FrameLayout.LayoutParams detailBounds = new FrameLayout.LayoutParams(dp(455), -2, Gravity.BOTTOM | Gravity.START);
        detailBounds.setMargins(dp(INSET), 0, dp(INSET), dp(10));
        feature.addView(details, detailBounds);
        status = caption("", 12, TvTheme.accent(), 1, details);
        title = caption("", 31, TvTheme.primary(), 1, details);
        title.setTypeface(TvTheme.MEDIUM);
        episodeTitle = caption("", 16, TvTheme.primary(), 1, details);
        episodeTitle.setVisibility(View.GONE);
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
                if (i < applicationRow.getChildCount()) {
                    shortcut.setNextFocusUpId(card.getId());
                    shortcut.setOnKeyListener((view, key, event) -> {
                        if (key != android.view.KeyEvent.KEYCODE_DPAD_UP) return false;
                        if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                            card.requestFocus();
                            pageScroll.scrollTo(0, 0);
                        }
                        return true;
                    });
                }
            }
            if (openingRow) card.setOnKeyListener((view, key, event) -> {
                boolean up = key == android.view.KeyEvent.KEYCODE_DPAD_UP;
                boolean down = key == android.view.KeyEvent.KEYCODE_DPAD_DOWN && applicationRow.getChildCount() > 0;
                if (!up && !down) return false;
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (up && pageScroll.getScrollY() > 0) pageScroll.scrollTo(0, 0);
                    else if (up) showProgrammeDetails(card);
                    else applicationRow.getChildAt(Math.min(row.indexOfChild(card), applicationRow.getChildCount() - 1)).requestFocus();
                }
                return true;
            });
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

    private static String episodeName(JSONObject entry) {
        if (entry.optString("seriesTitle", entry.optString("series")).isEmpty()) return "";
        return entry.optString("episodeTitle", entry.has("series") ? entry.optString("title") : "");
    }

    static String programmeTitle(JSONObject entry) {
        String series = entry.optString("seriesTitle", entry.optString("series"));
        String title = entry.optString("title");
        if (!series.isEmpty()) {
            int season = entry.optInt("season", -1), episode = entry.optInt("episode", -1);
            return season >= 0 && episode > 0 ? series + String.format(java.util.Locale.ROOT,
                " | S%02d E%02d", season, episode) : series;
        }
        int year = entry.optInt("year");
        return year > 0 ? title + " (" + year + ")" : title;
    }

    private void showProgrammeDetails(ProgrammeCard card) {
        JSONObject entry = card.item.entry;
        if (expanded != null) return;
        LinearLayout overlay = new LinearLayout(getContext());
        expanded = overlay;
        expandedCard = card;
        overlay.setOrientation(LinearLayout.HORIZONTAL);
        overlay.setFocusableInTouchMode(true);
        View shade = new View(getContext());
        detailsShade = shade;
        int background = TvTheme.background();
        shade.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
            new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{TvTheme.tint(background, 0xf4), TvTheme.tint(background, 0x9c), TvTheme.tint(background, 0xa8)}),
            new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{TvTheme.transparent(), TvTheme.tint(background, 0x16), background})
        }));
        shade.setAlpha(0f);
        banner.addView(shade, banner.indexOfChild(spotlight) - 2, new FrameLayout.LayoutParams(-1, -1));
        shade.animate().alpha(1f).setDuration(180).start();
        overlay.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, dp(24), 0);
        overlay.addView(content, new LinearLayout.LayoutParams(0, -1, 2));
        LinearLayout castPane = new LinearLayout(getContext());
        castPane.setOrientation(LinearLayout.VERTICAL);
        overlay.addView(castPane, new LinearLayout.LayoutParams(0, -1, 1));
        FrameLayout.LayoutParams panel = new FrameLayout.LayoutParams(-1, -1);
        panel.setMargins(dp(INSET), dp(43), dp(INSET), dp(6));
        overlay.setAlpha(0f);
        banner.addView(overlay, panel);
        spotlight.animate().alpha(0f).setDuration(160).start();
        overlay.animate().alpha(1f).setDuration(180).start();
        overlay.requestFocus();
        pageScroll.scrollTo(0, 0);
        java.util.function.Consumer<JSONObject> display = details -> {
            content.removeAllViews();
            castPane.removeAllViews();
            JSONObject data = details == null ? entry : details;
            TextView heading = caption(programmeTitle(data), 26, TvTheme.primary(), 1, content);
            heading.setTypeface(TvTheme.MEDIUM);
            String episode = episodeName(data);
            if (!episode.isEmpty()) caption(episode, 17, TvTheme.primary(), 1, content);
            java.util.List<String> facts = new java.util.ArrayList<>();
            int year = data.optInt("year", entry.optInt("year"));
            if (year > 0 && !episode.isEmpty()) facts.add(Integer.toString(year));
            long duration = data.optLong("durationMs", entry.optLong("durationMs"));
            if (duration > 0) facts.add(Math.max(1, (duration + 59999) / 60000) + " min");
            for (String key : new String[]{"rating", "genres"}) {
                String value = data.optString(key, entry.optString(key)).trim();
                if (!value.isEmpty()) facts.add(value);
            }
            if (!facts.isEmpty()) caption(android.text.TextUtils.join("  ·  ", facts), 14, TvTheme.secondary(), 1, content);
            String director = data.optString("director");
            if (!director.isEmpty() && episode.isEmpty()) caption("Directed by " + director, 15, TvTheme.primary(), 1, content);
            String scores = data.optString("reviewScores", entry.optString("reviewScores"));
            addReviewBadges(content, scores, data.optBoolean("seriesScores", entry.optBoolean("seriesScores")));
            String description = data.optString("summary", entry.optString("summary")).trim();
            if (!description.isEmpty()) {
                TextView synopsis = text(description, 16, TvTheme.primary());
                synopsis.setPadding(0, dp(6), 0, 0);
                synopsis.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams remaining = new LinearLayout.LayoutParams(-1, 0, 1);
                content.addView(synopsis, remaining);
                synopsis.addOnLayoutChangeListener((view, left, top, right, bottom, l, t, r, b) -> {
                    int lines = Math.max(1, (bottom - top - synopsis.getCompoundPaddingTop()
                        - synopsis.getCompoundPaddingBottom()) / synopsis.getLineHeight());
                    if (synopsis.getMaxLines() != lines) synopsis.setMaxLines(lines);
                });
            }
            JSONArray cast = DirectProvider.array(data, "cast");
            if (cast.length() > 0) caption("Cast", 17, TvTheme.primary(), 1, castPane).setTypeface(TvTheme.MEDIUM);
            for (int i = 0; i < Math.min(cast.length(), 5); i++) {
                JSONObject actor = cast.optJSONObject(i);
                if (actor == null || actor.optString("name").isEmpty()) continue;
                String character = actor.optString("role");
                LinearLayout row = new LinearLayout(getContext());
                row.setGravity(Gravity.CENTER_VERTICAL);
                String photo = actor.optString("image");
                int separator = photo.indexOf(',');
                if (separator > 0 && photo.length() <= 66000 && photo.startsWith("data:image/")) {
                    try {
                        byte[] bytes = android.util.Base64.decode(photo.substring(separator + 1), android.util.Base64.DEFAULT);
                        android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                        options.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                        if (options.outWidth > 0 && options.outHeight > 0 && options.outWidth <= 512 && options.outHeight <= 512) {
                            options.inJustDecodeBounds = false;
                            options.inSampleSize = Math.max(1, Math.max(options.outWidth, options.outHeight) / 96);
                            Bitmap image = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                            if (image != null) {
                                ImageView portrait = new ImageView(getContext());
                                portrait.setImageBitmap(image);
                                portrait.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(36), dp(36));
                                size.setMarginEnd(dp(10));
                                row.addView(portrait, size);
                            }
                        }
                    } catch (IllegalArgumentException ignored) { }
                }
                LinearLayout names = new LinearLayout(getContext());
                names.setOrientation(LinearLayout.VERTICAL);
                row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
                caption(actor.optString("name"), 14, TvTheme.primary(), 1, names);
                if (!character.isEmpty()) caption(character, 12, TvTheme.secondary(), 1, names);
                castPane.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
            }
        };
        display.accept(null);
        if (detailsLoader != null) detailsLoader.load(entry, true, detail -> {
            if (expanded == overlay && !closingDetails && detail != null) display.accept(detail);
        });
    }

    private static final java.util.regex.Pattern REVIEW_SCORE = java.util.regex.Pattern.compile(
        "(IMDb) ([0-9]+(?:\\.[0-9]+)?)/10|(Rotten Tomatoes) ([0-9]+)%");

    private void addReviewBadges(LinearLayout content, String scores, boolean seriesScores) {
        java.util.regex.Matcher matcher = REVIEW_SCORE.matcher(scores);
        LinearLayout badges = new LinearLayout(getContext());
        badges.setGravity(Gravity.CENTER_VERTICAL);
        badges.setPadding(0, dp(6), 0, dp(2));
        while (matcher.find()) {
            boolean imdb = matcher.group(1) != null;
            String name = imdb ? "IMDb" : "Rotten Tomatoes";
            String score = imdb ? matcher.group(2) + "/10" : matcher.group(4) + "%";
            int color = imdb ? 0xfff5c518 : 0xffec4a43;
            LinearLayout badge = new LinearLayout(getContext());
            badge.setGravity(Gravity.CENTER_VERTICAL);
            badge.setPadding(dp(7), dp(3), dp(9), dp(3));
            badge.setBackground(TvTheme.panel(getContext(), TvTheme.surface(), TvTheme.tint(color, 0x95), 7));
            TextView icon = text(imdb ? "★" : "", 13, color);
            if (!imdb) icon.setCompoundDrawables(themedIcon(PlayerActionIcon.TOMATO, 15, color), null, null, null);
            icon.setPadding(0, 0, dp(5), 0);
            badge.addView(icon);
            TextView label = text(name, 11, color);
            label.setTypeface(TvTheme.MEDIUM);
            badge.addView(label);
            TextView value = text(score, 13, TvTheme.primary());
            value.setTypeface(TvTheme.MEDIUM);
            value.setPadding(dp(7), 0, 0, 0);
            badge.addView(value);
            badge.setContentDescription(name + " " + score + (seriesScores ? ", series score" : ""));
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            for (int index = 0; index < badge.getChildCount(); index++)
                badge.getChildAt(index).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, -2);
            bounds.setMarginEnd(dp(7));
            badges.addView(badge, bounds);
        }
        if (badges.getChildCount() > 0) {
            if (seriesScores) badges.addView(text("Series", 11, TvTheme.secondary()));
            content.addView(badges);
        }
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int key = event.getKeyCode();
        if (key == android.view.KeyEvent.KEYCODE_DPAD_DOWN && consumedDetailsDown) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) consumedDetailsDown = false;
            return true;
        }
        if (expanded != null && key >= android.view.KeyEvent.KEYCODE_DPAD_UP &&
            key <= android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
            if (key == android.view.KeyEvent.KEYCODE_DPAD_DOWN && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                consumedDetailsDown = true;
                closeProgrammeDetails();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (expanded == null) {
            super.onBackPressed();
            return;
        }
        closeProgrammeDetails();
    }

    private void closeProgrammeDetails() {
        if (closingDetails) return;
        closingDetails = true;
        LinearLayout outgoing = expanded;
        spotlight.animate().alpha(1f).setDuration(160).start();
        View outgoingShade = detailsShade;
        outgoingShade.animate().alpha(0f).setDuration(160).start();
        outgoing.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            banner.removeView(outgoing);
            banner.removeView(outgoingShade);
            detailsShade = null;
            expanded = null;
            closingDetails = false;
        }).start();
        ProgrammeCard card = expandedCard;
        expandedCard = null;
        card.requestFocus();
        pageScroll.scrollTo(0, 0);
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

        private void setSpotlightText(JSONObject info) {
            title.setText(programmeTitle(info));
            String episode = episodeName(info);
            episodeTitle.setText(episode);
            episodeTitle.setVisibility(episode.isEmpty() ? View.GONE : View.VISIBLE);
            summary.setText(info.optString("summary", item.entry.optString("summary")));
        }

        void showInFeature() {
            featured = this;
            backdrop.setImageBitmap(bitmap);
            status.setText(live ? "ON NOW" : "STARTING SOON");
            setSpotlightText(item.entry);
            if (item.entry.optInt("year") <= 0 || item.entry.has("showId") && item.entry.optInt("episode") <= 0) {
                postDelayed(() -> {
                    if (featured != this || !isShowing() || detailsLoader == null) return;
                    detailsLoader.load(item.entry, false, details -> {
                        if (featured == this && isShowing() && details != null) setSpotlightText(details);
                    });
                }, 180);
            }
            timing.setText(time(item.entry.optLong("startsAt")) + " – " +
                time(item.entry.optLong("endsAt")) + " · " + item.channel.optString("name") +
                (live ? " · " + Math.max(0, (item.entry.optLong("endsAt") - System.currentTimeMillis() + 59999) / 60000)
                    + " min left" : ""));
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
