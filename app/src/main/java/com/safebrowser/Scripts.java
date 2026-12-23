package com.safebrowser;

import android.content.res.Resources;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

// The JavaScript the app puts into pages, from res/raw/*.js, read once per process. Each file starts with
// comment lines that explain it; those are dropped, and the rest goes to the page exactly as it is in the file.
final class Scripts {
    final String adClean; // called with the app's ad hosts, installed in every page (see WebViews.createWebView)
    final String topCheck; // installed with adClean; window.__sbTop(x, y)
    final String topAt; // topCheck as a function of (x, y), for WebViews without document-start scripts
    final String fingerStart; // window.__sbFinger(x, y), installed at document start (see Fingers)
    final String uncoverAuto; // run once a page has finished
    final String uncoverAll; // the menu's "remove what covers the screen"
    final String skipYtAds; // run on YouTube pages
    final String busy; // asked before a tab sleeps (see TabLife.askBusy)
    final String picker; // the tap-to-hide element picker
    final String adAt; // a function of (x, y): is what a long-press found worth hiding?
    final String hideStyle; // a function of the hide rules' CSS
    final String videoState; // asked while a video is fullscreen (see Fullscreen.watchVideo)
    final String blobRead, blobPart, downloadName; // saving a file the page made itself (see Downloads.fromPage)
    final String blobKeep; // installed at document start: the Blobs and link names those three read

    private static Scripts loaded;

    static synchronized Scripts load(Resources r) {
        if (loaded == null) loaded = new Scripts(r);
        return loaded;
    }

    private Scripts(Resources r) {
        adClean = read(r, R.raw.ad_clean);
        topCheck = read(r, R.raw.top_check);
        topAt = read(r, R.raw.top_at);
        fingerStart = read(r, R.raw.finger_start);
        uncoverAuto = read(r, R.raw.uncover_auto);
        uncoverAll = read(r, R.raw.uncover_all);
        skipYtAds = read(r, R.raw.skip_yt_ads);
        busy = read(r, R.raw.busy);
        picker = read(r, R.raw.picker);
        adAt = read(r, R.raw.ad_at);
        hideStyle = read(r, R.raw.hide_style);
        videoState = read(r, R.raw.video_state);
        blobRead = read(r, R.raw.blob_read);
        blobPart = read(r, R.raw.blob_part);
        downloadName = read(r, R.raw.download_name);
        blobKeep = read(r, R.raw.blob_keep);
    }

    private static String read(Resources r, int id) {
        try (InputStream in = r.openRawResource(id)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return strip(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("can't read a script from res/raw", e); // the APK itself is broken
        }
    }

    // the script in a file: without the comment lines at its top and the line break at its end
    static String strip(String file) {
        int start = 0;
        while (file.startsWith("//", start)) {
            int end = file.indexOf('\n', start);
            if (end < 0) return "";
            start = end + 1;
        }
        int end = file.length();
        while (end > start && (file.charAt(end - 1) == '\n' || file.charAt(end - 1) == '\r')) end--;
        return file.substring(start, end);
    }
}
