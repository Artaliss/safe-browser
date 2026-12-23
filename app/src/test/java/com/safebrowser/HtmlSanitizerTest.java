package com.safebrowser;

import static org.junit.Assert.*;

import java.util.Locale;

import org.junit.Test;

public class HtmlSanitizerTest {
    private static String clean(String html) {
        return HtmlSanitizer.clean(html);
    }

    // nothing in the output may run: no script or style element, no handler, no javascript: or similar
    private static void assertInert(String out) {
        String low = out.toLowerCase(Locale.ROOT);
        assertFalse(out, low.contains("<script"));
        assertFalse(out, low.contains("<style"));
        assertFalse(out, low.contains("<iframe"));
        assertFalse(out, low.contains("<object"));
        assertFalse(out, low.contains("<embed"));
        assertFalse(out, low.contains("<svg"));
        assertFalse(out, low.contains("<base"));
        assertFalse(out, low.contains("<meta"));
        assertFalse(out, low.contains("<link"));
        assertFalse(out, low.contains("<form"));
        assertFalse(out, low.matches("(?s).*<[^>]*\\son[a-z]+\\s*=.*"));
        assertFalse(out, low.contains("javascript:"));
        assertFalse(out, low.contains("vbscript:"));
        assertFalse(out, low.contains("style="));
    }

    @Test public void keepsAnOrdinaryArticle() {
        String in = "<h2>หัวข้อ</h2><p>ข้อความ <em>เน้น</em> และ <a href=\"https://example.com/a?b=1&amp;c=2\">ลิงก์</a></p>"
                + "<figure><img src=\"https://img.example.com/a.jpg\" alt=\"รูป\" width=\"800\" height=\"600\">"
                + "<figcaption>คำบรรยาย</figcaption></figure><ul><li>หนึ่ง</li><li>สอง</li></ul>"
                + "<table><tbody><tr><td colspan=\"2\">ช่อง</td></tr></tbody></table><blockquote>คำพูด</blockquote>";
        String out = clean(in);
        assertEquals("<h2>หัวข้อ</h2><p>ข้อความ <em>เน้น</em> และ <a href=\"https://example.com/a?b=1&amp;c=2\">ลิงก์</a></p>"
                + "<figure><img src=\"https://img.example.com/a.jpg\" alt=\"รูป\" width=\"800\" height=\"600\" loading=\"lazy\" decoding=\"async\">"
                + "<figcaption>คำบรรยาย</figcaption></figure><ul><li>หนึ่ง</li><li>สอง</li></ul>"
                + "<table><tbody><tr><td colspan=\"2\">ช่อง</td></tr></tbody></table><blockquote>คำพูด</blockquote>", out);
    }

    @Test public void dropsScriptsWithTheirContent() {
        assertEquals("<p>a</p><p>b</p>", clean("<p>a</p><script>alert(1)</script><p>b</p>"));
        assertEquals("<p>a</p><p>b</p>", clean("<p>a</p><ScRiPt type=\"module\">alert('</p>')</sCrIpT ><p>b</p>"));
        assertEquals("<p>a</p>", clean("<p>a</p><script>never closed <p>b</p>"));
        assertEquals("x", clean("x<script/>alert(1)</script>"));
        assertEquals("ab", clean("a<style>body{display:none}</style>b"));
        assertEquals("ab", clean("a<noscript><img src=x onerror=alert(1)></noscript>b"));
        assertEquals("ab", clean("a<iframe src=\"https://evil.example/\">fallback</iframe>b"));
        assertEquals("ab", clean("a<textarea></textarea><script>alert(1)</script></textarea>b"));
        assertEquals("a", clean("a<plaintext><script>alert(1)</script>"));
        assertEquals("ab", clean("a<title><script>alert(1)</script></title>b"));
    }

    @Test public void dropsInlineHandlers() {
        String out = clean("<img src=\"https://x.example/a.png\" onerror=\"alert(1)\" ONLOAD='alert(2)'>"
                + "<a href=\"https://x.example/\" onclick=alert(3) onmouseover = \"alert(4)\">x</a>"
                + "<p/onclick=alert(5)>y</p><img/src=\"https://x.example/b.png\"/onerror=alert(6)>"
                + "<div style=\"background:url(javascript:alert(7))\" class=\"evil\" id=\"content\">z</div>");
        assertInert(out);
        assertTrue(out, out.contains("<a href=\"https://x.example/\">x</a>"));
        assertTrue(out, out.contains("<p>y</p>"));
        assertTrue(out, out.contains("<img src=\"https://x.example/b.png\" loading=\"lazy\" decoding=\"async\">"));
        assertTrue(out, out.contains("<div>z</div>"));
    }

