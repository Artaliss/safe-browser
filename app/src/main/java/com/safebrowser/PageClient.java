package com.safebrowser;

import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.webkit.SafeBrowsingResponse;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import static com.safebrowser.Hosts.baseDomain;
import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;

// Loading: where a tab may go, what a page may fetch, and what happens as a page starts, commits and finishes.
final class PageClient extends WebViewClient {
    private final MainActivity act;

    PageClient(MainActivity act) {
        this.act = act;
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
        if (!req.isForMainFrame()) return false;
        Uri to = req.getUrl();
        act.pages.mainRequest(view, to.toString()); // see AppPages.sslFailed
        Guard.Pending p = act.guard.pending.get(view);
        if (p != null) return !act.guard.follow(view, p, to.toString(), req.isRedirect());
        Tab tab = act.tabs.tabOf.get(view);
        if (tab == null) return true; // a WebView on its way out (see discard): it goes nowhere
        if (act.images.lensExactTab(view, to.toString())) return true;
        if (AppAction.SCHEME.equalsIgnoreCase(to.getScheme())) { // a button on one of the app's own pages
            act.pages.onLink(view, tab, to.toString());
            return true;
        }
        if (!isWeb(to)) return act.links.open(view, tab, to, req.hasGesture()) || stop(view, tab, act.getString(R.string.blocked_app_link, to.getScheme()));
        String from = siteOf(view.getUrl()), site = siteOf(to.toString());
        // redirects are only stopped for sites on the user's blacklist; a tap on a link to one opens the page that
        // says so (see AppPages.blockedPage), while a script's or an ad's jump there just stops
        if (act.blocker.isUserBlocked(to.getHost())) {
            if (RedirectRules.picked(req.hasGesture(), req.isRedirect(), act.fingers.fingerSites(tab), site)) return false;
            return stop(view, tab, act.getString(R.string.blocked_user_site, baseDomain(to.getHost())));
        }
        // a redirect, or a script jumping without a tap, to another site: follow it out of sight, then block or ask
        if (!req.isRedirect()) act.guard.appLoads.remove(view); // a new navigation ends the trust an app load gave its redirects
        boolean picked = RedirectRules.picked(req.hasGesture(), req.isRedirect(), act.fingers.fingerSites(tab), site);
        if (picked) act.guard.tapped.put(tab, site);
        if (RedirectRules.needsCheck(from, site, req.isRedirect(), picked, act.guard.tapped.get(tab), act.guard.appLoads.contains(view))) {
            act.guard.checkJump(view, to.toString(), req.hasGesture());
            return true;
        }
        return false;
    }

    // A tab's own navigation that was blocked: says so, and closes a tab that a link opened for nothing else.
    private boolean stop(WebView view, Tab tab, String why) {
        act.blocked(why);
        act.guard.appLoads.remove(view);
        act.guard.leaveIfUntouched(tab);
        return true;
    }

    @Override
    public void onPageStarted(WebView view, String url, Bitmap icon) {
        Guard.Pending p = act.guard.pending.get(view);
        if (p != null) {
            // a page committed (after any server redirects): check it too, and remember it as the landing
            // with no hop seen before it, the first page is the link itself, so it counts as the user's pick
            if (!url.startsWith("about:") && act.guard.follow(view, p, url, p.hops > 0)) {
                p.landed = url;
                act.blocker.pageStarted(view, url);
            }
            return;
        }
        if (act.images.lensExactTab(view, url)) {
            view.stopLoading();
            return;
        }
        if (act.pages.started(view, url)) return; // one of the app's own pages, no page of the site
        Tab tab = act.tabs.tabOf.get(view);
        if (tab != null && tab.blank) { // something loaded into a blank tab, from the address bar say
            tab.blank = tab.held = false;
            tab.state = null;
        }
        if (tab != null) act.guard.postedJump(view, tab, url);
        if (tab != null) act.textSizes.apply(view, url);
        if (act.guard.landing.remove(view)) view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT); // see land()
        if (tab != null) act.jsDialogs.dialogCount.remove(tab); // a new page gets a fresh allowance of alerts
        if (view == act.web && !act.bar.hasFocus()) act.bar.setText(url);
        act.blocker.pageStarted(view, url);
    }

    @Override
    public void onSafeBrowsingHit(WebView view, WebResourceRequest req, int threat, SafeBrowsingResponse cb) {
        // false: don't send Google a report about this visit
        cb.backToSafety(false);
        act.blocked(act.getString(R.string.blocked_unsafe, req.getUrl().getHost()));
        if (act.guard.pending.containsKey(view)) act.guard.drop(view);
        else act.guard.leaveIfUntouched(act.tabs.tabOf.get(view)); // a popup tab nobody touched has nothing safe to go back to
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
        WebResourceResponse r = act.pages.serve(view, req);
        if (r != null) return r;
        r = act.blocker.intercept(view, req);
        if (r != null && req.isForMainFrame() && act.blocker.isUserBlocked(req.getUrl().getHost())) return act.pages.blockedPage(view, req);
        return r;
    }

    @Override
    public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
        if (req.isForMainFrame())
            act.pages.loadFailed(view, req.getUrl().toString(), err.getErrorCode(), String.valueOf(err.getDescription()));
    }

    @Override
    public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
        handler.cancel(); // never load past a bad certificate
        act.pages.sslFailed(view, error);
    }

    @Override
    public void onPageCommitVisible(WebView view, String url) {
        act.hider.applyHidden(view, url); // a new document: it needs the rules even when they are the same as before
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT); // a restored tab's first page may have come from cache
        Guard.Pending p = act.guard.pending.get(view);
        if (p == null && act.pages.showing(view)) act.pages.pageDone(view);
        else if (p == null) {
            act.webs.pageDone(view, url);
            act.reader.check(view, url);
        }
        // a loader page may still jump somewhere by script, so wait for a quiet moment before deciding
        else if (!url.startsWith("about:")) act.guard.settleLater(view, p, Guard.QUIET_MS);
    }

    // Every commit, including steps inside one document (pushState, #fragments) that never reach onPageStarted: a
    // back or forward step the user asked for is over, so the trust appHistory gave its redirects ends.
    @Override
    public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
        if (act.tabs.tabOf.containsKey(view)) act.guard.appLoads.remove(view);
    }

    @Override
    public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
        // all WebViews share one renderer, so popups still loading out of sight die with it: just drop them
        if (act.guard.pending.containsKey(view)) act.guard.discard(view);
        else act.life.rebuildTab(view, detail.didCrash());
        return true; // false would take the whole app down with the renderer
    }
}
