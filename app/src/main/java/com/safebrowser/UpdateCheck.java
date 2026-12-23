package com.safebrowser;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

// Looks over the update download as soon as it finishes: it must be this app, the build the release named,
// signed with the same key as the copy installed now. Anything else is deleted before anyone opens it. The
// manifest declares it, so Android starts the app to run it even if the app was closed during the download.
// The broadcast comes from the downloads provider, another app, so the receiver is exported; a fake one from
// some other app only makes it look at the download again.
public class UpdateCheck extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction()))
            finished(c.getApplicationContext(), intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1));
    }

    // true once the update download is over and dealt with; false while it runs, or for anyone else's download
    static boolean finished(Context app, long id) {
        SharedPreferences prefs = app.getSharedPreferences("browser", Context.MODE_PRIVATE);
        if (id < 0 || id != prefs.getLong("updateId", -1)) return false;
        DownloadManager dm = (DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
        int status;
        String local;
        try (Cursor q = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (q == null || !q.moveToFirst()) { // cancelled by the user
                prefs.edit().remove("updateId").apply();
                return true;
            }
            status = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            local = q.getString(q.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI));
        }
        if (status != DownloadManager.STATUS_SUCCESSFUL && status != DownloadManager.STATUS_FAILED) return false;
        prefs.edit().remove("updateId").apply();
        if (status == DownloadManager.STATUS_FAILED) return true;
        String problem = problem(app, local == null ? null : Uri.parse(local).getPath(), prefs.getLong("updateBuild", 0));
        if (problem != null) {
            dm.remove(id); // takes the file and its notification away
            Toast.makeText(app, app.getString(R.string.update_bad_file, problem), Toast.LENGTH_LONG).show();
        }
        return true;
    }

    // null when the file passes
    static String problem(Context app, String path, long build) {
        PackageManager pm = app.getPackageManager();
        PackageInfo apk = path == null ? null : pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
        if (apk == null) return app.getString(R.string.update_not_apk);
        if (!app.getPackageName().equals(apk.packageName)) return app.getString(R.string.update_other_app, apk.packageName);
        if (apk.getLongVersionCode() != build) return app.getString(R.string.update_wrong_build, String.valueOf(apk.getLongVersionCode()), String.valueOf(build));
        Set<String> mine;
        try {
            mine = signers(pm.getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES));
        } catch (PackageManager.NameNotFoundException e) {
            return app.getString(R.string.update_no_own_signature);
        }
        Set<String> theirs = signers(apk);
        if (mine.isEmpty() || theirs.isEmpty()) return app.getString(R.string.update_no_signature);
        if (!mine.equals(theirs)) return app.getString(R.string.update_other_key);
        return null;
    }

    // SHA-256 of each certificate the package's contents are signed with now
    static Set<String> signers(PackageInfo info) {
        Set<String> out = new HashSet<>();
        if (info == null || info.signingInfo == null) return out;
        for (android.content.pm.Signature s : info.signingInfo.getApkContentsSigners()) {
            try {
                StringBuilder hex = new StringBuilder();
                for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
                    hex.append(String.format("%02x", b));
                out.add(hex.toString());
            } catch (java.security.NoSuchAlgorithmException ignored) {
            }
        }
        return out;
    }
}
