package local.jellycast.tv;

import android.app.Dialog;
import android.content.Context;
import android.view.KeyEvent;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.List;
import org.json.JSONObject;

final class ChannelOrderDialog {
    interface Save { void apply(List<JSONObject> rows); }

    static void show(Context context, List<JSONObject> rows, Save save) {
        Dialog dialog = new Dialog(context);
        dialog.setTitle("Reorder channels");
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(TvTheme.BACKGROUND);
        int padding = Math.round(16 * context.getResources().getDisplayMetrics().density);
        root.setPadding(padding, padding, padding, padding);
        TextView instructions = new TextView(context);
        instructions.setTextColor(TvTheme.NOW_PLAYING);
        instructions.setTextSize(16);
        instructions.setPadding(0, 0, 0, padding);
        instructions.setText("OK to pick up a channel");
        root.addView(instructions);
        ListView list = new ListView(context);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        int[] active = {-1};
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public JSONObject getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public android.view.View getView(int position, android.view.View recycled, android.view.ViewGroup parent) {
                TextView label = recycled == null ? (TextView)android.view.LayoutInflater.from(context)
                    .inflate(android.R.layout.simple_list_item_1, parent, false) : (TextView)recycled;
                label.setText((active[0] == position ? "▶  " : "") + (position + 1) + "  " + getItem(position).optString("name"));
                label.setTextColor(active[0] == position ? TvTheme.NOW_PLAYING : TvTheme.PRIMARY);
                label.setBackgroundColor(active[0] == position ? TvTheme.CURRENT : TvTheme.TRANSPARENT);
                return label;
            }
        };
        list.setAdapter(adapter);
        Runnable render = adapter::notifyDataSetChanged;
        Button[] shortcutFocus = new Button[1];
        Move move = target -> {
            if (active[0] < 0 || target < 0 || target >= rows.size()) return;
            rows.add(target, rows.remove(active[0]));
            active[0] = target;
            render.run();
            list.setSelection(target);
            instructions.setText("Position " + (target + 1) + "  ·  Up/Down to move  ·  OK to place  ·  Back to cancel");
        };
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (active[0] < 0) {
                active[0] = position;
                move.to(position);
            } else {
                dialog.dismiss();
                save.apply(rows);
            }
        });
        list.setOnKeyListener((view, code, event) -> {
            if (active[0] < 0 || event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && shortcutFocus[0] != null) return shortcutFocus[0].requestFocus();
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                move.to(active[0] + (code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1));
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                dialog.dismiss();
                save.apply(rows);
                return true;
            }
            return false;
        });
        LinearLayout shortcuts = new LinearLayout(context);
        root.addView(shortcuts);
        shortcutFocus[0] = addShortcut(shortcuts, "Move to top", () -> { move.to(0); list.requestFocus(); });
        addShortcut(shortcuts, "Move to bottom", () -> { move.to(rows.size() - 1); list.requestFocus(); });
        addShortcut(shortcuts, "Move to position", () -> {
            if (active[0] < 0) return;
            EditText input = new EditText(context);
            input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            input.setHint("Position from 1 to " + rows.size());
            new android.app.AlertDialog.Builder(context).setTitle("Move to position").setView(input)
                .setNegativeButton("Cancel", null).setPositiveButton("Move", (popup, button) -> {
                    try { move.to(Integer.parseInt(input.getText().toString()) - 1); }
                    catch (NumberFormatException ignored) { }
                    list.requestFocus();
                }).show();
        });
        dialog.setContentView(root);
        dialog.show();
        if (dialog.getWindow() != null) {
            android.util.DisplayMetrics display = context.getResources().getDisplayMetrics();
            dialog.getWindow().setLayout(display.widthPixels * 3 / 4, display.heightPixels * 4 / 5);
        }
        list.requestFocus();
    }

    private static Button addShortcut(LinearLayout parent, String label, Runnable run) {
        Button button = new Button(parent.getContext());
        button.setText(label);
        button.setOnClickListener(view -> run.run());
        parent.addView(button);
        return button;
    }

    private interface Move { void to(int position); }
    private ChannelOrderDialog() {}
}
