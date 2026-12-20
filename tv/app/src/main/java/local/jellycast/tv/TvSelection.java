package local.jellycast.tv;

import android.app.Dialog;
import android.content.Context;
import android.view.KeyEvent;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

final class TvSelection {
    interface Confirm { void apply(boolean[] selected); }

    static void show(Context context, String title, String[] names, boolean[] selected,
                     String action, boolean required, Confirm save, Runnable cancel) {
        Dialog dialog = new Dialog(context);
        dialog.setTitle(title);
        LinearLayout content = new LinearLayout(context);
        content.setBackgroundColor(TvTheme.background());
        int padding = Math.round(20 * context.getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        ListView list = new ListView(context);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        list.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_list_item_multiple_choice, names));
        for (int i = 0; i < selected.length; i++) list.setItemChecked(i, selected[i]);
        content.addView(list, new LinearLayout.LayoutParams(0, -1, 3));
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        content.addView(actions, new LinearLayout.LayoutParams(0, -1, 1));
        TextView count = new TextView(context);
        count.setTextColor(TvTheme.secondary());
        count.setPadding(padding, padding, padding, padding);
        actions.addView(count);
        Button confirm = new Button(context);
        confirm.setAllCaps(false);
        confirm.setText(action);
        actions.addView(confirm, new LinearLayout.LayoutParams(-1, -2));
        Runnable update = () -> {
            int checked = list.getCheckedItemCount();
            count.setText(checked + " selected");
            confirm.setEnabled(!required || checked > 0);
        };
        Button all = new Button(context);
        all.setText("Select all");
        actions.addView(all, new LinearLayout.LayoutParams(-1, -2));
        Button clear = new Button(context);
        clear.setText("Clear selection");
        actions.addView(clear, new LinearLayout.LayoutParams(-1, -2));
        all.setOnClickListener(view -> {
            for (int i = 0; i < names.length; i++) list.setItemChecked(i, true);
            update.run();
        });
        clear.setOnClickListener(view -> {
            list.clearChoices();
            list.invalidateViews();
            update.run();
        });
        list.setOnItemClickListener((parent, view, position, id) -> update.run());
        list.setOnKeyListener((view, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_RIGHT || event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (confirm.isEnabled()) confirm.requestFocus();
            else all.requestFocus();
            return true;
        });
        android.view.View.OnKeyListener returnToList = (view, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT || event.getAction() != KeyEvent.ACTION_DOWN) return false;
            list.requestFocus();
            return true;
        };
        confirm.setOnKeyListener(returnToList);
        all.setOnKeyListener(returnToList);
        clear.setOnKeyListener(returnToList);
        confirm.setOnClickListener(view -> {
            boolean[] choices = new boolean[names.length];
            for (int i = 0; i < choices.length; i++) choices[i] = list.isItemChecked(i);
            dialog.dismiss();
            save.apply(choices);
        });
        if (cancel != null) dialog.setOnCancelListener(ignored -> cancel.run());
        dialog.setContentView(content);
        dialog.show();
        if (dialog.getWindow() != null) {
            android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            dialog.getWindow().setLayout(metrics.widthPixels * 9 / 10, metrics.heightPixels * 3 / 4);
        }
        update.run();
        list.requestFocus();
    }

    private TvSelection() {}
}
