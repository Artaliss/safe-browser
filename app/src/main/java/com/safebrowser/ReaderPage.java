package com.safebrowser;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reader mode: the script that asks Readability for the article, and the page that shows it.
 *
 * The flow: run script(..., true) after a page loads, and offer "โหมดอ่าน" when it answers true. When the user
 * picks it, run script(..., false), hand its result to parse(), and load build(...) into the tab. The
 * templates are res/raw/reader.html and res/raw/reader_style.css; the script is res/raw/reader_extract.js
 * with res/raw/readability_readerable.js and res/raw/readability.js pasted in.
 *
 * Pure functions, no Android calls, so unit tests run them with the real resource files.
 */
final class ReaderPage {
    static final int MIN_SIZE = 70, MAX_SIZE = 200, DEFAULT_SIZE = 100, SIZE_STEP = 10; // text size in percent

    private static final String LIBRARIES = "/*@LIBRARIES@*/", CHECK_ONLY = "/*@CHECK_ONLY@*/false";
    private static final Pattern HOST = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*://(?:[^/?#@]*@)?(\\[[^\\]/?#]*\\]|[^/?#:]+)");

    private ReaderPage() {}

    /** What Readability found, cleaned. Every field but content is plain text; content is cleaned HTML. */
    static final class Article {
        final String title, byline, siteName, excerpt, lang, dir, content;
        final int length; // characters of text Readability counted

        Article(String title, String byline, String siteName, String excerpt, String lang, String dir,
                String rawContent, int length) {
            this.title = Html.oneLine(title, 300);
            this.byline = Html.oneLine(byline, 200);
            this.siteName = Html.oneLine(siteName, 100);
            this.excerpt = Html.oneLine(excerpt, 500);
            this.lang = lang != null && lang.matches("[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8}){0,3}") ? lang : "";
            String d = dir == null ? "" : dir.toLowerCase(Locale.ROOT);
            this.dir = d.equals("ltr") || d.equals("rtl") ? d : "";
            this.content = HtmlSanitizer.clean(rawContent);
            this.length = Math.max(0, length);
        }
    }

    /**
     * The script to pass to evaluateJavascript. With checkOnly it answers true or false (is this an article?);
     * without, it returns the article for parse(). The arguments are the three res/raw files as text.
     */
    static String script(String readerableJs, String readabilityJs, String wrapperJs, boolean checkOnly) {
        if (once(wrapperJs, LIBRARIES) < 0 || once(wrapperJs, CHECK_ONLY) < 0)
            throw new IllegalArgumentException("reader_extract.js lost a marker");
        // the flag goes in first, so text inside the libraries can never be taken for the marker
        String w = wrapperJs.replace(CHECK_ONLY, checkOnly ? "true" : "false");
        int at = w.indexOf(LIBRARIES);
        return w.substring(0, at) + readerableJs + "\n" + readabilityJs + "\n" + w.substring(at + LIBRARIES.length());
    }

    private static int once(String s, String marker) {
        int at = s.indexOf(marker);
        return at >= 0 && s.indexOf(marker, at + 1) < 0 ? at : -1;
    }

    /**
     * The article from what evaluateJavascript returned for script(..., false), or null when there is none:
     * the page was no article ("null"), the result is not the expected JSON, or nothing is left after cleaning.
     */
    static Article parse(String result) {
        if (result == null) return null;
        String s = result.trim();
        if (!s.startsWith("{")) return null;
        try {
            JSONObject o = new JSONObject(s);
            Object length = o.opt("length");
            Article a = new Article(str(o, "title"), str(o, "byline"), str(o, "siteName"), str(o, "excerpt"),
                    str(o, "lang"), str(o, "dir"), str(o, "content"),
                    length instanceof Number ? (int) Math.min(Integer.MAX_VALUE, ((Number) length).longValue()) : 0);
            return a.content.trim().isEmpty() ? null : a;
        } catch (JSONException e) {
            return null;
        }
    }

    // only real strings: a page that slipped a number or an object in gets ""
    private static String str(JSONObject o, String key) {
        Object v = o.opt(key);
        return v instanceof String ? (String) v : "";
    }

    static int clampSize(int percent) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, percent));
    }

    static int larger(int percent) {
        return clampSize(clampSize(percent) + SIZE_STEP);
    }

    static int smaller(int percent) {
        return clampSize(clampSize(percent) - SIZE_STEP);
    }

    /**
     * The reader page as one HTML string, for loadDataWithBaseURL with the article's own address as base
     * (images that check the referring site then still load).
     *
     * @param text     Context.getString in the app, for the link back and the title of an untitled article
     * @param template res/raw/reader.html
     * @param css      res/raw/reader_style.css
     * @param pageUrl  the page the article came from; its host stands in when the article names no site
     * @param dark     dark colours instead of light
     * @param size     text size in percent, clamped to MIN_SIZE..MAX_SIZE
     * @param exitHref where "กลับไปหน้าเว็บ" goes, normally AppAction.url(AppAction.READER_EXIT, token, pageUrl)
     * @param nonce    from Html.newNonce(), new for every page
     */
    static String build(IntFunction<String> text, String template, String css, Article a, String pageUrl, boolean dark,
                        int size, String exitHref, String nonce) {
        if (css.toLowerCase(Locale.ROOT).contains("</style"))
            throw new IllegalArgumentException("reader_style.css would end its style element");
        Map<String, String> v = new HashMap<>();
        v.put("nonce", Html.checkNonce(nonce));
        v.put("css", css);
        v.put("scale", String.format(Locale.ROOT, "%.2f", clampSize(size) / 100.0));
        v.put("theme", dark ? "dark" : "light");
        v.put("lang", a.lang.isEmpty() ? "th" : a.lang);
        v.put("title", Html.escape(a.title.isEmpty() ? text.apply(R.string.reader_untitled) : a.title));
        String site = a.siteName.isEmpty() ? host(pageUrl) : a.siteName;
        v.put("site", Html.escape(site));
        v.put("byline", a.byline.isEmpty() || a.byline.equals(site) ? ""
                : "<p class=\"byline\" dir=\"auto\">" + Html.escape(a.byline) + "</p>");
        v.put("exit", Html.escape(exitHref));
        v.put("exitLabel", Html.escape(text.apply(R.string.reader_exit)));
        v.put("contentAttrs", (a.lang.isEmpty() ? "" : " lang=\"" + a.lang + "\"")
                + (a.dir.isEmpty() ? "" : " dir=\"" + a.dir + "\""));
        v.put("content", a.content);
        return Html.fill(template, v);
    }

    /** The host part of an address, "" when there is none. Plain Java, so it also works in unit tests. */
    static String host(String url) {
        if (url == null) return "";
        Matcher m = HOST.matcher(url);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : "";
    }
}
