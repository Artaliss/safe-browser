package com.safebrowser;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Links that leave the browser for another app (tel:, mailto:, sms:, geo:, market:, intent: and the rest): what
 * kind each one is, what it points at, and when a page may ask to open one. Plain Java, so the unit tests run it;
 * ExternalLinks does the Android side.
 */
final class AppLinks {
    private AppLinks() {
    }

    enum Kind {
        CALL, // tel:
        EMAIL, // mailto:
        SMS, // sms:, smsto:, mms:, mmsto:
        MAP, // geo:
        STORE, // market:
        INTENT, // intent:, which names the app itself
        APP, // any other scheme an app may have claimed (line:, fb:, zoommtg: ...)
        REFUSE // never leaves the app: schemes that read local data, run script or belong to the browser
    }

    // javascript: and data: run in the page; file: and content: read the phone; the rest belong to WebView or to
    // this app (safebrowser: is its own page actions, see the reader and error pages)
    private static final Set<String> REFUSED = new HashSet<>(Arrays.asList(
            "javascript", "data", "blob", "file", "content", "about", "chrome", "chrome-extension", "chrome-native",
            "view-source", "filesystem", "ws", "wss", "http", "https", "safebrowser"));

    // The scheme in lower case, or "" when the text has none that RFC 3986 allows.
    static String scheme(String url) {
        if (url == null) return "";
        int colon = url.indexOf(':');
        if (colon <= 0) return "";
        String s = url.substring(0, colon).toLowerCase(Locale.ROOT);
        if (!s.matches("[a-z][a-z0-9+.-]*")) return "";
        return s;
    }

    static Kind kind(String url) {
        String s = scheme(url);
        if (s.isEmpty() || REFUSED.contains(s)) return Kind.REFUSE;
        switch (s) {
            case "tel":
                return Kind.CALL;
            case "mailto":
                return Kind.EMAIL;
            case "sms":
            case "smsto":
            case "mms":
            case "mmsto":
                return Kind.SMS;
            case "geo":
                return Kind.MAP;
            case "market":
                return Kind.STORE;
            case "intent":
                return Kind.INTENT;
            default:
                return Kind.APP;
        }
    }

    // A page can't send the user out of the app by itself: the navigation needs a gesture, and the tab must have
    // had a real tap in the last few seconds (Fingers.fingerSites is not null).
    static boolean mayAsk(boolean gesture, boolean tapped) {
        return gesture && tapped;
    }

    private static final int MAX_TARGET = 100; // characters of a number, address or place shown in the question

    // What the link points at, for the question: the number for tel: and sms:, the address for mailto:, the place
    // or the coordinates for geo:. "" for other kinds, or when there is nothing to show.
    static String target(String url) {
        Kind k = kind(url);
        if (k != Kind.CALL && k != Kind.EMAIL && k != Kind.SMS && k != Kind.MAP) return "";
        String rest = url.substring(url.indexOf(':') + 1);
        if (rest.startsWith("//")) rest = rest.substring(2);
        String query = "";
        int q = rest.indexOf('?');
        if (q >= 0) {
            query = rest.substring(q + 1);
            rest = rest.substring(0, q);
        }
        int hash = rest.indexOf('#');
        if (hash >= 0) rest = rest.substring(0, hash);
        if (k == Kind.MAP) {
            // geo:0,0?q=Siam+Paragon names the place in q; geo:13.74,100.53 is only the coordinates
            String place = param(query, "q");
            if (!place.isEmpty()) rest = place.replace('+', ' ');
            else if (rest.startsWith("0,0")) rest = "";
        }
        if (k == Kind.SMS && rest.contains(";")) rest = rest.substring(0, rest.indexOf(';'));
        String shown = clean(decode(rest)).trim();
        return Urls.cap(shown, MAX_TARGET);
    }

    // The browser_fallback_url of an intent: link, if it is a web address a tab can load; null otherwise
    static String webFallback(String url) {
        if (url == null || url.length() > 2048) return null;
        String s = scheme(url);
        if (!"http".equals(s) && !"https".equals(s)) return null;
        // a host has to follow the "//"
        int host = s.length() + 3;
        return url.startsWith("//", s.length() + 1) && url.length() > host && url.charAt(host) != '/' ? url : null;
    }

    private static String param(String query, String name) {
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) return pair.substring(eq + 1);
        }
        return "";
    }

    // Percent-decoding in UTF-8 that leaves "+" alone: in tel:+66812345678 it is the country code, not a space.
    static String decode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); ) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length() && hex(s.charAt(i + 1)) >= 0 && hex(s.charAt(i + 2)) >= 0) {
                out.write(hex(s.charAt(i + 1)) * 16 + hex(s.charAt(i + 2)));
                i += 3;
            } else {
                int end = i + Character.charCount(s.codePointAt(i));
                byte[] b = s.substring(i, end).getBytes(StandardCharsets.UTF_8);
                out.write(b, 0, b.length);
                i = end;
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static int hex(char c) {
        return Character.digit(c, 16);
    }

    // Control and text-direction characters out, so a decoded %E2%80%AE can't turn the text around.
    private static String clean(String s) {
        return s.replaceAll("[\\p{Cc}\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]", "");
    }
}
