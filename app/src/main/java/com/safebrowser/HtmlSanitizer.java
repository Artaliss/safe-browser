package com.safebrowser;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Cleans article HTML from a web page before reader mode shows it. The input comes from a script that ran
 * inside the page, so the page could have shaped it; treat it as hostile.
 *
 * It works from an allow list. Each tag is read and written out again in a fixed form: only tags and
 * attributes listed below survive, attribute values are decoded and escaped again, and links and image
 * addresses must be http or https (images may also be data:image/png and similar). Everything else goes:
 * script, style and iframe with their content, every on* handler, style attributes, javascript: and
 * other schemes, comments. End tags only close elements this cleaner opened, and anything still open at
 * the end is closed, so the content cannot reach out of the reader page's own markup.
 *
 * The reader page's Content-Security-Policy blocks scripts on its own; this is the second wall.
 */
final class HtmlSanitizer {
    private HtmlSanitizer() {}

    // the browser reads the content of these as raw text, so they and everything up to their end tag go
    private static final Set<String> RAW = Set.of("script", "style", "textarea", "title", "xmp", "iframe",
            "noembed", "noframes", "noscript", "plaintext");
    private static final Set<String> VOID = Set.of("br", "hr", "img", "source", "col", "wbr");
    private static final Set<String> GLOBAL = Set.of("dir", "lang", "title");
    // Allowed tags and the attributes each may keep besides GLOBAL. header, footer, main, article and nav are
    // left out on purpose: the reader page uses them for its own frame. Any other tag is dropped and its
    // content kept.
    private static final Map<String, Set<String>> TAGS = new HashMap<>();
    private static final int MAX_DEPTH = 100;

    static {
        for (String t : new String[]{"p", "br", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "div", "span",
                "section", "aside", "figure", "figcaption", "picture", "ul", "dl", "dt", "dd", "pre", "code", "kbd",
                "samp", "var", "em", "strong", "b", "i", "u", "s", "del", "ins", "mark", "small", "sub", "sup",
                "cite", "dfn", "wbr", "address", "thead", "tbody", "tfoot", "tr", "caption", "details",
                "summary", "ruby", "rt", "rp", "bdi", "bdo", "center"})
            TAGS.put(t, Set.of());
        TAGS.put("a", Set.of("href"));
        TAGS.put("img", Set.of("src", "srcset", "sizes", "alt", "width", "height"));
        TAGS.put("source", Set.of("srcset", "sizes", "media", "type", "width", "height"));
        TAGS.put("ol", Set.of("start", "reversed", "type"));
        TAGS.put("li", Set.of("value"));
        TAGS.put("blockquote", Set.of("cite"));
        TAGS.put("q", Set.of("cite"));
        TAGS.put("table", Set.of());
        TAGS.put("td", Set.of("colspan", "rowspan"));
        TAGS.put("th", Set.of("colspan", "rowspan", "scope"));
        TAGS.put("col", Set.of("span"));
        TAGS.put("colgroup", Set.of("span"));
        TAGS.put("time", Set.of("datetime"));
        TAGS.put("abbr", Set.of());
        TAGS.put("data", Set.of("value"));
    }

