package com.safebrowser;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.ContextMenu;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SafeBrowsingResponse;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.safebrowser.Hosts.baseDomain;
import static com.safebrowser.Hosts.isGoogle;
import static com.safebrowser.Hosts.isYouTube;
import static com.safebrowser.Hosts.siteOf;
import static com.safebrowser.Urls.isWeb;
import static com.safebrowser.Urls.toUrl;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 1;
    static final int REQ_IMAGE = 2;
    Tab cur; // current tab
    WebView web; // cur's WebView; select() keeps the two in step
    FrameLayout frame;
    SwipeRefreshLayout pull;
    EditText bar;
    ProgressBar progress;
    SharedPreferences prefs;
    // file work for snapshots and history, one job at a time in order, at background priority so it never
    // competes with scrolling; shared by every activity instance
    static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "io"));
    boolean docStart; // WebView can add scripts at document start
    Scripts scripts; // what the app puts into pages, from res/raw
    String startScript, cleanScript; // see onCreate
    boolean dark;

    private ValueCallback<Uri[]> fileCallback;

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

    final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("browser", MODE_PRIVATE);
        int mode = prefs.getInt("dark", 0); // 0 = follow system, 1 = on, 2 = off
        dark = mode == 1 || (mode == 0 && (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        setTheme(dark ? R.style.Dark : R.style.Light);
        super.onCreate(saved);
        setContentView(R.layout.main);
        frame = findViewById(R.id.frame);
        pull = findViewById(R.id.pull);
        // pull only when the finger went down with the page already at the very top (pullOk is set per touch)
        // a tab left blank after its renderer kept dying has no page to ask, so it can always be pulled
        pull.setOnChildScrollUpCallback((p, child) -> web == null || (!cur.blank && (web.getScrollY() > 0 || !fingers.pullOk)));
        pull.setOnRefreshListener(() -> {
            if (cur.blank) life.fill(cur); // the user asked to try again
            else web.reload();
        });
        full.fullscreen = findViewById(R.id.fullscreen);
        bar = findViewById(R.id.bar);
        progress = findViewById(R.id.progress);
        blocker.loadLists();
        scripts = Scripts.load(getResources());
        docStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        cleanScript = scripts.adClean + "(" + new JSONArray(blocker.lists.ads) + ")";
        startScript = cleanScript + ";" + scripts.topCheck;
        switcher.thumbs = new ThumbCache(new File(getCacheDir(), "thumbs"), 10 << 20, IO, ui);
        tabs.tabPrefs = getSharedPreferences("tabs", MODE_PRIVATE);
        if (!tabs.tabPrefs.contains("tabs") && prefs.contains("tabs")) { // older versions kept the tab list in the main prefs file
            tabs.tabPrefs.edit().putString("tabs", prefs.getString("tabs", "[]")).putInt("tab", prefs.getInt("tab", 0)).commit();
            prefs.edit().remove("tabs").remove("tab").apply();
        }

        bar.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_GO || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                guard.appLoad(web, toUrl(bar.getText().toString()));
                hideKeyboard(bar);
                web.requestFocus();
                return true;
            }
            return false;
        });
        switcher.setupTabViews();
        findViewById(R.id.menu).setOnClickListener(menus::showMenu);
        find.setupFind();

        tabs.restoreTabs();
        Set<Long> ids = new HashSet<>();
        for (Tab t : tabs.allTabs()) ids.add(t.id);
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
        if (web != null) {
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
        full.exitFullscreen();
        for (Tab t : tabs.allTabs()) tabs.dropView(t);
        // hidden popups and jump checks, plus any WebView discard() queued for destroying on the handler emptied above
        Set<WebView> left = new HashSet<>(guard.pending.keySet());
        ViewGroup content = findViewById(android.R.id.content);
        for (int i = 0; i < content.getChildCount(); i++) if (content.getChildAt(i) instanceof WebView) left.add((WebView) content.getChildAt(i));
        for (Guard.Pending p : guard.pending.values()) if (p.dialog != null && p.dialog.isShowing()) p.dialog.dismiss();
        guard.pending.clear();
        for (WebView v : left) {
            if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
            v.destroy();
        }
        blocker.requested.clear();
        super.onDestroy();
    }

    // For work handed back from another thread. A dialog shown after this Activity is gone (recreate() for
    // dark mode, say) would crash the app, so the work is dropped then.
    void onUi(Runnable r) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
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
        if (p.dataSize() < 100_000) out.putBundle("page", page);
        p.recycle();
    }

    GradientDrawable box(int fill, int stroke, float strokeDp, float radiusDp) {
        float d = getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setStroke(Math.round(strokeDp * d), stroke);
        g.setCornerRadius(radiusDp * d);
        return g;
    }

    // ---- WebView setup ----

    WebView createWebView() {
        WebView w = new WebView(this);
        // video players usually sit in another site's iframe, which evaluateJavascript never reaches
        if (docStart) WebViewCompat.addDocumentStartJavaScript(w, startScript, Collections.singleton("*"));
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
        if (dark && WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, true);

        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                if (!req.isForMainFrame()) return false;
                Uri to = req.getUrl();
                Guard.Pending p = guard.pending.get(view);
                if (p != null) return !guard.follow(view, p, to.toString(), req.isRedirect());
                Tab tab = tabs.tabOf.get(view);
                if (tab == null) return true; // a WebView on its way out (see discard): it goes nowhere
                if (images.lensExactTab(view, to.toString())) return true;
                if (!isWeb(to)) {
                    blocked("ลิงก์เปิดแอปอื่น (" + to.getScheme() + ":)");
                    guard.appLoads.remove(view);
                    guard.leaveIfUntouched(tab);
                    return true;
                }
                // redirects are only stopped for sites on the user's blacklist
                if (blocker.isUserBlocked(to.getHost())) {
                    blocked("เว็บที่คุณบล็อกไว้ (" + baseDomain(to.getHost()) + ")");
                    guard.appLoads.remove(view);
                    guard.leaveIfUntouched(tab);
                    return true;
                }
                // a redirect, or a script jumping without a tap, to another site: follow it out of sight, then block or ask
                String from = siteOf(view.getUrl()), site = siteOf(to.toString());
                if (!req.isRedirect()) guard.appLoads.remove(view); // a new navigation ends the trust an app load gave its redirects
                boolean picked = RedirectRules.picked(req.hasGesture(), req.isRedirect(), fingers.fingerSites(tab), site);
                if (picked) guard.tapped.put(tab, site);
                if (RedirectRules.needsCheck(from, site, req.isRedirect(), picked, guard.tapped.get(tab), guard.appLoads.contains(view))) {
                    guard.checkJump(view, to.toString(), req.hasGesture());
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap icon) {
                Guard.Pending p = guard.pending.get(view);
                if (p != null) {
                    // a page committed (after any server redirects): check it too, and remember it as the landing
                    // with no hop seen before it, the first page is the link itself, so it counts as the user's pick
                    if (!url.startsWith("about:") && guard.follow(view, p, url, p.hops > 0)) {
                        p.landed = url;
                        blocker.clearRequested(view);
                    }
                    return;
                }
                if (images.lensExactTab(view, url)) {
                    view.stopLoading();
                    return;
                }
                Tab tab = tabs.tabOf.get(view);
                if (tab != null && tab.blank) { // something loaded into a blank tab, from the address bar say
                    tab.blank = tab.held = false;
                    tab.state = null;
                }
                if (tab != null) guard.postedJump(view, tab, url);
                if (guard.landing.remove(view)) view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT); // see land()
                if (tab != null) jsDialogs.dialogCount.remove(tab); // a new page gets a fresh allowance of alerts
                if (view == web && !bar.hasFocus()) bar.setText(url);
                blocker.clearRequested(view);
            }

            @Override
            public void onSafeBrowsingHit(WebView view, WebResourceRequest req, int threat, SafeBrowsingResponse cb) {
                // false: don't send Google a report about this visit
                cb.backToSafety(false);
                blocked("เว็บอันตรายตาม Google Safe Browsing (" + req.getUrl().getHost() + ")");
                if (guard.pending.containsKey(view)) guard.drop(view);
                else guard.leaveIfUntouched(tabs.tabOf.get(view)); // a popup tab nobody touched has nothing safe to go back to
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return blocker.intercept(view, req);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                hider.applyHidden(view, url); // a new document: it needs the rules even when they are the same as before
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT); // a restored tab's first page may have come from cache
                Guard.Pending p = guard.pending.get(view);
                if (p == null) pageDone(view, url);
                // a loader page may still jump somewhere by script, so wait for a quiet moment before deciding
                else if (!url.startsWith("about:")) guard.settleLater(view, p, 1200);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                // all WebViews share one renderer, so popups still loading out of sight die with it: just drop them
                if (guard.pending.containsKey(view)) guard.discard(view);
                else life.rebuildTab(view, detail.didCrash());
                return true; // false would take the whole app down with the renderer
            }
        });

        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message msg) {
                return guard.openPopup(view, msg);
            }

            // window.close(): sign-in and payment popups end this way once they are done
            @Override
            public void onCloseWindow(WebView window) {
                if (guard.pending.containsKey(window)) {
                    guard.discard(window);
                    return;
                }
                Tab tab = tabs.tabOf.get(window);
                if (tab != null) ui.post(() -> {
                    if (tabs.allTabs().contains(tab)) tabs.closeToOpener(tab);
                });
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                return jsDialogs.jsDialog(view, url, message, null, result, JsDialogs.JS_ALERT);
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                return jsDialogs.jsDialog(view, url, message, null, result, JsDialogs.JS_CONFIRM);
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String value, JsPromptResult result) {
                return jsDialogs.jsDialog(view, url, message, value, result, JsDialogs.JS_PROMPT);
            }

            @Override
            public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
                return jsDialogs.jsDialog(view, url, message, null, result, JsDialogs.JS_LEAVE);
            }

            @Override
            public void onProgressChanged(WebView view, int p) {
                Guard.Pending pp = guard.pending.get(view);
                if (view != web && (pp == null || !pp.popup)) return; // a tapped popup loading out of sight shows here too
                progress.setProgress(p);
                progress.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
                if (p == 100) pull.setRefreshing(false);
            }

            @Override
            public void onShowCustomView(View v, CustomViewCallback cb) {
                full.enterFullscreen(v, cb);
            }

            @Override
            public void onReceivedIcon(WebView view, Bitmap icon) {
                strip.refreshStripFor(view);
            }

            @Override
            public void onHideCustomView() {
                full.exitFullscreen();
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                    return true;
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
            }
        });

        w.setDownloadListener((url, ua, disposition, mime, length) -> {
            // the page the download came from: the tab itself, or for a popup the tab that opened it
            Guard.Pending p = guard.pending.get(w);
            WebView from = p == null ? w : p.opener != null && p.opener.view != null ? p.opener.view : web;
            downloads.confirmDownload(url, ua, disposition, mime, from == null ? null : from.getUrl());
            guard.appLoads.remove(w); // the load ended in a file, so no page will commit to end its trust
            if (guard.pending.containsKey(w)) guard.discard(w); // a popup that was only a download has nothing left to show
        });
        w.setFindListener((i, count, done) -> {
            if (done && w == web) find.findCount.setText(count == 0 ? "0/0" : (i + 1) + "/" + count);
        });
        registerForContextMenu(w);
        // see finger_start.js; without document-start scripts there is no probe, and only plain links count as a pick
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            WebViewCompat.addDocumentStartJavaScript(w, scripts.fingerStart, Collections.singleton("*"));
        w.setOnTouchListener((v, e) -> fingers.onTouch(w, e));
        w.setOnScrollChangeListener((v, x, y, oldX, oldY) -> bars.onPageScroll(w, y, oldY));
        return w;
    }

    // What a tab does once its page has finished loading.
    void pageDone(WebView view, String url) {
        hider.applyHidden(view, url, false);
        if (view == web && !bar.hasFocus()) bar.setText(url);
        Tab tab = tabs.tabOf.get(view);
        if (tab != null) tab.loadingUntil = 0;
        if (view != web) life.restSoon(); // a tab that loaded out of sight, like one opened in the background, can sleep now
        library.addHistory(view.getTitle(), url);
        strip.refreshStripFor(view);
        String host = Uri.parse(url).getHost();
        // Google's own search overlays look like full-screen layers; leave its pages alone
        if (!isGoogle(host)) view.evaluateJavascript(scripts.uncoverAuto, null);
        if (isYouTube(host)) view.evaluateJavascript(scripts.skipYtAds, null);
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

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_IMAGE && result == RESULT_OK && data != null && data.getData() != null) images.imagePicked(data.getData());
        if (req == REQ_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (picker.pickerBar != null) picker.stopPicker();
        else if (images.cropLayer != null) images.closeCrop();
        else if (full.customView != null) full.exitFullscreen();
        else if (switcher.groupOverlay.getVisibility() == View.VISIBLE) switcher.closeGroupSheet();
        else if (switcher.selecting) switcher.setSelecting(false);
        else if (switcher.panel.getVisibility() == View.VISIBLE) switcher.hideSwitcher();
        else if (find.findBar.getVisibility() == View.VISIBLE) find.closeFind();
        else if (web.canGoBack()) web.goBack();
        else if (tabs.allTabs().contains(tabs.openedFrom.get(cur))) tabs.closeToOpener(cur); // a tab a link just opened: close it, back to that link's page
        else moveTaskToBack(true); // a kept tab: leave the app, tabs stay open
    }

    void hideKeyboard(View v) {
        v.clearFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    void blocked(String what) {
        toast("บล็อกแล้ว: " + what);
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }}
