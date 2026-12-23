package com.safebrowser;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.MotionEvent;
import android.webkit.WebView;

import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;

// Touches on tab pages. It keeps where the last finger went down (for long-press hiding), whether a pull there may
// refresh, and which sites the link or form button under the finger points to, which the redirect guard reads as
// the user's pick.
final class Fingers {
    private final MainActivity act;

    Fingers(MainActivity act) {
        this.act = act;
    }

    float touchX, touchY; // last finger-down point on the page, in CSS pixels, for long-press hiding
    boolean pullOk; // this touch started at the top of the page and of any scrolling box under the finger
    private int touchSeq;
    // what was under the finger in each tab's last touch (see noteFingerTarget)
    private final Map<Tab, Finger> touches = new WeakHashMap<>();
    private static final long FINGER_MS = 3000; // how long after the finger lifts a tap still explains a navigation

    private static final class Finger {
        final Set<String> sites = new HashSet<>(); // a link's site, or the site its form button sends to
        final float x, y; // where it went down, in view pixels
        long upAt; // SystemClock.uptimeMillis() when it lifted; 0 while it is down
        boolean moved; // a drag, a second finger or a cancelled touch: no tap

        Finger(float x, float y) {
            this.x = x;
            this.y = y;
        }
    }

    // Every touch on a tab's page: what is under the finger (for the redirect guard and long-press hiding) and
    // whether a pull from here may refresh. Never consumes the touch.
    boolean onTouch(WebView w, MotionEvent e) {
        if (act.guard.pending.containsKey(w)) return true; // out of sight: touches that fall through to it go nowhere
        if (e.getActionMasked() == MotionEvent.ACTION_UP) noteFingerLink(w);
        else if (e.getActionMasked() != MotionEvent.ACTION_DOWN) fingerMoved(w, e);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            Tab tab = act.tabs.tabOf.get(w);
            if (tab != null) act.guard.untouched.remove(tab);
            // getScale() is view pixels per CSS pixel (density times zoom)
            touchX = e.getX() / w.getScale();
            touchY = e.getY() / w.getScale();
            noteFingerTarget(w, tab, e);
            pullOk = false;
            int seq = ++touchSeq;
            // sites that scroll inside a div keep getScrollY() at 0, so ask the page (top_check.js); until it answers, no pull
            String ask = act.docStart ? "window.__sbTop?__sbTop(" + touchX + "," + touchY + "):!(document.scrollingElement||{}).scrollTop"
                    : act.scripts.topAt + "(" + touchX + "," + touchY + ")";
            if (w.getScrollY() == 0) w.evaluateJavascript(ask, r -> { if (seq == touchSeq) pullOk = "true".equals(r); });
        }
        return false;
    }

    // Finger down: ask the page what is under it now, so the answer is in before the page reacts to the tap.
    private void noteFingerTarget(WebView w, Tab tab, MotionEvent e) {
        if (tab == null) return;
        Finger f = new Finger(e.getX(), e.getY());
        touches.put(tab, f);
        // without the probe, window.__sbFinger would be whatever the page put there
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        w.evaluateJavascript("window.__sbFinger?window.__sbFinger(" + touchX + "," + touchY + "):''", r -> {
            try {
                for (String url : new JSONArray("[" + r + "]").getString(0).split("\n")) addSite(f.sites, url);
            } catch (JSONException ignored) {
            }
        });
    }

    // A drag past the touch slop is a scroll, and a second finger or a cancelled touch is no tap either.
    private void fingerMoved(WebView w, MotionEvent e) {
        Finger f = touches.get(act.tabs.tabOf.get(w));
        if (f == null || f.upAt != 0 || f.moved) return;
        if (e.getActionMasked() != MotionEvent.ACTION_MOVE
                || Math.hypot(e.getX() - f.x, e.getY() - f.y) > android.view.ViewConfiguration.get(act).getScaledTouchSlop())
            f.moved = true;
    }

    // Finger up: WebView's own hit test, which also sees links inside iframes.
    private void noteFingerLink(WebView w) {
        Finger f = touches.get(act.tabs.tabOf.get(w));
        if (f == null) return;
        f.upAt = android.os.SystemClock.uptimeMillis();
        if (f.moved) return;
        Message msg = new Handler(Looper.getMainLooper(), m -> {
            addSite(f.sites, m.getData().getString("url"));
            return true;
        }).obtainMessage();
        w.requestFocusNodeHref(msg);
    }

    private static void addSite(Set<String> sites, String url) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        String site = siteOf(url);
        if (!site.isEmpty()) sites.add(site);
    }

    // The sites under the finger in this tab's last tap, or null when there was no tap in the last FINGER_MS.
    Set<String> fingerSites(Tab tab) {
        Finger f = touches.get(tab);
        if (f == null || f.moved || (f.upAt != 0 && android.os.SystemClock.uptimeMillis() - f.upAt > FINGER_MS)) return null;
        return f.sites;
    }

    boolean fingerOn(Tab tab, String site) {
        Set<String> sites = fingerSites(tab);
        return sites != null && sites.contains(site);
    }
}
