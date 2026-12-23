package com.safebrowser;

import android.app.AlertDialog;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.widget.Button;
import android.widget.FrameLayout;

// Fullscreen video, and searching by a frame of it: a long press on the video or a button in its corner.
final class Fullscreen {
    private final MainActivity act;

    Fullscreen(MainActivity act) {
        this.act = act;
    }

    FrameLayout fullscreen;
    View customView;
    private WebChromeClient.CustomViewCallback customCallback;

    private static final int VIDEO_SEARCH_LONG_PRESS = 0, VIDEO_SEARCH_BUTTON = 1, VIDEO_SEARCH_OFF = 2;

    private int videoSearchMode() {
        return act.prefs.getInt("videoSearch", VIDEO_SEARCH_LONG_PRESS);
    }

    void chooseVideoSearch() {
        new AlertDialog.Builder(act)
                .setTitle(R.string.video_search_title)
                .setSingleChoiceItems(new String[]{act.getString(R.string.video_search_hold), act.getString(R.string.video_search_button), act.getString(R.string.video_search_off)}, videoSearchMode(), (d, i) -> {
                    act.prefs.edit().putInt("videoSearch", i).apply();
                    d.dismiss();
                })
                .show();
    }

    // Watches touches on fullscreen video without consuming them, so the player's own controls keep working.
    private GestureDetector videoGestures;

    void watchVideoTouch(MotionEvent ev) {
        if (customView != null && act.images.cropLayer == null && videoSearchMode() == VIDEO_SEARCH_LONG_PRESS) {
            if (videoGestures == null) videoGestures = new GestureDetector(act, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public void onLongPress(MotionEvent e) {
                    if (customView == null) return;
                    fullscreen.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    act.images.captureScreen(customView, act.images::showCrop);
                }
            });
            videoGestures.onTouchEvent(ev);
        }
    }

    // A page's video (or any element) asked for fullscreen.
    void enterFullscreen(View v, WebChromeClient.CustomViewCallback cb) {
        customView = v;
        customCallback = cb;
        fullscreen.addView(v);
        if (videoSearchMode() == VIDEO_SEARCH_BUTTON)
            fullscreen.addView(fullscreenSearchButton(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        fullscreen.setVisibility(View.VISIBLE);
        act.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private Button fullscreenSearchButton() {
        Button b = new Button(act);
        b.setText(R.string.video_search_this);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(act.box(0x99000000, 0x66FFFFFF, 1, 20));
        b.setOnClickListener(v -> {
            b.setVisibility(View.INVISIBLE); // keep the button itself out of the shot
            fullscreen.postDelayed(() -> act.images.captureScreen(customView, shot -> {
                b.setVisibility(View.VISIBLE);
                act.images.showCrop(shot);
            }), 80);
        });
        return b;
    }

    // ---- misc ----

    void exitFullscreen() {
        if (customView == null) return;
        fullscreen.removeAllViews(); // the video and our search button
        fullscreen.setVisibility(View.GONE);
        act.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        customCallback.onCustomViewHidden();
        customView = null;
    }
}
