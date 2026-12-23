package com.safebrowser;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.Collections;
import java.util.function.Consumer;

import static com.safebrowser.Hosts.isGoogle;
import static com.safebrowser.Hosts.isYouTube;

// Makes each tab's WebView with the app's settings, scripts and listeners, does what a tab needs once its page
// has loaded, and has the small WebView helpers the other parts share.
final class WebViews {
    private final MainActivity act;

    WebViews(MainActivity act) {
        this.act = act;
    }

    WebView createWebView() {
        WebView w = new WebView(act);
        // video players usually sit in another site's iframe, which evaluateJavascript never reaches
        if (act.docStart) WebViewCompat.addDocumentStartJavaScript(w, act.startScript, Collections.singleton("*"));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // window.open / target=_blank go through onCreateWindow, which checks them
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSafeBrowsingEnabled(true); // on by default too, but a WebView update or a policy could turn it off
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        // darkens sites that have no dark style of their own; needs the Dark (non-light) theme on targetSdk 33+
        if (act.dark && WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, true);

        w.setWebViewClient(new PageClient(act));
        w.setWebChromeClient(new ChromeClient(act));
        w.setDownloadListener((url, ua, disposition, mime, length) -> {
            // the page the download came from: the tab itself, or for a popup the tab that opened it
            Guard.Pending p = act.guard.pending.get(w);
            WebView from = p == null ? w : p.opener != null && p.opener.view != null ? p.opener.view : act.web;
            act.downloads.fromPage(p == null ? w : null, url, ua, disposition, mime, from == null ? null : from.getUrl());
            act.guard.appLoads.remove(w); // the load ended in a file, so no page will commit to end its trust
            if (act.guard.pending.containsKey(w)) act.guard.discard(w); // a popup that was only a download has nothing left to show
        });
        w.setFindListener((i, count, done) -> {
            if (done && w == act.web) act.find.findCount.setText(count == 0 ? "0/0" : (i + 1) + "/" + count);
        });
        act.registerForContextMenu(w);
        // see finger_start.js; without document-start scripts there is no probe, and only plain links count as a pick
        // blob_keep.js rides along: without it a blob download is fetched by its URL, which fails once the page revokes it
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(w, act.scripts.fingerStart + "\n" + act.scripts.blobKeep, Collections.singleton("*"));
        w.setOnTouchListener((v, e) -> act.fingers.onTouch(w, e));
        w.setOnScrollChangeListener((v, x, y, oldX, oldY) -> act.bars.onPageScroll(w, y, oldY));
        return w;
    }

    // Desktop mode: a desktop browser's user agent, and pages laid out as wide as a desktop screen.
    static void setDesktop(WebView w, boolean on) {
        WebSettings s = w.getSettings();
        s.setUserAgentString(on ? Tab.DESKTOP_UA : null);
        s.setUseWideViewPort(on);
        s.setLoadWithOverviewMode(on);
    }

    // Takes a WebView off the screen and frees it.
    static void destroy(WebView v) {
        if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        v.destroy();
    }

    // The link under the last touch, or null. WebView hands it to the main thread a moment later.
    static void linkUnderTouch(WebView w, Consumer<String> got) {
        Message msg = new Handler(Looper.getMainLooper(), m -> {
            got.accept(m.getData().getString("url"));
            return true;
        }).obtainMessage();
        w.requestFocusNodeHref(msg);
    }

    // What a tab does once its page has finished loading.
    void pageDone(WebView view, String url) {
        act.hider.applyHidden(view, url, false);
        if (view == act.web && !act.bar.hasFocus()) act.bar.setText(url);
        Tab tab = act.tabs.tabOf.get(view);
        if (tab != null) tab.loadingUntil = 0;
        if (view != act.web) act.life.restSoon(); // a tab that loaded out of sight, like one opened in the background, can sleep now
        act.library.addHistory(view.getTitle(), url);
        act.strip.refreshStripFor(view);
        act.tabs.saveSoon(); // the tab list keeps each tab's url and title
        String host = Uri.parse(url).getHost();
        // Google's own search overlays look like full-screen layers; leave its pages alone
        if (!isGoogle(host)) view.evaluateJavascript(act.scripts.uncoverAuto, null);
        if (isYouTube(host)) view.evaluateJavascript(act.scripts.skipYtAds, null);
    }
}
