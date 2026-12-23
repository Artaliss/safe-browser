package com.safebrowser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// The recently closed list: the last MAX closings, newest first. Each item is one closed tab or a whole closed
// group, with where it was, so it can go back to the same place. UndoClose shows the list and puts tabs back.
// Plain Java.
//
// The "closed" pref keeps it as a JSON array, one object per item: "t" the tabs as SavedTabs writes them, "a"
// the place among the switcher's entries, "w" the time of the close in milliseconds. A tab that was in a group,
// and a whole group, also have "g" the group's id, "n" its name and "c" its colour; a tab in a group has "i",
// its place in the group, and a whole group has "all": true.
final class RecentlyClosed {
    static final int MAX = 25;

    static final class Item {
        // While the app runs these are the closed Tab objects themselves, which keep their back history; read
        // from the pref, they are new tabs with only an address, a title and the desktop flag.
        final List<Tab> tabs = new ArrayList<>();
        boolean wholeGroup;
        long groupId; // 0 for a tab that was not in a group
        String groupName = "";
        int groupColor;
        int at; // place of the tab, or of its group, among the switcher's entries
        int inGroup; // place of the tab in its group
        long time;
        // only in memory, for the undo bar
        // Tabs.openedFrom pairs (link tab -> tab with the link) that touch its tabs, so that after an undo back
        // closes a link's tab again and returns to the page with the link
        final Map<Tab, Tab> links = new HashMap<>();
        Tab showing; // the tab of this item that was on screen, which an undo brings back there
    }

    final List<Item> items = new ArrayList<>(); // newest first

    // Puts the item at the top and returns the items that fell off the end.
    List<Item> add(Item item) {
        items.add(0, item);
        List<Item> gone = new ArrayList<>();
        while (items.size() > MAX) gone.add(items.remove(items.size() - 1));
        return gone;
    }

    boolean holds(Tab t) {
        for (Item i : items) if (i.tabs.contains(t)) return true;
        return false;
    }

    Set<Long> ids() {
        Set<Long> out = new HashSet<>();
        for (Item i : items) for (Tab t : i.tabs) out.add(t.id);
        return out;
    }

    String write() {
        JSONArray out = new JSONArray();
        try {
            for (Item i : items) {
                JSONArray tabs = new JSONArray();
                for (Tab t : i.tabs) tabs.put(SavedTabs.tab(t.url, t.title, t.id, t.desktop, t.openerId));
                JSONObject o = new JSONObject().put("t", tabs).put("a", i.at).put("w", i.time);
                if (i.groupId != 0) {
                    o.put("g", Long.toString(i.groupId, 36)).put("n", i.groupName).put("c", i.groupColor);
                    if (i.wholeGroup) o.put("all", true);
                    else o.put("i", i.inGroup);
                }
                out.put(o);
            }
        } catch (JSONException ignored) {
        }
        return out.toString();
    }

    // An item with no tabs, or anything that doesn't parse, is skipped.
    static RecentlyClosed read(String json) {
        RecentlyClosed r = new RecentlyClosed();
        JSONArray in;
        try {
            in = new JSONArray(json);
        } catch (JSONException e) {
            return r;
        }
        for (int k = 0; k < in.length() && r.items.size() < MAX; k++) {
            JSONObject o = in.optJSONObject(k);
            JSONArray tabs = o == null ? null : o.optJSONArray("t");
            if (tabs == null) continue;
            Item i = new Item();
            for (int j = 0; j < tabs.length(); j++) i.tabs.add(SavedTabs.readTab(tabs, j));
            if (i.tabs.isEmpty()) continue;
            i.at = Math.max(0, o.optInt("a"));
            i.time = o.optLong("w");
            i.groupId = SavedTabs.id(o.optString("g"));
            if (i.groupId != 0) {
                i.groupName = o.optString("n");
                i.groupColor = o.optInt("c", Group.COLORS[0]);
                i.wholeGroup = o.optBoolean("all");
                i.inGroup = Math.max(0, o.optInt("i"));
            }
            r.items.add(i);
        }
        return r;
    }
}
