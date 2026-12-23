package com.safebrowser;

import android.app.AlertDialog;
import android.net.Uri;
import android.os.Message;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import com.safebrowser.RedirectRules.Nav;
import com.safebrowser.RedirectRules.Verdict;

import static com.safebrowser.Hosts.baseDomain;
import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;

// The popup and redirect guard. Tapped popups and jumps to another site load first in a WebView kept out of sight;
// a hop to a blocked site ends there, and a landing on a site nobody picked gets a question before anything shows.
// It also checks where a form sent by POST took a tab. RedirectRules makes the decisions; this class runs them.
final class Guard {
    private final MainActivity act;

    Guard(MainActivity act) {
        this.act = act;
    }

    AlertDialog redirectAsk;

    // a redirect question is on screen; pages that keep firing jumps get one question
    private boolean asking() {
        return redirectAsk != null && redirectAsk.isShowing();
    }

    // WebViews that follow a link's hops out of sight before anything is shown (see openPopup and checkJump)
    final Map<WebView, Pending> pending = new HashMap<>();
    // popup tabs the user has not touched yet; one that jumps to a blocked site gets closed
    final Set<Tab> untouched = Collections.newSetFromMap(new WeakHashMap<>());
    final Map<Tab, String> tapped = new WeakHashMap<>(); // site of the link last tapped in each tab

    static class Pending {
        Tab opener; // null when a page still out of sight opened it
        boolean popup; // true: becomes a tab; false: checks where a tab is being sent
        final Set<String> sites = new HashSet<>(); // landing on one of these needs no question
        String landed; // last page that actually loaded
        int seq, hops;
        boolean asking;
        AlertDialog dialog;
        WebView from; // the WebView whose page started this
        String source = ""; // the site of that page, for the user's "always go" pairs (see AlwaysGo)
        Set<String> finger; // sites of the link or form under the user's finger when it started (see Fingers.noteFingerTarget)
        // where the opener was when the check started; land() gives up if the user has moved on since
        String openerUrl;
        int openerIndex = -1;
    }

    // Loads the app starts itself (address bar, bookmarks, a link from another app, a tab coming back, a jump the user
    // approved) are the user's pick, so their server redirects need no question. Trust ends when a page commits, when
    // the load is blocked or turns out to be a download, or when the page sends a form (the network thread sees that).
    final Set<WebView> appLoads = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    // the last main-frame POST each WebView sent, written from the network thread (see postedJump)
    final Map<WebView, String> posted = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<WebView, Nav> committed = new WeakHashMap<>(); // the page each tab's WebView last showed
    // tabs land() sent to a page the hidden check had just loaded, from cache; the mode goes back once it commits
    final Set<WebView> landing = Collections.newSetFromMap(new WeakHashMap<>());

    // a hidden WebView is following where this tab is being sent (see checkJump)
    boolean checking(Tab tab) {
        for (Pending p : pending.values()) if (!p.popup && p.opener == tab) return true;
        return false;
    }

    // Tapped popups load in a WebView kept out of sight and become a tab only once they settle on a site that
    // is not blocked, so a loader page ("Wait a moment, loading...") that jumps to a blocked site never shows.
    boolean openPopup(WebView opener, Message msg) {
        // two popups per tab at a time: a link with target=_blank often comes with an ad that a click handler opens
        // first, and follow() keeps the one under the finger. A page that opens a stack of them gets the first two.
        if (popupsOf(opener, act.tabs.tabOf.get(opener)).size() >= 2) return false;
        WebView v = hidden(opener, true);
        ((WebView.WebViewTransport) msg.obj).setWebView(v);
        msg.sendToTarget();
        return true;
    }

    // Popups still loading out of sight that this tab (or, for a WebView that is not a tab, this WebView) opened.
    private List<WebView> popupsOf(WebView from, Tab tab) {
        List<WebView> out = new ArrayList<>();
        for (Map.Entry<WebView, Pending> e : pending.entrySet()) {
            Pending p = e.getValue();
            if (p.popup && (tab != null ? p.opener == tab : p.from == from)) out.add(e.getKey());
        }
        return out;
    }

    // A tab is being sent to another site by a redirect or a script. Follow the hops out of sight first,
    // so a chain that ends on a blocked site stops without a question.
    // gesture: a tap started it, so ending up where the finger pointed needs no question either
    void checkJump(WebView view, String url, boolean gesture) {
        Tab tab = act.tabs.tabOf.get(view);
        if (tab == null) return;
        if (asking()) return; // pages that keep firing jumps get one question
        if (checking(tab)) return; // one check per tab at a time
        WebView v = hidden(view, false);
        Pending p = pending.get(v);
        String site = tapped.get(tab);
        if (site != null && !site.isEmpty()) p.sites.add(site);
        Set<String> finger = gesture ? act.fingers.fingerSites(tab) : null;
        if (finger != null) p.sites.addAll(finger);
        v.loadUrl(url);
    }

