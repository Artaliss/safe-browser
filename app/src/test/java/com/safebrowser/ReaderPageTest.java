package com.safebrowser;

import static com.safebrowser.AppStrings.TEXT;
import static org.junit.Assert.*;

import java.util.Locale;
import java.util.Map;

import org.json.JSONObject;
import org.junit.Test;

public class ReaderPageTest {
    private static final String NONCE = "abcdefghijklmnop0123456789";
    private static final String TEMPLATE = RawFiles.read("reader.html"), CSS = RawFiles.read("reader_style.css");
    private static final String EXIT = AppAction.url(AppAction.READER_EXIT, "tok", "https://news.example.co.th/a?x=1&y=2");

    private static ReaderPage.Article article(String title, String byline, String site, String content) {
        return new ReaderPage.Article(title, byline, site, "", "", "", content, 1234);
    }

    private static String page(ReaderPage.Article a) {
        return ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://news.example.co.th/a", false, 100, EXIT, NONCE);
    }

    // the built page may hold exactly the markup the template has: its two style blocks and no script
    private static void assertSafe(String html) {
        String low = html.toLowerCase(Locale.ROOT);
        assertFalse(low.contains("<script"));
        assertFalse(low.matches("(?s).*<[^>]*\\son[a-z]+\\s*=.*")); // a handler inside a tag, not in escaped text
        assertFalse(low.contains("javascript:"));
        assertEquals(2, low.split("<style", -1).length - 1);
        assertEquals(1, low.split("<title>", -1).length - 1);
        assertEquals(1, low.split("<article>", -1).length - 1);
        assertEquals(1, low.split("</article>", -1).length - 1);
    }

    @Test public void parsesWhatTheScriptReturns() throws Exception {
        JSONObject o = new JSONObject();
        o.put("title", "  ข่าว\n\tวันนี้  ");
        o.put("byline", "โดย ผู้สื่อข่าว");
        o.put("siteName", "ข่าวสด");
        o.put("excerpt", "ย่อ");
        o.put("lang", "th");
        o.put("dir", "LTR");
        o.put("content", "<p>เนื้อหา</p><script>alert(1)</script>");
        o.put("length", 42);
        ReaderPage.Article a = ReaderPage.parse(o.toString());
        assertNotNull(a);
        assertEquals("ข่าว วันนี้", a.title);
        assertEquals("โดย ผู้สื่อข่าว", a.byline);
        assertEquals("ข่าวสด", a.siteName);
        assertEquals("th", a.lang);
        assertEquals("ltr", a.dir);
        assertEquals("<p>เนื้อหา</p>", a.content);
        assertEquals(42, a.length);
    }

    @Test public void noArticleMeansNull() {
        assertNull(ReaderPage.parse(null));
        assertNull(ReaderPage.parse("null"));
        assertNull(ReaderPage.parse("false"));
        assertNull(ReaderPage.parse("\"{\\\"content\\\":\\\"<p>x</p>\\\"}\""));
        assertNull(ReaderPage.parse("{not json"));
        assertNull(ReaderPage.parse("{}"));
        assertNull(ReaderPage.parse("{\"content\":\"\"}"));
        assertNull(ReaderPage.parse("{\"content\":\"<script>alert(1)</script><style>x</style>\"}"));
        assertNull(ReaderPage.parse("{\"content\":{\"html\":\"<p>x</p>\"}}"));
    }

    @Test public void fieldsOfTheWrongTypeAreIgnored() {
        ReaderPage.Article a = ReaderPage.parse("{\"title\":{\"x\":1},\"byline\":null,\"siteName\":7,\"lang\":\"en\\\" onload=\\\"x\","
                + "\"dir\":\"sideways\",\"length\":\"many\",\"content\":\"<p>x</p>\"}");
        assertNotNull(a);
        assertEquals("", a.title);
        assertEquals("", a.byline);
        assertEquals("", a.siteName);
        assertEquals("", a.lang);
        assertEquals("", a.dir);
        assertEquals(0, a.length);
    }

    @Test public void hostileTitleIsEscaped() {
        String title = "</title><script>alert(1)</script><img src=x onerror=alert(2)>\"'&";
        String html = page(article(title, "", "", "<p>เนื้อหา</p>"));
        assertSafe(html);
        String escaped = "&lt;/title&gt;&lt;script&gt;alert(1)&lt;/script&gt;&lt;img src=x onerror=alert(2)&gt;&quot;&#39;&amp;";
        assertTrue(html.contains("<title>" + escaped + "</title>"));
        assertTrue(html.contains("<h1 dir=\"auto\">" + escaped + "</h1>"));
    }

