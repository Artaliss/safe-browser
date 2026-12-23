package com.safebrowser;

import static com.safebrowser.AppStrings.TEXT;
import static org.junit.Assert.*;

import android.net.http.SslError;
import android.webkit.WebViewClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.Test;

public class ErrorPageTest {
    private static final String NONCE = "abcdefghijklmnop0123456789", TOKEN = "TOKEN_123";
    private static final String TEMPLATE = RawFiles.read("error_page.html");

    private static List<String> actions(ErrorPage.Spec s) {
        List<String> list = new ArrayList<>();
        for (ErrorPage.Button b : s.buttons) list.add(b.action);
        return list;
    }

    private static String html(ErrorPage.Spec s) {
        return ErrorPage.build(TEMPLATE, s, TOKEN, false, NONCE);
    }

    @Test public void classifiesLoadErrors() {
        assertEquals(ErrorPage.Kind.DNS, ErrorPage.classify(WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_NAME_NOT_RESOLVED", true));
        assertEquals(ErrorPage.Kind.OFFLINE, ErrorPage.classify(WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_NAME_NOT_RESOLVED", false));
        assertEquals(ErrorPage.Kind.OFFLINE, ErrorPage.classify(WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_INTERNET_DISCONNECTED", true));
        assertEquals(ErrorPage.Kind.TIMEOUT, ErrorPage.classify(WebViewClient.ERROR_TIMEOUT, "net::ERR_CONNECTION_TIMED_OUT", true));
        assertEquals(ErrorPage.Kind.TIMEOUT, ErrorPage.classify(WebViewClient.ERROR_TIMEOUT, null, true));
        assertEquals(ErrorPage.Kind.OFFLINE, ErrorPage.classify(WebViewClient.ERROR_TIMEOUT, "net::ERR_TIMED_OUT", false));
        assertEquals(ErrorPage.Kind.REFUSED, ErrorPage.classify(WebViewClient.ERROR_CONNECT, "net::ERR_CONNECTION_REFUSED", true));
        assertEquals(ErrorPage.Kind.REFUSED, ErrorPage.classify(WebViewClient.ERROR_UNKNOWN, "net::ERR_ADDRESS_UNREACHABLE", true));
        assertEquals(ErrorPage.Kind.CLEARTEXT, ErrorPage.classify(WebViewClient.ERROR_UNKNOWN, "net::ERR_CLEARTEXT_NOT_PERMITTED", true));
        assertEquals(ErrorPage.Kind.CLEARTEXT, ErrorPage.classify(WebViewClient.ERROR_UNKNOWN, "net::ERR_CLEARTEXT_NOT_PERMITTED", false));
        assertEquals(ErrorPage.Kind.SSL, ErrorPage.classify(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE, "net::ERR_SSL_PROTOCOL_ERROR", true));
        assertEquals(ErrorPage.Kind.SSL, ErrorPage.classify(WebViewClient.ERROR_UNKNOWN, "net::ERR_CERT_DATE_INVALID", true));
        assertEquals(ErrorPage.Kind.SSL, ErrorPage.classify(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE, "", false));
        assertEquals(ErrorPage.Kind.REDIRECT_LOOP, ErrorPage.classify(WebViewClient.ERROR_REDIRECT_LOOP, "net::ERR_TOO_MANY_REDIRECTS", true));
        assertEquals(ErrorPage.Kind.UNSAFE, ErrorPage.classify(WebViewClient.ERROR_UNSAFE_RESOURCE, "", true));
        assertEquals(ErrorPage.Kind.BAD_URL, ErrorPage.classify(WebViewClient.ERROR_BAD_URL, "net::ERR_INVALID_URL", true));
        assertEquals(ErrorPage.Kind.BAD_URL, ErrorPage.classify(WebViewClient.ERROR_UNSUPPORTED_SCHEME, "net::ERR_UNKNOWN_URL_SCHEME", true));
        assertEquals(ErrorPage.Kind.GENERIC, ErrorPage.classify(WebViewClient.ERROR_IO, "net::ERR_CONNECTION_RESET", true));
        assertEquals(ErrorPage.Kind.GENERIC, ErrorPage.classify(WebViewClient.ERROR_UNKNOWN, null, true));
        assertEquals(ErrorPage.Kind.OFFLINE, ErrorPage.classify(WebViewClient.ERROR_IO, "net::ERR_NETWORK_CHANGED", false));
    }

    @Test public void abortedLoadsNeedNoPage() {
        assertTrue(ErrorPage.ignorable("net::ERR_ABORTED"));
        assertFalse(ErrorPage.ignorable("net::ERR_NAME_NOT_RESOLVED"));
        assertFalse(ErrorPage.ignorable(null));
    }

    @Test public void offlineOffersCacheAndRetry() {
        ErrorPage.Spec s = ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_INTERNET_DISCONNECTED", false, "https://a.example/x");
        assertEquals(ErrorPage.Kind.OFFLINE, s.kind);
        assertEquals("ไม่ได้ต่ออินเทอร์เน็ต", s.title);
        assertEquals(List.of(AppAction.CACHE, AppAction.RETRY), actions(s));
        String page = html(s);
        assertTrue(page.contains(">เปิดจากแคช</a>"));
        assertTrue(page.contains(">ลองใหม่</a>"));
        assertTrue(page.contains("href=\"safebrowser://cache?token=TOKEN_123&amp;url=https%3A%2F%2Fa.example%2Fx\""));
    }

    @Test public void dnsTimeoutAndRefusedNameTheHost() {
        ErrorPage.Spec dns = ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_NAME_NOT_RESOLVED", true, "https://typo.example/a");
        assertEquals("หาเว็บนี้ไม่เจอ", dns.title);
        assertEquals("ไม่พบ typo.example ชื่อเว็บอาจพิมพ์ผิด หรือเว็บปิดไปแล้ว", dns.message);
        assertEquals(List.of(AppAction.RETRY), actions(dns));
        ErrorPage.Spec timeout = ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_TIMEOUT, "net::ERR_TIMED_OUT", true, "https://slow.example/");
        assertTrue(timeout.message.startsWith("รอ slow.example นานแล้ว"));
        assertEquals(List.of(AppAction.RETRY, AppAction.CACHE), actions(timeout));
        ErrorPage.Spec refused = ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_CONNECT, "net::ERR_CONNECTION_REFUSED", true, "https://down.example/");
        assertEquals("เชื่อมต่อเว็บไม่ได้", refused.title);
        assertTrue(refused.message.startsWith("down.example ไม่รับการเชื่อมต่อ"));
        // without a host the message says "เว็บนี้" instead
        ErrorPage.Spec noHost = ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_NAME_NOT_RESOLVED", true, "about:blank");
        assertEquals("ไม่พบเว็บนี้ ชื่อเว็บอาจพิมพ์ผิด หรือเว็บปิดไปแล้ว", noHost.message);
    }

    @Test public void certificateProblemsNeverOfferToProceed() {
        int[] errors = {SslError.SSL_NOTYETVALID, SslError.SSL_EXPIRED, SslError.SSL_IDMISMATCH, SslError.SSL_UNTRUSTED,
                SslError.SSL_DATE_INVALID, SslError.SSL_INVALID, 99, -1};
        for (int e : errors) {
            ErrorPage.Spec s = ErrorPage.forSsl(TEXT, e, "https://bank.example/login");
            assertEquals(ErrorPage.Kind.SSL, s.kind);
            assertEquals("การเชื่อมต่อไม่ปลอดภัย", s.title);
            assertEquals("back comes first", AppAction.BACK, s.buttons.get(0).action);
            for (ErrorPage.Button b : s.buttons)
                assertTrue(b.action, b.action.equals(AppAction.BACK) || b.action.equals(AppAction.RETRY));
            assertTrue(s.message, s.message.contains("bank.example"));
            assertTrue(s.message, s.message.contains("ยืนยันไม่ได้ว่าเป็นเว็บตัวจริง"));
            String page = html(s);
            for (String word : new String[]{"ดำเนินการต่อ", "เปิดต่อ", "เข้าต่อ", "ไม่ปลอดภัยก็เปิด", "proceed"})
                assertFalse(word, page.contains(word));
        }
        assertTrue(ErrorPage.forSsl(TEXT, SslError.SSL_EXPIRED, "https://a.example/").message.contains("หมดอายุ"));
        assertTrue(ErrorPage.forSsl(TEXT, SslError.SSL_DATE_INVALID, "https://a.example/").message.contains("วันเวลาในเครื่อง"));
        assertTrue(ErrorPage.forSsl(TEXT, SslError.SSL_IDMISMATCH, "https://a.example/").message.contains("Wi-Fi"));
        ErrorPage.Spec handshake = ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE, "net::ERR_SSL_PROTOCOL_ERROR", true, "https://a.example/");
        assertEquals(List.of(AppAction.BACK, AppAction.RETRY), actions(handshake));
    }

    @Test public void cleartextOffersHttps() {
        ErrorPage.Spec s = ErrorPage.cleartext(TEXT, "http://old.example/page?q=1");
        assertEquals(ErrorPage.Kind.CLEARTEXT, s.kind);
        assertEquals(List.of(AppAction.HTTPS, AppAction.BACK), actions(s));
        String page = html(s);
        assertTrue(page.contains("href=\"safebrowser://https?token=TOKEN_123&amp;url=https%3A%2F%2Fold.example%2Fpage%3Fq%3D1\""));
        assertTrue(page.contains(">เปิดแบบ https</a>"));
        // the same page from onReceivedError
        assertEquals(ErrorPage.Kind.CLEARTEXT,
                ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_UNKNOWN, "net::ERR_CLEARTEXT_NOT_PERMITTED", true, "http://old.example/").kind);
        assertEquals("https://A.example/", ErrorPage.httpsOf("HTTP://A.example/"));
        assertNull(ErrorPage.httpsOf("https://a.example/"));
        assertNull(ErrorPage.httpsOf(null));
    }

    @Test public void blockedPageOffersUnblock() {
        ErrorPage.Spec s = ErrorPage.blocked(TEXT, "https://www.ads.example/x", "ads.example");
        assertEquals("คุณบล็อกเว็บนี้ไว้", s.title);
        assertTrue(s.message.startsWith("ads.example อยู่ในรายการเว็บที่คุณบล็อกไว้"));
        assertEquals(List.of(AppAction.BACK, AppAction.UNBLOCK), actions(s));
        assertTrue(html(s).contains(">เลิกบล็อกเว็บนี้</a>"));
        assertTrue(ErrorPage.blocked(TEXT, "https://www.ads.example/x", null).message.startsWith("www.ads.example "));
    }

    @Test public void heldTabSaysItCrashesOften() {
        ErrorPage.Spec s = ErrorPage.held(TEXT, "https://heavy.example/");
        assertEquals(ErrorPage.Kind.HELD, s.kind);
        assertEquals("หน้านี้ค้างบ่อย", s.title);
        assertEquals(List.of(AppAction.RETRY, AppAction.CLOSE), actions(s));
        assertFalse(html(s).contains("ค้างจนปิดไป"));
    }

    @Test public void everyPageIsComplete() {
        List<ErrorPage.Spec> all = new ArrayList<>();
        int[] codes = {WebViewClient.ERROR_UNKNOWN, WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_UNSUPPORTED_AUTH_SCHEME,
                WebViewClient.ERROR_AUTHENTICATION, WebViewClient.ERROR_PROXY_AUTHENTICATION, WebViewClient.ERROR_CONNECT,
                WebViewClient.ERROR_IO, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_REDIRECT_LOOP,
                WebViewClient.ERROR_UNSUPPORTED_SCHEME, WebViewClient.ERROR_FAILED_SSL_HANDSHAKE, WebViewClient.ERROR_BAD_URL,
                WebViewClient.ERROR_FILE, WebViewClient.ERROR_FILE_NOT_FOUND, WebViewClient.ERROR_TOO_MANY_REQUESTS,
                WebViewClient.ERROR_UNSAFE_RESOURCE};
        for (int c : codes) {
            all.add(ErrorPage.forLoadError(TEXT, c, "", true, "https://a.example/"));
            all.add(ErrorPage.forLoadError(TEXT, c, "", false, "https://a.example/"));
        }
        all.add(ErrorPage.cleartext(TEXT, "http://a.example/"));
        all.add(ErrorPage.blocked(TEXT, "https://a.example/", "a.example"));
        all.add(ErrorPage.held(TEXT, "https://a.example/"));
        java.util.Set<ErrorPage.Kind> seen = java.util.EnumSet.noneOf(ErrorPage.Kind.class);
        for (ErrorPage.Spec s : all) {
            seen.add(s.kind);
            assertFalse(s.kind.toString(), s.title.isEmpty());
            assertFalse(s.kind.toString(), s.message.isEmpty());
            assertFalse(s.kind.toString(), s.buttons.isEmpty());
            assertFalse(s.kind + ": " + s.message, s.message.contains("@") || s.message.contains("  "));
            for (ErrorPage.Button b : s.buttons) assertTrue(AppAction.NAMES.contains(b.action));
            String page = html(s);
            assertFalse(page.contains("{{"));
            assertFalse(page.toLowerCase(Locale.ROOT).contains("<script"));
            assertTrue(page.contains("<title>" + s.title + "</title>"));
            assertTrue(page.contains("content=\"default-src 'none'; style-src 'nonce-" + NONCE + "'"));
            assertTrue(page.contains(" primary\""));
        }
        assertEquals(java.util.EnumSet.allOf(ErrorPage.Kind.class), seen);
    }

    @Test public void addressOnThePageIsEscaped() {
        String url = "https://evil.example/\"><script>alert(1)</script><img src=x onerror=alert(2)>&x='1'";
        String page = html(ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_IO, "net::ERR_FAILED", true, url));
        assertFalse(page.toLowerCase(Locale.ROOT).contains("<script"));
        assertFalse(page.contains("<img"));
        assertTrue(page.contains("<p class=\"url\" dir=\"ltr\">https://evil.example/&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;"
                + "&lt;img src=x onerror=alert(2)&gt;&amp;x=&#39;1&#39;</p>"));
        // in the buttons it is %-encoded, so it cannot end the href either
        assertTrue(page.contains("url=https%3A%2F%2Fevil.example%2F%22%3E%3Cscript%3Ealert%281%29%3C%2Fscript%3E"));
    }

    @Test public void hostAndDetailAreEscaped() {
        String page = html(ErrorPage.forLoadError(TEXT, WebViewClient.ERROR_HOST_LOOKUP, "net::ERR_<b>X</b>", true, "https://<b>bold</b>/"));
        assertFalse(page.contains("<b>"));
        assertTrue(page.contains("&lt;b&gt;bold&lt;"));
        assertTrue(page.contains("<p class=\"detail\" dir=\"ltr\">net::ERR_&lt;b&gt;X&lt;/b&gt;</p>"));
    }

    @Test public void longAddressIsCut() {
        StringBuilder u = new StringBuilder("https://a.example/");
        for (int i = 0; i < 1000; i++) u.append('x');
        String page = html(ErrorPage.held(TEXT, u.toString()));
        int start = page.indexOf("<p class=\"url\" dir=\"ltr\">"), end = page.indexOf("</p>", start);
        String shown = page.substring(start, end);
        assertTrue(shown.endsWith("…"));
        assertTrue(shown.length() < 400);
    }

    @Test public void notWebAddressesGetNoTarget() {
        String page = html(ErrorPage.held(TEXT, "data:text/html,<script>alert(1)</script>"));
        assertTrue(page.contains("href=\"safebrowser://retry?token=TOKEN_123\""));
        assertFalse(page.contains("url=data"));
    }

    @Test public void darkThemeAndNonce() {
        String page = ErrorPage.build(TEMPLATE, ErrorPage.held(TEXT, "https://a.example/"), TOKEN, true, NONCE);
        assertTrue(page.contains("<html lang=\"th\" class=\"dark\">"));
        assertTrue(page.contains("<style nonce=\"" + NONCE + "\">"));
        try {
            ErrorPage.build(TEMPLATE, ErrorPage.held(TEXT, "https://a.example/"), TOKEN, true, "x'; script-src *");
            fail();
        } catch (IllegalArgumentException expected) {
        }
    }
}
