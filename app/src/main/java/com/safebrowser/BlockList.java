package com.safebrowser;

import org.json.JSONArray;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// The hosts the app blocks: its own ad list, and the sites the user blocked by hand. Plain Java.
final class BlockList {
    // from res/raw/adhosts.txt; filled once in onCreate, before any WebView exists, and only read after that
    final Set<String> ads = new HashSet<>();
    // sites the user blocked by hand; read from the WebView network thread too
    final Set<String> mine = ConcurrentHashMap.newKeySet();

    boolean isAd(String host) {
        return Hosts.listed(host, ads);
    }

    boolean isMine(String host) {
        return Hosts.listed(host, mine);
    }

    // the user's list or the app's
    boolean blocks(String host) {
        return isMine(host) || isAd(host);
    }

    // A saved list from a build before the Public Suffix List: hosts in the form they are stored in now, each
    // once. Some sites were saved with their "www." (a block meant for abc.to was saved as www.abc.to), and some
    // kept upper case or a trailing dot.
    static JSONArray migrate(JSONArray old) {
        JSONArray hosts = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < old.length(); i++) {
            String h = PublicSuffix.normalize(old.optString(i).trim());
            if (h.startsWith("www.") && Hosts.baseDomain(h).equals(h.substring(4))) h = h.substring(4);
            if (!h.isEmpty() && seen.add(h)) hosts.put(h);
        }
        return hosts;
    }
}
