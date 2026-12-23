package com.safebrowser;

import android.os.SystemClock;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import static com.safebrowser.Hosts.baseDomain;
import static com.safebrowser.Hosts.siteOf;

// Request blocking: loads the ad lists and the user's block list, answers blocked requests with an empty page
// (from the network thread), counts the hosts each page asks for, and tells a page which of its requests were
// blocked so its cleaner can hide the empty boxes. Also the per-site switch for the ad lists and their updates.
final class Blocker {
    private final MainActivity act;

    Blocker(MainActivity act) {
        this.act = act;
    }

    final BlockList lists = new BlockList();
    // host -> request count for the page each WebView is showing, filled from the network thread. It stays keyed
    // by WebView: the network thread can't read tabOf, the counts belong to the page in that WebView, and a
    // popup's counts carry over when it becomes a tab.
    final Map<WebView, Map<String, Integer>> requested = new ConcurrentHashMap<>();
    // the site of the page each WebView shows, for third-party rules and the per-site switch. Set on the network
    // thread by a page's main-frame request, which comes first, and on the main thread when the page starts.
    private final Map<WebView, String> pageSites = Collections.synchronizedMap(new WeakHashMap<>());
    // the ad lists, one copy for the whole process, so a new activity (after a dark-mode switch, say) reuses it
    private static FilterStore filters;
    private static long nextUpdateLook; // main thread only; see updateListsIfDue
    private static final long UPDATE_LOOK_MS = 10 * DateUtils.MINUTE_IN_MILLIS;

