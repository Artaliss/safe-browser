package com.safebrowser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Finds a host's registrable domain (the part a person can buy, like example.co.th or user.github.io)
 * from the Public Suffix List in res/raw/public_suffix_list.txt. That file holds the list's rules with
 * Unicode labels already turned into punycode, so a host must be in its ASCII form, which normalize gives.
 * Plain Java, so unit tests can load the same file.
 */
final class PublicSuffix {
    private final Set<String> rules = new HashSet<>(); // "co.th"
    private final Set<String> wildcards = new HashSet<>(); // "*.ck" kept as "ck"
    private final Set<String> exceptions = new HashSet<>(); // "!www.ck" kept as "www.ck"
    final String version; // the list's VERSION line, "" if it has none

    private PublicSuffix(BufferedReader in) throws IOException {
        String v = "";
        for (String line; (line = in.readLine()) != null; ) {
            line = line.trim();
            if (line.startsWith("// VERSION:")) v = line.substring(11).trim();
            if (line.isEmpty() || line.startsWith("//")) continue;
            if (line.startsWith("!")) exceptions.add(line.substring(1));
            else if (line.startsWith("*.")) wildcards.add(line.substring(2));
            else rules.add(line);
        }
        version = v;
    }

    static PublicSuffix load(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return new PublicSuffix(r);
        }
    }

    /**
     * A host the way the rules and block lists store it: lower case, no trailing dots, punycode.
     * "PopAds.NET." and "popads.net" are the same host to a browser, so they must be the same here.
     * Returns null for null, and the lower-cased text when it can't be turned into punycode.
     */
    // Turns a Unicode host into punycode, throwing IllegalArgumentException on one it can't. java.net.IDN follows the
    // old IDNA2003 rules, so "fa\u00df.de" comes out as "fass.de"; Chromium, and so WebView, keeps the \u00df under UTS #46.
    // The app sets this to Android's UTS #46 converter so hosts typed by the user match the ones WebView reports.
    static volatile UnaryOperator<String> toAscii = h -> IDN.toASCII(h, IDN.ALLOW_UNASSIGNED);

    static String normalize(String host) {
        if (host == null) return null;
        String h = host.toLowerCase(Locale.ROOT);
        int end = h.length();
        while (end > 0 && h.charAt(end - 1) == '.') end--;
        h = h.substring(0, end);
        for (int i = 0; i < h.length(); i++) {
            if (h.charAt(i) < 0x80) continue;
            try {
                return toAscii.apply(h).toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                return h;
            }
        }
        return h;
    }

    /**
     * The registrable domain of a host, or null when the host has none: it is a public suffix itself
     * (com, co.th, github.io), an IP address, or not a valid name. Sub.example.co.th gives example.co.th.
     */
    String registrable(String host) {
        String h = normalize(host);
        if (h == null || h.isEmpty() || h.startsWith(".") || h.contains("..") || isIp(h)) return null;
        String[] labels = h.split("\\.");
        int n = labels.length;
        // how many labels the public suffix has; an unlisted TLD falls to the default rule "*", one label
        int suffix = 1;
        for (int i = 0; i < n; i++) {
            String tail = join(labels, i);
            if (exceptions.contains(tail)) { // an exception wins over any other rule, minus its leftmost label
                suffix = n - i - 1;
                break;
            }
            // walking from the longest tail, the first rule that matches is the longest
            if (rules.contains(tail) || (i + 1 < n && wildcards.contains(join(labels, i + 1)))) {
                suffix = n - i;
                // an exception further right could still override this, as !www.ck does for *.ck
                for (int j = i + 1; j < n; j++) {
                    if (exceptions.contains(join(labels, j))) {
                        suffix = n - j - 1;
                        break;
                    }
                }
                break;
            }
        }
        if (suffix >= n) return null;
        return join(labels, n - suffix - 1);
    }

    private static String join(String[] labels, int from) {
        StringBuilder sb = new StringBuilder(labels[from]);
        for (int i = from + 1; i < labels.length; i++) sb.append('.').append(labels[i]);
        return sb.toString();
    }

    private static boolean isIp(String h) {
        if (h.indexOf(':') >= 0 || h.startsWith("[")) return true; // IPv6
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (c != '.' && (c < '0' || c > '9')) return false;
        }
        return true;
    }
}
