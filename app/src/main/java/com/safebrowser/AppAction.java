package com.safebrowser;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

/**
 * The safebrowser:// links on pages the app writes itself (error pages, reader mode), which the app catches
 * in shouldOverrideUrlLoading instead of loading. docs/safebrowser-scheme.md describes the scheme.
 *
 * Any web page can link to safebrowser://unblock too, so every link carries a token: a random value the app
 * made for the page it showed and keeps beside that tab. A link whose token does not match is ignored.
 * Plain Java, so unit tests run it on the JVM.
 */
final class AppAction {
    static final String SCHEME = "safebrowser";
    static final String RETRY = "retry";             // load url again
    static final String CACHE = "cache";             // load url from the cache, even if stale
    static final String HTTPS = "https";             // load url, which is the https:// form of a blocked http:// page
    static final String BACK = "back";               // go back, or close the tab when there is nothing to go back to
    static final String UNBLOCK = "unblock";         // take url's site off the user's block list, then load it
    static final String CLOSE = "close";             // close this tab
    static final String READER_EXIT = "reader-exit"; // leave reader mode for url
    static final Set<String> NAMES = Set.of(RETRY, CACHE, HTTPS, BACK, UNBLOCK, CLOSE, READER_EXIT);

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LENGTH = 16 * 1024;

    final String name;   // one of NAMES
    final String token;  // "" when the link had none
    final String target; // an http or https address, or ""

    private AppAction(String name, String token, String target) {
        this.name = name;
        this.token = token;
        this.target = target;
    }

    /** A link for an app page: safebrowser://name?token=...&url=... A target that is not http or https is left out. */
    static String url(String name, String token, String target) {
        if (!NAMES.contains(name)) throw new IllegalArgumentException("unknown action " + name);
        StringBuilder b = new StringBuilder(SCHEME).append("://").append(name).append("?token=").append(encode(token));
        if (isWeb(target)) b.append("&url=").append(encode(target));
        return b.toString();
    }

    /**
     * The action in a safebrowser:// link, or null when the link is not one: another scheme, an unknown action,
     * a key given twice, a broken %-escape, or a target that is not http or https. Check the token with hasToken.
     */
    static AppAction parse(String url) {
        String prefix = SCHEME + "://";
        if (url == null || url.length() > MAX_LENGTH || !url.regionMatches(true, 0, prefix, 0, prefix.length())) return null;
        String rest = url.substring(prefix.length());
        int hash = rest.indexOf('#');
        if (hash >= 0) rest = rest.substring(0, hash);
        int q = rest.indexOf('?');
        String name = (q < 0 ? rest : rest.substring(0, q)).toLowerCase(Locale.ROOT);
        if (name.endsWith("/")) name = name.substring(0, name.length() - 1);
        if (!NAMES.contains(name)) return null;
        String token = null, target = null;
        if (q >= 0) {
            for (String pair : rest.substring(q + 1).split("&")) {
                if (pair.isEmpty()) continue;
                int eq = pair.indexOf('=');
                String key = eq < 0 ? pair : pair.substring(0, eq), value;
                try {
                    value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                } catch (IllegalArgumentException | UnsupportedEncodingException e) {
                    return null;
                }
                if (key.equals("token")) {
                    if (token != null) return null;
                    token = value;
                } else if (key.equals("url")) {
                    if (target != null) return null;
                    target = value;
                }
            }
        }
        if (target != null && !target.isEmpty() && !isWeb(target)) return null;
        return new AppAction(name, token == null ? "" : token, target == null ? "" : target);
    }

    /** Whether this link carries the token the app made for the page it came from. */
    boolean hasToken(String expected) {
        if (expected == null || expected.isEmpty() || token.isEmpty()) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
    }

    /** A fresh token for one app page: 18 random bytes in URL-safe base64, 24 characters. */
    static String newToken() {
        byte[] b = new byte[18];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static boolean isWeb(String url) {
        return url != null && (url.regionMatches(true, 0, "http://", 0, 7) || url.regionMatches(true, 0, "https://", 0, 8));
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e); // every Java has UTF-8
        }
    }
}
