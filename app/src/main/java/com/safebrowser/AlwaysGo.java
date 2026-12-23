package com.safebrowser;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Pairs of sites the user said a jump may always take, from one site to another, with "ไปเสมอ" in the redirect
 * guard's question. A pair works in its own direction only, and only from that source: news.com to shop.com says
 * nothing about shop.com to news.com, or about other.com to shop.com. A blocked or listed host still never loads,
 * since the guard stops those on the way, before it decides about the landing. Plain Java.
 */
final class AlwaysGo {
    // "from to", sorted, so the block-list screen lists them in order
    private final TreeSet<String> pairs = new TreeSet<>();

    private static String key(String from, String to) {
        return from + " " + to;
    }

    boolean allows(String from, String to) {
        return from != null && to != null && !from.isEmpty() && !to.isEmpty() && pairs.contains(key(from, to));
    }

    // False when there is nothing to keep: no site on one side, or the same site on both.
    boolean add(String from, String to) {
        if (from == null || to == null || from.isEmpty() || to.isEmpty() || from.equals(to) || from.contains(" ") || to.contains(" "))
            return false;
        pairs.add(key(from, to));
        return true;
    }

    void remove(String from, String to) {
        pairs.remove(key(from, to));
    }

    // every pair as {from, to}
    List<String[]> list() {
        List<String[]> out = new ArrayList<>();
        for (String p : pairs) out.add(p.split(" ", 2));
        return out;
    }

    int size() {
        return pairs.size();
    }

    // saved as [["news.com", "shop.com"], ...]; entries that don't fit that shape are skipped
    static AlwaysGo read(JSONArray saved) {
        AlwaysGo a = new AlwaysGo();
        for (int i = 0; i < saved.length(); i++) {
            JSONArray p = saved.optJSONArray(i);
            if (p != null) a.add(p.optString(0, ""), p.optString(1, ""));
        }
        return a;
    }

    JSONArray write() {
        JSONArray out = new JSONArray();
        for (String[] p : list()) out.put(new JSONArray().put(p[0]).put(p[1]));
        return out;
    }
}
