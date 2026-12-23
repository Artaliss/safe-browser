package com.safebrowser;

import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Build;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;

// Fullscreen video, and searching by a frame of it: a long press on the video or a button in its corner. A video
// wider than tall turns the screen to landscape, and going home while it plays shrinks it into picture-in-picture.
final class Fullscreen {
    private final MainActivity act;

    Fullscreen(MainActivity act) {
        this.act = act;
    }

    FrameLayout fullscreen;
    View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private Button searchButton; // the corner button, when that's how the user searches by a frame

    private static final long WATCH_MS = 1000; // how often the page is asked about its video (see watchVideo)
    private final Runnable watch = this::watchVideo;
    private VideoShape shape = VideoShape.UNKNOWN; // the page's last answer
    private boolean sized; // the size is known and the screen was turned for it, or left as it was
    private boolean turned; // the screen was turned to landscape for this video
    private int orientationBefore; // what the activity asked for before that
    private boolean autoPip; // Android 12+ was told to go to picture-in-picture by itself on the way home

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
            fullscreen.addView(searchButton = fullscreenSearchButton(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        fullscreen.setVisibility(View.VISIBLE);
        act.systemBars.hide();
        if (!turned) orientationBefore = act.getRequestedOrientation();
        watchVideo();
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

    void exitFullscreen() {
        if (customView == null) return;
        fullscreen.removeAllViews(); // the video and our search button
        searchButton = null;
        // in picture-in-picture the black stays over the browser until the window closes or grows (see pipChanged)
        if (!act.isInPictureInPictureMode()) fullscreen.setVisibility(View.GONE);
        act.systemBars.show();
        act.ui.removeCallbacks(watch);
        if (turned) act.setRequestedOrientation(orientationBefore);
        sized = turned = false;
        shape = VideoShape.UNKNOWN;
        if (autoPip) setPip(false);
        customCallback.onCustomViewHidden();
        customView = null;
    }

    // Asks the page about its video now and then every WATCH_MS while it is fullscreen. The first answer with
    // a size turns the screen for a wide video; a size that comes later (the next video of a playlist) changes
    // nothing. Whether it plays decides picture-in-picture. Out of sight, unless in picture-in-picture, the page
    // isn't asked, and the handler just keeps the loop going for the return.
    private void watchVideo() {
        act.ui.removeCallbacks(watch);
        WebView w = act.web;
        if (customView == null || w == null) return;
        if (!act.stopped || act.isInPictureInPictureMode()) w.evaluateJavascript(act.scripts.videoState, r -> {
            if (customView == null) return;
            shape = VideoShape.parse(r);
            if (!sized && shape.known()) {
                sized = true;
                if (shape.landscape()) {
                    turned = true;
                    act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                }
            }
            if (Build.VERSION.SDK_INT >= 31) setPip(pipReady());
        });
        act.ui.postDelayed(watch, WATCH_MS);
    }

    // A video plays when the page says so, or, for one in another site's iframe, when the app plays sound.
    private boolean playing() {
        return shape.playing || act.getSystemService(AudioManager.class).isMusicActive();
    }

    // Picture-in-picture is for a fullscreen video that plays, with nothing of the app's own on top of it.
    private boolean pipReady() {
        return customView != null && act.images.cropLayer == null && act.picker.pickerBar == null && playing()
                && act.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private PictureInPictureParams pipParams(boolean auto) {
        int[] r = shape.pipRatio();
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder().setAspectRatio(new Rational(r[0], r[1]));
        Rect from = videoRect(r);
        if (from != null) b.setSourceRectHint(from);
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(auto);
        return b.build();
    }

    // Where the video most likely shows: the largest box of its shape in the middle of the fullscreen layer, in
    // window coordinates. Android shrinks that part of the screen into the window.
    private Rect videoRect(int[] r) {
        Rect f = new Rect();
        if (!fullscreen.getGlobalVisibleRect(f) || f.isEmpty()) return null;
        int w = f.width(), h = f.height();
        if ((long) w * r[1] > (long) h * r[0]) { // the screen is wider than the video: bars at the sides
            int vw = (int) ((long) h * r[0] / r[1]);
            f.left += (w - vw) / 2;
            f.right = f.left + vw;
        } else {
            int vh = (int) ((long) w * r[1] / r[0]);
            f.top += (h - vh) / 2;
            f.bottom = f.top + vh;
        }
        return f;
    }

    // Android 12 and later shrink the video into picture-in-picture by themselves on the way home, in step with
    // the gesture, once they are told the video plays. They are told again with each answer, for its shape.
    private void setPip(boolean auto) {
        if (!auto && !autoPip) return;
        autoPip = auto;
        try {
            act.setPictureInPictureParams(pipParams(auto));
        } catch (IllegalStateException | IllegalArgumentException ignored) { // turned off on this device
            autoPip = false;
        }
    }

    // onUserLeaveHint: the user is going home or to another app. Before Android 12, or before the page first
    // answered, the app asks for picture-in-picture itself.
    void leaving() {
        if (autoPip || act.isInPictureInPictureMode() || !pipReady()) return;
        try {
            act.enterPictureInPictureMode(pipParams(false));
        } catch (IllegalStateException | IllegalArgumentException ignored) {
        }
    }

    // The picture-in-picture window shows only the video: the black of the fullscreen layer covers the browser,
    // and the search button goes until the window grows back.
    void pipChanged(boolean pip) {
        if (searchButton != null) searchButton.setVisibility(pip ? View.GONE : View.VISIBLE);
        if (!pip && customView == null) fullscreen.setVisibility(View.GONE); // the page left fullscreen meanwhile
    }
}