    @Test public void hostileBylineAndSiteAreEscaped() {
        String html = page(article("t", "<b onclick=x>by</b>", "<a href=javascript:alert(1)>site</a>", "<p>x</p>"));
        assertFalse(html.toLowerCase(Locale.ROOT).contains("<b "));
        assertTrue(html.contains("&lt;b onclick=x&gt;by&lt;/b&gt;"));
        assertTrue(html.contains("&lt;a href=javascript:alert(1)&gt;site&lt;/a&gt;"));
    }

    @Test public void slotNamesInValuesStayAsTyped() {
        String html = page(article("{{content}} {{nonce}}", "{{exit}}", "", "<p>{{title}}</p>"));
        assertTrue(html.contains("<h1 dir=\"auto\">{{content}} {{nonce}}</h1>"));
        assertTrue(html.contains("<p>{{title}}</p>"));
        assertEquals(1, html.split("<p>\\{\\{title\\}\\}</p>", -1).length - 1);
    }

    @Test public void hostileContentIsCleaned() {
        String content = "<p onclick=\"alert(1)\">a</p><script>alert(2)</script><img src=\"javascript:alert(3)\">"
                + "<a href=\"javascript:alert(4)\">l</a></div></article></main><script>alert(5)</script>"
                + "<style>*{display:none}</style><iframe src=\"https://evil.example/\"></iframe>"
                + "<meta http-equiv=\"refresh\" content=\"0;url=https://evil.example/\"><base href=\"https://evil.example/\">";
        String html = page(article("t", "", "", content));
        assertSafe(html);
        assertFalse(html.contains("evil.example"));
        assertFalse(html.toLowerCase(Locale.ROOT).contains("<meta http-equiv=\"refresh\""));
        assertFalse(html.toLowerCase(Locale.ROOT).contains("<base"));
    }

    @Test public void pageHasAStrictPolicyAndItsNonce() {
        String html = page(article("t", "", "", "<p>x</p>"));
        assertTrue(html.contains("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'none'; style-src 'nonce-" + NONCE + "';"));
        assertEquals(2, html.split("<style nonce=\"" + NONCE + "\">", -1).length - 1);
        // the policy comes before anything it has to govern
        assertTrue(html.indexOf("Content-Security-Policy") < html.indexOf("<style"));
        assertTrue(html.contains("max-width: 100%")); // images stay inside the column
        assertFalse(html.contains("{{"));
    }

