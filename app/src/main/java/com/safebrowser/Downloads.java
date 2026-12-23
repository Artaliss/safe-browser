package com.safebrowser;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import static com.safebrowser.Hosts.sameSite;
import static com.safebrowser.Urls.isWeb;

// Downloads a page starts, after a question that names the file and warns about app installers. Web files go to
// DownloadManager. A file the page made itself (a blob: URL from its scripts, or a data: URL with the file inside
// it) is one DownloadManager can't fetch, so the app takes it from the page or the URL and saves it to Downloads.
final class Downloads {
    private final MainActivity act;

    Downloads(MainActivity act) {
        this.act = act;
    }

    // A blob is read through the page's memory and comes over as base64 text, a third bigger, so it has a limit.
    private static final long MAX_BLOB = 50L << 20;
    // WebView hands a data: URL over as one string; past a few MB it usually cuts it anyway
    private static final long MAX_DATA = 20L << 20;
    // base64 characters taken from the page per call; a multiple of 4, so each part decodes on its own
    private static final int PART = 512 * 1024;
    private static final long WAIT_MS = 100, MAX_WAIT_MS = 30_000; // for the page to finish reading a blob
    // for one part to come back; WebView drops the answer when the tab closes, sleeps or crashes meanwhile
    private static final long PART_MS = 15_000;
    private static final int MAX_NAME_LOOKUP = 100_000; // a longer data: URL isn't sent back to the page to find its link

    // Every download a page starts. source: the WebView the page is in, or null for a popup still out of sight,
    // which goes away right after this. page: the address of the page the file came from.
    void fromPage(WebView source, String url, String ua, String disposition, String mime, String page) {
        if (url.regionMatches(true, 0, "blob:", 0, 5)) {
            if (source == null) act.toast(R.string.download_not_web);
            else readBlob(source, url, disposition, mime);
        } else if (url.regionMatches(true, 0, "data:", 0, 5)) saveData(source, url, disposition, page);
        else confirmDownload(url, ua, disposition, mime, page);
    }

    void confirmDownload(String url, String ua, String disposition, String mime, String page) {
        Uri u = Uri.parse(url);
        if (!isWeb(u)) {
            act.toast(R.string.download_not_web);
            return;
        }
        String name = FileNames.clean(URLUtil.guessFileName(url, disposition, mime), null);
        ask(name, mime, u.getHost(), () -> {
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
        }, null);
    }

