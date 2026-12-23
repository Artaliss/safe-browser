package com.safebrowser;

import android.content.ActivityNotFoundException;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Message;
import android.view.View;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

// What a page asks of the browser around it: new windows, dialogs, progress, fullscreen, favicons, files.
final class ChromeClient extends WebChromeClient {
    private final MainActivity act;

    ChromeClient(MainActivity act) {
        this.act = act;
    }

    @Override
    public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture, Message msg) {
        return act.guard.openPopup(view, msg);
    }

    // window.close(): sign-in and payment popups end this way once they are done
    @Override
    public void onCloseWindow(WebView window) {
        if (act.guard.pending.containsKey(window)) {
            act.guard.discard(window);
            return;
        }
        Tab tab = act.tabs.tabOf.get(window);
        if (tab != null) act.ui.post(() -> {
            if (act.tabs.allTabs().contains(tab)) act.tabs.closeToOpener(tab, false); // the page closed it, not the user
        });
    }

    @Override
    public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
        return act.jsDialogs.jsDialog(view, url, message, null, result, JsDialogs.JS_ALERT);
    }

    @Override
    public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
        return act.jsDialogs.jsDialog(view, url, message, null, result, JsDialogs.JS_CONFIRM);
    }

    @Override
    public boolean onJsPrompt(WebView view, String url, String message, String value, JsPromptResult result) {
        return act.jsDialogs.jsDialog(view, url, message, value, result, JsDialogs.JS_PROMPT);
    }

    @Override
    public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
        return act.jsDialogs.jsDialog(view, url, message, null, result, JsDialogs.JS_LEAVE);
    }

    @Override
    public void onProgressChanged(WebView view, int p) {
        Guard.Pending pp = act.guard.pending.get(view);
        if (view != act.web && (pp == null || !pp.popup)) return; // a tapped popup loading out of sight shows here too
        act.progress.setProgress(p);
        act.progress.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
        if (p == 100) act.pull.setRefreshing(false);
    }

    @Override
    public void onShowCustomView(View v, CustomViewCallback cb) {
        act.full.enterFullscreen(v, cb);
    }

    @Override
    public void onReceivedIcon(WebView view, Bitmap icon) {
        act.strip.refreshStripFor(view);
    }

    @Override
    public void onHideCustomView() {
        act.full.exitFullscreen();
    }

    @Override
    public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
        if (act.fileCallback != null) act.fileCallback.onReceiveValue(null);
        act.fileCallback = cb;
        try {
            act.startActivityForResult(params.createIntent(), MainActivity.REQ_FILE);
            return true;
        } catch (ActivityNotFoundException e) {
            act.fileCallback = null;
            return false;
        }
    }
}
