package com.safebrowser;

import android.app.AlertDialog;
import android.view.Menu;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.WeakHashMap;

import static com.safebrowser.Hosts.siteOf;

// Text size per site, picked from the menu and kept in the prefs as "textSizes" (see SiteTextSize). WebView's
// own text zoom does the work, set as each page starts, so every page of the site gets it.
final class TextSizes {
    private final MainActivity act;

    TextSizes(MainActivity act) {
        this.act = act;
    }

    private JSONObject sizes; // read on first use
    // each WebView's text zoom before the app changed it; it follows the phone's font size
    private final Map<WebView, Integer> base = new WeakHashMap<>();

    // onPageStarted for a tab's page
    void apply(WebView v, String url) {
        zoom(v, SiteTextSize.get(sizes(), siteOf(url)));
    }

    // the app's own pages come at the phone's size; reader mode has a size of its own
    void reset(WebView v) {
        zoom(v, 100);
    }

    private void zoom(WebView v, int percent) {
        WebSettings s = v.getSettings();
        Integer b = base.get(v);
        if (b == null) base.put(v, b = s.getTextZoom());
        int z = SiteTextSize.zoom(b, percent);
        if (s.getTextZoom() != z) s.setTextZoom(z);
    }

    // the menu's "ขนาดตัวอักษร (N%)" for the site on screen
    void addItem(Menu m) {
        String url = act.web.getUrl(), site = siteOf(url);
        if (site.isEmpty() || !AppAction.isWeb(url) || act.pages.showing(act.web)) return;
        int now = SiteTextSize.get(sizes(), site);
        Menus.add(m, act.getString(R.string.menu_text_size, String.valueOf(now)), () -> choose(site, now));
    }

    private void choose(String site, int now) {
        new AlertDialog.Builder(act)
                .setTitle(act.getString(R.string.text_size_site, site))
                .setSingleChoiceItems(SiteTextSize.labels(), SiteTextSize.choiceOf(now), (d, i) -> {
                    SiteTextSize.set(sizes(), site, SiteTextSize.CHOICES[i]);
                    act.prefs.edit().putString("textSizes", sizes().toString()).apply();
                    d.dismiss();
                    // every open page of the site changes now, not at its next load
                    for (Tab t : act.tabs.allTabs()) {
                        if (!Tabs.live(t) || act.pages.showing(t.view)) continue;
                        String url = t.view.getUrl();
                        if (site.equals(siteOf(url))) apply(t.view, url);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private JSONObject sizes() {
        if (sizes == null) {
            try {
                sizes = new JSONObject(act.prefs.getString("textSizes", "{}"));
            } catch (JSONException e) {
                sizes = new JSONObject();
            }
        }
        return sizes;
    }
}
