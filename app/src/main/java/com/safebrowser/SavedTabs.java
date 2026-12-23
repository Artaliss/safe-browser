package com.safebrowser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

// The open tabs as the "tabs" pref keeps them: a JSON array with one item per switcher entry. A lone tab is
// [url, title, id], with true after them in desktop mode, and a group is {"n": name, "c": colour, "u": [tabs],
// "i": id}. A tab a link opened also keeps the id of the tab with the link (see TabOrder), after the desktop
// flag, which is then written even when false: [url, title, id, false, opener]. Ids are in base 36.
// Older versions saved a tab as [url, title] or as its url alone, and those still read. Plain Java.
final class SavedTabs {
    private SavedTabs() {
    }

    static final int MAX_URL = 8192; // a data: URL can run to megabytes, so url and title are capped

    static JSONArray tab(String url, String title, long id, boolean desktop) {
        return tab(url, title, id, desktop, 0);
    }

    static JSONArray tab(String url, String title, long id, boolean desktop, long opener) {
        JSONArray a = new JSONArray().put(Urls.cap(url, MAX_URL)).put(Urls.cap(title, History.MAX_TEXT)).put(Long.toString(id, 36));
        if (opener != 0) return a.put(desktop).put(Long.toString(opener, 36));
        return desktop ? a.put(true) : a;
    }

    // entries in switcher order; url and title give each tab's current values, which may live in its WebView
    static String write(List<Object> entries, Function<Tab, String> url, Function<Tab, String> title) {
        JSONArray out = new JSONArray();
        try {
            for (Object e : entries) {
                if (!(e instanceof Group)) {
                    Tab t = (Tab) e;
                    out.put(tab(url.apply(t), title.apply(t), t.id, t.desktop, t.openerId));
                    continue;
                }
                Group g = (Group) e;
                JSONArray urls = new JSONArray();
                for (Tab t : g.tabs) urls.put(tab(url.apply(t), title.apply(t), t.id, t.desktop, t.openerId));
                out.put(new JSONObject().put("n", g.name).put("c", g.color).put("u", urls).put("i", Long.toString(g.id, 36)));
            }
        } catch (JSONException ignored) {
        }
        return out.toString();
    }

    // The entries a saved list holds, each a Tab or a Group; a group left with no tabs is dropped. A restored
    // tab has no WebView until it is first shown, so a cold start with a hundred tabs builds one WebView
    // instead of a hundred.
    static List<Object> read(String json) {
        List<Object> entries = new ArrayList<>();
        JSONArray open;
        try {
            open = new JSONArray(json);
        } catch (JSONException e) {
            open = new JSONArray();
        }
        for (int i = 0; i < open.length(); i++) {
            JSONObject o = open.optJSONObject(i);
            if (o == null) {
                entries.add(readTab(open, i));
                continue;
            }
            Group g = new Group(o.optInt("c", Group.COLORS[0]));
            g.name = o.optString("n");
            long id = id(o.optString("i"));
            if (id != 0) g.id = id;
            JSONArray urls = o.optJSONArray("u");
            for (int j = 0; urls != null && j < urls.length(); j++) g.tabs.add(readTab(urls, j));
            if (!g.tabs.isEmpty()) entries.add(g);
        }
        return entries;
    }

    static Tab readTab(JSONArray list, int i) {
        JSONArray s = list.optJSONArray(i);
        Tab t = new Tab(s != null ? s.optString(0) : list.optString(i), s != null ? s.optString(1) : "");
        long id = s == null ? 0 : id(s.optString(2));
        if (id != 0) t.id = id;
        t.desktop = s != null && s.optBoolean(3);
        if (s != null) t.openerId = id(s.optString(4));
        return t;
    }

    // a base-36 id as written above, or 0
    static long id(String s) {
        try {
            return s == null || s.isEmpty() ? 0 : Long.parseLong(s, 36);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
