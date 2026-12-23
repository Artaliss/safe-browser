package com.safebrowser;

import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static com.safebrowser.Urls.HOME;

// The open tabs: the switcher's list of tabs and groups, which tab each WebView belongs to, and saving the list.
final class Tabs {
    private final MainActivity act;

    Tabs(MainActivity act) {
        this.act = act;
    }

    // switcher order: each entry is a lone Tab or a Group of them
    final List<Object> entries = new ArrayList<>();
    // the tab each live WebView belongs to; WebView callbacks only get the WebView
    final Map<WebView, Tab> tabOf = new HashMap<>();
    // the open tabs live in a prefs file of their own, so saving them doesn't rewrite bookmarks and the rest
    SharedPreferences tabPrefs;
    private String savedTabs; // the tab list as last written, so an unchanged list isn't written again
    private int savedTab = -1;
    final Map<Tab, Tab> openedFrom = new HashMap<>(); // tab opened by a link -> the tab with that link

    // Writes the open tabs, unless they are exactly what was written last time.
    void saveTabs() {
        String tabs = SavedTabs.write(entries, this::urlOf, Tabs::pageTitle);
        int at = allTabs().indexOf(act.cur);
        if (tabs.equals(savedTabs) && at == savedTab) return;
        tabPrefs.edit().putString("tabs", tabs).putInt("tab", at).apply();
        savedTabs = tabs;
        savedTab = at;
    }

    List<Tab> allTabs() {
        List<Tab> out = new ArrayList<>();
        for (Object e : entries) out.addAll(tabsOf(e));
        return out;
    }

    static List<Tab> tabsOf(Object entry) {
        return entry instanceof Group ? ((Group) entry).tabs : Collections.singletonList((Tab) entry);
    }

    Group groupOf(Tab t) {
        for (Object e : entries) if (e instanceof Group && ((Group) e).tabs.contains(t)) return (Group) e;
        return null;
    }

    // the tab's WebView holds its page, so the WebView knows its url and title better than the Tab does
    static boolean live(Tab t) {
        return t.view != null && !t.blank;
    }

    // "" when the page has no title (yet)
    static String pageTitle(Tab t) {
        String title = live(t) ? t.view.getTitle() : t.title;
        return title == null ? "" : title;
    }

    String titleOf(Tab t) {
        String title = pageTitle(t);
        return title.isEmpty() ? urlOf(t) : title;
    }

    String urlOf(Tab t) {
        String url = live(t) ? t.view.getUrl() : null;
        if (url == null) url = t.url; // a new tab knows where it is going before its first page starts
        return url == null || url.isEmpty() ? HOME : url;
    }

    String groupTitle(Group g) {
        return g.name.isEmpty() ? act.getString(R.string.group_tab_count, g.tabs.size()) : g.name;
    }

    // first colour no open group uses yet, like Chrome
    int nextColor() {
        List<Integer> used = new ArrayList<>();
        for (Object e : entries) if (e instanceof Group) used.add(((Group) e).color);
        for (int c : Group.COLORS) if (!used.contains(c)) return c;
        return Group.COLORS[used.size() % Group.COLORS.length];
    }

    void restoreTabs() {
        savedTabs = tabPrefs.getString("tabs", "[]");
        savedTab = tabPrefs.getInt("tab", 0);
        entries.addAll(SavedTabs.read(savedTabs));
        List<Tab> all = allTabs();
        if (all.isEmpty()) newTab(HOME);
        else select(all.get(Math.max(0, Math.min(savedTab, all.size() - 1))));
    }

    void attach(Tab t, WebView v) {
        t.view = v;
        tabOf.put(v, t);
        act.blocker.requested.putIfAbsent(v, new ConcurrentHashMap<>()); // a popup keeps the counts hidden() started for it
    }

    // Desktop mode belongs to the tab, so each WebView it gets (after a sleep, say) is set up the same way.
    void applyDesktop(Tab t) {
        WebSettings s = t.view.getSettings();
        s.setUserAgentString(t.desktop ? Tab.DESKTOP_UA : null);
        s.setUseWideViewPort(t.desktop);
        s.setLoadWithOverviewMode(t.desktop);
    }

    // Destroys the tab's WebView, if it has one, and its page and memory go with it.
    void dropView(Tab t) {
        WebView v = t.view;
        if (v == null) return;
        tabOf.remove(v);
        act.blocker.requested.remove(v);
        t.view = null;
        t.blank = false;
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        v.destroy();
    }

    Tab newTab(String url) {
        return newTab(url, null, true);
    }

    Tab newTab(String url, Group group, boolean focus) {
        Tab t = new Tab(url, "");
        if (focus) attach(t, act.webs.createWebView());
        if (group != null && entries.contains(group)) group.tabs.add(t);
        else entries.add(t);
        if (focus) select(t);
        else {
            // Out of sight it waits asleep for a loading slot. A burst of links opened in the background would
            // otherwise all load at once in the one renderer.
            act.life.loadQueue.add(t);
            act.life.restSoon(); // restTabs starts it once a slot is free (see pumpLoads)
            act.switcher.updateTabUi();
            return t;
        }
        act.guard.appLoad(t.view, url);
        return t;
    }

