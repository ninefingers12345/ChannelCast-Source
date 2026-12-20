package local.jellycast.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

final class StartupView extends FrameLayout {
    private static final int GOLD = 0xFFF3CE8B;
    private static final int GREEN = 0xFF8BD2A5;
    private static final int WHITE = 0xFFF7F7FA;
    private static final int MUTED = 0xFFA7B2C4;
    private final boolean original = TvTheme.current() == TvTheme.Preset.ORIGINAL;
    private final int foreground = original ? WHITE : TvTheme.primary();
    private final int secondary = original ? MUTED : TvTheme.secondary();
    private final int accent = original ? GOLD : TvTheme.accent();
    private final TextView detail;
    private final ProgressBar indicator;
    private final TextView[] stages;
    private final String[] names;

    StartupView(Context context, String title, String[] stageNames) {
        super(context);
        names = stageNames;
        stages = new TextView[names.length];
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            original ? new int[] {0xFF17273C, 0xFF0E1725, 0xFF080D16}
                : new int[] {TvTheme.tile(), TvTheme.surface(), TvTheme.background()}));
        setClickable(true);
        setFocusableInTouchMode(true);
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        int available = getResources().getDisplayMetrics().widthPixels - dp(64);
        addView(panel, new FrameLayout.LayoutParams(Math.min(available, dp(490)), -2, Gravity.CENTER));

        LinearLayout brand = new LinearLayout(context);
        brand.setGravity(Gravity.CENTER);
        ImageView mark = new ImageView(context);
        mark.setImageResource(R.drawable.startup_mark);
        brand.addView(mark, new LinearLayout.LayoutParams(dp(72), dp(66)));
        View divider = new View(context);
        divider.setBackgroundColor(TvTheme.tint(secondary, 0xa0));
        LinearLayout.LayoutParams dividerSize = new LinearLayout.LayoutParams(dp(1), dp(40));
        dividerSize.setMarginEnd(dp(14));
        brand.addView(divider, dividerSize);
        TextView wordmark = label("", 42, foreground, true);
        TvTheme.setWordmark(wordmark, "");
        brand.addView(wordmark);
        panel.addView(brand, row(2));
        panel.addView(label(title, 21, foreground, false), row(10));
        for (int i = 0; i < stages.length; i++) {
            stages[i] = label("", 17, secondary, false);
            stages[i].setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            stages[i].setPadding(dp(38), 0, dp(10), 0);
            panel.addView(stages[i], row(i == 0 ? 12 : 3));
        }
        indicator = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        indicator.setIndeterminateTintList(ColorStateList.valueOf(accent));
        indicator.setProgressTintList(ColorStateList.valueOf(accent));
        indicator.setProgressBackgroundTintList(ColorStateList.valueOf(original ? 0xFF465269 : TvTheme.selection()));
        LinearLayout.LayoutParams progress = new LinearLayout.LayoutParams(names.length > 0 ? -1 : dp(128), dp(9));
        progress.topMargin = dp(18);
        panel.addView(indicator, progress);
        detail = label("", 15, secondary, false);
        detail.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(detail, row(8));
        update(0, "", 0, 0);
    }

    void update(int active, String text, int done, int total) {
        for (int i = 0; i < stages.length; i++) {
            boolean current = i == active;
            stages[i].setTextColor(i < active ? (original ? GREEN : accent) : current ? accent : secondary);
            stages[i].setTypeface(current ? TvTheme.MEDIUM : TvTheme.REGULAR);
            stages[i].setText((i < active ? "✓   " : current ? "◉   " : "○   ") + names[i]);
            stages[i].setContentDescription(names[i] + (i < active ? ", complete" : current ? ", in progress" : ", pending"));
        }
        indicator.setIndeterminate(total <= 0);
        if (total > 0) {
            indicator.setMax(total);
            indicator.setProgress(Math.min(total, Math.max(0, done)));
        }
        detail.setText(text + (total > 0 ? "  ·  " + done + " of " + total : ""));
    }

    private TextView label(String text, int size, int color, boolean emphasis) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(emphasis ? TvTheme.MEDIUM : TvTheme.REGULAR);
        view.setGravity(Gravity.CENTER);
        view.setMaxLines(2);
        return view;
    }

    private LinearLayout.LayoutParams row(int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
