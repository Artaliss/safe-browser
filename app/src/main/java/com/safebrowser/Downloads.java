package com.safebrowser;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.webkit.CookieManager;
import android.webkit.URLUtil;

import java.util.Locale;

import static com.safebrowser.Hosts.sameSite;
import static com.safebrowser.Urls.isWeb;

// Downloads a page starts, after a question that names the file and warns about app installers.
final class Downloads {
    private final MainActivity act;

    Downloads(MainActivity act) {
        this.act = act;
    }

    // Characters that flip the direction of the text after them: "photo<RLO>gpj.apk" shows as "photokpa.jpg".
    private static final String BIDI_CONTROLS = "[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]";

    // page: the address of the page the file came from
    void confirmDownload(String url, String ua, String disposition, String mime, String page) {
        Uri u = Uri.parse(url);
        if (!isWeb(u)) {
            act.toast(R.string.download_not_web);
            return;
        }
        String name = URLUtil.guessFileName(url, disposition, mime).replaceAll(BIDI_CONTROLS, "");
        String lower = name.toLowerCase(Locale.ROOT);
        // .apks, .xapk and .apkm are bundles that app-store installers unpack into an app
        boolean apk = lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".apkm")
                || "application/vnd.android.package-archive".equals(mime);
        new AlertDialog.Builder(act)
                .setTitle(apk ? act.getString(R.string.download_apk_title) : act.getString(R.string.download_title))
                .setMessage(act.getString(R.string.download_message, name, u.getHost(), apk ? act.getString(R.string.download_apk_warning) : ""))
                .setPositiveButton(R.string.download, (d, w) -> {
                    DownloadManager.Request r = new DownloadManager.Request(u);
                    // a file from the page's own site may need its sign-in; one from any other site gets no cookies
                    String cookie = page != null && sameSite(u.getHost(), Uri.parse(page).getHost())
                            ? CookieManager.getInstance().getCookie(url) : null;
                    if (cookie != null) r.addRequestHeader("Cookie", cookie);
                    r.addRequestHeader("User-Agent", ua);
                    r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    ((DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(r);
                    act.toast(act.getString(R.string.download_started, name));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
