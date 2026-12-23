package com.safebrowser;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.webkit.WebView;

import java.util.concurrent.ThreadLocalRandom;

// One open tab. A WebView costs memory in the app and in the renderer process all tabs share, even
// with nothing loaded, so only a few tabs hold one: the tab on screen, the KEEP_LIVE tabs used before
// it, the page that opened the tab on screen, a page that would lose typed text or a video position,
// and tabs still loading out of sight (see TabLife.restTabs). Every other tab keeps only what it needs to
// load again when shown (see TabLife.wake and TabLife.sleepTab).
final class Tab {
    static final String DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";

    long id = newId(); // kept in the saved tab list, so a restored tab finds its snapshot again
    WebView view; // null while asleep
    boolean blank; // has a WebView that hasn't loaded the tab's page yet, e.g. shown while the app was in the background
    boolean held; // blank because its renderer died twice in a row on screen; loads on a pull-down or when the user comes back to it
    String url = "", title = ""; // from the saved tab list, or as they were when it last slept
    Bundle state; // back history and scroll from WebView.saveState, kept while asleep
    Bitmap icon; // favicon as it was when it last slept, for the group strip
    long loadingUntil; // uptimeMillis; opened out of sight, it keeps its WebView until its page finishes or this passes
    long rebuiltAt; // uptimeMillis when its renderer last died on screen and it was reloaded; 0 if never
    boolean desktop; // desktop mode; every WebView the tab gets is set up for it (see Tabs.applyDesktop)
    boolean asking; // restTabs asked the page whether sleep would lose anything, and the answer isn't back
    boolean idle; // the page answered that nothing would be lost, so restTabs puts the tab to sleep
    long openerId; // id of the tab whose link opened this one, or 0; new tabs from that tab go after it (see TabOrder)

    Tab(String url, String title) {
        this.url = url;
        this.title = title;
    }

    // a random positive number that names a tab or group in the switcher's adapters and a tab's snapshot file
    static long newId() {
        return ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE;
    }
}
