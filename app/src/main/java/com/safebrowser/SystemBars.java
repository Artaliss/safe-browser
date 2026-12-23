package com.safebrowser;

import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

// Android's status bar, navigation bar and display cutout, and the keyboard. From Android 15 the window reaches
// under the bars and the cutout, and the keyboard no longer shrinks it. The content view (main.xml and the picker
// and crop screens other parts add to it) gets padding for all four, so the address bar, the find bar, the group
// bar and the switcher stay clear of them, and the page shrinks above the keyboard as adjustResize did. The
// padding shows the window's background, the same colour as the bars. On older versions Android fits the
// window inside the bars itself, the insets that reach here are 0, and the padding stays 0.
final class SystemBars {
    private final MainActivity act;

    SystemBars(MainActivity act) {
        this.act = act;
    }

    private View content;

    void setup() {
        content = act.findViewById(android.R.id.content);
        if (Build.VERSION.SDK_INT < 30) return; // Android 10 is never edge to edge
        content.setOnApplyWindowInsetsListener((v, in) -> {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            // the views inside sit clear of all of it now; a WebView told about the cutout would pad its page again
            return WindowInsets.CONSUMED;
        });
    }

    // For fullscreen video. The bars hide until a swipe from the edge shows them for a moment, and the padding
    // left at a display cutout turns black, as that strip of the screen was before Android 15.
    void hide() {
        content.setBackgroundColor(0xFF000000);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = act.getWindow().getInsetsController();
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        } else {
            act.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    // The controller keeps the theme's dark status bar icons; the old flags would have cleared them.
    void show() {
        content.setBackground(null);
        if (Build.VERSION.SDK_INT >= 30) act.getWindow().getInsetsController().show(WindowInsets.Type.systemBars());
        else act.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }
}
