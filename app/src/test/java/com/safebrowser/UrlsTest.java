package com.safebrowser;

import static org.junit.Assert.*;

import org.junit.Test;

public class UrlsTest {
    @Test public void urlsStayAsTyped() {
        assertEquals("https://example.com/a b", Urls.toUrl("  https://example.com/a b "));
        assertEquals("HTTP://Example.com", Urls.toUrl("HTTP://Example.com"));
        assertEquals("http://localhost:8080/", Urls.toUrl("http://localhost:8080/"));
    }

    @Test public void domainsGetHttps() {
        assertEquals("https://example.com", Urls.toUrl("example.com"));
        assertEquals("https://news.sanook.co.th/a/b?c=d", Urls.toUrl("news.sanook.co.th/a/b?c=d"));
        assertEquals("https://example.com/", Urls.toUrl("example.com/"));
    }

    @Test public void everythingElseIsASearch() {
        assertEquals("https://www.google.com/search?q=hello%20world", Urls.toUrl("hello world"));
        assertEquals("https://www.google.com/search?q=localhost", Urls.toUrl("localhost"));
        // a one-letter ending is no domain, and a space makes any text a search
        assertEquals("https://www.google.com/search?q=v1.2", Urls.toUrl("v1.2"));
        assertEquals("https://www.google.com/search?q=example.com%20login", Urls.toUrl("example.com login"));
        assertEquals("https://www.google.com/search?q=%E0%B8%A3%E0%B9%89%E0%B8%B2%E0%B8%99%E0%B8%AD%E0%B8%B2%E0%B8%AB%E0%B8%B2%E0%B8%A3",
                Urls.toUrl("ร้านอาหาร"));
        assertEquals("https://www.google.com/search?q=", Urls.toUrl("   "));
        // a slash before the dot means no host part, so it is searched for
        assertEquals("https://www.google.com/search?q=a%2Fb.com", Urls.toUrl("a/b.com"));
    }

    // the same set of untouched characters as android.net.Uri.encode
    @Test public void encode() {
        assertEquals("", Urls.encode(""));
        assertEquals("AZaz09_-!.~'()*", Urls.encode("AZaz09_-!.~'()*"));
        assertEquals("a%20b%2Bc%26d%3De%3Ff%23g%2Fh%3Ai%40j%25", Urls.encode("a b+c&d=e?f#g/h:i@j%"));
        assertEquals("%F0%9F%98%80x", Urls.encode("\uD83D\uDE00x")); // a surrogate pair is one UTF-8 character
        assertEquals("%22%3C%3E%5C%5E%60%7B%7C%7D", Urls.encode("\"<>\\^`{|}"));
    }

    @Test public void cap() {
        assertEquals("abc", Urls.cap("abc", 3));
        assertEquals("ab", Urls.cap("abc", 2));
        // never half a surrogate pair
        assertEquals("a", Urls.cap("a\uD83D\uDE00", 2));
        assertEquals("a\uD83D\uDE00", Urls.cap("a\uD83D\uDE00b", 3));
    }

    @Test public void noFragment() {
        assertEquals("https://a.com/x?y", Urls.noFragment("https://a.com/x?y#z"));
        assertEquals("https://a.com/", Urls.noFragment("https://a.com/"));
        assertEquals("", Urls.noFragment("#only"));
    }
}
