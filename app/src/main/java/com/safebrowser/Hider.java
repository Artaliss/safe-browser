package com.safebrowser;

import android.app.AlertDialog;
import android.net.Uri;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.WeakHashMap;

import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;

// The ads the user hid by hand: CSS selectors kept per site in the "hidden" pref, put into each page as one
// <style> that is rewritten when the rules change.
final class Hider {
    private final MainActivity act;

    Hider(MainActivity act) {
        this.act = act;
    }

    private JSONObject hiddenCache; // the "hidden" pref, parsed once

    JSONObject hiddenRules() {
        if (hiddenCache == null) {
            try {
                hiddenCache = new JSONObject(act.prefs.getString("hidden", "{}"));
            } catch (JSONException e) {
                hiddenCache = new JSONObject();
            }
        }
        return hiddenCache;
    }

    // drops the parsed copy, for when the pref was rewritten elsewhere (Blocker.migrateHosts)
    void reloadRules() {
        hiddenCache = null;
    }

    JSONArray hiddenFor(String url) {
        JSONArray a = hiddenRules().optJSONArray(siteOf(url));
        return a == null ? new JSONArray() : a;
    }

    private void setHiddenFor(String url, JSONArray selectors) {
        JSONObject all = hiddenRules();
        try {
            if (selectors.length() == 0) all.remove(siteOf(url));
            else all.put(siteOf(url), selectors);
        } catch (JSONException ignored) {
        }
        act.prefs.edit().putString("hidden", all.toString()).apply();
    }

    // every site's rules at once, from a backup
    void replaceRules(JSONObject all) {
        hiddenCache = all;
        act.prefs.edit().putString("hidden", all.toString()).apply();
    }

    // false when the rule is refused (see HideRules.safeSelector)
    boolean addHidden(String url, String selector) {
        if (!HideRules.safeSelector(selector)) return false;
        JSONArray a = hiddenFor(url);
        for (int i = 0; i < a.length(); i++) if (selector.equals(a.optString(i))) return true;
        setHiddenFor(url, a.put(selector));
        return true;
    }

    // the hidden rules each WebView's page got last, with its URL, so pageDone can skip sending them again
    private final Map<WebView, String> appliedCss = new WeakHashMap<>();

    void applyHidden(WebView view, String url) {
        applyHidden(view, url, true);
    }

    // One <style> per page, rewritten when its rules change, so removed rules disappear too. always is false for
    // the second call on the same document (pageDone after onPageCommitVisible), which is skipped when nothing changed.
    // The ad lists' rules for the site go in the same style; where the user turned the lists off, so do the common ones.
    void applyHidden(WebView view, String url, boolean always) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        String css = HideRules.css(hiddenFor(url), !act.blocker.listsOff(url)) + act.blocker.listCss(url);
        String done = url + "\n" + css;
        if (!always && done.equals(appliedCss.get(view))) return;
        appliedCss.put(view, done);
        if (!act.docStart) view.evaluateJavascript(act.cleanScript, null); // where it can't go in at document start
        act.blocker.tellBlocked(view);
        view.evaluateJavascript(act.scripts.hideStyle + "(" + JSONObject.quote(css) + ")", null);
    }

    void showHidden() {
        String url = act.web.getUrl();
        JSONArray a = hiddenFor(url);
        String[] rules = new String[a.length()];
        for (int i = 0; i < rules.length; i++) rules[i] = a.optString(i);
        new AlertDialog.Builder(act)
                .setTitle(act.getString(R.string.hidden_title, siteOf(url)))
                .setItems(rules, (d, i) -> {
                    a.remove(i);
                    setHiddenFor(url, a);
                    applyHidden(act.web, url);
                    act.toast(R.string.hidden_shown);
                })
                .setNeutralButton(R.string.hidden_show_all, (d, i) -> {
                    setHiddenFor(url, new JSONArray());
                    applyHidden(act.web, url);
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }
}
