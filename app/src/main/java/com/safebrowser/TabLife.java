package com.safebrowser;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;

import java.util.ArrayList;
import java.util.List;

// Which tabs keep a WebView: waking the tab on screen, putting the others to sleep, the queue of tabs loading out
// of sight, and what happens when the renderer dies.
final class TabLife {
    private final MainActivity act;

    TabLife(MainActivity act) {
        this.act = act;
    }

    // until onResume a tab that should wake waits, so a renderer Android just killed isn't refilled in the background
    boolean inBackground = true;
    // Besides the tab on screen, the KEEP_LIVE tabs used last stay loaded (paused), so flipping between a few
    // tabs, or closing a link's tab to get back to the one that opened it, doesn't reload. Other tabs go to
    // sleep and give up their WebView (see restTabs and sleepTab).
    private static final int KEEP_LIVE = 3;
    // A page past KEEP_LIVE that holds typed text or a video position stays loaded until memory runs low or the
    // app leaves the screen. Newer Android versions stop telling a foreground app that memory is low, so past
    // this many such pages the oldest one sleeps anyway.
    private static final int MAX_BUSY = 3;
    // Tabs opened out of sight load this many at a time; the rest wait asleep (see pumpLoads). Each keeps its
    // WebView until its page finishes, or until LOAD_MS has passed.
    private static final int LOADS_AT_ONCE = 2;
    private static final long LOAD_MS = 30_000;
    // a tab on screen whose renderer dies again this soon after the last such reload stays blank (see rebuildTab)
    private static final long CRASH_LOOP_MS = 10_000;
    Tab shown; // the tab wake() last brought on screen
    final List<Tab> recent = new ArrayList<>(); // tabs the user left, most recent first; at most KEEP_LIVE
    final List<Tab> busy = new ArrayList<>(); // pages kept for typed text or a video position, oldest first
    final List<Tab> loadQueue = new ArrayList<>(); // tabs opened out of sight still waiting to load, oldest first
    private final Runnable rest = this::restTabs;

    // Runs whenever a tab comes on screen; the tab shown before it pauses (see leaveTab). A tab without a
    // WebView gets one here and loads its page, unless the app is in the background or the tab is held.
    void wake(Tab t) {
        if (t != shown) leaveTab(shown);
        shown = t;
        recent.remove(t); // back among them once the user moves on (see leaveTab)
        busy.remove(t);
        t.asking = t.idle = false; // its page is asked again, if need be, once it is off screen
        if (t.view == null) {
            act.tabs.attach(t, act.webs.createWebView());
            if (t.desktop) act.tabs.applyDesktop(t);
            t.blank = true;
        }
        t.view.onResume(); // it was paused if the user left it a moment ago
        if (!inBackground && !t.held) fill(t);
    }

    // Loads a blank tab's page. Like Chrome's session restore it takes the cached copy when there is one, and
    // the back history and scroll when they were kept; onPageFinished puts the cache mode back to normal.
    void fill(Tab t) {
        t.held = false;
        if (!t.blank) return;
        act.pages.freshView(t); // a held tab's WebView has the app's page in its history
        String url = act.tabs.urlOf(t);
        t.blank = false;
        // a tab opened out of sight that never got its turn to load holds a new link, not a page to restore
        if (!loadQueue.remove(t)) t.view.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
        Bundle state = t.state;
        t.state = null;
        act.guard.appLoads.add(t.view); // the tab's own page, so its redirects are trusted like any load of the app's
        // a bundle can restore an empty history, which loads nothing
        if (state == null || t.view.restoreState(state) == null || t.view.copyBackForwardList().getSize() == 0) t.view.loadUrl(url);
    }

    // All tabs share one renderer process. When Android kills it (often while the app is in the background)
    // every WebView that used it is dead, and leaving that unhandled makes WebView kill the whole app, which
    // then cold-starts. A dead tab goes to sleep instead, keeping its back history and scroll, and only the
    // tab on screen gets a fresh WebView and loads again. When that tab's renderer dies again within
    // CRASH_LOOP_MS of such a reload, reloading once more would most likely end the same way, so the tab
    // stays blank, with a page that says so, until the user pulls down, taps its button or comes back to it.
    void rebuildTab(WebView dead, boolean crashed) {
        Tab t = act.tabs.tabOf.get(dead);
        if (t == null || !act.tabs.allTabs().contains(t)) { // not a tab, or already closed
            act.tabs.tabOf.remove(dead);
            WebViews.destroy(dead);
            return;
        }
        if (t != act.cur) {
            sleepTab(t);
            return;
        }
        act.full.exitFullscreen();
        sleepTab(t);
        long now = android.os.SystemClock.uptimeMillis();
        // a death in the background is Android reclaiming memory, not the page, so it never counts as a repeat
        boolean again = !inBackground && t.rebuiltAt != 0 && now - t.rebuiltAt < CRASH_LOOP_MS;
        t.rebuiltAt = inBackground ? 0 : now; // in the background it reloads only at onResume, maybe much later
        if (again) t.held = true;
        act.bars.barsTab = null; // the reloaded page gets its bars back, as after a tab switch
        act.tabs.select(t);
        if (again) act.pages.showHeld(t);
    }

    // The tab keeps its url, title, favicon and back history, and its WebView is destroyed so the page and its
    // memory go. It loads again when shown (see wake), and its switcher card keeps the last snapshot.
    private void sleepTab(Tab t) {
        if (t.view == null) return;
        saveTab(t);
        busy.remove(t);
        t.asking = t.idle = false;
        t.loadingUntil = 0;
        act.tabs.dropView(t);
    }

