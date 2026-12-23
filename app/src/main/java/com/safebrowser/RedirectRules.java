package com.safebrowser;

import java.util.Set;

/**
 * The redirect guard's decisions, kept apart from the WebViews they act on so the unit tests can run them.
 * A site is a registrable domain from Hosts.siteOf, and "" means the URL had no host.
 */
final class RedirectRules {
    private RedirectRules() {
    }

    enum Verdict {
        GO, // let it load
        ASK, // ask the user first
        DROP, // stop it without a question
        BLOCK_APP, // a link into another app
        BLOCK_USER, // a site on the user's block list
        BLOCK_AD // a host on the app's ad list
    }

    // Where a tab's WebView is in its history after a page commits.
    static final class Nav {
        final String site, forward; // forward: the URL one step ahead in history, if there is one
        final int index, size;

        Nav(String site, int index, int size, String forward) {
            this.site = site;
            this.index = index;
            this.size = size;
            this.forward = forward;
        }
    }

    // A tap is the user's pick only when it goes where the link (or form) under the finger points. A page that
    // sends every tap to an ad, whatever was under the finger, gets the same question as a script jump.
    // finger: the sites under the finger in the tab's last tap, or null when there was no recent tap
    static boolean picked(boolean gesture, boolean redirect, Set<String> finger, String site) {
        return gesture && !redirect && finger != null && finger.contains(site);
    }

    // A tab's own navigation from site `from` to `site`. True when it must be followed out of sight first: it goes
    // to another site and the user didn't pick it. A server redirect passes when it heads for the site last
    // tapped in the tab, or when it follows a load the app started itself (appLoad).
    static boolean needsCheck(String from, String site, boolean redirect, boolean picked, String tapped, boolean appLoad) {
        return !picked && !from.isEmpty() && !from.equals(site) && !(redirect && (site.equals(tapped) || appLoad));
    }

    // One hop of a page followed out of sight: anything blocked ends the check.
    static Verdict hop(boolean web, boolean userBlocked, boolean ad) {
        if (!web) return Verdict.BLOCK_APP;
        if (userBlocked) return Verdict.BLOCK_USER;
        if (ad) return Verdict.BLOCK_AD;
        return Verdict.GO;
    }

    // The page followed out of sight went quiet on landedSite. It goes ahead when someone picked that site.
    // Otherwise the user is asked, unless the page has no host or a question is up already: pages that keep
    // firing jumps get one question.
    static Verdict landing(Set<String> picked, String landedSite, boolean hasHost, boolean asking) {
        return landing(picked, "", landedSite, hasHost, asking, null);
    }

    // The same, where the user may also have said to always go from site `from` to landedSite ("ไปเสมอ").
    static Verdict landing(Set<String> picked, String from, String landedSite, boolean hasHost, boolean asking, AlwaysGo always) {
        if (picked.contains(landedSite) || (always != null && always.allows(from, landedSite))) return Verdict.GO;
        if (!hasHost || asking) return Verdict.DROP;
        return Verdict.ASK;
    }

    // A tab committed url, and the last form it sent by POST went to post. True when that form took the tab on
    // to another site. Going back or forward onto a page that came from a form sends it again, but the user
    // asked for that.
    static boolean postedAway(String post, String url, Nav before, Nav now) {
        if (post == null || !Urls.noFragment(url).equals(Urls.noFragment(post)) || before == null || before.site.isEmpty()
                || now.site.isEmpty() || before.site.equals(now.site)) return false;
        return !(now.index < before.index || (now.index == before.index + 1 && now.size == before.size && url.equals(before.forward)));
    }

    // What happens to such a page: blocked hosts go back at once, a form under the finger was the user's pick,
    // and otherwise the user is asked, unless a question is up already.
    static Verdict afterPost(boolean userBlocked, boolean ad, boolean picked, boolean asking) {
        return afterPost(userBlocked, ad, picked, false, asking);
    }

    // The same, where always says the user chose "ไปเสมอ" for this pair of sites before. A block still wins.
    static Verdict afterPost(boolean userBlocked, boolean ad, boolean picked, boolean always, boolean asking) {
        if (userBlocked) return Verdict.BLOCK_USER;
        if (ad) return Verdict.BLOCK_AD;
        if (picked || always) return Verdict.GO;
        if (asking) return Verdict.DROP;
        return Verdict.ASK;
    }
}