    @Test public void badNonceIsRefused() {
        for (String bad : new String[]{null, "", "short", "abcdefghijklmnop' 'unsafe-inline", "abcdefghijklmnop\"><script>"}) {
            try {
                ReaderPage.build(TEXT, TEMPLATE, CSS, article("t", "", "", "<p>x</p>"), "https://a.example/", false, 100, EXIT, bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test public void headerHasTitleSiteAndWayBack() {
        String html = page(article("หัวข่าว", "นักข่าว", "", "<p>x</p>"));
        assertTrue(html.contains("<span class=\"site\" dir=\"auto\">news.example.co.th</span>"));
        assertTrue(html.contains("<p class=\"byline\" dir=\"auto\">นักข่าว</p>"));
        assertTrue(html.contains("<a class=\"exit\" href=\"" + EXIT.replace("&", "&amp;") + "\">กลับไปหน้าเว็บ</a>"));
        html = page(article("หัวข่าว", "", "ไทยรัฐ", "<p>x</p>"));
        assertTrue(html.contains("<span class=\"site\" dir=\"auto\">ไทยรัฐ</span>"));
        assertFalse(html.contains("class=\"byline\""));
    }

    @Test public void themeAndSize() {
        ReaderPage.Article a = article("t", "", "", "<p>x</p>");
        String dark = ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://a.example/", true, 130, EXIT, NONCE);
        assertTrue(dark.contains("class=\"dark\""));
        assertTrue(dark.contains("--scale: 1.30;"));
        String light = ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://a.example/", false, 5, EXIT, NONCE);
        assertTrue(light.contains("class=\"light\""));
        assertTrue(light.contains("--scale: 0.70;"));
        assertTrue(ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://a.example/", false, 900, EXIT, NONCE).contains("--scale: 2.00;"));
        // Thai digits or a comma never end up in the CSS, whatever the phone's locale
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("th-TH-u-nu-thai"));
            assertTrue(ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://a.example/", false, 110, EXIT, NONCE).contains("--scale: 1.10;"));
            Locale.setDefault(Locale.GERMANY);
            assertTrue(ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://a.example/", false, 110, EXIT, NONCE).contains("--scale: 1.10;"));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test public void sizeSteps() {
        assertEquals(110, ReaderPage.larger(100));
        assertEquals(90, ReaderPage.smaller(100));
        assertEquals(ReaderPage.MAX_SIZE, ReaderPage.larger(ReaderPage.MAX_SIZE));
        assertEquals(ReaderPage.MIN_SIZE, ReaderPage.smaller(ReaderPage.MIN_SIZE));
        assertEquals(ReaderPage.MIN_SIZE, ReaderPage.clampSize(-5));
        assertEquals(ReaderPage.MAX_SIZE, ReaderPage.clampSize(Integer.MAX_VALUE));
    }

    @Test public void languageAndDirectionGoOnTheContent() {
        ReaderPage.Article a = new ReaderPage.Article("t", "", "", "", "en-US", "rtl", "<p>x</p>", 1);
        String html = ReaderPage.build(TEXT, TEMPLATE, CSS, a, "https://a.example/", false, 100, EXIT, NONCE);
        assertTrue(html.contains("<html lang=\"en-US\""));
        assertTrue(html.contains("<div class=\"content\" lang=\"en-US\" dir=\"rtl\">"));
        html = page(article("t", "", "", "<p>x</p>"));
        assertTrue(html.contains("<html lang=\"th\""));
        assertTrue(html.contains("<div class=\"content\">"));
    }

    @Test public void longTitleIsCut() {
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < 500; i++) t.append("ก");
        ReaderPage.Article a = article(t.toString(), "", "", "<p>x</p>");
        assertEquals(301, a.title.length());
        assertTrue(a.title.endsWith("…"));
    }

    @Test public void scriptGetsTheLibrariesAndTheFlag() {
        String readerable = RawFiles.read("readability_readerable.js"), readability = RawFiles.read("readability.js");
        String wrapper = RawFiles.read("reader_extract.js");
        String check = ReaderPage.script(readerable, readability, wrapper, true);
        String full = ReaderPage.script(readerable, readability, wrapper, false);
        assertTrue(check.contains("var checkOnly = true;"));
        assertTrue(full.contains("var checkOnly = false;"));
        for (String s : new String[]{check, full}) {
            assertTrue(s.contains("function Readability(doc, options)"));
            assertTrue(s.contains("function isProbablyReaderable(doc, options = {})"));
            assertTrue(s.contains("Licensed under the Apache License, Version 2.0"));
            assertFalse(s.contains("/*@LIBRARIES@*/"));
            assertFalse(s.contains("/*@CHECK_ONLY@*/"));
            // the libraries sit inside the wrapper's function, after its local `module`
            assertTrue(s.indexOf("var module;") < s.indexOf("function Readability("));
            assertTrue(s.trim().endsWith("})();"));
        }
    }

    @Test public void scriptNeedsBothMarkers() {
        for (String w : new String[]{"(function(){})();", "/*@LIBRARIES@*/", "/*@CHECK_ONLY@*/false",
                "/*@LIBRARIES@*/ /*@LIBRARIES@*/ /*@CHECK_ONLY@*/false"}) {
            try {
                ReaderPage.script("a", "b", w, true);
                fail(w);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test public void fillChecksSlots() {
        assertEquals("a1b2", Html.fill("a{{x}}b{{y}}", Map.of("x", "1", "y", "2")));
        assertEquals("{{y}}", Html.fill("{{x}}", Map.of("x", "{{y}}")));
        for (Map<String, String> bad : java.util.List.of(Map.<String, String>of(), Map.of("x", "1", "z", "3"))) {
            try {
                Html.fill("{{x}}", bad);
                fail(bad.toString());
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test public void hostOfAnAddress() {
        assertEquals("news.example.co.th", ReaderPage.host("https://news.example.co.th/a?b#c"));
        assertEquals("a.example", ReaderPage.host("HTTPS://User:Pass@A.Example:8443/x"));
        assertEquals("[::1]", ReaderPage.host("http://[::1]:8080/"));
        assertEquals("", ReaderPage.host("about:blank"));
        assertEquals("", ReaderPage.host(null));
    }
}
