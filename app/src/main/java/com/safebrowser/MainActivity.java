package com.safebrowser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ContextMenu;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.safebrowser.Urls.isWeb;
import static com.safebrowser.Urls.toUrl;

// The browser's one screen. It holds what every part shares (prefs, the tab on screen and its WebView, the main
// views, the page scripts), makes the parts, and hands Android's callbacks to them. The parts keep this activity
// and reach each other through it: act.tabs, act.guard and so on.
public class MainActivity extends Activity {
    static final int REQ_FILE = 1;
    static final int REQ_IMAGE = 2;
    // file work for snapshots and history, one job at a time in order, at background priority so it never
    // competes with scrolling; shared by every activity instance
    static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "io"));
    // the main thread's handler; onDestroy empties it, so every part posts its delayed work here
    final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences prefs;
    boolean dark;
    Tab cur; // current tab
    WebView web; // cur's WebView; select() keeps the two in step
    FrameLayout frame;
    SwipeRefreshLayout pull;
    EditText bar;
    ProgressBar progress;
    boolean docStart; // WebView can add scripts at document start
    Scripts scripts; // what the app puts into pages, from res/raw
    String startScript, cleanScript; // see onCreate
    ValueCallback<Uri[]> fileCallback;
    boolean stopped; // between onStop and onStart
    private static final int THUMB_CACHE_BYTES = 10 << 20; // tab snapshots kept on disk
    private static final int MAX_SAVED_PAGE = 100_000; // bytes of tab history kept for Android (see onSaveInstanceState)

    // The parts of the browser, each in a class of its own (see docs/ARCHITECTURE.md). A constructor only keeps
    // this activity; the work starts in onCreate.
    final Tabs tabs = new Tabs(this);
    final TabLife life = new TabLife(this);
    final Fingers fingers = new Fingers(this);
    final Guard guard = new Guard(this);
    final Blocker blocker = new Blocker(this);
    final Hider hider = new Hider(this);
    final Picker picker = new Picker(this);
    final Switcher switcher = new Switcher(this);
    final GroupStrip strip = new GroupStrip(this);
    final Bars bars = new Bars(this);
    final ImageSearch images = new ImageSearch(this);
    final Fullscreen full = new Fullscreen(this);
    final Downloads downloads = new Downloads(this);
    final Updater updater = new Updater(this);
    final FindBar find = new FindBar(this);
    final Library library = new Library(this);
    final BlockDialogs blockDialogs = new BlockDialogs(this);
    final JsDialogs jsDialogs = new JsDialogs(this);
    final Menus menus = new Menus(this);
    final WebViews webs = new WebViews(this);
    final SystemBars systemBars = new SystemBars(this);
    final AppPages pages = new AppPages(this);
    final Reader reader = new Reader(this);
    final TextSizes textSizes = new TextSizes(this);
    final Snackbar snack = new Snackbar(this);
    final UndoClose closed = new UndoClose(this);
    final AddressBar address = new AddressBar(this);
    final Settings settings = new Settings(this);
    final Backup backup = new Backup(this);
    final ExternalLinks links = new ExternalLinks(this);

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("browser", MODE_PRIVATE);
        int mode = prefs.getInt("dark", 0); // 0 = follow system, 1 = on, 2 = off
        dark = mode == 1 || (mode == 0 && (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        setTheme(dark ? R.style.Dark : R.style.Light);
        super.onCreate(saved);
        setContentView(R.layout.main);
        systemBars.setup();
        // Android 13 and later send back here; older versions call onBackPressed. The callback stays on even when
        // back leaves the app: Android's own back would close the browser if a link from another app opened it.
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        frame = findViewById(R.id.frame);
        pull = findViewById(R.id.pull);
        // pull only when the finger went down with the page already at the very top (pullOk is set per touch)
        // a tab left blank after its renderer kept dying has no page to ask, so it can always be pulled
        pull.setOnChildScrollUpCallback((p, child) -> web == null || (!cur.blank && (web.getScrollY() > 0 || !fingers.pullOk)));
        pull.setOnRefreshListener(() -> pages.reload(cur)); // a blank tab tries its page again too
        full.fullscreen = findViewById(R.id.fullscreen);
        bar = findViewById(R.id.bar);
        progress = findViewById(R.id.progress);
        blocker.loadLists();
        scripts = Scripts.load(getResources());
        docStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        cleanScript = scripts.adClean + "(" + new JSONArray(blocker.lists.ads) + ")";
        startScript = cleanScript + ";" + scripts.topCheck;
        switcher.thumbs = new ThumbCache(new File(getCacheDir(), "thumbs"), THUMB_CACHE_BYTES, IO, ui);
        tabs.tabPrefs = getSharedPreferences("tabs", MODE_PRIVATE);
        if (!tabs.tabPrefs.contains("tabs") && prefs.contains("tabs")) { // older versions kept the tab list in the main prefs file
            tabs.tabPrefs.edit().putString("tabs", prefs.getString("tabs", "[]")).putInt("tab", prefs.getInt("tab", 0)).commit();
            prefs.edit().remove("tabs").remove("tab").apply();
        }

        bar.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_GO || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                guard.appLoad(web, toUrl(bar.getText().toString(), settings.search()));
                hideKeyboard(bar);
                web.requestFocus();
                return true;
            }
            return false;
        });
        switcher.setupTabViews();
        findViewById(R.id.menu).setOnClickListener(menus::showMenu);
        find.setupFind();
        address.setup();
        settings.load(); // the home page, before restoreTabs may open it

        tabs.restoreTabs();
        Set<Long> ids = new HashSet<>();
        for (Tab t : tabs.allTabs()) ids.add(t.id);
        ids.addAll(closed.list.ids()); // and those of the recently closed tabs, for when one is reopened
        switcher.thumbs.keepOnly(ids, switcher::refreshCards); // snapshots of tabs closed in another run go
        Bundle page = saved == null ? null : saved.getBundle("page"); // the tab on screen when Android killed the app
        if (page != null && cur.blank) cur.state = page;
        if (saved == null) handleIntent(getIntent()); // recreate() would reopen the same link
        updater.checkAtLaunch();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    // links opened from other apps (when chosen as the default browser)
    private void handleIntent(Intent intent) {
        // http and https only: another app could hand over javascript:, file: or intent: links too
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null && isWeb(intent.getData()))
            tabs.newTab(intent.getData().toString());
    }

    @Override
    protected void onStart() {
        super.onStart();
        stopped = false;
        if (web == null) return;
        web.resumeTimers(); // onStop paused JavaScript timers in every WebView of the app, not just this one
        web.onResume();
    }

    @Override
    protected void onResume() {
        super.onResume();
        life.inBackground = false;
        if (cur != null) life.wake(cur); // blank if it was just restored, or its renderer died while the app was away
        life.restSoon(); // tabs that were due to sleep while the app was away
    }

    @Override
    protected void onPause() {
        super.onPause();
        life.inBackground = true;
        tabs.saveTabs();
        if (library.history != null) library.history.flush();
        switcher.thumbs.flush(); // so the cards still have pictures if Android ends the app in the background
    }

    // Out of sight the app keeps the tab on screen loaded but paused, so a quick look at a chat app doesn't
    // reload it, and the page that opened it, which a sign-in popup may still report back to. Every other tab
    // sleeps, popups still loading out of sight are dropped, and JavaScript timers stop until onStart.
    @Override
    protected void onStop() {
        super.onStop();
        stopped = true;
        if (web != null && !isInPictureInPictureMode()) { // a video in picture-in-picture plays on (see onPictureInPictureModeChanged)
            web.onPause();
            web.pauseTimers(); // for every WebView in the app
        }
        for (Map.Entry<WebView, Guard.Pending> e : new ArrayList<>(guard.pending.entrySet())) if (e.getValue().popup) guard.discard(e.getKey());
        life.sleepOtherTabs();
    }

    // Busy pages and the KEEP_LIVE tabs used last give their memory back too; the tab on screen stays.
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        life.sleepOtherTabs();
        // leaving the screen alone is no shortage; the switcher reads snapshots back from disk when it needs them
        if (level != TRIM_MEMORY_UI_HIDDEN) switcher.trimThumbnails();
    }

    // The manifest keeps this Activity through dark mode, font size, display size and language changes, so open
    // pages survive them. The theme is chosen in onCreate, though, so a dark mode that follows the system starts over.
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        boolean night = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (prefs.getInt("dark", 0) == 0 && night != dark) recreate();
    }

    // After recreate() a new Activity builds WebViews of its own. This one's must go now: left alone they keep
    // loading pages, and their callbacks and timers would reach views and dialogs that no longer exist.
    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null); // settle and cap checks, restTabs, closing untouched popups
        if (guard.redirectAsk != null && guard.redirectAsk.isShowing()) guard.redirectAsk.dismiss();
        address.hideSuggestions();
        settings.close();
        full.exitFullscreen();
        for (Tab t : tabs.allTabs()) tabs.dropView(t);
        // hidden popups and jump checks, plus any WebView discard() queued for destroying on the handler emptied above
        Set<WebView> left = new HashSet<>(guard.pending.keySet());
        ViewGroup content = findViewById(android.R.id.content);
        for (int i = 0; i < content.getChildCount(); i++) if (content.getChildAt(i) instanceof WebView) left.add((WebView) content.getChildAt(i));
        for (Guard.Pending p : guard.pending.values()) if (p.dialog != null && p.dialog.isShowing()) p.dialog.dismiss();
        guard.pending.clear();
        for (WebView v : left) WebViews.destroy(v);
        blocker.requested.clear();
        super.onDestroy();
    }

    // Android can kill the app while it sits in the background. Keeping the history of the tab on screen
    // lets the return trip restore that page from cache instead of fetching it again.
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (cur == null) return;
        Bundle page = cur.blank ? cur.state : null; // set when it hasn't loaded since it was restored or rebuilt
        if (page == null) {
            page = new Bundle();
            if (web.saveState(page) == null) return;
        }
        // a long history could push the bundle past Binder's 1 MB limit, and that crashes the app on its way out
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeBundle(page);
        if (p.dataSize() < MAX_SAVED_PAGE) out.putBundle("page", page);
        p.recycle();
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_IMAGE && result == RESULT_OK && data != null && data.getData() != null) images.imagePicked(data.getData());
        backup.onResult(req, result, data);
        if (req == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCallback = null;
        }
    }

    // Going home or to another app. A fullscreen video that plays goes on in picture-in-picture.
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        full.leaving();
    }

    // Closing the picture-in-picture window stops the app. onStop left the page running for the window, so it
    // pauses here instead.
    @Override
    public void onPictureInPictureModeChanged(boolean pip, Configuration c) {
        super.onPictureInPictureModeChanged(pip, c);
        full.pipChanged(pip);
        if (!pip && stopped && web != null) {
            web.onPause();
            web.pauseTimers();
        }
    }

    // Android 12L and older. Lint wants AndroidX's OnBackPressedDispatcher here, but Android 13 and later never
    // call this: they use the callback onCreate registers.
    @SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        back();
    }

    // Back, first match wins: the app's own screens over the page close first, then the page goes back.
    void back() {
        if (address.suggestionsShowing()) address.hideSuggestions();
        else if (picker.pickerBar != null) picker.stopPicker();
        else if (images.cropLayer != null) images.closeCrop();
        else if (full.customView != null) full.exitFullscreen();
        else if (switcher.groupOverlay.getVisibility() == View.VISIBLE) switcher.closeGroupSheet();
        else if (switcher.selecting) switcher.setSelecting(false);
        else if (switcher.panel.getVisibility() == View.VISIBLE) switcher.hideSwitcher();
        else if (find.findBar.getVisibility() == View.VISIBLE) find.closeFind();
        else if (pages.canGoBack(web)) pages.goBack(web); // past a failed address on an error page
        else if (tabs.allTabs().contains(tabs.openedFrom.get(cur))) tabs.closeToOpener(cur); // a tab a link just opened: close it, back to that link's page
        else moveTaskToBack(true); // a kept tab: leave the app, tabs stay open
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo info) {
        menus.longPress(v);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        full.watchVideoTouch(ev);
        return super.dispatchTouchEvent(ev);
    }

    // ---- helpers the parts share ----

    // For work handed back from another thread. A dialog shown after this Activity is gone (recreate() for
    // dark mode, say) would crash the app, so the work is dropped then.
    void onUi(Runnable r) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    void toast(int text) {
        toast(getString(text));
    }

    void blocked(String what) {
        toast(getString(R.string.blocked_toast, what));
    }

    void hideKeyboard(View v) {
        v.clearFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    GradientDrawable box(int fill, int stroke, float strokeDp, float radiusDp) {
        float d = getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setStroke(Math.round(strokeDp * d), stroke);
        g.setCornerRadius(radiusDp * d);
        return g;
    }

    JSONArray load(String key) {
        try {
            return new JSONArray(prefs.getString(key, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    void save(String key, JSONArray a) {
        prefs.edit().putString(key, a.toString()).apply();
    }
}
