package com.safebrowser;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

// Updates from GitHub Releases: checks the latest release, offers it, and has DownloadManager fetch the APK into
// the app's own folder. UpdateCheck looks the file over when it lands; the system installer does the rest.
final class Updater {
    private final MainActivity act;

    Updater(MainActivity act) {
        this.act = act;
    }

    private static final String RELEASES = "https://api.github.com/repos/Artaliss/safe-browser/releases/latest";
    private static final String DOWNLOAD_PREFIX = "https://github.com/Artaliss/safe-browser/releases/download/";
    private static final String UPDATE_APK = "SafeBrowser.apk"; // the release file build.yml uploads
    private static final long CHECK_EVERY_MS = 6 * 3600_000L; // at launch, at most this often
    private static final int TIMEOUT_MS = 10_000; // for the GitHub API

    // A check now and then as the app starts, and a look at an update that finished downloading while it was closed.
    void checkAtLaunch() {
        if (System.currentTimeMillis() - act.prefs.getLong("lastUpdateCheck", 0) > CHECK_EVERY_MS) checkUpdate(false);
        // an update download that finished while the app was closed still gets looked over
        long update = act.prefs.getLong("updateId", -1);
        if (update >= 0) UpdateCheck.finished(act.getApplicationContext(), update);
    }

    long installedVersion() {
        try {
            return act.getPackageManager().getPackageInfo(act.getPackageName(), 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    void checkUpdate(boolean manual) {
        // a debug build is a change being tried out; the release would install over it
        if ((act.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            if (manual) act.toast(R.string.update_debug);
            return;
        }
        act.prefs.edit().putLong("lastUpdateCheck", System.currentTimeMillis()).apply();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setConnectTimeout(TIMEOUT_MS);
                c.setReadTimeout(TIMEOUT_MS);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    for (String line; (line = r.readLine()) != null; ) sb.append(line);
                }
                JSONObject rel = new JSONObject(sb.toString());
                long latest = Long.parseLong(rel.getString("tag_name").substring(1));
                JSONArray assets = rel.getJSONArray("assets");
                String found = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (UPDATE_APK.equals(a.optString("name"))) found = a.getString("browser_download_url");
                }
                if (found == null) throw new IOException(act.getString(R.string.update_no_apk, UPDATE_APK));
                String apk = found;
                String notes = rel.optString("body");
                act.onUi(() -> {
                    if (latest > installedVersion() && apk.startsWith(DOWNLOAD_PREFIX)) offerUpdate(latest, apk, notes);
                    else if (manual) act.toast(act.getString(R.string.update_latest, String.valueOf(installedVersion())));
                });
            } catch (IOException | JSONException | RuntimeException e) {
                if (manual) act.onUi(() -> act.toast(act.getString(R.string.update_check_failed, e.getMessage())));
            }
        }).start();
    }

    private void offerUpdate(long build, String apk, String notes) {
        new AlertDialog.Builder(act)
                .setTitle(act.getString(R.string.update_available, String.valueOf(build)))
                .setMessage(notes.isEmpty() ? act.getString(R.string.update_ask) : notes)
                .setPositiveButton(R.string.update, (d, w) -> downloadUpdate(build, apk))
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    // The app never installs APKs itself (that looks like a dropper to Play Protect); the system installer
    // opens when the user taps the finished download, and it only accepts an APK signed with this app's key.
    // The file goes to the app's own folder, where other apps can't swap it, and UpdateCheck looks it over the
    // moment it lands.
    private void downloadUpdate(long build, String apk) {
        long id = ((DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(new DownloadManager.Request(Uri.parse(apk))
                .setTitle("Safe Browser update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(act, Environment.DIRECTORY_DOWNLOADS, "SafeBrowser-" + build + ".apk"));
        act.prefs.edit().putLong("updateId", id).putLong("updateBuild", build).apply();
        new AlertDialog.Builder(act)
                .setTitle(R.string.update_downloading)
                .setMessage(R.string.update_downloading_note)
                .setPositiveButton(R.string.ok, null)
                .show();
    }
}