    // The question before any download: the file's name and the site it comes from, with a warning for app installers.
    private void ask(String name, String mime, String from, Runnable go, Runnable no) {
        String lower = name.toLowerCase(Locale.ROOT);
        // .apks, .xapk and .apkm are bundles that app-store installers unpack into an app
        boolean apk = lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".apkm")
                || "application/vnd.android.package-archive".equals(mime);
        AlertDialog.Builder b = new AlertDialog.Builder(act)
                .setTitle(apk ? act.getString(R.string.download_apk_title) : act.getString(R.string.download_title))
                .setMessage(act.getString(R.string.download_message, name, from == null ? "" : from, apk ? act.getString(R.string.download_apk_warning) : ""))
                .setPositiveButton(R.string.download, (d, w) -> go.run());
        if (no == null) b.setNegativeButton(R.string.cancel, null);
        else b.setNegativeButton(R.string.cancel, (d, w) -> no.run()).setOnCancelListener(d -> no.run());
        b.show();
    }

    // blob: the page starts reading the file at once, since pages often revoke the URL a moment after the click;
    // the question comes up meanwhile.
    private void readBlob(WebView w, String url, String disposition, String mime) {
        String id = Long.toString(Tab.newId(), 36);
        String type = mimeOrBinary(mime);
        w.evaluateJavascript(act.scripts.blobRead + "(" + JSONObject.quote(url) + ",'" + id + "'," + MAX_BLOB + ")", null);
        w.evaluateJavascript(act.scripts.downloadName + "(" + JSONObject.quote(url) + ")", r -> {
            String name = name(text(r), url, disposition, type);
            // blob:https://site/uuid: the site that made it
            ask(name, type, Uri.parse(url.substring(5)).getHost(), () -> {
                act.toast(act.getString(R.string.download_started, name));
                nextPart(w, id, new Save(name, type), 0, 0);
            }, () -> w.evaluateJavascript(act.scripts.blobPart + "('" + id + "',-1,0)", null));
        });
    }

    // Takes the blob from the page one PART at a time, oldest first, until it has all of it.
    private void nextPart(WebView w, String id, Save s, int from, long waited) {
        if (!act.tabs.tabOf.containsKey(w)) { // closed, or asleep: the page and its file are gone
            s.fail(R.string.download_page_failed);
            return;
        }
        boolean[] answered = {false};
        act.ui.postDelayed(() -> {
            if (answered[0]) return;
            answered[0] = true;
            s.fail(R.string.download_page_failed);
        }, PART_MS);
        w.evaluateJavascript(act.scripts.blobPart + "('" + id + "'," + from + "," + PART + ")", r -> {
            if (answered[0]) return; // too late: the save has failed already
            answered[0] = true;
            JSONObject o = object(r);
            String state = o == null ? "" : o.optString("s");
            if ("busy".equals(state)) {
                if (waited < MAX_WAIT_MS) act.ui.postDelayed(() -> nextPart(w, id, s, from, waited + WAIT_MS), WAIT_MS);
                else {
                    w.evaluateJavascript(act.scripts.blobPart + "('" + id + "',-1,0)", null);
                    s.fail(R.string.download_page_failed);
                }
            } else if ("ok".equals(state)) {
                String part = o.optString("p");
                long total = o.optLong("n");
                if (total > (MAX_BLOB / 3 + 1) * 4) { // the page's copy is its own to change, so the limit is checked here too
                    s.fail(R.string.download_too_big);
                    return;
                }
                s.write(() -> Base64.getDecoder().decode(part));
                int at = from + part.length();
                if (at >= total) s.done();
                else if (part.isEmpty()) s.fail(R.string.download_page_failed);
                else nextPart(w, id, s, at, 0);
            } else s.fail("big".equals(state) ? R.string.download_too_big : R.string.download_page_failed);
        });
    }

    // data: the file is in the URL itself.
    private void saveData(WebView source, String url, String disposition, String page) {
        DataUrl data = DataUrl.parse(url);
        if (data == null) {
            act.toast(R.string.download_not_web);
            return;
        }
        if (data.size() > MAX_DATA) {
            act.toast(R.string.download_too_big);
            return;
        }
        String from = page == null ? null : Uri.parse(page).getHost();
        Consumer<String> askWith = linked -> {
            String name = name(linked, url, disposition, data.mime);
            ask(name, data.mime, from, () -> {
                act.toast(act.getString(R.string.download_started, name));
                Save s = new Save(name, data.mime);
                s.write(data::bytes);
                s.done();
            }, null);
        };
        if (source == null || url.length() > MAX_NAME_LOOKUP) askWith.accept("");
        else source.evaluateJavascript(act.scripts.downloadName + "(" + JSONObject.quote(url) + ")", r -> askWith.accept(text(r)));
    }

    // The name for a file a page made: its link's download="" name, else the server's, else "download", with the
    // extension its type has when the name has none.
    private static String name(String linked, String url, String disposition, String mime) {
        String n = linked;
        if (n.isEmpty() && disposition != null && disposition.toLowerCase(Locale.ROOT).contains("filename"))
            n = URLUtil.guessFileName(url, disposition, mime);
        return FileNames.clean(n, MimeTypeMap.getSingleton().getExtensionFromMimeType(mime));
    }

    private static String mimeOrBinary(String mime) {
        if (mime == null) return "application/octet-stream";
        String m = mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        return m.matches("[a-z0-9.+-]+/[a-z0-9.+-]+") ? m : "application/octet-stream";
    }

    // evaluateJavascript's answer as a string, "" when it is not one (optString would turn null into "null")
    private static String text(String json) {
        try {
            Object v = new JSONArray("[" + json + "]").opt(0);
            return v instanceof String ? (String) v : "";
        } catch (JSONException e) {
            return "";
        }
    }

    private static JSONObject object(String json) {
        try {
            return new JSONArray("[" + json + "]").optJSONObject(0);
        } catch (JSONException e) {
            return null;
        }
    }

    // A file going into Downloads through MediaStore, written on the IO thread a part at a time. It stays pending,
    // so other apps don't see half a file, until done() finishes it; a failed one is deleted.
    private final class Save {
        private final String name, mime;
        private final ContentResolver resolver = act.getContentResolver();
        private Uri item;
        private OutputStream out;
        private boolean broken;

        Save(String name, String mime) {
            this.name = name;
            this.mime = mime;
        }

        void write(Callable<byte[]> bytes) {
            MainActivity.IO.execute(() -> {
                if (broken) return;
                try {
                    byte[] b = bytes.call();
                    if (out == null) open();
                    out.write(b);
                } catch (Exception e) { // a broken part, a full disk, no Downloads
                    broken = true;
                }
            });
        }

        void done() {
            MainActivity.IO.execute(() -> finish(broken ? R.string.download_save_failed : 0));
        }

        void fail(int why) {
            MainActivity.IO.execute(() -> {
                broken = true;
                finish(why);
            });
        }

        private void open() throws IOException {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, mime);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (item == null) throw new IOException("MediaStore gave no item");
            out = resolver.openOutputStream(item);
            if (out == null) throw new IOException("MediaStore gave no stream");
        }

        // why: 0 when it went well, otherwise the message that says what went wrong
        private void finish(int why) {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException e) {
                    if (why == 0) why = R.string.download_save_failed;
                }
                out = null;
            }
            if (why == 0 && item == null) why = R.string.download_save_failed;
            try {
                if (why == 0) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    resolver.update(item, v, null, null);
                } else if (item != null) resolver.delete(item, null, null);
            } catch (RuntimeException e) {
                why = R.string.download_save_failed;
            }
            int said = why;
            act.onUi(() -> act.toast(said == 0 ? act.getString(R.string.download_saved, name) : act.getString(said)));
        }
    }
}