    void select(Tab t) {
        if (t != act.cur) { // fullscreen video and the ad picker belong to the tab being left
            act.full.exitFullscreen();
            act.picker.stopPicker();
        }
        if (act.cur != null && act.cur != t && allTabs().contains(act.cur)) act.switcher.snapshot(act.cur);
        // A tab a link opened closes on back only while the user moves along links and back. Picking some
        // other tab turns both into ordinary kept tabs, where back leaves the app.
        if (act.cur != null && act.cur != t && openedFrom.get(t) != act.cur && openedFrom.get(act.cur) != t) {
            openedFrom.remove(act.cur);
            openedFrom.remove(t);
        }
        act.cur = t;
        act.life.wake(t); // a sleeping tab gets its WebView here
        act.web = t.view;
        act.frame.removeAllViews();
        act.frame.addView(act.web);
        act.bar.clearFocus();
        act.bar.setText(urlOf(t));
        act.progress.setVisibility(View.GONE);
        act.pull.setRefreshing(false);
        act.find.closeFind();
        act.switcher.updateTabUi();
    }

    void closeTab(Tab t) {
        closeTab(t, true);
    }

    // refresh false leaves updateTabUi to the caller, for closing many tabs at once
    void closeTab(Tab t, boolean refresh) {
        List<Tab> order = allTabs();
        int at = order.indexOf(t);
        Group g = groupOf(t);
        int inGroup = g == null ? -1 : g.tabs.indexOf(t);
        if (g != null) {
            g.tabs.remove(t);
            if (g.tabs.isEmpty()) entries.remove(g);
        } else entries.remove(t);
        act.switcher.thumbs.remove(t.id);
        act.images.lensExact.remove(t);
        openedFrom.remove(t);
        openedFrom.values().removeIf(o -> o == t); // tabs it opened become kept tabs, since back can't return to it
        act.switcher.selected.remove(t);
        dropView(t);
        act.life.recent.remove(t);
        act.life.busy.remove(t);
        act.life.loadQueue.remove(t);
        act.life.restSoon(); // if it was loading out of sight, a queued tab can take its slot
        if (t == act.life.shown) act.life.shown = null;
        if (t == act.cur) {
            act.cur = null;
            act.web = null;
        }
        if (entries.isEmpty()) newTab(HOME);
        else if (act.cur == null) {
            // Chrome stays inside the group when it can
            if (g != null && !g.tabs.isEmpty()) select(g.tabs.get(Math.min(inGroup, g.tabs.size() - 1)));
            else {
                order = allTabs();
                select(order.get(Math.min(at, order.size() - 1)));
            }
        } else if (refresh) act.switcher.updateTabUi();
    }

    void closeEntry(Object entry) {
        act.switcher.selected.remove(entry);
        List<Tab> gone = new ArrayList<>(tabsOf(entry));
        if (gone.contains(act.cur)) {
            // Land outside the entry first. Otherwise closeTab would select, and so load, each of its tabs in turn.
            List<Tab> order = allTabs();
            int first = order.indexOf(gone.get(0)), last = order.indexOf(gone.get(gone.size() - 1));
            if (last + 1 < order.size()) select(order.get(last + 1));
            else if (first > 0) select(order.get(first - 1));
            else newTab(HOME);
        }
        for (Tab t : gone) closeTab(t, false);
        act.switcher.updateTabUi();
    }

    void closeAllTabs() {
        for (Tab t : allTabs()) dropView(t);
        entries.clear();
        act.switcher.thumbs.clear();
        act.switcher.selected.clear();
        openedFrom.clear();
        act.images.lensExact.clear();
        act.life.recent.clear();
        act.life.busy.clear();
        act.life.loadQueue.clear();
        act.cur = act.life.shown = null;
        act.web = null;
        newTab(HOME);
        act.switcher.hideSwitcher();
    }

    // Groups the dragged entry with the one it was dropped on.
    void mergeEntries(Object dragged, Object target) {
        if (dragged == target) return;
        Group g;
        if (target instanceof Group) g = (Group) target;
        else if (dragged instanceof Group) {
            // a group dropped on a lone tab keeps its name and colour and takes the tab in
            g = (Group) dragged;
            entries.remove(g);
            entries.set(entries.indexOf(target), g);
            g.tabs.add(0, (Tab) target);
            act.switcher.updateTabUi();
            return;
        } else {
            g = new Group(nextColor());
            g.tabs.add((Tab) target);
            entries.set(entries.indexOf(target), g);
        }
        g.tabs.addAll(tabsOf(dragged));
        entries.remove(dragged);
        act.switcher.updateTabUi();
    }

    Group ensureGroup(Tab t) {
        Group g = groupOf(t);
        if (g != null) return g;
        g = new Group(nextColor());
        g.tabs.add(t);
        entries.set(entries.indexOf(t), g);
        act.switcher.updateTabUi();
        return g;
    }

    void removeFromGroup(Group g, Tab t) {
        int at = entries.indexOf(g);
        if (at < 0 || !g.tabs.remove(t)) return; // the group or the tab went while a menu was open
        entries.add(at + 1, t);
        if (g.tabs.isEmpty()) entries.remove(g);
        act.switcher.updateTabUi();
    }

    void ungroup(Group g) {
        int at = entries.indexOf(g);
        if (at < 0) return; // gone while its menu was open
        entries.remove(at);
        entries.addAll(at, g.tabs);
        if (act.switcher.openGroup == g) act.switcher.closeGroupSheet();
        act.switcher.updateTabUi();
    }

    // Closes a tab; if it was on screen, its opener comes back (selected first, so nothing in between counts as a tab switch).
    void closeToOpener(Tab tab) {
        Tab back = openedFrom.get(tab);
        if (tab == act.cur && back != null && allTabs().contains(back)) select(back);
        closeTab(tab);
    }
}