    // named character references worth decoding in attribute values; an unknown one stays as written and
    // is then escaped, so it can never turn into a character the checks below did not see
    private static final Map<String, String> ENTITIES = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"), Map.entry("quot", "\""),
            Map.entry("apos", "'"), Map.entry("nbsp", "\u00a0"), Map.entry("colon", ":"), Map.entry("Tab", "\t"),
            Map.entry("NewLine", "\n"), Map.entry("sol", "/"), Map.entry("lpar", "("), Map.entry("rpar", ")"),
            Map.entry("period", "."), Map.entry("comma", ","), Map.entry("num", "#"), Map.entry("quest", "?"),
            Map.entry("equals", "="), Map.entry("semi", ";"), Map.entry("percnt", "%"), Map.entry("excl", "!"),
            Map.entry("commat", "@"), Map.entry("lowbar", "_"), Map.entry("plus", "+"), Map.entry("bsol", "\\"));

    /** The cleaned HTML; "" for null. */
    static String clean(String html) {
        if (html == null) return "";
        StringBuilder out = new StringBuilder(html.length());
        Deque<String> open = new ArrayDeque<>();
        int n = html.length(), i = 0;
        while (i < n) {
            char c = html.charAt(i);
            if (c != '<') {
                int j = html.indexOf('<', i);
                if (j < 0) j = n;
                text(out, html, i, j);
                i = j;
            } else if (i + 1 < n && letter(html.charAt(i + 1))) {
                i = startTag(html, i + 1, out, open);
            } else if (i + 2 < n && html.charAt(i + 1) == '/' && letter(html.charAt(i + 2))) {
                i = endTag(html, i + 2, out, open);
            } else if (i + 3 < n && html.startsWith("<!--", i)) {
                int end = html.indexOf("-->", i + 4);
                i = end < 0 ? n : end + 3;
            } else if (i + 1 < n && (html.charAt(i + 1) == '!' || html.charAt(i + 1) == '?' || html.charAt(i + 1) == '/')) {
                int end = html.indexOf('>', i + 2); // doctype, processing instruction, "</ >"
                i = end < 0 ? n : end + 1;
            } else {
                out.append("&lt;");
                i++;
            }
        }
        while (!open.isEmpty()) out.append("</").append(open.pop()).append('>');
        return out.toString();
    }

    // Text between tags holds no '<' (clean() splits there). Entities pass through as they are; control
    // characters go.
    private static void text(StringBuilder out, String s, int from, int to) {
        for (int k = from; k < to; k++) {
            char c = s.charAt(k);
            if (c == '>') out.append("&gt;");
            else if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') out.append(c);
        }
    }

    private static int startTag(String s, int i, StringBuilder out, Deque<String> open) {
        int n = s.length(), j = i;
        while (j < n && !space(s.charAt(j)) && s.charAt(j) != '/' && s.charAt(j) != '>') j++;
        String name = s.substring(i, j).toLowerCase(Locale.ROOT);
        List<String[]> attrs = new ArrayList<>();
        while (true) {
            while (j < n && (space(s.charAt(j)) || s.charAt(j) == '/')) j++;
            if (j >= n) return n; // the browser drops a tag cut off by the end of the input, and so does this
            if (s.charAt(j) == '>') {
                j++;
                break;
            }
            int k = j + 1; // an attribute name may start with '='
            while (k < n && !space(s.charAt(k)) && s.charAt(k) != '/' && s.charAt(k) != '>' && s.charAt(k) != '=') k++;
            String attr = s.substring(j, k).toLowerCase(Locale.ROOT);
            j = k;
            while (j < n && space(s.charAt(j))) j++;
            String value = "";
            if (j < n && s.charAt(j) == '=') {
                j++;
                while (j < n && space(s.charAt(j))) j++;
                if (j < n && (s.charAt(j) == '"' || s.charAt(j) == '\'')) {
                    int close = s.indexOf(s.charAt(j), j + 1);
                    if (close < 0) return n;
                    value = s.substring(j + 1, close);
                    j = close + 1;
                } else {
                    int v = j;
                    while (j < n && !space(s.charAt(j)) && s.charAt(j) != '>') j++;
                    value = s.substring(v, j);
                }
            } else {
                // without "=" the browser reads the next word as a new attribute; step back so the loop does too
                if (j > k) j = k;
            }
            attrs.add(new String[]{attr, decode(value)});
        }
        if (RAW.contains(name)) return skipRaw(s, j, name);
        Set<String> allowed = TAGS.get(name);
        if (allowed == null) return j;
        boolean isVoid = VOID.contains(name);
        if (!isVoid && open.size() >= MAX_DEPTH) return j;
        out.append('<').append(name);
        for (String[] a : attrs) {
            String v = attribute(name, a[0], a[1], allowed);
            if (v != null) out.append(' ').append(a[0]).append("=\"").append(Html.escape(v)).append('"');
        }
        if (name.equals("img")) out.append(" loading=\"lazy\" decoding=\"async\"");
        out.append('>');
        if (!isVoid) open.push(name);
        return j;
    }

    // The value to keep for one attribute, or null to drop it.
    private static String attribute(String tag, String name, String value, Set<String> allowed) {
        if (!GLOBAL.contains(name) && !allowed.contains(name)) return null; // every on*, style, class, id, target...
        switch (name) {
            case "href":
            case "cite":
                return url(value, false);
            case "src":
                return url(value, tag.equals("img"));
            case "srcset":
                return srcset(value);
            case "dir":
                String d = value.trim().toLowerCase(Locale.ROOT);
                return d.equals("ltr") || d.equals("rtl") || d.equals("auto") ? d : null;
            case "lang":
                return value.matches("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8}){0,4}") ? value : null;
            case "width":
            case "height":
            case "colspan":
            case "rowspan":
            case "span":
                return value.trim().matches("\\d{1,5}") ? value.trim() : null;
            case "start":
            case "value":
                return tag.equals("data") ? value : value.trim().matches("-?\\d{1,9}") ? value.trim() : null;
            case "reversed":
                return "";
            case "type":
                if (tag.equals("ol")) return value.matches("[1aAiI]") ? value : null;
                return value.trim().matches("[\\w.+-]+/[\\w.+-]+") ? value.trim() : null;
            case "scope":
                return value.matches("(?i)row|col|rowgroup|colgroup") ? value : null;
            default:
                return value; // alt, title, sizes, media, datetime: plain text, escaped on the way out
        }
    }

    /**
     * The address as the browser would use it, or null when it is not allowed. Allowed: http, https, and
     * addresses without a scheme (relative, "//host/...", "#part"); with images, also data:image/ in png,
     * jpeg, gif, webp or avif. The browser ignores spaces and control characters at both ends and tabs and
     * line breaks anywhere, so "java\tscript:" is still javascript:. This strips them the same way first.
     */
    static String url(String value, boolean image) {
        StringBuilder b = new StringBuilder(value.length());
        for (int k = 0; k < value.length(); k++) {
            char c = value.charAt(k);
            if (c != '\t' && c != '\n' && c != '\r') b.append(c);
        }
        int from = 0, to = b.length();
        while (from < to && b.charAt(from) <= ' ') from++;
        while (to > from && b.charAt(to - 1) <= ' ') to--;
        String u = b.substring(from, to);
        int colon = u.indexOf(':');
        if (colon < 0) return u;
        for (int k = 0; k < colon; k++) {
            char c = u.charAt(k);
            if (c == '/' || c == '?' || c == '#') return u; // the colon is past the scheme part: no scheme
        }
        String scheme = u.substring(0, colon).toLowerCase(Locale.ROOT);
        if (scheme.equals("http") || scheme.equals("https")) return u;
        if (image && scheme.equals("data")
                && u.toLowerCase(Locale.ROOT).matches("data:image/(png|jpeg|jpg|gif|webp|avif)[;,].*")) return u;
        return null;
    }

    // An image candidate list: "a.jpg 1x, b.jpg 2x". Keeps the candidates whose address url() allows.
    private static String srcset(String value) {
        StringBuilder out = new StringBuilder();
        int n = value.length(), k = 0;
        while (k < n) {
            while (k < n && (space(value.charAt(k)) || value.charAt(k) == ',')) k++;
            if (k >= n) break;
            int start = k;
            while (k < n && !space(value.charAt(k))) k++;
            String address = value.substring(start, k);
            String descriptor = "";
            if (address.endsWith(",")) {
                address = address.replaceAll(",+$", "");
            } else {
                int d = k, depth = 0;
                while (k < n && (value.charAt(k) != ',' || depth > 0)) {
                    if (value.charAt(k) == '(') depth++;
                    else if (value.charAt(k) == ')' && depth > 0) depth--;
                    k++;
                }
                descriptor = value.substring(d, k).trim();
            }
            String ok = address.isEmpty() ? null : url(address, false);
            if (ok == null || ok.isEmpty()) continue;
            if (out.length() > 0) out.append(", ");
            out.append(ok);
            if (!descriptor.isEmpty()) out.append(' ').append(descriptor);
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static int endTag(String s, int i, StringBuilder out, Deque<String> open) {
        int n = s.length(), j = i;
        while (j < n && !space(s.charAt(j)) && s.charAt(j) != '/' && s.charAt(j) != '>') j++;
        String name = s.substring(i, j).toLowerCase(Locale.ROOT);
        int end = s.indexOf('>', j);
        if (end < 0) return n;
        if (open.contains(name)) {
            String top;
            do {
                top = open.pop();
                out.append("</").append(top).append('>');
            } while (!top.equals(name));
        }
        return end + 1;
    }

    // Skips to just after the element's end tag, or to the end of the input if there is none.
    private static int skipRaw(String s, int from, String name) {
        int n = s.length(), k = from;
        while (true) {
            int lt = s.indexOf("</", k);
            if (lt < 0) return n;
            int after = lt + 2 + name.length();
            if (s.regionMatches(true, lt + 2, name, 0, name.length())
                    && (after >= n || space(s.charAt(after)) || s.charAt(after) == '/' || s.charAt(after) == '>')) {
                int end = s.indexOf('>', after);
                return end < 0 ? n : end + 1;
            }
            k = lt + 2;
        }
    }

    // Decodes the character references a browser would decode in an attribute value.
    static String decode(String v) {
        if (v.indexOf('&') < 0) return v;
        StringBuilder b = new StringBuilder(v.length());
        int n = v.length();
        for (int k = 0; k < n; ) {
            char c = v.charAt(k);
            if (c != '&') {
                b.append(c);
                k++;
                continue;
            }
            if (k + 1 < n && v.charAt(k + 1) == '#') {
                int p = k + 2;
                boolean hex = p < n && (v.charAt(p) == 'x' || v.charAt(p) == 'X');
                if (hex) p++;
                int digits = p;
                long cp = 0;
                while (p < n && Character.digit(v.charAt(p), hex ? 16 : 10) >= 0) {
                    if (cp <= 0x10FFFF) cp = cp * (hex ? 16 : 10) + Character.digit(v.charAt(p), hex ? 16 : 10);
                    p++;
                }
                if (p == digits) { // "&#" with no digits is not a reference
                    b.append('&');
                    k++;
                    continue;
                }
                if (p < n && v.charAt(p) == ';') p++;
                if (cp == 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
                b.appendCodePoint((int) cp);
                k = p;
                continue;
            }
            int semi = v.indexOf(';', k + 1);
            String name = semi > k + 1 && semi - k <= 12 ? v.substring(k + 1, semi) : null;
            String ch = name == null ? null : ENTITIES.get(name);
            if (ch == null) {
                b.append('&');
                k++;
            } else {
                b.append(ch);
                k = semi + 1;
            }
        }
        return b.toString();
    }

    private static boolean letter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean space(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }
}
