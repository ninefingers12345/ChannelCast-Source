package local.jellycast.tv;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class ChannelManagementPage extends Dialog {
    interface Details { String get(); }
    private final LinearLayout menu;
    private final TextView title, description, context;
    private Button first, focused;
    private Details facts;

    ChannelManagementPage(Context owner) {
        super(owner);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = column();
        root.setPadding(dp(32), dp(16), dp(32), dp(16));
        root.setBackgroundColor(TvTheme.background());
        LinearLayout brand = new LinearLayout(owner);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(owner);
        mark.setImageResource(R.drawable.startup_mark);
        brand.addView(mark, dp(25), dp(18));
        TextView name = text("", 17, TvTheme.primary());
        name.setTypeface(TvTheme.MEDIUM);
        TvTheme.setWordmark(name, "");
        name.setPadding(dp(9), 0, 0, 0);
        brand.addView(name);
        root.addView(brand, -1, dp(28));
        root.addView(text("Channel management", TvTheme.HEADING, TvTheme.primary()), -1, dp(48));
        LinearLayout columns = new LinearLayout(owner);
        root.addView(columns, new LinearLayout.LayoutParams(-1, 0, 1));
        ScrollView scroller = new ScrollView(owner);
        scroller.setFocusable(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setDescendantFocusability(LinearLayout.FOCUS_AFTER_DESCENDANTS);
        columns.addView(scroller, new LinearLayout.LayoutParams(0, -1, 6));
        menu = column();
        menu.setPadding(0, 0, dp(14), dp(4));
        scroller.addView(menu);
        LinearLayout info = column();
        info.setPadding(dp(20), dp(18), dp(20), dp(18));
        info.setBackground(panel(TvTheme.surface(), TvTheme.selection()));
        columns.addView(info, new LinearLayout.LayoutParams(0, -1, 5));
        title = text("", 23, TvTheme.primary());
        description = text("", 16, TvTheme.primary());
        description.setPadding(0, dp(10), 0, dp(18));
        context = text("", 15, TvTheme.secondary());
        context.setLineSpacing(dp(5), 1);
        info.addView(title);
        info.addView(description);
        info.addView(context);
        setContentView(root);
    }

    void group(String label) {
        TextView heading = text(label, 13, TvTheme.focus());
        heading.setGravity(Gravity.CENTER_VERTICAL);
        menu.addView(heading, -1, dp(27));
    }

    void option(String icon, String label, String explanation, Details details, Runnable action) {
        Button button = new Button(getContext());
        button.setAllCaps(false);
        button.setFocusableInTouchMode(true);
        button.setText(icon + "   " + label);
        button.setContentDescription(label);
        button.setTextColor(TvTheme.primary());
        button.setTextSize(16);
        button.setTypeface(TvTheme.MEDIUM);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setStateListAnimator(null);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, panel(TvTheme.tile(), TvTheme.focus()));
        states.addState(new int[0], panel(TvTheme.surface(), TvTheme.selection()));
        button.setBackground(states);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, dp(42));
        row.bottomMargin = dp(4);
        menu.addView(button, row);
        Runnable present = () -> {
            focused = button;
            facts = details;
            title.setText(label);
            description.setText(explanation);
            context.setText(details.get());
        };
        if (first == null) {
            first = button;
            present.run();
        }
        button.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) present.run();
        });
        button.setOnClickListener(view -> {
            button.requestFocus();
            action.run();
        });
    }

    @Override protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setWindowAnimations(0);
            window.setLayout(-1, -1);
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS |
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS |
                WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(1f);
            window.setStatusBarColor(TvTheme.background());
            window.setNavigationBarColor(TvTheme.background());
        }
        if (first != null) first.requestFocus();
    }

    void refreshDetails() {
        if (facts != null) context.setText(facts.get());
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && focused != null) {
            focused.requestFocus();
            context.setText(facts.get());
        }
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(getContext());
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(size >= 17 ? TvTheme.MEDIUM : TvTheme.REGULAR);
        return view;
    }

    private GradientDrawable panel(int colour, int border) {
        GradientDrawable draw = new GradientDrawable();
        draw.setColor(colour);
        draw.setCornerRadius(dp(8));
        draw.setStroke(dp(border == TvTheme.focus() ? 2 : 1), border);
        return draw;
    }

    private int dp(int value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }
}
