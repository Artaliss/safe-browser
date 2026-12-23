package com.safebrowser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// What the address bar offers while the user types: open tabs to switch to, bookmarks and history, ranked
// against the typed words. Plain Java. AddressBar builds the index once when the bar gets focus, so each key
// press only filters a list already in memory.
final class Suggest {
    private Suggest() {
    }

    static final int TAB = 0, BOOKMARK = 1, HISTORY = 2, GO = 3, SEARCH = 4;
    static final int MAX = 8;
    private static final long DAY_MS = 86_400_000L;

    static final class Entry {
        final int kind;
        final String url;
        final Object ref; // the Tab, for TAB
        String title;
        int visits; // times it is in the history
        long last; // newest visit, ms; 0 if none or saved before times were kept
        boolean marked; // a bookmark too
        String lowTitle; // lower case
        final String lowUrl; // lower case, without its scheme and www.
        double score;

        Entry(int kind, String title, String url, Object ref) {
            this.kind = kind;
            this.url = url;
            this.ref = ref;
            setTitle(title);
            lowUrl = bare(url).toLowerCase(Locale.ROOT);
        }

        void setTitle(String t) {
            title = t == null ? "" : t;
            lowTitle = title.toLowerCase(Locale.ROOT);
        }
    }

    // The url as people read it: no scheme, no www., no slash at the end.
    static String bare(String url) {
        String u = url;
        int scheme = u.indexOf("://");
        if (scheme > 0 && scheme < 8) u = u.substring(scheme + 3);
        if (u.regionMatches(true, 0, "www.", 0, 4)) u = u.substring(4);
        if (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    // One entry per URL. An open tab beats a bookmark, which beats a plain history entry, and the one kept
    // takes the others' visit counts and bookmark mark.
    static List<Entry> index(List<Entry> tabs, List<Entry> bookmarks, List<History.Visit> history) {
        Map<String, Entry> byUrl = new HashMap<>();
        List<Entry> out = new ArrayList<>();
        for (Entry e : tabs) keep(byUrl, out, e);
        for (Entry e : bookmarks) {
            Entry have = keep(byUrl, out, e);
            have.marked = true;
        }
        for (History.Visit v : history) { // oldest first, so a later title wins
            Entry have = byUrl.get(v.url);
            if (have == null) keep(byUrl, out, have = new Entry(HISTORY, v.title, v.url, null));
            else if (have.kind == HISTORY && !v.title.isEmpty()) have.setTitle(v.title);
            have.visits++;
            have.last = Math.max(have.last, v.time);
        }
        return out;
    }

    private static Entry keep(Map<String, Entry> byUrl, List<Entry> out, Entry e) {
        Entry have = byUrl.get(e.url);
        if (have != null) return have;
        byUrl.put(e.url, e);
        out.add(e);
        return e;
    }

    // The best matches for what was typed, at most max. Every word has to be in the title or the URL.
    static List<Entry> rank(List<Entry> index, String typed, long now, int max) {
        String[] words = words(typed);
        List<Entry> hits = new ArrayList<>();
        if (words.length == 0) return hits;
        for (Entry e : index) {
            double m = match(e, words);
            if (m == 0) continue;
            e.score = m + 4 * Math.log10(1 + frecency(e, now)) + (e.kind == TAB ? 3 : 0) + (e.marked ? 4 : 0);
            hits.add(e);
        }
        Collections.sort(hits, (a, b) -> a.score != b.score ? Double.compare(b.score, a.score) : Long.compare(b.last, a.last));
        return hits.size() > max ? new ArrayList<>(hits.subList(0, max)) : hits;
    }

    static String[] words(String typed) {
        String t = typed.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return new String[0];
        String b = bare(t).trim(); // "https://" or "www." alone leaves nothing to match
        return b.isEmpty() ? new String[0] : b.split("\\s+");
    }

    // How well the words fit: a URL that starts with a word scores highest, then a word that starts a part of
    // the URL or a word of the title, then a word found anywhere. 0 when a word is missing.
    static double match(Entry e, String[] words) {
        double total = 0;
        for (String w : words) {
            double s = 0;
            if (e.lowUrl.startsWith(w)) s = 12;
            else if (startsPart(e.lowUrl, w, "./?=&-_") || startsPart(e.lowTitle, w, " -_|:·/()[]")) s = 7;
            else if (e.lowTitle.contains(w)) s = 3;
            else if (e.lowUrl.contains(w)) s = 2;
            if (s == 0) return 0;
            total += s;
        }
        return total;
    }

    private static boolean startsPart(String text, String w, String marks) {
        for (int at = text.indexOf(w); at >= 0; at = text.indexOf(w, at + 1))
            if (at == 0 || marks.indexOf(text.charAt(at - 1)) >= 0) return true;
        return false;
    }

    // Visits weighted by how recent the newest one is, in steps like Firefox's.
    static double frecency(Entry e, long now) {
        if (e.visits == 0) return 0;
        long age = e.last == 0 ? Long.MAX_VALUE : now - e.last;
        int weight = age < 4 * DAY_MS ? 100 : age < 14 * DAY_MS ? 70 : age < 31 * DAY_MS ? 50 : age < 90 * DAY_MS ? 30 : 10;
        return (double) e.visits * weight;
    }
}
