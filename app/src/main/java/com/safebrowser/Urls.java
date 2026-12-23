package com.safebrowser;

import android.net.Uri;

import java.nio.charset.StandardCharsets;

// URL text helpers. Plain Java apart from isWeb, so the unit tests cover the rest.
final class Urls {
    private Urls() {
    }

    static final String HOME = "https://www.google.com/";
    private static final String SEARCH = "https://www.google.com/search?q=";

    static boolean isWeb(Uri u) {
        return "http".equals(u.getScheme()) || "https".equals(u.getScheme());
    }

    // What the address bar loads for the text typed into it: a URL as it is, something that looks like a
    // domain over https, and anything else as a Google search.
    static String toUrl(String input) {
        String t = input.trim();
        if (t.matches("(?i)https?://.*")) return t;
        if (!t.contains(" ") && t.matches("[^/]+\\.[a-zA-Z]{2,}(/.*)?")) return "https://" + t;
        return SEARCH + encode(t);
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
