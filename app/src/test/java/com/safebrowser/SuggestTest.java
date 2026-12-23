package com.safebrowser;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class SuggestTest {
    private static final long DAY = 86_400_000L, NOW = 1000 * DAY;

    private static List<History.Visit> visits(Object... titleUrlAgeDays) {
        List<History.Visit> out = new ArrayList<>();
        for (int i = 0; i < titleUrlAgeDays.length; i += 3)
            out.add(new History.Visit((String) titleUrlAgeDays[i], (String) titleUrlAgeDays[i + 1], NOW - (int) titleUrlAgeDays[i + 2] * DAY));
        return out;
    }

    private static List<Suggest.Entry> none() {
        return new ArrayList<>();
    }

    private static List<String> urls(List<Suggest.Entry> ranked) {
        List<String> out = new ArrayList<>();
        for (Suggest.Entry e : ranked) out.add(e.url);
        return out;
    }

    @Test public void theStartOfTheAddressBeatsAWordInTheTitle() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits(
                "Your news", "https://news.example/", 1,
                "Video", "https://www.youtube.com/", 1));
        assertEquals(List.of("https://www.youtube.com/", "https://news.example/"), urls(Suggest.rank(index, "you", NOW, 8)));
    }

    @Test public void moreVisitsRankHigher() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits(
                "Shop A", "https://shop-a.example/", 1,
                "Shop B", "https://shop-b.example/", 1,
                "Shop B", "https://shop-b.example/", 1,
                "Shop B", "https://shop-b.example/", 1));
        List<Suggest.Entry> ranked = Suggest.rank(index, "shop", NOW, 8);
        assertEquals("https://shop-b.example/", ranked.get(0).url);
        assertEquals(3, ranked.get(0).visits);
    }

    @Test public void aRecentVisitBeatsAnOldOne() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits(
                "Old", "https://old.example/", 200,
                "New", "https://new.example/", 1));
        assertEquals("https://new.example/", Suggest.rank(index, "example", NOW, 8).get(0).url);
    }

    @Test public void anOpenTabTakesTheBookmarkAndHistoryOfItsAddress() {
        List<Suggest.Entry> tabs = new ArrayList<>(), marks = new ArrayList<>();
        Object tab = new Object();
        tabs.add(new Suggest.Entry(Suggest.TAB, "Mail", "https://mail.example/", tab));
        marks.add(new Suggest.Entry(Suggest.BOOKMARK, "Mail", "https://mail.example/", null));
        marks.add(new Suggest.Entry(Suggest.BOOKMARK, "Maps", "https://maps.example/", null));
        List<Suggest.Entry> index = Suggest.index(tabs, marks, visits("Mail", "https://mail.example/", 0, "Maps", "https://maps.example/", 0));
        assertEquals(2, index.size());
        List<Suggest.Entry> ranked = Suggest.rank(index, "ma", NOW, 8);
        assertEquals(Suggest.TAB, ranked.get(0).kind);
        assertSame(tab, ranked.get(0).ref);
        assertTrue(ranked.get(0).marked);
        assertEquals(1, ranked.get(0).visits);
        assertEquals(Suggest.BOOKMARK, ranked.get(1).kind);
    }

    @Test public void aBookmarkNobodyVisitedStillShows() {
        List<Suggest.Entry> marks = new ArrayList<>();
        marks.add(new Suggest.Entry(Suggest.BOOKMARK, "ร้านอาหารแถวบ้าน", "https://food.example/", null));
        List<Suggest.Entry> ranked = Suggest.rank(Suggest.index(none(), marks, visits()), "อาหาร", NOW, 8);
        assertEquals(1, ranked.size());
        assertEquals(Suggest.BOOKMARK, ranked.get(0).kind);
    }

    @Test public void everyWordHasToMatch() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits(
                "Thai news today", "https://news.example/th", 1,
                "World news", "https://news.example/world", 1));
        assertEquals(List.of("https://news.example/th"), urls(Suggest.rank(index, "news thai", NOW, 8)));
        assertTrue(Suggest.rank(index, "news sport", NOW, 8).isEmpty());
    }

    @Test public void schemeAndWwwInWhatWasTypedAreIgnored() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits("", "https://www.example.com/", 1));
        assertEquals(1, Suggest.rank(index, "https://www.exa", NOW, 8).size());
        assertEquals(1, Suggest.rank(index, "www.example", NOW, 8).size());
        assertEquals(12.0, Suggest.match(index.get(0), Suggest.words("www.exa")), 0);
    }

    @Test public void caseDoesNotMatter() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits("GitHub", "https://GitHub.com/", 1));
        assertEquals(1, Suggest.rank(index, "GITHUB", NOW, 8).size());
    }

    @Test public void nothingTypedGivesNothing() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits("A", "https://a.example/", 1));
        assertTrue(Suggest.rank(index, "   ", NOW, 8).isEmpty());
    }

    @Test public void atMostMax() {
        List<History.Visit> many = new ArrayList<>();
        for (int i = 0; i < 50; i++) many.add(new History.Visit("Page " + i, "https://site.example/" + i, NOW));
        assertEquals(8, Suggest.rank(Suggest.index(none(), none(), many), "page", NOW, 8).size());
    }

    // a URL visited many times is one entry, titled with its newest title
    @Test public void historyIsOneEntryPerAddress() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits(
                "Old title", "https://a.example/", 5,
                "", "https://a.example/", 3,
                "New title", "https://a.example/", 1));
        assertEquals(1, index.size());
        assertEquals("New title", index.get(0).title);
        assertEquals(3, index.get(0).visits);
        assertEquals(NOW - DAY, index.get(0).last);
    }

    @Test public void bareDropsSchemeWwwAndTheLastSlash() {
        assertEquals("example.com", Suggest.bare("https://www.example.com/"));
        assertEquals("example.com/a/b?c", Suggest.bare("http://example.com/a/b?c"));
        assertEquals("about:blank", Suggest.bare("about:blank"));
    }

    @Test public void frecencySteps() {
        Suggest.Entry e = new Suggest.Entry(Suggest.HISTORY, "", "https://a.example/", null);
        assertEquals(0, Suggest.frecency(e, NOW), 0);
        e.visits = 2;
        e.last = NOW - DAY;
        assertEquals(200, Suggest.frecency(e, NOW), 0);
        e.last = NOW - 20 * DAY;
        assertEquals(100, Suggest.frecency(e, NOW), 0);
        e.last = 0; // a visit saved before times were kept counts as old
        assertEquals(20, Suggest.frecency(e, NOW), 0);
    }

    // a scheme or www. on its own is not a word, so it can't match everything
    @Test public void aSchemeAloneMatchesNothing() {
        List<Suggest.Entry> index = Suggest.index(none(), none(), visits("A", "https://a.example/", 1));
        assertTrue(Suggest.rank(index, "https://", NOW, 8).isEmpty());
        assertTrue(Suggest.rank(index, "www.", NOW, 8).isEmpty());
        assertTrue(Suggest.rank(index, "/", NOW, 8).isEmpty());
    }
}
