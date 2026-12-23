package com.safebrowser;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class TabOrderTest {
    private static Tab tab(String name) {
        return new Tab("https://" + name + "/", name);
    }

    private static Tab child(String name, Tab opener) {
        Tab t = tab(name);
        t.openerId = opener.id;
        return t;
    }

    @Test public void aLinkTabGoesRightAfterItsOpener() {
        Tab a = tab("a"), b = tab("b"), c = tab("c");
        List<Object> list = new ArrayList<>(List.of(a, b, c));
        assertEquals(1, TabOrder.insertAt(list, a));
        assertEquals(3, TabOrder.insertAt(list, c));
    }

    @Test public void afterTheTabsTheSameOpenerOpenedBefore() {
        Tab a = tab("a"), b = tab("b");
        Tab a1 = child("a1", a), a2 = child("a2", a);
        List<Object> list = new ArrayList<>(List.of(a, a1, a2, b));
        assertEquals(3, TabOrder.insertAt(list, a));
    }

    @Test public void tabsThoseTabsOpenedCountToo() {
        Tab a = tab("a"), b = tab("b");
        Tab a1 = child("a1", a);
        Tab a1x = child("a1x", a1);
        Tab a2 = child("a2", a);
        List<Object> list = new ArrayList<>(List.of(a, a1, a1x, a2, b));
        assertEquals(4, TabOrder.insertAt(list, a));
        // a child's own link goes after it, before its younger siblings
        assertEquals(3, TabOrder.insertAt(list, a1));
    }

    @Test public void anUnrelatedTabOrAGroupEndsTheRun() {
        Tab a = tab("a"), b = tab("b");
        Tab a1 = child("a1", a), a2 = child("a2", a);
        List<Object> list = new ArrayList<>(List.of(a, a1, b, a2));
        assertEquals(2, TabOrder.insertAt(list, a));
        Group g = new Group(Group.COLORS[1]);
        list = new ArrayList<>(List.of(a, g, a2));
        assertEquals(1, TabOrder.insertAt(list, a));
    }

    @Test public void anOpenerNotInTheListPutsTheTabLast() {
        Tab a = tab("a"), b = tab("b");
        List<Object> list = new ArrayList<>(List.of(b));
        assertEquals(1, TabOrder.insertAt(list, a));
    }
}
