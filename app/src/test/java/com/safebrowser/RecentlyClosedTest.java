package com.safebrowser;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Set;

import org.junit.Test;

public class RecentlyClosedTest {
    private static RecentlyClosed.Item item(String url) {
        RecentlyClosed.Item i = new RecentlyClosed.Item();
        i.tabs.add(new Tab(url, "T " + url));
        return i;
    }

    @Test public void newestFirstAndAtMostMax() {
        RecentlyClosed r = new RecentlyClosed();
        RecentlyClosed.Item first = item("https://0.com/");
        assertTrue(r.add(first).isEmpty());
        for (int k = 1; k < RecentlyClosed.MAX; k++) assertTrue(r.add(item("https://" + k + ".com/")).isEmpty());
        RecentlyClosed.Item last = item("https://last.com/");
        List<RecentlyClosed.Item> gone = r.add(last);
        assertEquals(List.of(first), gone);
        assertEquals(RecentlyClosed.MAX, r.items.size());
        assertSame(last, r.items.get(0));
    }

    @Test public void roundTripKeepsPlacesAndGroups() {
        RecentlyClosed r = new RecentlyClosed();
        RecentlyClosed.Item lone = item("https://a.com/");
        lone.at = 3;
        lone.time = 1234;
        lone.tabs.get(0).desktop = true;
        RecentlyClosed.Item inGroup = item("https://b.com/");
        inGroup.groupId = 99;
        inGroup.groupName = "งาน";
        inGroup.groupColor = Group.COLORS[2];
        inGroup.inGroup = 1;
        inGroup.at = 0;
        RecentlyClosed.Item whole = item("https://c.com/");
        whole.tabs.add(new Tab("https://d.com/", ""));
        whole.groupId = 7;
        whole.groupColor = Group.COLORS[4];
        whole.wholeGroup = true;
        whole.at = 2;
        r.add(lone);
        r.add(inGroup);
        r.add(whole);

        RecentlyClosed back = RecentlyClosed.read(r.write());
        assertEquals(3, back.items.size());
        RecentlyClosed.Item w = back.items.get(0), g = back.items.get(1), l = back.items.get(2);
        assertTrue(w.wholeGroup);
        assertEquals(7, w.groupId);
        assertEquals(Group.COLORS[4], w.groupColor);
        assertEquals(2, w.at);
        assertEquals(2, w.tabs.size());
        assertEquals("https://d.com/", w.tabs.get(1).url);
        assertEquals(whole.tabs.get(0).id, w.tabs.get(0).id);

        assertFalse(g.wholeGroup);
        assertEquals(99, g.groupId);
        assertEquals("งาน", g.groupName);
        assertEquals(1, g.inGroup);

        assertEquals(0, l.groupId);
        assertEquals(3, l.at);
        assertEquals(1234, l.time);
        assertTrue(l.tabs.get(0).desktop);
        assertEquals("T https://a.com/", l.tabs.get(0).title);
    }

    @Test public void holdsAndIds() {
        RecentlyClosed r = new RecentlyClosed();
        RecentlyClosed.Item i = item("https://a.com/");
        Tab other = new Tab("https://b.com/", "");
        r.add(i);
        assertTrue(r.holds(i.tabs.get(0)));
        assertFalse(r.holds(other));
        assertEquals(Set.of(i.tabs.get(0).id), r.ids());
    }

    @Test public void brokenOrEmptyItemsAreSkipped() {
        assertTrue(RecentlyClosed.read("not json").items.isEmpty());
        RecentlyClosed r = RecentlyClosed.read("[{\"t\":[]},{\"a\":1},5,{\"t\":[[\"https://a.com/\",\"A\",\"1\"]],\"a\":-4}]");
        assertEquals(1, r.items.size());
        assertEquals(0, r.items.get(0).at);
        assertEquals("https://a.com/", r.items.get(0).tabs.get(0).url);
    }

    @Test public void aLongSavedListIsCut() {
        StringBuilder json = new StringBuilder("[");
        for (int k = 0; k < RecentlyClosed.MAX + 10; k++) json.append(k == 0 ? "" : ",").append("{\"t\":[\"https://").append(k).append(".com/\"]}");
        assertEquals(RecentlyClosed.MAX, RecentlyClosed.read(json.append("]").toString()).items.size());
    }
}
