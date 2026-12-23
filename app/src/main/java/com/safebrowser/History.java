package com.safebrowser;

import android.content.SharedPreferences;
import android.os.Handler;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

// Browsing history, oldest first, at most MAX visits. It is read once and then kept in memory; a change is
// written to its own file a few seconds later on the io thread, so a finished page costs no parsing and no
// writing on the main thread. Main thread only.
final class History {
    static final int MAX = 300;
    static final int MAX_TEXT = 2048; // longer titles and URLs are cut; data: URLs can run to megabytes
    private static final long WRITE_MS = 3000; // the file is written this long after the last change, once for a burst of visits

    static final class Visit {
        final String title, url;
        final long time; // 0 for visits saved before times were kept

        Visit(String title, String url, long time) {
            this.title = title;
            this.url = url;
            this.time = time;
        }
    }

    private final List<Visit> visits = new ArrayList<>();
    private final File file;
    private final Executor io;
    private final Handler ui;
    private final Runnable write = this::writeNow;
    private boolean dirty;

    // Older versions kept the history as a JSON string under legacyKey in prefs. That is read once, written
    // to the file, and only removed from prefs after the file is written.
    History(File file, Executor io, Handler ui, SharedPreferences prefs, String legacyKey) {
        this.file = file;
        this.io = io;
        this.ui = ui;
        String json = null;
        boolean migrate = false;
        if (file.exists()) {
            try (InputStream in = new FileInputStream(file)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                json = new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
            if (prefs.contains(legacyKey)) prefs.edit().remove(legacyKey).apply(); // left over if the app died mid-move
        } else {
            json = prefs.getString(legacyKey, null);
            migrate = json != null;
        }
        visits.addAll(parse(json));
        if (migrate) {
            List<Visit> copy = new ArrayList<>(visits);
            io.execute(() -> {
                if (save(copy)) ui.post(() -> prefs.edit().remove(legacyKey).apply());
            });
        }
    }

    List<Visit> all() {
        return Collections.unmodifiableList(visits);
    }

    void add(String title, String url) {
        if (append(visits, title, url, System.currentTimeMillis())) changed();
    }

    void remove(Visit v) {
        if (visits.remove(v)) changed();
    }

    void clear() {
        visits.clear();
        changed();
    }

    // every visit at once, from a backup
    void replace(List<Visit> list) {
        visits.clear();
        visits.addAll(list);
        while (visits.size() > MAX) visits.remove(0);
        changed();
    }

    // true when every word of the query is in the visit's title or URL, ignoring case; an empty query matches all
    static boolean matches(Visit v, String query) {
        String q = query.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) return true;
        String title = v.title.toLowerCase(java.util.Locale.ROOT), url = v.url.toLowerCase(java.util.Locale.ROOT);
        for (String w : q.split("\\s+")) if (!title.contains(w) && !url.contains(w)) return false;
        return true;
    }

    private void changed() {
        dirty = true;
        ui.removeCallbacks(write);
        ui.postDelayed(write, WRITE_MS);
    }

    // writes a pending change now, e.g. when the app goes to the background
    void flush() {
        if (!dirty) return;
        ui.removeCallbacks(write);
        writeNow();
    }

    private void writeNow() {
        dirty = false;
        List<Visit> copy = new ArrayList<>(visits);
        io.execute(() -> save(copy));
    }

    // io thread: the list as JSON [[title, url, time], ...], into a temporary file first so a crash mid-write
    // leaves the old file whole
    private boolean save(List<Visit> list) {
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(toJson(list).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        if (tmp.renameTo(file)) return true;
        tmp.delete();
        return false;
    }

    // The visits in a saved list, oldest first, at most MAX of them, each title and URL at most MAX_TEXT long.
    // null or a list that doesn't parse gives none.
    static List<Visit> parse(String json) {
        List<Visit> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) {
                JSONArray e = a.optJSONArray(i);
                if (e != null) out.add(new Visit(Urls.cap(e.optString(0), MAX_TEXT), Urls.cap(e.optString(1), MAX_TEXT), e.optLong(2, 0)));
            }
        } catch (JSONException ignored) {
        }
        while (out.size() > MAX) out.remove(0);
        return out;
    }

    // Adds a visit at the end, dropping the oldest past MAX. A reload of the newest URL adds nothing: false then.
    static boolean append(List<Visit> visits, String title, String url, long time) {
        if (!visits.isEmpty() && url.equals(visits.get(visits.size() - 1).url)) return false;
        visits.add(new Visit(Urls.cap(title, MAX_TEXT), Urls.cap(url, MAX_TEXT), time));
        while (visits.size() > MAX) visits.remove(0);
        return true;
    }

    // as the file keeps them: [[title, url, time], ...]
    static String toJson(List<Visit> list) {
        JSONArray a = new JSONArray();
        for (Visit v : list) a.put(new JSONArray().put(v.title).put(v.url).put(v.time));
        return a.toString();
    }
}
