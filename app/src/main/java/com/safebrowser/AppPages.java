package com.safebrowser;

import android.app.AlertDialog;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.http.SslError;
import android.webkit.WebBackForwardList;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntFunction;

import static com.safebrowser.AppAction.isWeb;

// The pages the app writes into a tab itself: the Thai error pages (ErrorPage), the page of a held tab and
// reader mode's page (Reader), and what their safebrowser:// buttons do (AppAction, docs/safebrowser-scheme.md).
//
// An error page takes the place of the failed address itself. The app loads that address again and
// shouldInterceptRequest answers with the page, so no request leaves the phone and the tab's address, history
// and pull-to-reload stay those of the real page. A page on the user's block list is answered the same way
// from the start. The held tab's page and the reader page go in with loadDataWithBaseURL instead, and so does
// an error page whose address the app could not answer that way.
final class AppPages {
    private final MainActivity act;
    final IntFunction<String> text; // the app's strings, for ErrorPage and ReaderPage

    AppPages(MainActivity act) {
        this.act = act;
        text = act::getString;
    }

    // how a page gets into its WebView
    private static final int WAITING = 0; // show() posted the load
    private static final int SERVING = 1; // the load is on its way, and serve() answers it with the page
    private static final int SERVED = 2; // serve() or blockedPage() answered
    private static final int DATA = 3; // loadDataWithBaseURL
    // pages remembered per WebView, so one further back in its history still has working buttons
    private static final int KEEP = 8;

    // One page the app wrote. kind is null for the reader page.
    private static final class Shown {
        final ErrorPage.Kind kind;
        final String url, token;
        final Set<String> actions;
        volatile String html; // let go once the page has started
        volatile int how;
        boolean started; // its onPageStarted came; main thread only

        Shown(ErrorPage.Kind kind, String url, String token, String html, List<String> actions, int how) {
            this.kind = kind;
            this.url = url == null ? "" : url;
            this.token = token;
            this.html = html;
            this.actions = Collections.unmodifiableSet(new HashSet<>(actions));
            this.how = how;
        }
    }

    // the pages each WebView was given, oldest first; the network thread reads it too, so it is its own lock
    private final Map<WebView, List<Shown>> given = new WeakHashMap<>();
    // the page each WebView shows now, when it is one of these; main thread only
    private final Map<WebView, Shown> onScreen = new WeakHashMap<>();
    // the last address each WebView's main frame asked for, to tell the page's certificate error from an image's
    private final Map<WebView, String> lastMain = Collections.synchronizedMap(new WeakHashMap<>());
    private String template; // res/raw/error_page.html, read on first use

    // ---- error pages ----

    // onReceivedError for a main frame
    void loadFailed(WebView v, String url, int code, String description) {
        if (!isTab(v) || ErrorPage.ignorable(description)) return;
        Shown s = latest(v);
        if (s != null && s.kind != null && PageRules.same(s.url, url)) {
            if (s.how == WAITING) return; // a certificate error came first, and its page is on the way
            if (s.how == SERVING) { // the app's own load of the address failed as well (a service worker answered it, say)
                data(v, s);
                return;
            }
        }
        show(v, ErrorPage.forLoadError(text, code, description, online(), url));
    }

    // onReceivedSslError, after handler.cancel(). Only the page's own address gets a page; an image or script
    // with a bad certificate just stays out.
    void sslFailed(WebView v, SslError e) {
        if (!isTab(v) || !PageRules.same(e.getUrl(), lastMain.get(v))) return;
        Shown s = latest(v);
        if (s != null && (s.how == WAITING || s.how == SERVING) && PageRules.same(s.url, e.getUrl())) return;
        show(v, ErrorPage.forSsl(text, e.getPrimaryError(), e.getUrl()));
    }

    // shouldOverrideUrlLoading sees a main frame's redirects, which shouldInterceptRequest does not
    void mainRequest(WebView v, String url) {
        lastMain.put(v, url);
    }

    private void show(WebView v, ErrorPage.Spec spec) {
        String token = AppAction.newToken();
        Shown s = new Shown(spec.kind, spec.url, token, ErrorPage.build(template(), spec, token, act.dark, Html.newNonce()),
                spec.actions(), WAITING);
        give(v, s);
        act.ui.post(() -> { // never from inside the WebView's own callback
            if (latest(v) != s || !isTab(v)) return; // another page of the app's came since, or the tab closed
            if (!isWeb(s.url)) data(v, s);
            else {
                s.how = SERVING;
                v.loadUrl(s.url);
            }
        });
    }

    // Network thread, before Blocker: the app's own load of a failed address gets its error page.
    WebResourceResponse serve(WebView v, WebResourceRequest req) {
        if (!req.isForMainFrame()) return null;
        String url = req.getUrl().toString();
        lastMain.put(v, url);
        Shown s = latest(v);
        if (s == null || s.how != SERVING || !PageRules.same(s.url, url)) return null;
        s.how = SERVED;
        return response(s.html);
    }

