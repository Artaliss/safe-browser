package com.safebrowser;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

/**
 * Small helpers for the pages the app writes itself (reader mode and the error pages): escaping text,
 * filling a template's {{name}} slots, and the nonce that lets only the app's own style block through
 * a page's Content-Security-Policy. Plain Java, so unit tests run it on the JVM.
 */
final class Html {
    private static final SecureRandom RANDOM = new SecureRandom();

    private Html() {}

    /**
     * Makes text safe both as element content and inside a quoted attribute value. Null becomes "".
     * NUL and the other C0 control characters except tab, line feed and carriage return are dropped.
     */
    static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&#39;"); break;
                default:
                    if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') break;
                    b.append(c);
            }
        }
        return b.toString();
    }

    /**
     * Replaces every {{name}} in the template with values.get(name), in one pass from left to right.
     * Inserted values are never scanned again, so a title that reads "{{content}}" stays as typed.
     * A slot without a value, or a value without a slot, is a bug in the caller and throws.
     */
    static String fill(String template, Map<String, String> values) {
        StringBuilder out = new StringBuilder(template.length() + 1024);
        java.util.Set<String> used = new java.util.HashSet<>();
        int i = 0;
        while (true) {
            int start = template.indexOf("{{", i);
            if (start < 0) break;
            int end = template.indexOf("}}", start + 2);
            if (end < 0) throw new IllegalArgumentException("unclosed slot at " + start);
            String name = template.substring(start + 2, end);
            String value = values.get(name);
            if (value == null) throw new IllegalArgumentException("no value for {{" + name + "}}");
            out.append(template, i, start).append(value);
            used.add(name);
            i = end + 2;
        }
        out.append(template, i, template.length());
        for (String name : values.keySet())
            if (!used.contains(name)) throw new IllegalArgumentException("template has no {{" + name + "}}");
        return out.toString();
    }

    /** A fresh random value for a CSP nonce: 16 bytes in URL-safe base64, 22 characters. */
    static String newNonce() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** Throws unless the nonce is long enough and uses only base64 characters, so it cannot break out of the CSP. */
    static String checkNonce(String nonce) {
        if (nonce == null || !nonce.matches("[A-Za-z0-9+/_-]{16,64}={0,2}"))
            throw new IllegalArgumentException("bad nonce");
        return nonce;
    }

    /** Collapses runs of white space and control characters to one space, trims, and cuts to at most max code points with "…". */
    static String oneLine(String s, int max) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(Math.min(s.length(), max + 8));
        boolean space = false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isISOControl(cp) || cp == 0xA0 || cp == 0x2028 || cp == 0x2029) {
                space = b.length() > 0;
                continue;
            }
            if (space) b.append(' ');
            space = false;
            b.appendCodePoint(cp);
        }
        String t = b.toString();
        if (t.codePointCount(0, t.length()) <= max) return t;
        return t.substring(0, t.offsetByCodePoints(0, max)).trim() + "…";
    }
}
