package com.safebrowser;

import org.json.JSONArray;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// The hosts the app blocks: the ad lists (see FilterStore), and the sites the user blocked by hand. Plain Java.
final class BlockList {
    // res/raw/adhosts.txt as plain hosts, for the page cleaner (ad_clean.js); the downloaded lists are far too big
    // to go into pages. Filled once in onCreate, before any WebView exists, and only read after that.
    final Set<String> ads = new HashSet<>();
    // sites the user blocked by hand; read from the WebView network thread too
    final Set<String> mine = ConcurrentHashMap.newKeySet();
    // sites where the user turned the ad lists off; read from the network thread too
    final Set<String> off = ConcurrentHashMap.newKeySet();
    // the ad lists, built-in and downloaded; null in unit tests that only fill ads
    volatile FilterStore filters;

    boolean isAd(String host) {
        return isAd(host, null);
    }

    /**
     * Whether the ad lists block a request to host from a page on pageSite (a registrable domain, or null when no
     * page is known). On a site where the user turned the lists off nothing counts as an ad.
     */
    boolean isAd(String host, String pageSite) {
        if (pageSite != null && off.contains(pageSite)) return false;
        FilterStore f = filters;
        return f == null ? Hosts.listed(host, ads) : f.hosts().blocks(host, pageSite);
    }

    boolean isMine(String host) {
        return Hosts.listed(host, mine);
    }

    // the user's list or the app's
    boolean blocks(String host) {
        return blocks(host, null);
    }

    boolean blocks(String host, String pageSite) {
        return isMine(host) || isAd(host, pageSite);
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
