package local.jellycast.tv;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.widget.TextView;

/** Shared visual tokens for the television UI. */
final class TvTheme {
    enum Preset {
        ORIGINAL("Original", 0xff080f1c, 0xff101c2e, 0xff1c2b40, 0xff344154,
            0xfff4f6f9, 0xffa4adbb, 0xffc5a46d, 0xffe0c99e, 0xffef5350),
        WHITE("White", 0xfff5f7fa, 0xffffffff, 0xffe7ebf0, 0xffced7e1,
            0xff182336, 0xff495769, 0xff315786, 0xff193f70, 0xffa62d36),
        GREY("Grey", 0xff272a2e, 0xff33373c, 0xff40454c, 0xff535c66,
            0xfff6f7f9, 0xffd1d6dd, 0xffced7e4, 0xffeaf2ff, 0xffff747a),
        LIGHT_BLUE("Light Blue", 0xffd7ebfa, 0xffeff8ff, 0xffc4dff1, 0xffa9cce4,
            0xff142c43, 0xff375469, 0xff185987, 0xff123f70, 0xff9c2840),
        DARK_BLUE("Dark Blue", 0xff071b32, 0xff0e2846, 0xff163a61, 0xff244d77,
            0xfff0f7ff, 0xffb5cce4, 0xff77c6ff, 0xff9bd8ff, 0xffff737b),
        DARK_GREEN("Dark Green", 0xff07110d, 0xff0b1812, 0xff102019, 0xff193328,
            0xfff2f5f3, 0xffa3b5aa, 0xff78bd96, 0xffb0f3ba, 0xffff777c),
        PURPLE("Purple", 0xff1e132c, 0xff2d1c42, 0xff402858, 0xff53386f,
            0xfff7efff, 0xffd3bde8, 0xffd3a2ff, 0xffeac7ff, 0xffff859d),
        BLACK("Black", 0xff000000, 0xff111111, 0xff202020, 0xff373737,
            0xfff6f6f6, 0xffbfbfbf, 0xffd7d7d7, 0xfff1f1f1, 0xffff737b);

        final String label;
        final int background, surface, tile, selected, primary, secondary, accent, focus, live;

        Preset(String label, int background, int surface, int tile, int selected,
               int primary, int secondary, int accent, int focus, int live) {
            this.label = label;
            this.background = background;
            this.surface = surface;
            this.tile = tile;
            this.selected = selected;
            this.primary = primary;
            this.secondary = secondary;
            this.accent = accent;
            this.focus = focus;
            this.live = live;
        }

        boolean light() { return this == WHITE || this == LIGHT_BLUE; }
    }

    private static Preset selected = Preset.BLACK;

    static Preset current() { return selected; }

    static Preset saved(String name) {
        if (name != null) {
            for (Preset value : Preset.values()) if (value.name().equals(name)) return value;
        }
        return Preset.BLACK;
    }

    static void apply(Preset preset) { selected = preset; }

    static int tint(int color, int alpha) { return (color & 0x00ffffff) | (alpha << 24); }
    static int background() { return selected.background; }
    static int guideBackground() { return selected == Preset.BLACK ? 0xff101114 : background(); }
    static int surface() { return selected.surface; }
    static int tile() { return selected.tile; }
    static int selection() { return selected.selected; }
    static int accent() { return selected.accent; }
    static int primary() { return selected.primary; }
    static int secondary() { return selected.secondary; }
    static int focus() { return selected.focus; }
    static int live() { return selected.live; }
    static int overlay() { return tint(background(), 0xeb); }
    static int transparent() { return tint(background(), 0); }

    static final int SAFE_HORIZONTAL = 26;
    static final int SAFE_VERTICAL = 16;
    static final int GAP = 8;
    static final int TILE_RADIUS = 9;
    static final int ART_RADIUS = 14;
    static final int FOCUS_MS = 150;
    static final int ROW_HEIGHT = 45;
    static final int TIMELINE_HEIGHT = 44;
    static final int CHANNEL_WIDTH = 205;
    static final int LOGO_SIZE = 25;

    static final int HEADING = 28;
    static final int TITLE = 30;
    static final int EPISODE = 18;
    static final int DESCRIPTION = 15;
    static final int CHANNEL = 14;
    static final int PROGRAMME = 14;
    static final int META = 13;
    static final int TIME = 13;
    static void setWordmark(TextView label, String suffix) {
        String brand = "ChannelCast";
        SpannableString text = new SpannableString(brand + suffix);
        text.setSpan(new ForegroundColorSpan(selected.light() ? primary() : Preset.ORIGINAL.primary),
            0, "Channel".length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(selected.light() ? 0xff76591f : Preset.ORIGINAL.accent),
            "Channel".length(), brand.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setText(text);
    }

    static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static GradientDrawable panel(Context context, int fill, int outline, int radius) {
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(radius * density);
        if (outline != 0) shape.setStroke(Math.max(1, Math.round(2 * density)), outline);
        return shape;
    }

    static GradientDrawable canvas() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{surface(), background(), background()});
    }

    static AlertDialog.Builder dialog(Context context) {
        int theme = selected == Preset.DARK_GREEN ? R.style.ChannelCastDialogGreen :
            selected.light() ? R.style.ChannelCastDialogLight : R.style.ChannelCastDialogDark;
        return new AlertDialog.Builder(context, theme) {
            @Override public AlertDialog create() {
                AlertDialog dialog = super.create();
                styleDialog(dialog);
                styleAlertContent(dialog);
                return dialog;
            }
        };
    }

    static void styleDialog(android.app.Dialog dialog) {
        android.view.Window window = dialog.getWindow();
        if (window == null) return;
        Context context = window.getContext();
        window.setBackgroundDrawable(panel(context, surface(), tile(), 12));
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.65f);
    }

    private static void styleAlertContent(AlertDialog dialog) {
        android.view.View decor = dialog.getWindow().getDecorView();
        decor.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(android.view.View view) {
                view.post(() -> styleDialogViews(view));
            }
            @Override public void onViewDetachedFromWindow(android.view.View view) { }
        });
    }

    private static void styleDialogViews(android.view.View view) {
        if (view instanceof android.widget.Button button) {
            int gold = selected.light() ? 0xff76591f : Preset.ORIGINAL.accent;
            android.graphics.drawable.StateListDrawable focus = new android.graphics.drawable.StateListDrawable();
            focus.addState(new int[]{android.R.attr.state_focused}, panel(button.getContext(), tile(), gold, 6));
            focus.addState(new int[0], panel(button.getContext(), surface(), 0, 6));
            button.setBackground(focus);
            button.setTextColor(new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_focused}, new int[0]}, new int[]{gold, primary()}));
            button.setAllCaps(false);
        } else if (view instanceof TextView text) {
            text.setTextColor(primary());
            if (text instanceof android.widget.EditText input) input.setHintTextColor(secondary());
        } else if (view instanceof android.widget.ListView list) {
            int gold = selected.light() ? 0xff76591f : Preset.ORIGINAL.accent;
            list.setSelector(panel(list.getContext(), tile(), gold, 6));
            return;
        }
        if (view instanceof android.view.ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) styleDialogViews(group.getChildAt(i));
    }

    private TvTheme() {}
}
