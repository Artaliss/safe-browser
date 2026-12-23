package com.safebrowser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

// Plain-Java decisions for AppPages: which entries of the user's block list stop a host, how far back the
// back button goes from an error page, and when two addresses are the same page.
final class PageRules {
    private PageRules() {
    }

    // Every entry of the list that blocks the host: the host itself and each domain above it that is listed,
    // the way Hosts.listed matches them. Unblocking a page takes all of them off.
    static List<String> entriesFor(String host, Collection<String> list) {
        List<String> found = new ArrayList<>();
        String h = host == null ? null : PublicSuffix.normalize(host);
        if (h == null || h.isEmpty()) return found;
        while (true) {
            if (list.contains(h)) found.add(h);
            int dot = h.indexOf('.');
            if (dot < 0) return found;
            h = h.substring(dot + 1);
        }
    }

    // A failed load leaves an entry for its address in the tab's history, and the error page comes after it.
    // Going back to that entry would only try the address again, so back skips it and any others right
    // before it with the same address. urls is the history, index the error page's place in it. 0 means
    // nothing is left behind them.
    static int backSteps(List<String> urls, int index, String failed) {
        int i = index - 1;
        while (i >= 0 && same(urls.get(i), failed)) i--;
        return i < 0 ? 0 : index - i;
    }

    // Whether "ลองใหม่" can go back onto the failed entry and load it again in its place, which keeps one history
    // entry for the address. Otherwise it is loaded as a new page.
    static boolean retryInPlace(List<String> urls, int index, String failed) {
        return index > 0 && same(urls.get(index - 1), failed);
    }

    // The same page: equal apart from a #fragment and one trailing slash.
    static boolean same(String a, String b) {
        if (a == null || b == null) return false;
        return trim(a).equals(trim(b));
    }

    private static String trim(String u) {
        int hash = u.indexOf('#');
        if (hash >= 0) u = u.substring(0, hash);
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }
}
