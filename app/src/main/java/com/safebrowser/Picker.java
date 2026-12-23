package com.safebrowser;

import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;

import static com.safebrowser.Urls.isWeb;

// The tap-to-hide element picker, like uBlock's: a bar at the bottom while picker.js boxes what the user taps,
// and the hide rule it makes goes to Hider.
final class Picker {
    private final MainActivity act;

    Picker(MainActivity act) {
        this.act = act;
    }

    View pickerBar;

    // ---- tap-to-hide element picker (like uBlock's element picker) ----

    void startPicker() {
        if (pickerBar != null || act.web.getUrl() == null || !isWeb(Uri.parse(act.web.getUrl()))) return;
        WebView target = act.web;
        target.evaluateJavascript(act.scripts.picker, null);
        float d = act.getResources().getDisplayMetrics().density;
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xEE202124);
        bar.setClickable(true);
        TextView hint = new TextView(act);
        hint.setText(R.string.picker_hint);
        hint.setTextColor(0xFFFFFFFF);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), 0);
        bar.addView(hint);
        LinearLayout row = new LinearLayout(act);
        Button cancel = new Button(act), grow = new Button(act), hide = new Button(act);
        cancel.setText(R.string.cancel);
        grow.setText(R.string.picker_wider);
        hide.setText(R.string.picker_hide);
        cancel.setOnClickListener(v -> stopPicker());
        grow.setOnClickListener(v -> target.evaluateJavascript("window.__sbP&&__sbP.grow()", null));
        hide.setOnClickListener(v -> target.evaluateJavascript("window.__sbP?__sbP.sel():''", json -> {
            String sel = unquote(json);
            if (sel.isEmpty()) {
                act.toast(R.string.picker_none);
                return;
            }
            if (!act.hider.addHidden(target.getUrl(), sel)) {
                act.toast(R.string.picker_failed);
                return;
            }
            stopPicker();
            act.hider.applyHidden(target, target.getUrl());
            act.toast(R.string.picker_done);
        }));
        for (Button b : new Button[]{cancel, grow, hide}) row.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(row);
        pickerBar = bar;
        ((ViewGroup) act.findViewById(android.R.id.content)).addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    // long-press entry: open the picker with the pressed element already boxed
    void startPickerAt(float x, float y) {
        startPicker();
        act.web.evaluateJavascript("window.__sbP&&__sbP.pick(" + x + "," + y + ")", null);
    }

    void stopPicker() {
        if (pickerBar == null) return;
        ((ViewGroup) pickerBar.getParent()).removeView(pickerBar);
        pickerBar = null;
        for (Tab t : act.tabs.allTabs()) if (t.view != null) t.view.evaluateJavascript("window.__sbP&&__sbP.stop()", null);
    }

    // evaluateJavascript hands strings back JSON-quoted
    private static String unquote(String json) {
        try {
            return new JSONArray("[" + json + "]").optString(0, "");
        } catch (JSONException e) {
            return "";
        }
    }
}