    // Copies what the tab's page knows (url, title, favicon, back history) into the Tab, so it can load again
    // without its WebView: before it sleeps, and before it closes in case the close is undone (see UndoClose).
    void saveTab(Tab t) {
        WebView v = t.view;
        if (v == null || t.blank) return; // a blank tab still has everything it had before it got the WebView
        t.url = act.tabs.urlOf(t);
        t.title = Tabs.pageTitle(t);
        t.icon = smallIcon(v.getFavicon());
        Bundle state = new Bundle();
        t.state = v.saveState(state) != null ? state : null; // the history lives outside the renderer, so it survives
    }

    // The user moved off this tab: its video, sound and animations stop now, and it becomes the most recent of
    // the KEEP_LIVE tabs that stay loaded. The one it pushes out of them may sleep (see restTabs).
    private void leaveTab(Tab t) {
        if (t == null || t.view == null || !act.tabs.allTabs().contains(t)) return; // closed, or asleep already
        t.held = false; // coming back to it is a new try
        t.view.onPause();
        recent.remove(t);
        recent.add(0, t);
        while (recent.size() > KEEP_LIVE) recent.remove(KEEP_LIVE);
        restSoon();
    }

    // Puts every tab but the one on screen to sleep, busy pages included, when the app leaves the screen or memory
    // runs low. The page that opened the tab on screen stays, as in restTabs. Loads cut short go back in the queue.
    void sleepOtherTabs() {
        long now = android.os.SystemClock.uptimeMillis();
        Tab opener = act.tabs.openedFrom.get(act.cur);
        List<Tab> cut = new ArrayList<>();
        for (Tab t : act.tabs.allTabs()) {
            if (t == act.cur || t == opener || t.view == null) continue;
            if (now < t.loadingUntil) cut.add(t);
            sleepTab(t);
        }
        loadQueue.addAll(0, cut);
    }

    void restSoon() {
        act.ui.removeCallbacks(rest);
        act.ui.post(rest); // never from inside select() or a WebView callback, which may still use the tab
    }

    // Puts tabs that hold a WebView to sleep, except the one on screen and these: the KEEP_LIVE tabs used last;
    // the page that opened the tab on screen, since a sign-in or payment popup may still post back to it; a
    // tab opened out of sight until its page finishes; a tab whose jump is still followed out of sight, since
    // land() loads the result into it; and a page that would lose typed text or a video position (see
    // askBusy). Then it starts queued loads. Nothing sleeps while the app is in the background; onStop has
    // done that already, and onResume runs this again.
    private void restTabs() {
        if (inBackground) return;
        long now = android.os.SystemClock.uptimeMillis(), next = Long.MAX_VALUE;
        Tab opener = act.tabs.openedFrom.get(act.cur);
        for (Tab t : act.tabs.allTabs()) {
            if (t == act.cur || t.view == null || t == opener || recent.contains(t) || busy.contains(t)) continue;
            if (now < t.loadingUntil) next = Math.min(next, t.loadingUntil - now);
            else if (act.guard.checking(t)) next = Math.min(next, 5000);
            else if (t.idle || t.blank) sleepTab(t);
            else if (!t.asking) askBusy(t);
        }
        if (pumpLoads()) next = Math.min(next, LOAD_MS);
        if (next < Long.MAX_VALUE) act.ui.postDelayed(rest, next);
    }

    // Asks the page whether sleep would lose anything. A busy page stays loaded until onStop or onTrimMemory;
    // past MAX_BUSY of them, the oldest sleeps. Scripts in iframes aren't asked, so a video in an embedded
    // player doesn't count.
    private void askBusy(Tab t) {
        WebView v = t.view;
        t.asking = true;
        v.evaluateJavascript(act.scripts.busy, r -> {
            if (t.view != v || !t.asking) return; // asleep, closed or back on screen since
            t.asking = false;
            if ("true".equals(r)) {
                busy.add(t);
                if (busy.size() > MAX_BUSY) sleepTab(busy.get(0));
            } else t.idle = true;
            restSoon();
        });
    }

    // Starts queued tabs, oldest first, while fewer than LOADS_AT_ONCE tabs load out of sight. True if it started one.
    private boolean pumpLoads() {
        long now = android.os.SystemClock.uptimeMillis();
        int running = 0;
        for (Tab t : act.tabs.allTabs()) if (t != act.cur && t.view != null && now < t.loadingUntil) running++;
        boolean started = false;
        for (int i = 0; i < loadQueue.size() && running < LOADS_AT_ONCE; ) {
            Tab t = loadQueue.get(i);
            if (t == act.cur || t.view != null) { // has a WebView already, so fill() loads it once it is on screen
                i++;
                continue;
            }
            loadQueue.remove(i);
            act.tabs.attach(t, act.webs.createWebView());
            if (t.desktop) act.tabs.applyDesktop(t);
            t.loadingUntil = now + LOAD_MS;
            t.view.loadUrl(act.tabs.urlOf(t));
            running++;
            started = true;
        }
        return started;
    }

    // The strip draws favicons 20dp wide, so a sleeping tab keeps one no bigger than that; some sites send 192px icons.
    private Bitmap smallIcon(Bitmap icon) {
        int size = Math.round(20 * act.getResources().getDisplayMetrics().density);
        if (icon == null || (icon.getWidth() <= size && icon.getHeight() <= size)) return icon;
        return Bitmap.createScaledBitmap(icon, size, size, true);
    }
}