    // The bundled ad list, the Public Suffix List the host checks need, and the user's own block list.
    void loadLists() {
        PublicSuffix.toAscii = Hosts::uts46;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(act.getResources().openRawResource(R.raw.adhosts)))) {
            for (String line; (line = r.readLine()) != null; ) if (!line.trim().isEmpty() && !line.startsWith("#")) lists.ads.add(PublicSuffix.normalize(line.trim()));
        } catch (IOException ignored) {
        }
        if (Hosts.psl == null) {
            try (InputStream in = act.getResources().openRawResource(R.raw.public_suffix_list)) {
                Hosts.psl = PublicSuffix.load(in);
            } catch (IOException ignored) {
            }
        }
        if (filters == null) {
            FilterStore f = new FilterStore(new File(act.getFilesDir(), "filters"), Hosts.psl);
            try (InputStream in = act.getResources().openRawResource(R.raw.adhosts)) {
                f.loadBuiltin(in);
            } catch (IOException ignored) {
            }
            MainActivity.IO.execute(f::loadSaved); // about 2 MB; the built-in hosts block until it's in
            filters = f;
        }
        lists.filters = filters;
        migrateHosts();
        JSONArray mine = act.load("blocklist");
        for (int i = 0; i < mine.length(); i++) lists.mine.add(mine.optString(i));
        JSONArray off = act.load("listsOff");
        for (int i = 0; i < off.length(); i++) lists.off.add(off.optString(i));
        blockInServiceWorkers(filters, lists.mine);
    }

    boolean isUserBlocked(String host) {
        return lists.isMine(host);
    }

    void blockSite(String host) {
        if (host == null) return;
        String site = baseDomain(host);
        lists.mine.add(site);
        saveBlocked();
        act.toast(act.getString(R.string.blocked_site_done, site));
    }

    void blockHost(String host) {
        lists.mine.add(PublicSuffix.normalize(host));
        saveBlocked();
        act.toast(act.getString(R.string.blocked_host_done, host));
    }

    // Network thread, for every request a page makes. It may only touch what is safe from there: the request
    // counts, the block lists and the guard's synchronized appLoads and posted.
    WebResourceResponse intercept(WebView view, WebResourceRequest req) {
        // a form sent by POST skips shouldOverrideUrlLoading; onPageStarted checks where it went (see Guard.postedJump)
        if (req.isForMainFrame() && "POST".equalsIgnoreCase(req.getMethod())) {
            act.guard.posted.put(view, req.getUrl().toString());
            act.guard.appLoads.remove(view); // the app never posts, so where this goes is the page's doing
        }
        String host = req.getUrl().getHost();
        // Counts only into a map the main thread made (see Tabs.attach). One made here could outlive the WebView,
        // since dropView and discard may have removed its map, and destroyed it, a moment before.
        Map<String, Integer> seen = host == null ? null : requested.get(view);
        if (seen != null) seen.merge(host.toLowerCase(), 1, Integer::sum);
        String site;
        if (req.isForMainFrame() && host != null) pageSites.put(view, site = baseDomain(host)); // the page this load brings
        else site = pageSites.get(view);
        if (!lists.blocks(host, site)) return null;
        if (!Hosts.listed(host, lists.ads) && firstAsk(view, host)) tellBlockedSoon(view); // see tellBlocked
        // a page from the ad lists: say why it is blank, and how to open it anyway
        if (req.isForMainFrame() && !lists.isMine(host)) return blockedPage(host);
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    private WebResourceResponse blockedPage(String host) {
        String html = "<!DOCTYPE html><meta charset=utf-8><meta name=viewport content=\"width=device-width\">"
                + "<style>body{font:16px/1.5 sans-serif;margin:2em;color-scheme:light dark}</style><p>"
                + TextUtils.htmlEncode(act.getString(R.string.lists_blocked_page, host));
        return new WebResourceResponse("text/html", "utf-8", new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
    }

    // A new page starts a new count. The map itself stays, since only the main thread may add one (see Tabs.attach).
    void clearRequested(WebView v) {
        Map<String, Integer> seen = requested.get(v);
        if (seen != null) seen.clear();
    }

    // Main thread, as a page starts: a new count, the page's site for the network thread, and now and then a look
    // at whether the ad lists are due an update.
    void pageStarted(WebView v, String url) {
        clearRequested(v);
        String site = siteOf(url);
        if (site.isEmpty()) pageSites.remove(v);
        else pageSites.put(v, site);
        updateListsIfDue();
    }

    // How many requests the page in v had blocked, from the counts intercept keeps.
    int blockedOnPage(WebView v) {
        Map<String, Integer> seen = requested.get(v);
        if (seen == null) return 0;
        String site = siteOf(v.getUrl());
        int n = 0;
        for (Map.Entry<String, Integer> e : seen.entrySet()) if (lists.blocks(e.getKey(), site)) n += e.getValue();
        return n;
    }

    // The element-hiding rules from the ad lists for a page, as CSS; none where the user turned the lists off.
    String listCss(String url) {
        String host = url == null ? null : Hosts.urlHost.apply(url);
        if (host == null || listsOff(url)) return "";
        return filters.current().cosmetic.css(host, true);
    }

    boolean listsOff(String url) {
        return lists.off.contains(siteOf(url));
    }

    // "ปิดการบล็อกในเว็บนี้" and back: the ad lists stop blocking requests from this site's pages and stop
    // hiding parts of them. The user's own blocks and hidden ads stay.
    void toggleLists(String url) {
        String site = siteOf(url);
        if (site.isEmpty()) return;
        boolean nowOff = !lists.off.remove(site);
        if (nowOff) lists.off.add(site);
        act.save("listsOff", new JSONArray(lists.off));
        act.toast(act.getString(nowOff ? R.string.lists_site_off_done : R.string.lists_site_on_done, site));
        act.web.reload();
    }

    // when every list was last confirmed up to date, for the menu
    String listsCheckedText() {
        long t = filters.lastChecked();
        if (t == 0) t = filters.lastUpdated();
        if (t == 0) return act.getString(R.string.lists_never);
        return DateUtils.formatDateTime(act, t, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH);
    }

    void updateListsNow() {
        if (filters.updateInBackground(true, r -> act.onUi(() -> listsUpdated(r)))) act.toast(R.string.lists_updating);
        else act.toast(R.string.lists_busy);
    }

    private void listsUpdated(FilterStore.Result r) {
        if (!r.failed.isEmpty()) act.toast(act.getString(R.string.lists_failed, TextUtils.join(", ", r.failed)));
        else if (r.changed) act.toast(act.getString(R.string.lists_updated, String.valueOf(r.hosts)));
        else act.toast(R.string.lists_current);
    }

    // FilterStore itself keeps to one download a week per list; this only keeps page loads from asking it often
    private static void updateListsIfDue() {
        long now = SystemClock.elapsedRealtime();
        if (filters == null || now < nextUpdateLook) return;
        nextUpdateLook = now + UPDATE_LOOK_MS;
        filters.updateInBackground(false, null);
    }

    void saveBlocked() {
        JSONArray a = new JSONArray();
        for (String site : lists.mine) a.put(site);
        act.save("blocklist", a);
    }

    // The block list and the hidden-ad rules are keyed by host and by site. Builds before the Public Suffix List
    // saved some sites with their "www." (a block meant for abc.to was saved as www.abc.to) and kept upper case or
    // a trailing dot. Runs again whenever the bundled list changes, since a new list can move where a site starts.
    private void migrateHosts() {
        String version = Hosts.psl == null ? "" : Hosts.psl.version;
        if (version.equals(act.prefs.getString("pslVersion", null))) return;
        JSONArray hosts = BlockList.migrate(act.load("blocklist"));
        JSONObject bySite = HideRules.bySite(act.hider.hiddenRules());
        JSONArray off = new JSONArray(), old = act.load("listsOff");
        for (int i = 0; i < old.length(); i++) off.put(baseDomain(old.optString(i))); // a new list can move where a site starts
        act.prefs.edit().putString("blocklist", hosts.toString()).putString("hidden", bySite.toString())
                .putString("listsOff", off.toString()).putString("pslVersion", version).apply();
        act.hider.reloadRules(); // it still holds the rules as they were before this
    }

    // The page cleaner starts with the built-in hosts only: the user's block list is private, and the downloaded
    // lists are far too big. A page only hears which of its own requests were blocked (it can tell that already
    // from the empty answers it got) plus any hosts in more, and its cleaner hides their boxes (see ad_clean.js).
    void tellBlocked(WebView view, String... more) {
        JSONArray hosts = new JSONArray();
        Map<String, Integer> seen = requested.get(view);
        String site = siteOf(view.getUrl());
        if (seen != null) for (String h : seen.keySet()) if (lists.blocks(h, site) && !Hosts.listed(h, lists.ads)) hosts.put(h);
        for (String h : more) hosts.put(h);
        if (hosts.length() > 0) view.evaluateJavascript("window.__sbBad&&__sbBad(" + hosts + ")", null);
    }

    // network thread: the page asks for this host for the first time since it started
    private boolean firstAsk(WebView view, String host) {
        Map<String, Integer> seen = requested.get(view);
        Integer n = seen == null ? null : seen.get(host.toLowerCase());
        return n != null && n == 1;
    }

    private final Set<WebView> tellSoon = ConcurrentHashMap.newKeySet();
    private static final long TELL_MS = 500;

    // network thread: a request blocked after the page loaded, like a lazy ad, reaches the page within TELL_MS
    private void tellBlockedSoon(WebView view) {
        if (!tellSoon.add(view)) return;
        act.ui.postDelayed(() -> {
            tellSoon.remove(view);
            if (act.tabs.tabOf.containsKey(view)) tellBlocked(view);
        }, TELL_MS);
    }

    // A page's service worker fetches outside any WebView, where shouldInterceptRequest never sees the request.
    // Static, so the worker client doesn't keep a finished activity alive; each new activity sets its own. There is
    // no page to go by here, so the per-site switch can't apply. Third-party rules are left out: a worker mostly
    // fetches for its own site, and a movie site listed as third-party must still load its own files.
    private static void blockInServiceWorkers(FilterStore ads, Set<String> mine) {
        android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(new android.webkit.ServiceWorkerClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebResourceRequest req) {
                String host = req.getUrl().getHost();
                if (!ads.hosts().blocks(host, PublicSuffix.normalize(host)) && !Hosts.listed(host, mine)) return null;
                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }
        });
    }
}
