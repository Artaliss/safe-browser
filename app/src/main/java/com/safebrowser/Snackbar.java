package com.safebrowser;

import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

// A small bar at the bottom of the screen for a message a toast is too short for, or one with a button such as
// "เลิกทำ". One shows at a time: a new message takes the place of the old one. It sits above the system's
// gesture area and above the group bar, and goes away by itself after a few seconds.
final class Snackbar {
    private final MainActivity act;

    Snackbar(MainActivity act) {
        this.act = act;
    }

    private static final int PLAIN_MS = 4000, ACTION_MS = 6000;
    private LinearLayout bar;
    private TextView text;
    private Button button;
    private Runnable onAction, onGone;
    private final Runnable timeUp = this::dismiss;

    void show(CharSequence message) {
        show(message, null, null, null);
    }

    void show(CharSequence message, String action, Runnable onAction) {
        show(message, action, onAction, null);
    }

    // onGone runs once the bar goes, whether it timed out, its button was pressed or another message took its place.
    // A message without a button doesn't push away one with a button, such as an undo still on offer: it shows
    // as a long toast instead.
    void show(CharSequence message, String action, Runnable onAction, Runnable onGone) {
        if (action == null && this.onAction != null && bar.getVisibility() == View.VISIBLE) {
            Toast.makeText(act, message, Toast.LENGTH_LONG).show();
            return;
        }
        Runnable old = this.onGone;
        this.onGone = null;
        if (old != null && old != onGone) old.run(); // the same onGone again means the same news, brought up to date
        if (bar == null) build();
        this.onAction = onAction;
        this.onGone = onGone;
        text.setText(message);
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) button.setText(action);
        ViewGroup root = act.findViewById(android.R.id.content);
        if (bar.getParent() != root || root.indexOfChild(bar) != root.getChildCount() - 1) {
            // last in the content view, so it is drawn over layers added after it was first shown
            if (bar.getParent() != null) ((ViewGroup) bar.getParent()).removeView(bar);
            root.addView(bar);
        }
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) bar.getLayoutParams();
        int side = dp(8);
        p.setMargins(side, 0, side, side + bottomGap(root));
        bar.setLayoutParams(p);
        bar.animate().cancel();
        if (bar.getVisibility() != View.VISIBLE) {
            bar.setAlpha(0f);
            bar.setTranslationY(dp(16));
            bar.setVisibility(View.VISIBLE);
        }
        bar.animate().alpha(1f).translationY(0).setDuration(150);
        act.ui.removeCallbacks(timeUp);
        act.ui.postDelayed(timeUp, timeout(action != null));
    }

    void dismiss() {
        Runnable gone = onGone;
        onAction = onGone = null;
        hide();
        if (gone != null) gone.run();
    }

    private void hide() {
        act.ui.removeCallbacks(timeUp);
        if (bar == null || bar.getVisibility() != View.VISIBLE) return;
        bar.animate().cancel();
        bar.animate().alpha(0f).translationY(dp(16)).setDuration(150).withEndAction(() -> bar.setVisibility(View.GONE));
    }

    private void build() {
        bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        // like Material's snackbar: a dark bar on a light screen, a light bar on a dark one
        bar.setBackground(act.box(act.dark ? 0xFFE8EAED : 0xFF323232, 0, 0, 8));
        bar.setElevation(dp(6));
        bar.setClickable(true); // a tap on the bar doesn't reach the page under it
        bar.setPadding(dp(16), dp(4), dp(4), dp(4));
        bar.setMinimumHeight(dp(48));
        text = new TextView(act);
        text.setTextColor(act.dark ? 0xFF202124 : 0xFFFFFFFF);
        text.setTextSize(14);
        text.setPadding(0, dp(10), dp(8), dp(10));
        text.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); // TalkBack reads each new message
        bar.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        button = new Button(act, null, android.R.attr.borderlessButtonStyle);
        button.setTextColor(act.dark ? 0xFF1A73E8 : 0xFF8AB4F8);
        button.setAllCaps(false);
        button.setOnClickListener(v -> {
            Runnable r = onAction, gone = onGone;
            onAction = onGone = null;
            hide();
            if (r != null) r.run(); // before onGone, which may let go of what the action needs
            if (gone != null) gone.run();
        });
        bar.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.setVisibility(View.GONE);
        bar.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    // How far above the bottom of the content view the bar must sit. The navigation bar or the gesture strip may
    // lie under the content view (when the app draws behind them) or below it (when it doesn't), so only the part
    // that overlaps counts. The group bar and the ad picker's bar at the bottom count too, while they show.
    private int bottomGap(View root) {
        int[] at = new int[2];
        root.getLocationInWindow(at);
        int contentBottom = at[1] + root.getHeight(), floor = contentBottom;
        WindowInsets in = root.getRootWindowInsets();
        if (in != null) {
            int system = Build.VERSION.SDK_INT >= 30
                    ? in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.mandatorySystemGestures() | WindowInsets.Type.ime()).bottom
                    : Math.max(legacyBottom(in), in.getMandatorySystemGestureInsets().bottom);
            floor = Math.min(floor, act.getWindow().getDecorView().getHeight() - system);
        }
        View group = act.strip.groupBar;
        if (group != null && group.getVisibility() == View.VISIBLE && act.switcher.panel.getVisibility() != View.VISIBLE) {
            group.getLocationInWindow(at);
            floor = Math.min(floor, at[1]);
        }
        View picker = act.picker.pickerBar;
        if (picker != null && picker.getHeight() > 0) {
            picker.getLocationInWindow(at);
            floor = Math.min(floor, at[1]);
        }
        return Math.max(0, contentBottom - floor);
    }

    @SuppressWarnings("deprecation")
    private static int legacyBottom(WindowInsets in) {
        return in.getSystemWindowInsetBottom(); // Android 10: the navigation bar, and the keyboard when it is up
    }

    // TalkBack users can ask Android for more time to read messages and reach their buttons.
    private int timeout(boolean withAction) {
        int ms = withAction ? ACTION_MS : PLAIN_MS;
        AccessibilityManager am = (AccessibilityManager) act.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
        if (am == null) return ms;
        return am.getRecommendedTimeoutMillis(ms, AccessibilityManager.FLAG_CONTENT_TEXT
                | (withAction ? AccessibilityManager.FLAG_CONTENT_CONTROLS : 0));
    }

    private int dp(float v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }
}
