package com.safebrowser;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

// The redirect guard's questions, all laid out one way: a line that says what is going on, the site in large type,
// the full address small under it, and one full-width button for each answer that says what it will do. The back
// key or a tap outside counts as the cancel answer.
final class Ask {
    private final MainActivity act;
    private final List<String> labels = new ArrayList<>();
    private final List<Runnable> actions = new ArrayList<>();
    private int main = -1;
    private String lead, big, small, note;
    private Runnable cancel = () -> {
    };

    Ask(MainActivity act) {
        this.act = act;
    }

    Ask text(String lead, String big, String small) {
        this.lead = lead;
        this.big = big;
        this.small = small;
        return this;
    }

    // a paragraph under the address, for what the user should know before answering
    Ask note(String note) {
        this.note = note;
        return this;
    }

    // the answer most people want, in bold; the buttons keep the order they were added in
    Ask main(String label, Runnable action) {
        main = labels.size();
        return answer(label, action);
    }

    Ask answer(String label, Runnable action) {
        labels.add(label);
        actions.add(action);
        return this;
    }

    Ask onCancel(Runnable r) {
        cancel = r;
        return this;
    }

    AlertDialog show() {
        AlertDialog.Builder b = new AlertDialog.Builder(act);
        Context c = b.getContext(); // the dialog's theme, so text colours fit its background
        float d = act.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(24 * d), Math.round(20 * d), Math.round(24 * d), Math.round(8 * d));
        if (lead != null) box.addView(line(c, lead, android.R.style.TextAppearance_Material_Body1));
        TextView host = line(c, big, android.R.style.TextAppearance_Material_Headline);
        host.setTypeface(host.getTypeface(), Typeface.BOLD);
        host.setPadding(0, Math.round(4 * d), 0, Math.round(4 * d));
        host.setTextDirection(View.TEXT_DIRECTION_LTR); // a host name reads left to right inside Thai text
        box.addView(host);
        if (small != null && !small.isEmpty()) {
            TextView url = line(c, small, android.R.style.TextAppearance_Material_Caption);
            url.setMaxLines(4);
            url.setEllipsize(TextUtils.TruncateAt.END);
            url.setTextDirection(View.TEXT_DIRECTION_LTR);
            box.addView(url);
        }
        if (note != null) {
            TextView why = line(c, note, android.R.style.TextAppearance_Material_Body1);
            why.setPadding(0, Math.round(12 * d), 0, 0);
            box.addView(why);
        }
        List<Button> buttons = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            Button btn = new Button(c, null, android.R.attr.borderlessButtonStyle);
            btn.setText(labels.get(i));
            btn.setAllCaps(false);
            btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            btn.setMinHeight(Math.round(48 * d));
            if (i == main) btn.setTypeface(btn.getTypeface(), Typeface.BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = i == 0 ? Math.round(12 * d) : 0;
            box.addView(btn, lp);
            buttons.add(btn);
        }
        ScrollView scroll = new ScrollView(c); // large font sizes can make the question taller than the screen
        scroll.addView(box);
        AlertDialog dialog = b.setView(scroll).setOnCancelListener(x -> cancel.run()).create();
        for (int i = 0; i < buttons.size(); i++) {
            Runnable r = actions.get(i);
            buttons.get(i).setOnClickListener(v -> {
                dialog.dismiss(); // dismiss, unlike cancel, doesn't run the cancel answer
                r.run();
            });
        }
        dialog.show();
        return dialog;
    }

    private static TextView line(Context c, String text, int appearance) {
        TextView t = new TextView(c);
        t.setTextAppearance(appearance);
        t.setText(text);
        return t;
    }
}
