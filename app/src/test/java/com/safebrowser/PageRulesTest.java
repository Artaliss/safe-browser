package com.safebrowser;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.Test;

public class PageRulesTest {
    @Test public void unblockFindsEveryEntryAboveTheHost() {
        Set<String> list = Set.of("example.com", "news.example.com", "other.org");
        assertEquals(List.of("news.example.com", "example.com"), PageRules.entriesFor("a.news.example.com", list));
        assertEquals(List.of("example.com"), PageRules.entriesFor("WWW.Example.COM.", list));
        assertEquals(List.of(), PageRules.entriesFor("example.net", list));
        assertEquals(List.of(), PageRules.entriesFor(null, list));
        assertEquals(List.of(), PageRules.entriesFor("", list));
    }

    @Test public void backSkipsTheFailedAddress() {
        List<String> urls = Arrays.asList("https://a.example/", "https://b.example/x", "https://b.example/x#top", "https://b.example/x/");
        // the error page sits at 3, after two entries of the same address: back goes to a.example
        assertEquals(3, PageRules.backSteps(urls, 3, "https://b.example/x"));
        // a page of its own address in its place, with something else before it
        assertEquals(1, PageRules.backSteps(urls, 1, "https://b.example/x"));
        // nothing but the failed address behind it
        assertEquals(0, PageRules.backSteps(Arrays.asList("https://b.example/x", "https://b.example/x"), 1, "https://b.example/x"));
        assertEquals(0, PageRules.backSteps(List.of("https://b.example/x"), 0, "https://b.example/x"));
    }

    @Test public void retryGoesBackOntoTheFailedEntry() {
        List<String> urls = Arrays.asList("https://a.example/", "https://b.example/x", "https://b.example/x");
        assertTrue(PageRules.retryInPlace(urls, 2, "https://b.example/x"));
        assertFalse(PageRules.retryInPlace(urls, 1, "https://b.example/x"));
        assertFalse(PageRules.retryInPlace(urls, 0, "https://a.example/"));
    }

    @Test public void sameIgnoresFragmentAndOneSlash() {
        assertTrue(PageRules.same("https://a.example/p#x", "https://a.example/p"));
        assertTrue(PageRules.same("https://a.example/", "https://a.example"));
        assertFalse(PageRules.same("https://a.example/p?q=1", "https://a.example/p?q=2"));
        assertFalse(PageRules.same(null, "https://a.example/"));
        assertFalse(PageRules.same("https://a.example/", null));
    }
}
