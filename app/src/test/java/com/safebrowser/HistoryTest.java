package com.safebrowser;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONArray;
import org.junit.Test;

public class HistoryTest {
    private static String repeat(char c, int n) {
        char[] a = new char[n];
        Arrays.fill(a, c);
        return new String(a);
    }

    @Test public void readsWhatItWrites() {
        List<History.Visit> list = new ArrayList<>();
        History.append(list, "A", "https://a.com/", 10);
        History.append(list, "B", "https://b.com/", 20);
        List<History.Visit> back = History.parse(History.toJson(list));
        assertEquals(2, back.size());
        assertEquals("A", back.get(0).title);
        assertEquals("https://b.com/", back.get(1).url);
        assertEquals(20, back.get(1).time);
    }

    // visits saved before times were kept are [title, url]
    @Test public void oldVisitsHaveNoTime() {
        List<History.Visit> back = History.parse("[[\"A\",\"https://a.com/\"],\"junk\",[\"B\",\"https://b.com/\",5]]");
        assertEquals(2, back.size());
        assertEquals(0, back.get(0).time);
        assertEquals(5, back.get(1).time);
    }

    @Test public void nothingSavedOrBrokenIsEmpty() {
        assertTrue(History.parse(null).isEmpty());
        assertTrue(History.parse("{").isEmpty());
    }

    @Test public void keepsTheNewestMax() {
        JSONArray a = new JSONArray();
        for (int i = 0; i < History.MAX + 50; i++) a.put(new JSONArray().put("t" + i).put("https://a.com/" + i).put(i));
        List<History.Visit> back = History.parse(a.toString());
        assertEquals(History.MAX, back.size());
        assertEquals("https://a.com/50", back.get(0).url);
        assertTrue(History.append(back, "new", "https://new.com/", 1));
        assertEquals(History.MAX, back.size());
        assertEquals("https://a.com/51", back.get(0).url);
        assertEquals("https://new.com/", back.get(History.MAX - 1).url);
    }

    @Test public void aReloadOfTheNewestAddsNothing() {
        List<History.Visit> list = new ArrayList<>();
        assertTrue(History.append(list, "A", "https://a.com/", 1));
        assertFalse(History.append(list, "A again", "https://a.com/", 2));
        assertTrue(History.append(list, "B", "https://b.com/", 3));
        assertTrue(History.append(list, "A", "https://a.com/", 4)); // only the newest counts
        assertEquals(3, list.size());
    }

    @Test public void longTextIsCut() {
        List<History.Visit> list = new ArrayList<>();
        History.append(list, repeat('t', 5000), "data:" + repeat('x', 5000), 1);
        assertEquals(History.MAX_TEXT, list.get(0).title.length());
        assertEquals(History.MAX_TEXT, list.get(0).url.length());
        String saved = new JSONArray().put(new JSONArray().put(repeat('t', 5000)).put(repeat('u', 5000))).toString();
        History.Visit v = History.parse(saved).get(0);
        assertEquals(History.MAX_TEXT, v.title.length());
        assertEquals(History.MAX_TEXT, v.url.length());
    }

    @Test public void searchMatchesTitleAndUrlWordByWord() {
        History.Visit v = new History.Visit("ข่าวกีฬา วันนี้", "https://News.example/sport", 1);
        assertTrue(History.matches(v, ""));
        assertTrue(History.matches(v, "กีฬา"));
        assertTrue(History.matches(v, "news"));
        assertTrue(History.matches(v, " SPORT  วันนี้ "));
        assertFalse(History.matches(v, "sport เมื่อวาน"));
    }
}
