package com.safebrowser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

// The backup file: one JSON object holding the user's tabs and groups, bookmarks, history (if they chose to
// include it), block list, hidden-ad rules and settings. Each part keeps the format its own pref uses:
//   {"app": "safe-browser-backup", "version": 1, "created": ms,
//    "tabs": [as SavedTabs writes them], "tab": index of the tab on screen,
//    "bookmarks": [as Bookmarks writes them], "history": [as History writes it],
//    "blocklist": ["site", ...], "hidden": {"site": ["selector", ...]}, "settings": {"key": value}}
// A part left out is kept as it is on import. Reading checks every part and drops what the app would not
// save itself, such as a tab or bookmark that isn't a web address. Plain Java.
final class BackupFile {
    private BackupFile() {
    }

    static final String KIND = "safe-browser-backup";
    static final int VERSION = 1;
    static final int MAX_BYTES = 32 << 20; // a larger file is refused before it is read
    private static final int MAX_ITEMS = 20_000; // per list
    private static final int MAX_SELECTOR = 2048;

    // The prefs a backup carries under "settings" and what each may hold. A setting kept in prefs adds its key
    // here, so backups carry it too.
    static final Map<String, Predicate<Object>> SETTINGS = new LinkedHashMap<>();

    static {
        SETTINGS.put("dark", v -> v instanceof Integer && (int) v >= 0 && (int) v <= 2); // see MainActivity.onCreate
        SETTINGS.put("videoSearch", v -> v instanceof Integer && (int) v >= 0 && (int) v <= 2); // see Fullscreen
        SETTINGS.put(Settings.SEARCH, v -> v instanceof String && Urls.isSearchTemplate((String) v));
        SETTINGS.put(Settings.HOME, v -> v instanceof String && Urls.isHomePage((String) v));
    }

    // What a backup holds. null means the part is not in it.
    static final class Data {
        long created;
        String tabs; // as the "tabs" pref keeps them
        int tab;
        int tabCount, groupCount;
        List<Bookmarks.Mark> bookmarks;
        List<History.Visit> history;
        List<String> blocked;
        JSONObject hidden;
        Map<String, Object> settings;

        boolean isEmpty() {
            return tabs == null && bookmarks == null && history == null && blocked == null && hidden == null && settings == null;
        }

        int hiddenCount() {
            return hidden == null ? 0 : countRules(hidden);
        }
    }

    static final class BadFile extends Exception {
        static final int NOT_BACKUP = 0, TOO_NEW = 1, BROKEN = 2, EMPTY = 3;
        final int why;

        BadFile(int why) {
            super("backup: " + why);
            this.why = why;
        }
    }

    static String write(Data d) {
        try {
            JSONObject o = new JSONObject().put("app", KIND).put("version", VERSION).put("created", d.created);
            if (d.tabs != null) o.put("tabs", new JSONArray(d.tabs)).put("tab", d.tab);
            if (d.bookmarks != null) o.put("bookmarks", new JSONArray(Bookmarks.toJson(d.bookmarks)));
            if (d.history != null) o.put("history", new JSONArray(History.toJson(d.history)));
            if (d.blocked != null) o.put("blocklist", new JSONArray(d.blocked));
            if (d.hidden != null) o.put("hidden", d.hidden);
            if (d.settings != null) o.put("settings", new JSONObject(d.settings));
            return o.toString(1);
        } catch (JSONException e) {
            throw new IllegalStateException(e); // only from a NaN or infinite number, which no part holds
        }
    }

    static Data read(String json) throws BadFile {
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (JSONException e) {
            throw new BadFile(BadFile.NOT_BACKUP);
        }
        if (!KIND.equals(o.optString("app"))) throw new BadFile(BadFile.NOT_BACKUP);
        int version = o.optInt("version", 0);
        if (version < 1) throw new BadFile(BadFile.NOT_BACKUP);
        if (version > VERSION) throw new BadFile(BadFile.TOO_NEW);
        Data d = new Data();
        d.created = o.optLong("created", 0);
        if (o.has("tabs")) readTabs(d, array(o, "tabs"), o.optInt("tab", 0));
        if (o.has("bookmarks")) {
            d.bookmarks = new ArrayList<>();
            for (Bookmarks.Mark m : Bookmarks.parse(array(o, "bookmarks").toString()))
                if (Urls.isWebText(m.url) && d.bookmarks.size() < MAX_ITEMS) d.bookmarks.add(m);
        }
        if (o.has("history")) {
            d.history = new ArrayList<>();
            for (History.Visit v : History.parse(array(o, "history").toString())) if (Urls.isWebText(v.url)) d.history.add(v);
        }
        if (o.has("blocklist")) {
            JSONArray a = array(o, "blocklist");
            d.blocked = new ArrayList<>();
            for (int i = 0; i < a.length() && d.blocked.size() < MAX_ITEMS; i++) {
                String site = host(a.opt(i));
                if (site != null && !d.blocked.contains(site)) d.blocked.add(site);
            }
        }
        if (o.has("hidden")) d.hidden = readHidden(object(o, "hidden"));
        if (o.has("settings")) {
            JSONObject s = object(o, "settings");
            d.settings = new LinkedHashMap<>();
            for (Map.Entry<String, Predicate<Object>> e : SETTINGS.entrySet()) {
                Object v = s.opt(e.getKey());
                // a whole number may come back as a Long or a Double from a file someone edited by hand
                if (v instanceof Number && ((Number) v).doubleValue() == ((Number) v).intValue()) v = ((Number) v).intValue();
                if (v != null && e.getValue().test(v)) d.settings.put(e.getKey(), v);
            }
        }
        if (d.isEmpty()) throw new BadFile(BadFile.EMPTY);
        return d;
    }

