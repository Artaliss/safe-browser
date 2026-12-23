package com.safebrowser;

import static org.junit.Assert.*;

import com.safebrowser.AppLinks.Kind;

import org.junit.Test;

public class AppLinksTest {
    @Test public void kinds() {
        assertEquals(Kind.CALL, AppLinks.kind("tel:+66812345678"));
        assertEquals(Kind.CALL, AppLinks.kind("TEL:123"));
        assertEquals(Kind.EMAIL, AppLinks.kind("mailto:a@b.com"));
        assertEquals(Kind.SMS, AppLinks.kind("sms:123"));
        assertEquals(Kind.SMS, AppLinks.kind("smsto:123"));
        assertEquals(Kind.MAP, AppLinks.kind("geo:13.7,100.5"));
        assertEquals(Kind.STORE, AppLinks.kind("market://details?id=a.b"));
        assertEquals(Kind.INTENT, AppLinks.kind("intent://x#Intent;scheme=y;end"));
        assertEquals(Kind.APP, AppLinks.kind("line://msg/text/hi"));
        assertEquals(Kind.APP, AppLinks.kind("zoommtg://zoom.us/join"));
    }

    @Test public void schemesThatNeverLeaveTheApp() {
        for (String url : new String[]{"javascript:alert(1)", "data:text/html,hi", "blob:https://a.com/x", "file:///sdcard/a",
                "content://media/1", "about:blank", "chrome://settings", "view-source:https://a.com", "https://a.com",
                "safebrowser://action", "", "no scheme", ":x", "1abc:x", null})
            assertEquals(String.valueOf(url), Kind.REFUSE, AppLinks.kind(url));
    }

    @Test public void onlyATapMayAsk() {
        assertTrue(AppLinks.mayAsk(true, true));
        assertFalse(AppLinks.mayAsk(false, true)); // a script, with no gesture
        assertFalse(AppLinks.mayAsk(true, false)); // a gesture WebView carried over, with no tap in the tab lately
        assertFalse(AppLinks.mayAsk(false, false));
    }

    @Test public void targets() {
        assertEquals("+66812345678", AppLinks.target("tel:+66812345678"));
        assertEquals("081 234 5678", AppLinks.target("tel:081%20234%205678"));
        assertEquals("a@b.com", AppLinks.target("mailto:a@b.com?subject=hi"));
        assertEquals("0812345678", AppLinks.target("sms:0812345678?body=hello"));
        assertEquals("0812345678", AppLinks.target("smsto://0812345678"));
        assertEquals("Siam Paragon", AppLinks.target("geo:0,0?q=Siam+Paragon"));
        assertEquals("สยาม", AppLinks.target("geo:0,0?q=%E0%B8%AA%E0%B8%A2%E0%B8%B2%E0%B8%A1"));
        assertEquals("13.74,100.53", AppLinks.target("geo:13.74,100.53"));
        assertEquals("", AppLinks.target("geo:0,0"));
        assertEquals("", AppLinks.target("intent://x#Intent;end"));
        assertEquals("", AppLinks.target("line://msg"));
    }

    @Test public void targetsCantTurnTextAround() {
        // %E2%80%AE is U+202E, which would show "gpj.exe" backwards
        assertEquals("123exe.jpg", AppLinks.target("tel:123%E2%80%AEexe.jpg"));
        assertEquals("ab", AppLinks.target("mailto:a%0Ab"));
    }

    @Test public void longTargetsAreCut() {
        StringBuilder b = new StringBuilder("tel:");
        for (int i = 0; i < 300; i++) b.append('1');
        assertEquals(100, AppLinks.target(b.toString()).length());
    }

    @Test public void fallbacksAreWebPagesOnly() {
        assertEquals("https://a.com/x", AppLinks.webFallback("https://a.com/x"));
        assertEquals("http://a.com", AppLinks.webFallback("http://a.com"));
        assertEquals("HTTPS://a.com", AppLinks.webFallback("HTTPS://a.com"));
        assertNull(AppLinks.webFallback(null));
        assertNull(AppLinks.webFallback("javascript:alert(1)"));
        assertNull(AppLinks.webFallback("intent://x#Intent;end"));
        assertNull(AppLinks.webFallback("https://"));
        assertNull(AppLinks.webFallback("https:///path"));
        assertNull(AppLinks.webFallback("https:a.com"));
    }

    @Test public void decodeKeepsPlus() {
        assertEquals("+1 2", AppLinks.decode("+1%202"));
        assertEquals("%zz", AppLinks.decode("%zz"));
        assertEquals("%4", AppLinks.decode("%4"));
    }
}
