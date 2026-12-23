package com.safebrowser;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

// The top bar and the group bar fold away while the user reads down a page and come back on a scroll up or near
// the top.
final class Bars {
    private final MainActivity act;

    Bars(MainActivity act) {
        this.act = act;
    }

    // ---- top bar and group bar fold away while reading ----

    private static final int BARS_MS = 200;
    private View topBar;
    Tab barsTab; // tab the bars were last set for; a different tab brings them back
    private float barsShown = 1, barsTarget = 1; // 1 = in place, 0 = folded off screen
    private boolean barsOut; // the bars' margins have given their room to the page (see moveBars)
    private ValueAnimator barsAnim;
    private int scrollRun; // pixels scrolled in one direction so far, down positive, up negative
    private long barsQuietUntil; // uptimeMillis; scroll events before this are ignored

    // Only window scrolling counts. Sites that scroll inside a div keep getScrollY() at 0, so the bars stay on those.
    void onPageScroll(WebView w, int y, int oldY) {
        int dy = y - oldY;
        if (w != act.web || dy == 0 || act.full.customView != null || act.bar.hasFocus()) return;
        // folding resizes the page, and at its bottom WebView then pulls the scroll back up; that isn't the reader
        if (android.os.SystemClock.uptimeMillis() < barsQuietUntil) {
            scrollRun = 0;
            return;
        }
        int screen = act.getResources().getDisplayMetrics().heightPixels;
        // near the top means within half a screen; the gap to the one-screen fold line is wider than
        // that pull-back, so the bars can't bounce at the end of a short page
        if (y < screen / 2) {
            showBars();
            return;
        }
        if (dy < 0 && !w.canScrollVertically(1)) return; // moved up but still at the very bottom: a resize did that, not the reader
        if ((dy > 0) != (scrollRun > 0)) scrollRun = 0;
        scrollRun += dy;
        float d = act.getResources().getDisplayMetrics().density;
        if (scrollRun > 16 * d && y > screen) hideBars(); // about one screen down
        else if (scrollRun < -48 * d) showBars(); // a small nudge back to re-read a line keeps them folded
    }

    // A fling back to the top during the quiet spell leaves no scroll event to act on, so look once more after it.
    private void showBarsIfNearTop() {
        if (act.web != null && act.web.getScrollY() < act.getResources().getDisplayMetrics().heightPixels / 2) showBars();
    }

    void showBarsFor(Tab tab) {
        barsTab = tab;
        showBars();
    }

    private void showBars() {
        moveBars(1);
    }

    private void hideBars() {
        moveBars(0);
    }

    // The bars and the page between them slide with translationY, which needs no layout. The page changes size
    // once per fold: hiding hands it the bars' room first, with everything still drawn where it was, and
    // showing takes the room back after the slide. So the WebView resizes (and the page gets a resize event)
    // once instead of on every frame, and no gap opens under the page on the way.
    private void moveBars(float to) {
        if (barsTarget == to) return;
        barsTarget = to;
        ValueAnimator old = barsAnim;
        if (to == 0 && !barsOut) setBarsOut(true);
        ValueAnimator a = barsAnim = ValueAnimator.ofFloat(barsShown, to);
        if (old != null) old.cancel();
        a.setDuration(Math.round(BARS_MS * Math.abs(to - barsShown)));
        a.addUpdateListener(x -> placeBars((float) x.getAnimatedValue()));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator x) {
                if (a == barsAnim && to == 1 && barsOut) setBarsOut(false);
            }
        });
        a.start();
        long quiet = a.getDuration() + 150;
        barsQuietUntil = android.os.SystemClock.uptimeMillis() + quiet;
        scrollRun = 0;
        if (to == 0) act.frame.postDelayed(this::showBarsIfNearTop, quiet + 20);
    }

    private void placeBars(float shown) {
        barsShown = shown;
        if (topBar == null) topBar = act.findViewById(R.id.topbar);
        // offsets from where the layout puts each view
        float top = barsOut ? shown * topBar.getHeight() : -(1 - shown) * topBar.getHeight();
        float bottom = barsOut ? -shown * groupBarHeight() : (1 - shown) * groupBarHeight();
        topBar.setTranslationY(top);
        act.find.findBar.setTranslationY(top);
        act.progress.setTranslationY(top);
        act.pull.setTranslationY(top);
        act.strip.groupBar.setTranslationY(bottom);
    }

    // Out: the bars' margins hide them and the page fills the screen; in: they take their room back.
    private void setBarsOut(boolean out) {
        barsOut = out;
        if (topBar == null) topBar = act.findViewById(R.id.topbar);
        setMargins(topBar, out ? -topBar.getHeight() : 0, 0);
        setMargins(act.strip.groupBar, 0, out ? -groupBarHeight() : 0);
        placeBars(barsShown);
    }

    // the group bar's height is fixed in main.xml and known while it is gone, so a tab that joins a group stays folded
    private int groupBarHeight() {
        return act.strip.groupBar.getLayoutParams().height > 0 ? act.strip.groupBar.getLayoutParams().height : act.strip.groupBar.getHeight();
    }

    private static void setMargins(View v, int top, int bottom) {
        ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
        if (p.topMargin == top && p.bottomMargin == bottom) return;
        p.topMargin = top;
        p.bottomMargin = bottom;
        v.setLayoutParams(p);
    }
}
