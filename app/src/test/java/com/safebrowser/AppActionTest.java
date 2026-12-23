package com.safebrowser;

import static org.junit.Assert.*;

import org.junit.Test;

public class AppActionTest {
    @Test public void roundTrip() {
        String target = "https://ข่าว.example/หน้า แรก?a=1&b=2#ส่วน";
        String url = AppAction.url(AppAction.RETRY, "tok-EN_1", target);
        assertTrue(url, url.startsWith("safebrowser://retry?token=tok-EN_1&url=https%3A%2F%2F"));
        assertFalse(url, url.contains("#") || url.contains(" ") || url.contains("\""));
        AppAction a = AppAction.parse(url);
        assertNotNull(a);
        assertEquals(AppAction.RETRY, a.name);
        assertEquals("tok-EN_1", a.token);
        assertEquals(target, a.target);
        for (String name : AppAction.NAMES) assertEquals(name, AppAction.parse(AppAction.url(name, "t", "https://a.example/")).name);
    }

    @Test public void targetIsOptional() {
        assertEquals("safebrowser://back?token=t", AppAction.url(AppAction.BACK, "t", null));
        assertEquals("safebrowser://back?token=t", AppAction.url(AppAction.BACK, "t", "javascript:alert(1)"));
        AppAction a = AppAction.parse("safebrowser://back?token=t");
        assertEquals("", a.target);
        a = AppAction.parse("safebrowser://close");
        assertEquals(AppAction.CLOSE, a.name);
        assertEquals("", a.token);
        assertFalse(a.hasToken(""));
    }

    @Test public void parseIsForgivingAboutCaseAndSlash() {
        AppAction a = AppAction.parse("SafeBrowser://RETRY/?token=t&url=https%3A%2F%2Fa.example%2F#frag");
        assertNotNull(a);
        assertEquals(AppAction.RETRY, a.name);
        assertEquals("https://a.example/", a.target);
        assertNotNull(AppAction.parse("safebrowser://retry?token=t&other=1"));
    }

    @Test public void parseRefusesAnythingElse() {
        String[] bad = {null, "", "https://retry?token=t", "safebrowser:retry?token=t", "safebrowser://proceed?token=t",
                "safebrowser://retry?token=t&url=javascript%3Aalert(1)", "safebrowser://retry?token=t&url=file%3A%2F%2F%2Fsdcard",
                "safebrowser://retry?token=t&url=intent%3A%2F%2Fx", "safebrowser://retry?token=a&token=b",
                "safebrowser://retry?token=t&url=https%3A%2F%2Fa&url=https%3A%2F%2Fb", "safebrowser://retry?token=%zz",
                "xsafebrowser://retry?token=t", "safebrowser://retry" + "x".repeat(20000)};
        for (String u : bad) assertNull(u, AppAction.parse(u));
    }

    @Test public void tokenMustMatch() {
        AppAction a = AppAction.parse(AppAction.url(AppAction.UNBLOCK, "secret-1", "https://ads.example/"));
        assertTrue(a.hasToken("secret-1"));
        assertFalse(a.hasToken("secret-2"));
        assertFalse(a.hasToken("secret-10"));
        assertFalse(a.hasToken(""));
        assertFalse(a.hasToken(null));
        // a web page that guesses the link without the token gets nowhere
        assertFalse(AppAction.parse("safebrowser://unblock?url=https%3A%2F%2Fads.example%2F").hasToken("secret-1"));
    }

    @Test public void tokensAreRandomAndUrlSafe() {
        String a = AppAction.newToken(), b = AppAction.newToken();
        assertNotEquals(a, b);
        assertTrue(a, a.matches("[A-Za-z0-9_-]{24}"));
        assertEquals(a, AppAction.parse(AppAction.url(AppAction.RETRY, a, "")).token);
        String n = Html.newNonce();
        assertEquals(n, Html.checkNonce(n));
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownActionIsABug() {
        AppAction.url("proceed", "t", "https://a.example/");
    }
}
