package com.safebrowser;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONArray;
import org.junit.Test;

public class SavedTabsTest {
    private static String write(List<Object> entries) {
        return SavedTabs.write(entries, t -> t.url, t -> t.title);
    }

    @Test public void aTabIsUrlTitleAndId() {
        Tab t = new Tab("https://a.com/", "A");
        t.id = 36 * 36 + 35;
        assertEquals("[[\"https://a.com/\",\"A\",\"10z\"]]", write(List.of(t)));
        t.desktop = true;
        assertEquals("[[\"https://a.com/\",\"A\",\"10z\",true]]", write(List.of(t)));
    }

    @Test public void roundTrip() {
        Tab a = new Tab("https://a.com/", "A"), b = new Tab("https://b.com/", "B"), c = new Tab("https://c.com/", "");
        c.desktop = true;
        Group g = new Group(Group.COLORS[3]);
        g.name = "งาน";
        g.tabs.addAll(Arrays.asList(b, c));
        List<Object> back = SavedTabs.read(write(List.of(a, g)));
        assertEquals(2, back.size());
        Tab a2 = (Tab) back.get(0);
        assertEquals("https://a.com/", a2.url);
        assertEquals("A", a2.title);
        assertEquals(a.id, a2.id);
        assertFalse(a2.desktop);
        Group g2 = (Group) back.get(1);
        assertEquals("งาน", g2.name);
        assertEquals(Group.COLORS[3], g2.color);
        assertEquals(2, g2.tabs.size());
        assertEquals(b.id, g2.tabs.get(0).id);
        assertEquals("https://c.com/", g2.tabs.get(1).url);
        assertTrue(g2.tabs.get(1).desktop);
    }

    // [url, title] and a bare url, as older versions saved them
    @Test public void olderFormsStillRead() {
        List<Object> back = SavedTabs.read("[[\"https://a.com/\",\"A\"],\"https://b.com/\",{\"n\":\"g\",\"u\":[\"https://c.com/\"]}]");
        assertEquals(3, back.size());
        Tab a = (Tab) back.get(0), b = (Tab) back.get(1);
        assertEquals("https://a.com/", a.url);
        assertEquals("A", a.title);
        assertFalse(a.desktop);
        assertEquals("https://b.com/", b.url);
        assertEquals("", b.title);
        assertNotEquals(a.id, b.id); // each gets a new id of its own
        Group g = (Group) back.get(2);
        assertEquals(Group.COLORS[0], g.color); // no colour saved
        assertEquals("https://c.com/", g.tabs.get(0).url);
    }

    @Test public void anIdThatDoesNotParseGetsANewOne() {
        Tab t = (Tab) SavedTabs.read("[[\"https://a.com/\",\"A\",\"not an id!\"]]").get(0);
        assertEquals("https://a.com/", t.url);
        assertTrue(t.id >= 0);
    }

    @Test public void emptyGroupsAndBrokenListsGo() {
        assertEquals(1, SavedTabs.read("[{\"n\":\"empty\",\"u\":[]},{\"n\":\"none\"},\"https://a.com/\"]").size());
        assertTrue(SavedTabs.read("not json").isEmpty());
        assertTrue(SavedTabs.read("[]").isEmpty());
    }

    @Test public void longUrlsAndTitlesAreCapped() {
        char[] big = new char[20000];
        Arrays.fill(big, 'x');
        String huge = new String(big);
        JSONArray a = SavedTabs.tab("data:" + huge, huge, 1, false);
        assertEquals(SavedTabs.MAX_URL, a.optString(0).length());
        assertEquals(History.MAX_TEXT, a.optString(1).length());
    }

    @Test public void openerAndGroupIdsRoundTrip() {
        Tab a = new Tab("https://a.com/", "A"), b = new Tab("https://b.com/", "B"), c = new Tab("https://c.com/", "C");
        b.openerId = a.id;
        c.openerId = a.id;
        c.desktop = true;
        Group g = new Group(Group.COLORS[1]);
        g.tabs.add(c);
        List<Object> back = SavedTabs.read(write(List.of(a, b, g)));
        Tab a2 = (Tab) back.get(0), b2 = (Tab) back.get(1);
        assertEquals(0, a2.openerId);
        assertEquals(a.id, b2.openerId);
        assertFalse(b2.desktop);
        Group g2 = (Group) back.get(2);
        assertEquals(g.id, g2.id);
        assertEquals(a.id, g2.tabs.get(0).openerId);
        assertTrue(g2.tabs.get(0).desktop);
    }

    @Test public void aTabWithAnOpenerWritesTheDesktopFlagEvenWhenOff() {
        Tab t = new Tab("https://a.com/", "A");
        t.id = 35;
        t.openerId = 36;
        assertEquals("[[\"https://a.com/\",\"A\",\"z\",false,\"10\"]]", write(List.of(t)));
    }

    @Test public void titlesComeFromTheGivenFunction() {
        List<Object> entries = new ArrayList<>();
        entries.add(new Tab("https://a.com/", "old"));
        String json = SavedTabs.write(entries, t -> "https://live.com/", t -> "live");
        Tab back = (Tab) SavedTabs.read(json).get(0);
        assertEquals("https://live.com/", back.url);
        assertEquals("live", back.title);
    }
}