    // A full WebView attached behind the page and fully transparent, so loader scripts run as if it were on screen.
    private WebView hidden(WebView from, boolean popup) {
        WebView v = act.webs.createWebView();
        // in the opener's mode, so a popup in a desktop-mode tab gets the desktop page, and a checked jump caches the
        // page its tab will take (see land)
        if (Tab.DESKTOP_UA.equals(from.getSettings().getUserAgentString())) WebViews.setDesktop(v, true);
        Pending p = new Pending();
        p.opener = act.tabs.tabOf.get(from);
        p.popup = popup;
        p.from = from;
        p.finger = popup ? act.fingers.fingerSites(p.opener) : null;
        p.openerUrl = from.getUrl();
        p.openerIndex = from.copyBackForwardList().getCurrentIndex();
        String site = siteOf(from.getUrl());
        if (!site.isEmpty()) p.sites.add(site);
        p.source = site;
        pending.put(v, p);
        act.blocker.requested.put(v, new ConcurrentHashMap<>());
        v.setAlpha(0);
        v.setFocusable(false);
        v.setFocusableInTouchMode(false);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ((ViewGroup) act.findViewById(android.R.id.content)).addView(v, 0,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        capLater(v, p, CAP_TRIES);
        return v;
    }

    // One hop of a hidden WebView: anything blocked ends it; anything else may load and restarts the quiet wait.
    boolean follow(WebView v, Pending p, String url, boolean redirect) {
        Uri u = Uri.parse(url);
        if ("about".equals(u.getScheme())) return true;
        String host = u.getHost();
        Verdict hop = RedirectRules.hop(isWeb(u), act.blocker.isUserBlocked(host), act.blocker.lists.isAd(host));
        if (hop == Verdict.BLOCK_APP) {
            // a tapped link that opens a new window straight into another app (target=_blank on a tel: or intent:
            // link) gets the same question as one that opens in the tab
            WebView o = p.opener == null ? null : p.opener.view;
            if (!(p.popup && p.hops == 0 && !redirect && o != null && act.links.open(o, p.opener, u, true)))
                act.blocked(act.getString(R.string.blocked_app_link, u.getScheme()));
        } else if (hop == Verdict.BLOCK_USER) act.blocked(act.getString(R.string.blocked_user_site, baseDomain(host)));
        else if (hop == Verdict.BLOCK_AD) act.blocked(act.getString(R.string.blocked_ad_link, baseDomain(host)));
        else {
            // the link a popup opened with is the user's pick, if it is the link under the finger; where it
            // bounces after that is not
            String site = siteOf(url);
            if (p.popup && p.hops == 0 && !redirect && !site.isEmpty()) {
                List<WebView> others = popupsOf(p.from, p.opener);
                others.remove(v);
                if (p.finger != null && p.finger.contains(site)) {
                    p.sites.add(site);
                    for (WebView o : others) discard(o); // an ad a click handler opened along with the link
                } else if (!others.isEmpty()) {
                    discard(v); // the other popup may be the link that was tapped; one popup asks at most
                    return false;
                }
            }
            p.hops++;
            p.seq++;
            return true;
        }
        drop(v);
        return false;
    }

    // A hidden page is decided once it has been quiet this long; a loader page may still jump somewhere by script.
    static final long QUIET_MS = 1200;
    // A hidden page that never goes quiet is looked at every CAP_MS, CAP_TRIES times, then opened or given up.
    private static final long CAP_MS = 5000;
    private static final int CAP_TRIES = 3;

    void settleLater(WebView v, Pending p, long ms) {
        int seq = ++p.seq;
        act.ui.postDelayed(() -> {
            if (pending.get(v) == p && p.seq == seq && !p.asking) settle(v, p);
        }, ms);
    }

    // Pages that never go quiet (endless loaders, slow networks) still get decided: open what loaded, or give up.
    private void capLater(WebView v, Pending p, int tries) {
        act.ui.postDelayed(() -> {
            if (pending.get(v) != p || p.asking) return;
            if (p.landed != null) settle(v, p);
            else if (tries > 1) capLater(v, p, tries - 1);
            else {
                if (p.popup) act.toast(R.string.guard_link_failed);
                discard(v);
            }
        }, CAP_MS);
    }

    // The hidden WebView went quiet: open it, or ask first when it ended up on a site nobody picked.
    private void settle(WebView v, Pending p) {
        String url = p.landed;
        if (url == null) return; // nothing loaded yet; capLater decides
        String host = Uri.parse(url).getHost(), to = siteOf(url);
        Verdict end = RedirectRules.landing(p.sites, p.source, to, host != null, asking(), always());
        if (end == Verdict.GO) {
            land(v, p);
            return;
        }
        if (end == Verdict.DROP) {
            drop(v);
            return;
        }
        p.asking = true;
        // the host big, the whole address small, and buttons that say what each one does (a popup opens a tab;
        // a jump moves the tab it came from)
        Ask a = new Ask(act).text(act.getString(p.popup ? R.string.guard_popup_lead : R.string.guard_jump_lead), host, url)
                .main(act.getString(p.popup ? R.string.guard_popup_go : R.string.guard_jump_go), () -> land(v, p));
        if (canAlways(p.source, to))
            a.answer(act.getString(p.popup ? R.string.guard_popup_always : R.string.guard_jump_always, p.source), () -> {
                addAlways(p.source, to);
                land(v, p);
            });
        p.dialog = redirectAsk = a
                .answer(act.getString(p.popup ? R.string.guard_popup_stay : R.string.guard_jump_stay), () -> drop(v))
                .answer(act.getString(p.popup ? R.string.guard_popup_block : R.string.guard_jump_block, baseDomain(host)), () -> {
                    act.blocker.blockSite(host);
                    drop(v);
                })
                .onCancel(() -> drop(v))
                .show();
    }

    // The user's "always go" pairs, read once from the prefs. Main thread only.
    private AlwaysGo always;

    AlwaysGo always() {
        if (always == null) always = AlwaysGo.read(act.load("alwaysGo"));
        return always;
    }

    void saveAlways() {
        act.save("alwaysGo", always().write());
    }

    // "Always go" is offered only between two different sites the guard can name.
    private static boolean canAlways(String from, String to) {
        return !from.isEmpty() && !to.isEmpty() && !from.equals(to);
    }

    private void addAlways(String from, String to) {
        if (!always().add(from, to)) return;
        saveAlways();
        act.toast(act.getString(R.string.guard_always_done, from, to));
    }

    // "Go": a popup becomes a tab; a checked jump goes ahead in its tab, straight to where the hops ended.
    private void land(WebView v, Pending p) {
        if (pending.get(v) != p) return;
        if (p.popup) {
            pending.remove(v);
            act.progress.setVisibility(View.GONE);
            adoptTab(v, p.opener);
            return;
        }
        String url = p.landed;
        discard(v);
        if (p.opener == null || !act.tabs.allTabs().contains(p.opener)) return;
        WebView o = p.opener.view;
        if (o != null) {
            // the check ran a while; if the user went to another page or back in the meantime, stay there
            // (same place in history and same site: a page that only rewrote its address with replaceState still counts)
            if (o.copyBackForwardList().getCurrentIndex() != p.openerIndex || !siteOf(o.getUrl()).equals(siteOf(p.openerUrl))) {
                act.toast(R.string.guard_page_moved);
                return;
            }
            untouched.remove(p.opener);
            // the hidden WebView has just loaded this page, so take it from the cache; the commit sets the mode back
            o.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
            landing.add(o);
            appLoad(o, url);
            return;
        }
        untouched.remove(p.opener);
        // asleep after all (restTabs keeps a tab whose jump is being checked, so this is rare): it opens there when shown
        p.opener.url = url;
        p.opener.title = "";
        p.opener.state = null;
    }

    // A popup that already loaded out of sight becomes a tab next to the one that opened it.
    private void adoptTab(WebView w, Tab opener) {
        if (w.getParent() != null) ((ViewGroup) w.getParent()).removeView(w);
        w.setAlpha(1);
        w.setFocusable(true);
        w.setFocusableInTouchMode(true);
        w.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        String url = w.getUrl();
        Tab t = new Tab(url == null ? "" : url, "");
        act.tabs.attach(t, w);
        // its page has loaded already, so the tab takes the mode the WebView has rather than its opener's
        t.desktop = Tab.DESKTOP_UA.equals(w.getSettings().getUserAgentString());
        committed.put(w, navOf(w, url));
        boolean open = opener != null && act.tabs.allTabs().contains(opener);
        Group g = open ? act.tabs.groupOf(opener) : null;
        if (g != null) g.tabs.add(t);
        else act.tabs.entries.add(t);
        if (open) act.tabs.openedFrom.put(t, opener);
        untouched.add(t);
        act.tabs.select(t);
        if (w.getProgress() == 100 && url != null) act.webs.pageDone(w, url);
    }

    void discard(WebView v) {
        Pending p = pending.remove(v);
        if (p == null) return;
        if (p.dialog != null && p.dialog.isShowing()) p.dialog.dismiss();
        if (p.popup) act.progress.setVisibility(View.GONE);
        act.blocker.requested.remove(v);
        v.stopLoading();
        // View.post never runs on a view that is not attached, so go through the main looper
        act.ui.post(() -> WebViews.destroy(v));
    }

    // A check that ends blocked or declined also closes the popup tab it came from, if nobody touched that tab.
    void drop(WebView v) {
        Pending p = pending.get(v);
        discard(v);
        if (p != null && !p.popup) leaveIfUntouched(p.opener);
    }

    // A popup tab nobody touched that tries to leave for a blocked site was only a loader: close it, back to its opener.
    void leaveIfUntouched(Tab tab) {
        if (tab == null || !untouched.remove(tab)) return;
        act.ui.post(() -> {
            if (!act.tabs.allTabs().contains(tab)) return;
            act.tabs.closeToOpener(tab);
        });
    }

    // A load the app starts itself; its server redirects pass without a question (see appLoads).
    void appLoad(WebView v, String url) {
        appLoads.add(v);
        v.loadUrl(url);
    }

    // Back or forward in a tab's history because the user asked (the back key, the menu). A page that has to be
    // fetched again may redirect on the way, and like an app load that needs no question.
    void appHistory(WebView v, int steps) {
        if (!v.canGoBackOrForward(steps)) return;
        appLoads.add(v);
        v.goBackOrForward(steps);
    }

    private static Nav navOf(WebView v, String url) {
        android.webkit.WebBackForwardList list = v.copyBackForwardList();
        int i = list.getCurrentIndex(), n = list.getSize();
        return new Nav(siteOf(url), i, n, i + 1 < n ? list.getItemAtIndex(i + 1).getUrl() : null);
    }

    // A form sent by POST never reaches shouldOverrideUrlLoading, so an ad script could submit one to another site
    // and no question would come up. Runs as a tab commits a page. A POST that took the tab to another site, with no
    // form button under the finger, gets a question over the page it brought up, which stays meanwhile: loading the
    // address again without the form would break card checks (3-D Secure) and sign-ins that post back to a site.
    void postedJump(WebView view, Tab tab, String url) {
        appLoads.remove(view); // a page committed, so the trust an app load gave its redirects ends
        String post = posted.remove(view);
        Nav now = navOf(view, url), before = committed.put(view, now);
        if (!RedirectRules.postedAway(post, url, before, now)) return;
        String host = Uri.parse(url).getHost();
        Verdict next = RedirectRules.afterPost(act.blocker.isUserBlocked(host), act.blocker.lists.isAd(host), act.fingers.fingerOn(tab, now.site),
                always().allows(before.site, now.site), asking());
        if (next == Verdict.BLOCK_USER || next == Verdict.BLOCK_AD) { // the request itself got an empty page (shouldInterceptRequest)
            act.blocked(next == Verdict.BLOCK_USER ? act.getString(R.string.blocked_user_site, baseDomain(host)) : act.getString(R.string.blocked_ad_link, baseDomain(host)));
            undoPost(view, tab, now.index);
            return;
        }
        if (next == Verdict.GO) return;
        if (next == Verdict.DROP) { // pages that keep firing jumps get one question
            undoPost(view, tab, now.index);
            return;
        }
        String from = before.site;
        Ask a = new Ask(act).text(act.getString(R.string.guard_post_lead), host, url).note(act.getString(R.string.guard_post_why))
                .main(act.getString(R.string.guard_post_go), () -> {
                });
        if (canAlways(from, now.site)) a.answer(act.getString(R.string.guard_post_always, from), () -> addAlways(from, now.site));
        redirectAsk = a
                .answer(act.getString(R.string.guard_post_back), () -> undoPost(view, tab, now.index))
                .answer(act.getString(R.string.guard_post_block, baseDomain(host)), () -> {
                    act.blocker.blockSite(host);
                    undoPost(view, tab, now.index);
                })
                .onCancel(() -> undoPost(view, tab, now.index))
                .show();
    }

    // Takes a tab off the page a form sent it to, unless the user has moved on since. A popup tab nobody touched closes.
    private void undoPost(WebView view, Tab tab, int index) {
        if (!act.tabs.allTabs().contains(tab) || tab.view != view || view.copyBackForwardList().getCurrentIndex() != index) return;
        if (untouched.contains(tab)) leaveIfUntouched(tab);
        else if (view.canGoBack()) view.goBack();
        else view.loadUrl("about:blank");
    }
}
