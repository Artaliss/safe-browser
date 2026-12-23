package com.safebrowser;

import static org.junit.Assert.*;

import org.junit.Test;

public class TabFilterTest {
    private static boolean match(String query, String title, String url) {
        return TabFilter.matches(TabFilter.words(query), title, url);
    }

    @Test public void anEmptyQueryMatchesEverything() {
        assertEquals(0, TabFilter.words("   ").length);
        assertEquals(0, TabFilter.words(null).length);
        assertTrue(match("", "anything", "https://a.com/"));
    }

    @Test public void titleOrAddressAnyCase() {
        assertTrue(match("NEWS", "Morning news", "https://a.com/"));
        assertTrue(match("example", "ข่าวเช้า", "https://www.Example.com/x"));
        assertTrue(match("ข่าว", "ข่าวเช้า", "https://a.com/"));
        assertFalse(match("sport", "Morning news", "https://a.com/"));
    }

    @Test public void everyWordMustMatchSomewhere() {
        assertTrue(match("news example", "Morning news", "https://example.com/"));
        assertFalse(match("news sport", "Morning news", "https://example.com/"));
    }

    @Test public void theSchemeIsNotSearched() {
        assertFalse(match("https", "A page", "https://a.com/"));
        assertFalse(match("http", "A page", "http://a.com/"));
        assertTrue(match("a.com/x", "A page", "https://a.com/x"));
    }

    @Test public void missingTitleOrUrl() {
        assertFalse(match("a", null, null));
        assertTrue(match("a", null, "https://a.com/"));
    }
}
