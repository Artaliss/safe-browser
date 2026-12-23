package com.safebrowser;

import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.safebrowser.Hosts.baseDomain;

// Request blocking: loads the ad list and the user's block list, answers blocked requests with an empty page
// (from the network thread), counts the hosts each page asks for, and tells a page which of its requests the
// user's list blocked so its cleaner can hide the empty boxes.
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

    // ---- user blacklist ----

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
        migrateHosts();
        JSONArray mine = act.load("blocklist");
        for (int i = 0; i < mine.length(); i++) lists.mine.add(mine.optString(i));
        blockInServiceWorkers(lists.ads, lists.mine);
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
        // a form sent by POST skips shouldOverrideUrlLoading; onPageStarted checks where it went (see postedJump)
        if (req.isForMainFrame() && "POST".equalsIgnoreCase(req.getMethod())) {
            act.guard.posted.put(view, req.getUrl().toString());
            act.guard.appLoads.remove(view); // the app never posts, so where this goes is the page's doing
        }
        String host = req.getUrl().getHost();
        // Counts only into a map the main thread made (see attach). One made here could outlive the WebView,
        // since dropView and discard may have removed its map, and destroyed it, a moment before.
        Map<String, Integer> seen = host == null ? null : requested.get(view);
        if (seen != null) seen.merge(host.toLowerCase(), 1, Integer::sum);
        if (!lists.isAd(host) && !isUserBlocked(host)) return null;
        if (!lists.isAd(host) && firstAsk(view, host)) tellBlockedSoon(view); // see tellBlocked
        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
    }

    // A new page starts a new count. The map itself stays, since only the main thread may add one (see attach).
    void clearRequested(WebView v) {
        Map<String, Integer> seen = requested.get(v);
        if (seen != null) seen.clear();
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
        act.prefs.edit().putString("blocklist", hosts.toString()).putString("hidden", bySite.toString())
                .putString("pslVersion", version).apply();
    }

    // The user's block list is private, so it never goes into pages whole. A page only hears which of its own
    // requests hit the list (it can tell that already from the empty answers it got) plus any hosts in more,
    // and its cleaner hides their boxes (see ad_clean.js).
    void tellBlocked(WebView view, String... more) {
        JSONArray hosts = new JSONArray();
        Map<String, Integer> seen = requested.get(view);
        if (seen != null) for (String h : seen.keySet()) if (isUserBlocked(h) && !lists.isAd(h)) hosts.put(h);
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

    // network thread: a request the user's list blocked after the page loaded, like a lazy ad, reaches the page within TELL_MS
    private void tellBlockedSoon(WebView view) {
        if (!tellSoon.add(view)) return;
        act.ui.postDelayed(() -> {
            tellSoon.remove(view);
            if (act.tabs.tabOf.containsKey(view)) tellBlocked(view);
        }, TELL_MS);
    }

    // A page's service worker fetches outside any WebView, where shouldInterceptRequest never sees the request.
    // Static, so the worker client doesn't keep a finished activity alive; each new activity sets its own.
    private static void blockInServiceWorkers(Set<String> ads, Set<String> mine) {
        android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(new android.webkit.ServiceWorkerClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebResourceRequest req) {
                String host = req.getUrl().getHost();
                if (!Hosts.listed(host, ads) && !Hosts.listed(host, mine)) return null;
                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }
        });
    }
}
