package com.safebrowser;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class BookmarksTest {
    private static List<String> titles(List<Bookmarks.Mark> marks) {
        List<String> out = new ArrayList<>();
        for (Bookmarks.Mark m : marks) out.add(m.title);
        return out;
    }

    // lists saved before folders, and by builds that still write them, are [title, url]
    @Test public void readsTheOldFormat() {
        List<Bookmarks.Mark> marks = Bookmarks.parse("[[\"A\",\"https://a.com/\"],[\"B\",\"https://b.com/\"]]");
        assertEquals(2, marks.size());
        assertEquals("A", marks.get(0).title);
        assertEquals("https://b.com/", marks.get(1).url);
        assertEquals("", marks.get(1).folder);
    }

    // a bookmark in no folder is written as before, so older builds read the list the same
    @Test public void writesTheOldFormatWhenNoFolder() {
        List<Bookmarks.Mark> marks = new ArrayList<>();
        marks.add(new Bookmarks.Mark("A", "https://a.com/", ""));
        marks.add(new Bookmarks.Mark("B", "https://b.com/", "งาน"));
        assertEquals("[[\"A\",\"https://a.com/\"],[\"B\",\"https://b.com/\",\"งาน\"]]", Bookmarks.toJson(marks));
        List<Bookmarks.Mark> back = Bookmarks.parse(Bookmarks.toJson(marks));
        assertEquals("งาน", back.get(1).folder);
    }

    @Test public void junkIsSkipped() {
        assertTrue(Bookmarks.parse("not json").isEmpty());
        assertTrue(Bookmarks.parse(null).isEmpty());
        assertEquals(1, Bookmarks.parse("[\"x\", [\"no url\"], 5, [\"A\", \"https://a.com/\"]]").size());
    }

    @Test public void groupedPutsUnfiledFirstThenEachFolder() {
        List<Bookmarks.Mark> marks = new ArrayList<>();
        marks.add(new Bookmarks.Mark("w1", "https://w1/", "work"));
        marks.add(new Bookmarks.Mark("a", "https://a/", ""));
        marks.add(new Bookmarks.Mark("f1", "https://f1/", "fun"));
        marks.add(new Bookmarks.Mark("w2", "https://w2/", "work"));
        marks.add(new Bookmarks.Mark("b", "https://b/", ""));
        assertEquals(List.of("a", "b", "w1", "w2", "f1"), titles(Bookmarks.grouped(marks)));
        assertEquals(List.of("work", "fun"), Bookmarks.folders(marks));
    }

    @Test public void movesOnlyWithinAFolder() {
        List<Bookmarks.Mark> g = new ArrayList<>();
        g.add(new Bookmarks.Mark("a", "https://a/", ""));
        g.add(new Bookmarks.Mark("b", "https://b/", ""));
        g.add(new Bookmarks.Mark("w1", "https://w1/", "work"));
        g.add(new Bookmarks.Mark("w2", "https://w2/", "work"));
        assertTrue(Bookmarks.move(g, 1, 0));
        assertEquals(List.of("b", "a", "w1", "w2"), titles(g));
        assertFalse(Bookmarks.move(g, 1, 2)); // a into work
        assertFalse(Bookmarks.move(g, 0, -1));
        assertFalse(Bookmarks.move(g, 3, 4));
        assertTrue(Bookmarks.move(g, 2, 3));
        assertEquals(List.of("b", "a", "w2", "w1"), titles(g));
    }

    @Test public void renamingAFolderCanMergeIt() {
        List<Bookmarks.Mark> marks = new ArrayList<>();
        marks.add(new Bookmarks.Mark("w", "https://w/", "work"));
        marks.add(new Bookmarks.Mark("j", "https://j/", "job"));
        Bookmarks.renameFolder(marks, "job", " work ");
        assertEquals(List.of("work"), Bookmarks.folders(marks));
        Bookmarks.renameFolder(marks, "work", "");
        assertTrue(Bookmarks.folders(marks).isEmpty());
    }

    @Test public void indexOf() {
        List<Bookmarks.Mark> marks = Bookmarks.parse("[[\"A\",\"https://a.com/\"],[\"B\",\"https://b.com/\"]]");
        assertEquals(1, Bookmarks.indexOf(marks, "https://b.com/"));
        assertEquals(-1, Bookmarks.indexOf(marks, "https://c.com/"));
    }
}
