package com.safebrowser;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;

import org.junit.BeforeClass;
import org.junit.Test;

public class HostMatcherTest {
    static PublicSuffix psl;

    @BeforeClass public static void loadList() throws IOException {
        psl = FilterParserTest.loadPsl();
    }

    static FilterSet set(String... lines) throws IOException {
        return FilterSet.parse(new BufferedReader(new StringReader(String.join("\n", lines))), psl, 0, null);
    }

    static HostMatcher matcher(String... lines) throws IOException {
        return set(lines).hosts;
    }

    @Test public void parentSuffixes() throws IOException {
        HostMatcher m = matcher("||doubleclick.net^", "popads.net");
        assertTrue(m.blocks("doubleclick.net"));
        assertTrue(m.blocks("stats.g.doubleclick.net"));
        assertTrue(m.blocks("a.b.c.d.popads.net"));
        assertFalse(m.blocks("notdoubleclick.net"));
        assertFalse(m.blocks("doubleclick.net.example.com"));
        assertFalse(m.blocks("net"));
        assertFalse(m.blocks("example.com"));
        assertEquals(2, m.size());
    }

    @Test public void exceptionsWin() throws IOException {
        HostMatcher m = matcher("||10010.com^", "@@||ad.10010.com^", "||ads.example.com^", "@@||example.com^");
        assertTrue(m.blocks("10010.com"));
        assertTrue(m.blocks("www.10010.com"));
        assertFalse(m.blocks("ad.10010.com"));
        assertFalse(m.blocks("img.ad.10010.com"));
        // an exception for a parent covers the blocked child too, as in adblock
        assertFalse(m.blocks("ads.example.com"));
        // the order of the lines doesn't matter
        assertFalse(matcher("@@||ad.10010.com^", "||10010.com^").blocks("ad.10010.com"));
    }

    @Test public void trailingDotAndCase() throws IOException {
        HostMatcher m = matcher("||popads.net^", "EVIL.COM.");
        assertTrue(m.blocks("popads.net."));
        assertTrue(m.blocks("cdn.popads.net."));
        assertTrue(m.blocks("cdn.popads.net.."));
        assertTrue(m.blocks("WWW.PopAds.Net"));
        assertTrue(m.blocks("evil.com"));
        assertFalse(m.blocks("."));
        assertFalse(m.blocks(""));
        assertFalse(m.blocks(null));
        assertEquals(HostMatcher.hash("popads.net"), HostMatcher.hash("PopAds.NET"));
    }

    @Test public void idn() throws IOException {
        HostMatcher m = matcher("ไทย.com", "||xn--72c9ah5dd7a5a9g5c.com^");
        assertTrue(m.blocks("xn--o3cw4h.com"));
        assertTrue(m.blocks("www.ไทย.com"));
        assertTrue(m.blocks("WWW.ไทย.COM."));
        assertTrue(m.blocks("xn--72c9ah5dd7a5a9g5c.com"));
        assertFalse(m.blocks("ไทยรัฐ.com"));
    }

    @Test public void www() throws IOException {
        HostMatcher m = matcher("example.com", "0.0.0.0 www.only-www.com");
        assertTrue(m.blocks("www.example.com"));
        assertTrue(m.blocks("example.com"));
        // a rule for www.x doesn't reach up to x
        assertTrue(m.blocks("www.only-www.com"));
        assertTrue(m.blocks("m.www.only-www.com"));
        assertFalse(m.blocks("only-www.com"));
        assertFalse(m.blocks("cdn.only-www.com"));
    }

    @Test public void thirdPartyRules() throws IOException {
        HostMatcher m = matcher("||movie2free.com^$third-party", "||ufa191.com^$third-party", "||ufa191.com^");
        // the movie site itself still loads, and its own requests too
        assertFalse(m.blocks("movie2free.com", "movie2free.com"));
        assertFalse(m.blocks("cdn.movie2free.com", "movie2free.com"));
        assertFalse(m.blocks("CDN.Movie2Free.com.", "movie2free.com"));
        // from any other site it's blocked, and with no page it's blocked like any rule
        assertTrue(m.blocks("movie2free.com", "sanook.com"));
        assertTrue(m.blocks("movie2free.com", "xmovie2free.com"));
        assertTrue(m.blocks("movie2free.com", null));
        assertTrue(m.blocks("movie2free.com"));
        // a host blocked outright stays blocked on its own site
        assertTrue(m.blocks("ufa191.com", "ufa191.com"));
        assertEquals(1, m.thirdParty.length); // ufa191.com lives in the plain array only
    }

    @Test public void badfilterCancelsAcrossLists() throws IOException {
        FilterSet a = set("||linksprf.com^", "||wykop.pl^", "||keep.example.com^");
        FilterSet b = set("||linksprf.com^$badfilter", "wykop.pl$badfilter");
        assertTrue(a.hosts.blocks("linksprf.com"));
        HostMatcher m = FilterSet.merge(Arrays.asList(a, b), 0).hosts;
        assertFalse(m.blocks("linksprf.com"));
        assertFalse(m.blocks("wykop.pl"));
        assertTrue(m.blocks("keep.example.com"));
        // within one list too
        assertFalse(matcher("||tn.porngo.xxx^", "||tn.porngo.xxx^$badfilter").blocks("tn.porngo.xxx"));
    }

    // over 4096 hosts the matcher searches through its bucket index
    @Test public void bigList() throws IOException {
        String[] lines = new String[20_000];
        for (int i = 0; i < lines.length; i++) lines[i] = "0.0.0.0 ads" + i + ".example" + (i % 37) + ".net";
        HostMatcher m = matcher(lines);
        assertEquals(20_000, m.size());
        for (int i = 0; i < lines.length; i++) {
            assertTrue(m.blocks("ads" + i + ".example" + (i % 37) + ".net"));
            assertTrue(m.blocks("x.ads" + i + ".example" + (i % 37) + ".net."));
            assertFalse(m.blocks("ads" + i + ".example" + (i % 37 + 1) + ".net"));
        }
        assertFalse(m.blocks("example0.net"));
    }

    @Test public void sortedSet() {
        assertArrayEquals(new long[] {-5, 1, 3}, HostMatcher.sortedSet(new long[] {3, 1, 3, -5, 1, 99}, 5));
        assertArrayEquals(new long[] {1}, HostMatcher.minus(new long[] {1, 2, 3}, new long[] {2, 3}));
        assertTrue(HostMatcher.isSortedSet(new long[] {-1, 0, 7}));
        assertFalse(HostMatcher.isSortedSet(new long[] {0, 0}));
    }
}