    // Network thread: Blocker turned down a main frame because its site is on the user's block list. The tab
    // gets a page that says so, with a way to take the site off the list.
    WebResourceResponse blockedPage(WebView v, WebResourceRequest req) {
        String url = req.getUrl().toString(), host = req.getUrl().getHost();
        List<String> entries = PageRules.entriesFor(host, act.blocker.lists.mine);
        String site = entries.isEmpty() ? Hosts.baseDomain(host) : entries.get(entries.size() - 1); // the widest one
        ErrorPage.Spec spec = ErrorPage.blocked(text, url, site);
        String token = AppAction.newToken();
        Shown s = new Shown(spec.kind, url, token, ErrorPage.build(template(), spec, token, act.dark, Html.newNonce()),
                spec.actions(), SERVED);
        give(v, s);
        return response(s.html);
    }

    private static WebResourceResponse response(String html) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Referrer-Policy", "no-referrer");
        headers.put("X-Content-Type-Options", "nosniff");
        // the page's own meta policy is stricter; this one holds from the first byte
        headers.put("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'");
        return new WebResourceResponse("text/html", "utf-8", 200, "OK", headers,
                new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
    }

    // A tab whose renderer died twice in a row on screen stays blank (see TabLife.rebuildTab) and says why.
    void showHeld(Tab t) {
        String url = act.tabs.urlOf(t), token = AppAction.newToken();
        ErrorPage.Spec spec = ErrorPage.held(text, url);
        Shown s = new Shown(spec.kind, url, token, ErrorPage.build(template(), spec, token, act.dark, Html.newNonce()),
                spec.actions(), DATA);
        give(t.view, s);
        data(t.view, s);
    }

    // Reader mode's page, built by Reader with token in its way-out link.
    void showReader(WebView v, String url, String token, String html) {
        Shown s = new Shown(null, url, token, html, List.of(AppAction.READER_EXIT), DATA);
        give(v, s);
        data(v, s);
    }

    private void data(WebView v, Shown s) {
        String base = isWeb(s.url) ? s.url : null;
        s.how = DATA;
        s.started = false;
        v.loadDataWithBaseURL(base, s.html, "text/html", "utf-8", base);
    }

    // ---- the tab's side ----

    // onPageStarted for a tab. True when the page starting is one of these: then it is no new page of the site,
    // and the tab keeps what it had (a held tab stays blank, with its history kept for the reload).
    boolean started(WebView v, String url) {
        Shown s = latest(v);
        if (s != null && !s.started && (s.how == DATA || (s.how == SERVED && PageRules.same(s.url, url)))) {
            s.started = true;
            s.html = null;
            onScreen.put(v, s);
            act.textSizes.reset(v);
            if (v == act.web && !act.bar.hasFocus()) act.bar.setText(s.url);
            return true;
        }
        onScreen.remove(v);
        return false;
    }

    // whether the WebView shows one of these pages now
    boolean showing(WebView v) {
        return v != null && onScreen.containsKey(v);
    }

    boolean inReader(WebView v) {
        Shown s = v == null ? null : onScreen.get(v);
        return s != null && s.kind == null;
    }

    // the article's address while the WebView shows reader mode, else null
    String readerUrl(WebView v) {
        return inReader(v) ? onScreen.get(v).url : null;
    }

    // onPageFinished for one of these pages: the tab is done loading, but the page goes in no history and gets
    // none of the scripts a site's page gets
    void pageDone(WebView v) {
        Tab tab = act.tabs.tabOf.get(v);
        if (tab != null) tab.loadingUntil = 0;
        if (v != act.web) act.life.restSoon();
        act.strip.refreshStripFor(v);
    }

    // Back from an error page skips the failed address: going back onto it would only fail again.
    boolean canGoBack(WebView v) {
        return backSteps(v) > 0;
    }

    void goBack(WebView v) {
        int n = backSteps(v);
        if (n > 0) act.guard.appHistory(v, -n); // the user's own step back, so the guard lets its redirects through
    }

    private int backSteps(WebView v) {
        Shown s = onScreen.get(v);
        if (s == null || s.kind == null) return v.canGoBack() ? 1 : 0;
        WebBackForwardList h = v.copyBackForwardList();
        return PageRules.backSteps(urls(h), h.getCurrentIndex(), s.url);
    }

    // Pull-down and the menu's "โหลดใหม่". A blank tab, held or not, loads its page; an error page tries its
    // address again; anything else reloads.
    void reload(Tab t) {
        if (t.blank) {
            act.life.fill(t);
            return;
        }
        WebView v = t.view;
        Shown s = onScreen.get(v);
        if (s != null && s.how == DATA && s.kind != null) retry(v, s);
        else {
            if (s != null) s.started = false; // the reader page comes back as it is
            v.reload();
        }
    }

    // A blank tab showing one of these pages (a held tab) gets a new WebView before its own page loads:
    // restoreState works only in a WebView with no history yet. TabLife.fill calls this.
    void freshView(Tab t) {
        if (t.view == null || latest(t.view) == null) return;
        boolean blank = t.blank;
        act.tabs.dropView(t);
        act.tabs.attach(t, act.webs.createWebView());
        if (t.desktop) act.tabs.applyDesktop(t);
        t.blank = blank;
        if (t == act.cur) {
            act.web = t.view;
            act.frame.removeAllViews();
            act.frame.addView(act.web);
            act.bars.barsTab = null; // the new WebView gets its bars back, as after a tab switch
        }
    }

