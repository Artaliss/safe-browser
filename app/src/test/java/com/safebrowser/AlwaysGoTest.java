package com.safebrowser;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.junit.Test;

public class AlwaysGoTest {
    @Test public void aPairWorksOneWayFromItsSourceOnly() {
        AlwaysGo a = new AlwaysGo();
        assertTrue(a.add("news.com", "shop.com"));
        assertTrue(a.allows("news.com", "shop.com"));
        assertFalse(a.allows("shop.com", "news.com"));
        assertFalse(a.allows("other.com", "shop.com"));
        assertFalse(a.allows("news.com", "ads.net"));
    }

    @Test public void nothingToKeepForEmptyOrSameSites() {
        AlwaysGo a = new AlwaysGo();
        assertFalse(a.add("", "shop.com"));
        assertFalse(a.add("news.com", ""));
        assertFalse(a.add("news.com", "news.com"));
        assertFalse(a.add(null, "shop.com"));
        assertEquals(0, a.size());
        assertFalse(a.allows("", ""));
    }

    @Test public void removeAndList() {
        AlwaysGo a = new AlwaysGo();
        a.add("b.com", "c.com");
        a.add("a.com", "c.com");
        a.add("a.com", "c.com"); // once
        assertEquals(2, a.size());
        assertArrayEquals(new String[]{"a.com", "c.com"}, a.list().get(0));
        a.remove("a.com", "c.com");
        assertFalse(a.allows("a.com", "c.com"));
        assertTrue(a.allows("b.com", "c.com"));
    }

    @Test public void savedAndReadBack() throws Exception {
        AlwaysGo a = new AlwaysGo();
        a.add("news.com", "shop.com");
        JSONArray saved = new JSONArray(a.write().toString());
        assertTrue(AlwaysGo.read(saved).allows("news.com", "shop.com"));
        // entries of the wrong shape are skipped
        AlwaysGo b = AlwaysGo.read(new JSONArray("[\"x\", [\"a.com\"], [\"a.com\", \"a.com\"], [\"p.com\", \"q.com\"]]"));
        assertEquals(1, b.size());
        assertTrue(b.allows("p.com", "q.com"));
    }
}
