package com.safebrowser;

import org.json.JSONException;
import org.json.JSONObject;

// The text size the user picked for each site, kept as {"site": percent} in the prefs. A site is a registrable
// domain (Hosts.baseDomain), so news.example.co.th and www.example.co.th share one size. Plain Java.
final class SiteTextSize {
    private SiteTextSize() {
    }

    static final int[] CHOICES = {70, 80, 90, 100, 110, 120, 130, 150, 170, 200}; // percent, as the dialog offers them

    // the site's size, or 100 when it has none or the saved value makes no sense
    static int get(JSONObject sizes, String site) {
        int p = site == null ? 100 : sizes.optInt(site, 100);
        return p >= CHOICES[0] && p <= CHOICES[CHOICES.length - 1] ? p : 100;
    }

    // 100 is the default, so it is kept by leaving the site out
    static void set(JSONObject sizes, String site, int percent) {
        if (percent == 100) {
            sizes.remove(site);
            return;
        }
        try {
            sizes.put(site, percent);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e); // only for a null site, which callers never pass
        }
    }

    // WebView's text zoom for a size: base is the WebView's own zoom, which follows the phone's font size
    static int zoom(int base, int percent) {
        return Math.max(10, Math.round(base * percent / 100f));
    }

    // the dialog's rows: "70%", "80%" and so on
    static String[] labels() {
        String[] names = new String[CHOICES.length];
        for (int i = 0; i < CHOICES.length; i++) names[i] = CHOICES[i] + "%";
        return names;
    }

    // the dialog row to tick for a size
    static int choiceOf(int percent) {
        int best = 0;
        for (int i = 1; i < CHOICES.length; i++)
            if (Math.abs(CHOICES[i] - percent) < Math.abs(CHOICES[best] - percent)) best = i;
        return best;
    }
}
