package com.safebrowser;

import android.app.AlertDialog;
import android.net.Uri;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;

// alert, confirm, prompt and "leave this page?" from pages, with a limit per page load and a box to silence a site.
final class JsDialogs {
    private final MainActivity act;

    JsDialogs(MainActivity act) {
        this.act = act;
    }

    // JavaScript dialogs per tab: how many since its page started, and the site the user silenced
    final Map<Tab, Integer> dialogCount = new WeakHashMap<>();
    private final Map<Tab, String> mutedSite = new WeakHashMap<>();
    private static final int MAX_MESSAGE = 1000; // characters of a page's message shown; the rest is cut
    private AlertDialog jsAsk;
    private static final int DIALOGS_PER_PAGE = 3;
    static final int JS_ALERT = 0, JS_CONFIRM = 1, JS_PROMPT = 2, JS_LEAVE = 3;

    // alert, confirm, prompt and "leave this page?". Only the tab on screen shows them, at most DIALOGS_PER_PAGE per
    // page load, under a title that names the site, with a box to silence the site. Popups and jump checks out of
    // sight get none, so they can't put a box over the page the user is looking at.
    boolean jsDialog(WebView view, String url, String message, String value, JsResult result, int kind) {
        Tab tab = act.tabs.tabOf.get(view);
        String page = url != null && isWeb(Uri.parse(url)) ? url : view.getUrl();
        String host = page == null ? null : Uri.parse(page).getHost();
        String site = siteOf(page);
        int count = tab == null ? 0 : dialogCount.getOrDefault(tab, 0);
        if (tab == null || view != act.web || host == null || site.equals(mutedSite.get(tab)) || count >= DIALOGS_PER_PAGE
                || (jsAsk != null && jsAsk.isShowing()) || act.isFinishing() || act.isDestroyed()) {
            if (kind == JS_LEAVE) result.confirm(); // so a page can't hold the user in place
            else result.cancel();
            return true;
        }
        dialogCount.put(tab, count + 1);
        float d = act.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(4 * d), Math.round(20 * d), 0);
        EditText field = kind == JS_PROMPT ? new EditText(act) : null;
        if (field != null) {
            field.setSingleLine(true);
            field.setText(value);
            box.addView(field);
        }
        CheckBox mute = new CheckBox(act);
        mute.setText(R.string.js_mute);
        box.addView(mute);
        boolean[] answered = {false};
        Consumer<Boolean> answer = ok -> {
            if (answered[0]) return;
            answered[0] = true;
            if (mute.isChecked()) mutedSite.put(tab, site);
            if (!ok && kind == JS_LEAVE) act.guard.appLoads.remove(view); // staying cancels the load that asked to leave
            if (!ok) result.cancel();
            else if (field != null) ((JsPromptResult) result).confirm(field.getText().toString());
            else result.confirm();
        };
        AlertDialog.Builder b = new AlertDialog.Builder(act).setView(box).setOnDismissListener(x -> answer.accept(false));
        if (kind == JS_LEAVE) {
            b.setTitle(act.getString(R.string.js_leave_title, host)).setMessage(R.string.js_leave_message)
                    .setPositiveButton(R.string.js_leave, (x, i) -> answer.accept(true))
                    .setNegativeButton(R.string.js_stay, (x, i) -> answer.accept(false));
        } else {
            String text = message == null ? "" : message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) + "…" : message;
            b.setTitle(act.getString(R.string.js_title, host)).setMessage(text).setPositiveButton(R.string.ok, (x, i) -> answer.accept(true));
            if (kind != JS_ALERT) b.setNegativeButton(R.string.cancel, (x, i) -> answer.accept(false));
        }
        jsAsk = b.show();
        return true;
    }
}
