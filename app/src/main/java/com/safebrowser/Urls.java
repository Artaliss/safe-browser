package com.safebrowser;

import android.net.Uri;

import java.nio.charset.StandardCharsets;

// URL text helpers. Plain Java apart from isWeb, so the unit tests cover the rest.
final class Urls {
    private Urls() {
    }

    static final String DEFAULT_HOME = "https://www.google.com/";
    // The home page new tabs open. Settings.load sets it to the user's choice before the tabs are restored,
    // and again when the choice changes, so the places that open a new tab don't each have to read prefs.
    static String HOME = DEFAULT_HOME;
    static final String BLANK = "about:blank";

    // search engines the settings offer: a URL with %s where the search words go
    static final String GOOGLE = "https://www.google.com/search?q=%s";
    static final String DUCKDUCKGO = "https://duckduckgo.com/?q=%s";
    static final String BING = "https://www.bing.com/search?q=%s";

    static boolean isWeb(Uri u) {
        return "http".equals(u.getScheme()) || "https".equals(u.getScheme());
    }

    // isWeb for text that never went through Uri
    static boolean isWebText(String s) {
        return s != null && (s.regionMatches(true, 0, "http://", 0, 7) || s.regionMatches(true, 0, "https://", 0, 8));
    }

    static String toUrl(String input) {
        return toUrl(input, GOOGLE);
    }

    // What the address bar loads for the text typed into it: a URL as it is, something that looks like a
    // domain over https, and anything else as a search with the given template (see searchUrl).
    static String toUrl(String input, String search) {
        String t = input.trim();
        if (t.matches("(?i)https?://.*")) return t;
        if (looksLikeDomain(t)) return "https://" + t;
        return searchUrl(search, t);
    }

    private static boolean looksLikeDomain(String t) {
        return !t.contains(" ") && t.matches("[^/]+\\.[a-zA-Z]{2,}(/.*)?");
    }

    // true when toUrl would search for the text instead of opening it
    static boolean isSearch(String input) {
        String t = input.trim();
        return !t.matches("(?i)https?://.*") && !looksLikeDomain(t);
    }

    // The template with each %s replaced by the encoded words. A template that isn't usable searches Google.
    static String searchUrl(String template, String words) {
        if (!isSearchTemplate(template)) template = GOOGLE;
        return template.replace("%s", encode(words));
    }

    // A search URL the user may set: http or https, a host, then %s somewhere after the host, and no spaces.
    static boolean isSearchTemplate(String t) {
        return t != null && t.length() <= 2048 && t.matches("(?i)https?://[^/?#%\\s]+[/?#]\\S*%s\\S*");
    }

    // A web address typed into a form (a bookmark, the home page): one with http or https as it is, one that
    // looks like a domain over https. Anything else, a search for instance, gives null.
    static String typedWebUrl(String input) {
        String t = input.trim();
        if (t.isEmpty() || t.contains(" ")) return null;
        if (t.matches("(?i)https?://[^/?#\\s]+.*")) return t;
        return looksLikeDomain(t) ? "https://" + t : null;
    }

    static boolean isHomePage(String s) {
        return BLANK.equals(s) || (isWebText(s) && typedWebUrl(s) != null);
    }

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    // Percent-encodes everything but letters, digits and _-!.~'()*, in UTF-8, as android.net.Uri.encode does.
    static String encode(String s) {
        StringBuilder out = null;
        int n = s.length();
        for (int i = 0; i < n; ) {
            int run = i;
            while (run < n && allowed(s.charAt(run))) run++;
            if (run == n && out == null) return s;
            if (out == null) out = new StringBuilder();
            out.append(s, i, run);
            if (run == n) break;
            // a run of characters to encode goes through UTF-8 in one piece, so surrogate pairs stay whole
            int end = run + 1;
            while (end < n && !allowed(s.charAt(end))) end++;
            for (byte b : s.substring(run, end).getBytes(StandardCharsets.UTF_8))
                out.append('%').append(HEX[(b & 0xf0) >> 4]).append(HEX[b & 0xf]);
            i = end;
        }
        return out == null ? s : out.toString();
    }

    private static boolean allowed(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || "_-!.~'()*".indexOf(c) >= 0;
    }

    // at most max chars, without cutting a surrogate pair in half
    static String cap(String s, int max) {
        if (s.length() <= max) return s;
        if (Character.isHighSurrogate(s.charAt(max - 1))) max--;
        return s.substring(0, max);
    }

    static String noFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }
}