    @Test public void dropsJavascriptUrlsHoweverTheyAreSpelled() {
        String[] hrefs = {
                "javascript:alert(1)", " JaVaScRiPt:alert(1)", "\u0001javascript:alert(1)", "java\tscript:alert(1)",
                "java\nscript:alert(1)", "java&#x09;script:alert(1)", "java&#10;script:alert(1)", "&#106;avascript:alert(1)",
                "&#x6A;avascript:alert(1)", "&#0000106avascript:alert(1)", "javascript&colon;alert(1)", "jav&Tab;ascript:alert(1)",
                "vbscript:msgbox(1)", "data:text/html,<script>alert(1)</script>", "DATA:text/html;base64,PHNjcmlwdD4=",
                "file:///etc/hosts", "intent://x#Intent;end", "safebrowser://unblock?url=https://ads.example/",
                "java\u0000script:alert(1)"};
        for (String h : hrefs) {
            String out = clean("<a href=\"" + h.replace("\"", "&quot;") + "\">x</a>");
            assertInert(out);
            assertEquals(h, "<a>x</a>", out);
            out = clean("<img src=\"" + h + "\">");
            assertEquals(h, "<img loading=\"lazy\" decoding=\"async\">", out);
        }
        // unquoted and single-quoted values get the same check
        assertEquals("<a>x</a>", clean("<a href=javascript:alert(1)>x</a>"));
        assertEquals("<a>x</a>", clean("<a href='javascript:alert(1)'>x</a>"));
        assertEquals("<blockquote>q</blockquote>", clean("<blockquote cite=\"javascript:alert(1)\">q</blockquote>"));
    }

    @Test public void keepsWebAndRelativeUrls() {
        assertEquals("<a href=\"https://a.example/x\">x</a>", clean("<a href=\" https://a.example/x \">x</a>"));
        assertEquals("<a href=\"HTTP://a.example/\">x</a>", clean("<a href=\"HTTP://a.example/\">x</a>"));
        assertEquals("<a href=\"/path/to:thing\">x</a>", clean("<a href=\"/path/to:thing\">x</a>"));
        assertEquals("<a href=\"#note-1\">x</a>", clean("<a href=\"#note-1\">x</a>"));
        assertEquals("<a href=\"//cdn.example/a\">x</a>", clean("<a href=\"//cdn.example/a\">x</a>"));
        assertEquals("<a href=\"?q=a:b\">x</a>", clean("<a href=\"?q=a:b\">x</a>"));
    }

    @Test public void dataUrlsOnlyForRealImages() {
        assertEquals("<img src=\"data:image/png;base64,iVBORw0KGgo=\" loading=\"lazy\" decoding=\"async\">",
                clean("<img src=\"data:image/png;base64,iVBORw0KGgo=\">"));
        assertEquals("<img loading=\"lazy\" decoding=\"async\">", clean("<img src=\"data:image/svg+xml,<svg onload=alert(1)>\">"));
        assertEquals("<a>x</a>", clean("<a href=\"data:image/png;base64,iVBORw0KGgo=\">x</a>"));
    }

    @Test public void srcsetKeepsOnlyGoodCandidates() {
        assertEquals("<img srcset=\"https://a.example/1.jpg 1x, https://a.example/2.jpg 2x\" loading=\"lazy\" decoding=\"async\">",
                clean("<img srcset=\"https://a.example/1.jpg 1x, javascript:alert(1) 3x, https://a.example/2.jpg 2x\">"));
        // commas inside an address belong to it
        assertEquals("<img srcset=\"https://res.example/w_100,h_100/a.jpg 100w\" loading=\"lazy\" decoding=\"async\">",
                clean("<img srcset=\"https://res.example/w_100,h_100/a.jpg 100w\">"));
        assertEquals("<picture><source srcset=\"https://a.example/a.webp\" type=\"image/webp\"></picture>",
                clean("<picture><source srcset=\"https://a.example/a.webp\" type=\"image/webp\" onerror=\"x()\"></picture>"));
        assertEquals("<img loading=\"lazy\" decoding=\"async\">", clean("<img srcset=\"javascript:alert(1) 1x\">"));
    }

    @Test public void dropsUnknownTagsButKeepsTheirText() {
        assertEquals("text", clean("<custom-el data-x=\"1\">text</custom-el>"));
        assertEquals("<p>ab</p>", clean("<p>a<svg><a xlink:href=\"javascript:alert(1)\">b</a></svg></p>").replace("<a>", "").replace("</a>", ""));
        assertInert(clean("<svg><script>alert(1)</script><animate onbegin=alert(1)></svg>"));
        assertInert(clean("<math><mtext><table><mglyph><style><img src=x onerror=alert(1)>"));
        assertEquals("go", clean("<form action=\"https://evil.example/\"><button formaction=\"javascript:x\">go</button></form>"));
        assertEquals("", clean("<base href=\"https://evil.example/\"><meta http-equiv=\"refresh\" content=\"0;url=https://evil.example/\"><link rel=stylesheet href=x>"));
    }

