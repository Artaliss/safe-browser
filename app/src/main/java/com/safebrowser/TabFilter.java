package com.safebrowser;

import java.util.Locale;

// The switcher's tab search: a tab matches when every word typed is in its title or its address. Case does
// not count, and neither does the address's scheme, so "h" or "http" don't match every tab. Plain Java.
final class TabFilter {
    private TabFilter() {
    }

    static final String[] NONE = new String[0];

    static String[] words(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return q.isEmpty() ? NONE : q.split("\\s+");
    }

    static boolean matches(String[] words, String title, String url) {
        if (words.length == 0) return true;
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT).replaceFirst("^[a-z][a-z0-9+.-]*://", "");
        for (String w : words) if (!t.contains(w) && !u.contains(w)) return false;
        return true;
    }
}