    // ---- the buttons ----

    // shouldOverrideUrlLoading for a safebrowser:// link in a tab. It counts only when its token belongs to a
    // page this WebView was given and that page has the button; where it goes comes from the page, never from
    // the link.
    void onLink(WebView v, Tab tab, String link) {
        AppAction a = AppAction.parse(link);
        Shown s = a == null ? null : byToken(v, a);
        if (s == null || !s.actions.contains(a.name)) return;
        act.ui.post(() -> {
            if (tab.view == v && act.tabs.allTabs().contains(tab)) run(v, tab, s, a.name); // unless it slept or closed since
        });
    }

    private void run(WebView v, Tab tab, Shown s, String action) {
        switch (action) {
            case AppAction.RETRY:
                if (s.kind == ErrorPage.Kind.HELD) act.life.fill(tab);
                else retry(v, s);
                break;
            case AppAction.CACHE:
                v.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK); // onPageFinished puts it back
                retry(v, s);
                break;
            case AppAction.HTTPS:
                String https = ErrorPage.httpsOf(s.url);
                if (https != null) act.guard.appLoad(v, https);
                break;
            case AppAction.BACK:
                back(tab);
                break;
            case AppAction.UNBLOCK:
                askUnblock(v, s);
                break;
            case AppAction.CLOSE:
                act.tabs.closeTab(tab);
                break;
            case AppAction.READER_EXIT:
                act.reader.exit(v, s.url);
                break;
            default:
                break;
        }
    }

    // Loads the failed address again. An error page that came in by loadDataWithBaseURL sits after the failed
    // entry, so it goes back onto that entry when it can instead of adding another.
    private void retry(WebView v, Shown s) {
        act.guard.appLoads.add(v); // like any load the app starts, its redirects are trusted
        WebBackForwardList h = v.copyBackForwardList();
        if (s.how == DATA && PageRules.retryInPlace(urls(h), h.getCurrentIndex(), s.url)) v.goBack();
        else v.loadUrl(s.url);
    }

    // "กลับ": back past the failed address, else to the tab that opened this one, else the tab closes
    private void back(Tab tab) {
        WebView v = tab.view;
        if (canGoBack(v)) goBack(v);
        else if (act.tabs.allTabs().contains(act.tabs.openedFrom.get(tab))) act.tabs.closeToOpener(tab);
        else act.tabs.closeTab(tab);
    }

    // "เลิกบล็อกเว็บนี้" asks first, then takes off every entry that blocks the page and loads it
    private void askUnblock(WebView v, Shown s) {
        List<String> entries = PageRules.entriesFor(Uri.parse(s.url).getHost(), act.blocker.lists.mine);
        if (entries.isEmpty()) { // taken off the list some other way meanwhile
            retry(v, s);
            return;
        }
        new AlertDialog.Builder(act)
                .setTitle(act.getString(R.string.blocked_unblock_ask, String.join(", ", entries)))
                .setPositiveButton(R.string.blocked_unblock, (d, w) -> {
                    act.blocker.lists.mine.removeAll(entries);
                    act.blocker.saveBlocked();
                    if (act.tabs.tabOf.containsKey(v)) retry(v, s);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- helpers ----

    private boolean isTab(WebView v) {
        return act.tabs.tabOf.containsKey(v) && !act.guard.pending.containsKey(v);
    }

    // Whether the phone has a network at all. WebView reports no internet as a failed host lookup.
    private boolean online() {
        try {
            ConnectivityManager cm = act.getSystemService(ConnectivityManager.class);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
            return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return true; // can't tell, so the page names the error WebView gave
        }
    }

    private void give(WebView v, Shown s) {
        synchronized (given) {
            List<Shown> pages = given.get(v);
            if (pages == null) given.put(v, pages = new ArrayList<>());
            pages.add(s);
            if (pages.size() > KEEP) pages.remove(0);
        }
    }

    private Shown latest(WebView v) {
        synchronized (given) {
            List<Shown> pages = given.get(v);
            return pages == null || pages.isEmpty() ? null : pages.get(pages.size() - 1);
        }
    }

    private Shown byToken(WebView v, AppAction a) {
        synchronized (given) {
            List<Shown> pages = given.get(v);
            if (pages != null) for (Shown s : pages) if (a.hasToken(s.token)) return s;
        }
        return null;
    }

    private static List<String> urls(WebBackForwardList h) {
        List<String> urls = new ArrayList<>();
        for (int i = 0; i < h.getSize(); i++) urls.add(h.getItemAtIndex(i).getUrl());
        return urls;
    }

    private synchronized String template() {
        if (template == null) template = raw(act, R.raw.error_page);
        return template;
    }

    // a res/raw file as text, exactly as it is (Scripts drops the comment lines at the top of its own)
    static String raw(MainActivity act, int id) {
        try (InputStream in = act.getResources().openRawResource(id)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("can't read res/raw", e); // the APK itself is broken
        }
    }
}