    @Test public void dropsCommentsAndOtherMarkup() {
        assertEquals("ab", clean("a<!-- hidden -->b"));
        assertInert(clean("<!--> <img src=x onerror=alert(1)> -->"));
        assertEquals("ab", clean("a<!DOCTYPE html>b"));
        assertEquals("ab", clean("a<?xml version=\"1.0\"?>b"));
        assertEquals("ab", clean("a</ >b"));
        assertEquals("a", clean("a<!-- never closed <script>alert(1)</script>"));
    }

    @Test public void escapesStrayBracketsAndAttributeValues() {
        assertEquals("1 &lt; 2 &gt; 0", clean("1 < 2 > 0"));
        assertEquals("a&lt;", clean("a<"));
        assertEquals("<abbr title=\"a&quot;b&lt;c&gt;&#39;d\">x</abbr>", clean("<abbr title='a\"b<c>&#39;d'>x</abbr>"));
        // an entity the cleaner does not know stays as written, escaped, so it cannot become anything else
        assertEquals("<abbr title=\"&amp;bogus;\">x</abbr>", clean("<abbr title=\"&bogus;\">x</abbr>"));
        // a tag cut off by the end of the input goes, like in a browser
        assertEquals("a", clean("a<img src=\"https://x.example/a.png\" onerror=\"alert(1)"));
    }

    @Test public void contentCannotLeaveItsBox() {
        // end tags close only what the cleaner opened; the rest is closed at the end
        assertEquals("<p><em>x</em></p>", clean("<p><em>x"));
        assertEquals("<div>x</div>y", clean("<div>x</div></div></article></main></body>y"));
        assertEquals("<div><span>x</span></div>", clean("<div><span>x</div>"));
        // the reader page's own frame tags are not allowed in the article at all
        String out = clean("<header><a href=\"https://phish.example/\">กลับไปหน้าเว็บ</a></header><main><article>x</article></main><nav>n</nav><footer>f</footer>");
        assertFalse(out, out.contains("<header") || out.contains("<main") || out.contains("<article") || out.contains("<nav") || out.contains("<footer"));
    }

    @Test public void limitsNestingDepth() {
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < 5000; i++) in.append("<div>");
        in.append("deep");
        String out = clean(in.toString());
        assertTrue(out.contains("deep"));
        assertTrue(out.split("<div>", -1).length - 1 <= 100);
        assertEquals(out.split("<div>", -1).length, out.split("</div>", -1).length);
    }

    @Test public void checksOtherAttributeValues() {
        assertEquals("<p dir=\"rtl\" lang=\"ar\">x</p>", clean("<p dir=\"RTL\" lang=\"ar\">x</p>"));
        assertEquals("<p>x</p>", clean("<p dir=\"x\" lang=\"en&quot; onload=&quot;alert(1)\">x</p>"));
        assertEquals("<td>x</td>", clean("<td colspan=\"2;x\" rowspan=\"999999\">x</td>"));
        assertEquals("<ol start=\"3\" type=\"a\"><li value=\"5\">x</li></ol>", clean("<ol start=\" 3 \" type=\"a\"><li value=\"5\">x</li></ol>"));
        assertEquals("<a href=\"https://x.example/\">x</a>", clean("<a href=\"https://x.example/\" target=\"_blank\" rel=\"opener\" ping=\"https://track.example/\">x</a>"));
        assertEquals("<img width=\"10\" loading=\"lazy\" decoding=\"async\">", clean("<img width=\"10\" height=\"10px\">"));
    }

    @Test public void handlesEmptyAndOddInput() {
        assertEquals("", clean(null));
        assertEquals("", clean(""));
        assertEquals("ab", clean("a\u0000b"));
        assertEquals("<p>ไทย 😀</p>", clean("<p>ไทย 😀</p>"));
        assertEquals("<p>&amp; &nbsp; &lt;b&gt;</p>", clean("<p>&amp; &nbsp; &lt;b&gt;</p>"));
    }

    @Test public void decodesCharacterReferences() {
        assertEquals("j", HtmlSanitizer.decode("&#106;"));
        assertEquals("j", HtmlSanitizer.decode("&#x6a;"));
        assertEquals("j", HtmlSanitizer.decode("&#x6A"));
        assertEquals("\uFFFD", HtmlSanitizer.decode("&#0;"));
        assertEquals("\uFFFD", HtmlSanitizer.decode("&#x110000;"));
        assertEquals("\uFFFD", HtmlSanitizer.decode("&#99999999999999999999;"));
        assertEquals("&#", HtmlSanitizer.decode("&#"));
        assertEquals("&#x;", HtmlSanitizer.decode("&#x;"));
        assertEquals("a&b", HtmlSanitizer.decode("a&amp;b"));
        assertEquals(":", HtmlSanitizer.decode("&colon;"));
        assertEquals("&copy;", HtmlSanitizer.decode("&copy;"));
    }
}