    // Tabs whose address is not a web page or about:blank are dropped, and a group left with none goes too.
    // A file with no tab left has no tabs part, since the app always keeps one tab open. at is the index of the
    // tab on screen among all tabs in the file; it moves to where that tab ends up.
    private static void readTabs(Data d, JSONArray a, int at) {
        List<Object> entries = SavedTabs.read(a.toString());
        int tabs = 0, groups = 0, seen = 0, shown = 0;
        for (Iterator<Object> it = entries.iterator(); it.hasNext(); ) {
            Object e = it.next();
            List<Tab> list = e instanceof Group ? ((Group) e).tabs : new ArrayList<>(List.of((Tab) e));
            for (Iterator<Tab> t = list.iterator(); t.hasNext(); seen++) {
                if (!openable(t.next().url) || tabs >= MAX_ITEMS) t.remove();
                else if (seen <= at) shown = tabs++;
                else tabs++;
            }
            if (list.isEmpty()) it.remove();
            else if (e instanceof Group) groups++;
        }
        if (tabs == 0) return;
        d.tabs = SavedTabs.write(entries, t -> t.url, t -> t.title);
        d.tab = shown;
        d.tabCount = tabs;
        d.groupCount = groups;
    }

    private static boolean openable(String url) {
        return Urls.isWebText(url) || Urls.BLANK.equals(url);
    }

    // Only selectors the hider would take (see HideRules.safeSelector), under keys that are host names.
    private static JSONObject readHidden(JSONObject in) {
        JSONObject out = new JSONObject();
        int count = 0;
        for (Iterator<String> keys = in.keys(); keys.hasNext() && count < MAX_ITEMS; ) {
            String key = keys.next();
            String site = host(key);
            JSONArray from = in.optJSONArray(key);
            if (site == null || from == null) continue;
            JSONArray to = out.optJSONArray(site);
            if (to == null) to = new JSONArray();
            for (int i = 0; i < from.length() && count < MAX_ITEMS; i++) {
                Object sel = from.opt(i);
                if (!(sel instanceof String)) continue;
                String s = ((String) sel).trim();
                if (!importable(s)) continue;
                to.put(s);
                count++;
            }
            try {
                if (to.length() > 0) out.put(site, to);
            } catch (JSONException ignored) {
            }
        }
        return out;
    }

    // A rule from a file needs more care than one the picker made: it must not hide a whole page, open a CSS
    // comment or string that swallows the rules after it, or end in an escape.
    static boolean importable(String s) {
        if (s.isEmpty() || s.length() > MAX_SELECTOR || !HideRules.safeSelector(s)) return false;
        if (s.contains("/*") || s.contains("*/") || s.endsWith("\\")) return false;
        if (s.matches("(?i)\\*|html|body|:root|html\\s*>?\\s*body")) return false;
        int dq = 0, sq = 0, square = 0, round = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') i++; // an escaped character counts for nothing
            else if (c == '"') dq++;
            else if (c == '\'') sq++;
            else if (c == '[') square++;
            else if (c == ']') square--;
            else if (c == '(') round++;
            else if (c == ')') round--;
        }
        return dq % 2 == 0 && sq % 2 == 0 && square == 0 && round == 0;
    }

    static int countRules(JSONObject hidden) {
        int n = 0;
        for (Iterator<String> keys = hidden.keys(); keys.hasNext(); ) {
            JSONArray a = hidden.optJSONArray(keys.next());
            if (a != null) n += a.length();
        }
        return n;
    }

    // a host name as the block list keeps it (lower case, ASCII, no trailing dot), or null
    static String host(Object o) {
        if (!(o instanceof String)) return null;
        String h = ((String) o).trim().toLowerCase(java.util.Locale.ROOT);
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.length() > 253 || !h.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*")) return null;
        return h;
    }

    private static JSONArray array(JSONObject o, String key) throws BadFile {
        JSONArray a = o.optJSONArray(key);
        if (a == null) throw new BadFile(BadFile.BROKEN);
        return a;
    }

    private static JSONObject object(JSONObject o, String key) throws BadFile {
        JSONObject a = o.optJSONObject(key);
        if (a == null) throw new BadFile(BadFile.BROKEN);
        return a;
    }
}
