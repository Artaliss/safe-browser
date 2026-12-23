package com.safebrowser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.CheckBox;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Saving the user's tabs, bookmarks, history, block list, hidden ads and settings to one file, and reading
// them back. The file goes through the system's file picker (ACTION_CREATE_DOCUMENT and ACTION_OPEN_DOCUMENT),
// so the app needs no storage permission. BackupFile has the format and the checks.
final class Backup {
    private final MainActivity act;

    Backup(MainActivity act) {
        this.act = act;
    }

    // far from MainActivity's own request codes, so other parts can add theirs
    static final int REQ_EXPORT = 41, REQ_IMPORT = 42;
    // the box's last state; kept in prefs, since Android may end the app while the picker is open
    private static final String WITH_HISTORY = "backupHistory";

    void askExport() {
        CheckBox box = new CheckBox(act);
        box.setText(R.string.backup_with_history);
        box.setChecked(act.prefs.getBoolean(WITH_HISTORY, false));
        int p = Math.round(20 * act.getResources().getDisplayMetrics().density);
        FrameLayout wrap = new FrameLayout(act);
        wrap.setPadding(p, p / 2, p, 0);
        wrap.addView(box);
        new AlertDialog.Builder(act)
                .setTitle(R.string.backup_export)
                .setMessage(R.string.backup_export_note)
                .setView(wrap)
                .setPositiveButton(R.string.backup_pick_place, (d, w) -> {
                    act.prefs.edit().putBoolean(WITH_HISTORY, box.isChecked()).apply();
                    String day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date());
                    pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                            .putExtra(Intent.EXTRA_TITLE, "safe-browser-" + day + ".json"), REQ_EXPORT);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    void pickImport() {
        // some file managers call a .json file text or plain bytes
        pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"}), REQ_IMPORT);
    }

    private void pick(Intent i, int req) {
        try {
            act.startActivityForResult(i, req);
        } catch (ActivityNotFoundException e) {
            act.toast(R.string.backup_no_picker);
        }
    }

    // MainActivity.onActivityResult hands every result here; the ones for other requests are left alone.
    void onResult(int req, int result, Intent data) {
        if (req != REQ_EXPORT && req != REQ_IMPORT) return;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_EXPORT) export(data.getData());
        else load(data.getData());
    }

    // What the app holds now, gathered on the main thread (tab titles live in their WebViews) and written on io.
    private void export(Uri uri) {
        BackupFile.Data d = new BackupFile.Data();
        d.created = System.currentTimeMillis();
        d.tabs = SavedTabs.write(act.tabs.entries, act.tabs::urlOf, Tabs::pageTitle);
        d.tab = Math.max(0, act.tabs.allTabs().indexOf(act.cur));
        d.bookmarks = act.library.marks();
        if (act.prefs.getBoolean(WITH_HISTORY, false)) d.history = new ArrayList<>(act.library.history().all());
        d.blocked = new ArrayList<>(act.blocker.lists.mine);
        d.hidden = act.hider.hiddenRules();
        d.settings = new LinkedHashMap<>();
        Map<String, ?> prefs = act.prefs.getAll();
        for (String key : BackupFile.SETTINGS.keySet()) if (prefs.get(key) != null) d.settings.put(key, prefs.get(key));
        String json = BackupFile.write(d);
        MainActivity.IO.execute(() -> {
            boolean ok;
            try (OutputStream out = act.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("no stream");
                out.write(json.getBytes(StandardCharsets.UTF_8));
                ok = true;
            } catch (IOException | RuntimeException e) { // a provider can throw SecurityException or IllegalArgumentException
                ok = false;
            }
            boolean done = ok;
            act.onUi(() -> act.toast(done ? R.string.backup_saved : R.string.backup_save_failed));
        });
    }

    // Reads and checks the file on io, then asks on the main thread before anything is replaced.
    private void load(Uri uri) {
        MainActivity.IO.execute(() -> {
            BackupFile.Data d = null;
            int problem = 0;
            try (InputStream in = act.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no stream");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    bytes.write(buf, 0, n);
                    if (bytes.size() > BackupFile.MAX_BYTES) throw new BackupFile.BadFile(BackupFile.BadFile.NOT_BACKUP);
                }
                d = BackupFile.read(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (BackupFile.BadFile e) {
                problem = e.why == BackupFile.BadFile.TOO_NEW ? R.string.backup_too_new
                        : e.why == BackupFile.BadFile.EMPTY ? R.string.backup_empty
                        : e.why == BackupFile.BadFile.BROKEN ? R.string.backup_broken : R.string.backup_not_ours;
            } catch (StackOverflowError e) { // org.json recurses once per [ or {, and a file can nest thousands deep
                problem = R.string.backup_broken;
            } catch (IOException | RuntimeException e) {
                problem = R.string.backup_read_failed;
            }
            BackupFile.Data found = d;
            int why = problem;
            act.onUi(() -> {
                if (found == null) act.toast(why);
                else confirm(found);
            });
        });
    }

    // Says, part by part, what the file will replace and what stays, and asks.
    private void confirm(BackupFile.Data d) {
        StringBuilder msg = new StringBuilder();
        if (d.created > 0) msg.append(act.getString(R.string.backup_made_on,
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, new Locale("th", "TH"))
                        .format(new java.util.Date(d.created)))).append("\n\n");
        msg.append(act.getString(R.string.backup_will_replace)).append('\n');
        String fileTabs = d.groupCount > 0 ? act.getString(R.string.backup_tabs_groups, String.valueOf(d.tabCount), String.valueOf(d.groupCount))
                : String.valueOf(d.tabCount);
        line(msg, R.string.backup_part_tabs, d.tabs != null, act.tabs.allTabs().size(), fileTabs);
        line(msg, R.string.bookmarks, d.bookmarks != null, act.library.marks().size(), d.bookmarks == null ? "" : String.valueOf(d.bookmarks.size()));
        line(msg, R.string.history, d.history != null, act.library.history().all().size(), d.history == null ? "" : String.valueOf(d.history.size()));
        line(msg, R.string.blocked_title, d.blocked != null, act.blocker.lists.mine.size(), d.blocked == null ? "" : String.valueOf(d.blocked.size()));
        line(msg, R.string.backup_part_hidden, d.hidden != null, BackupFile.countRules(act.hider.hiddenRules()), String.valueOf(d.hiddenCount()));
        if (d.settings != null) {
            msg.append("• ").append(act.getString(R.string.backup_line_settings, String.valueOf(d.settings.size()))).append('\n');
            // where searches and new tabs would go from now on, so a file can't change them unseen
            Object search = d.settings.get(Settings.SEARCH), home = d.settings.get(Settings.HOME);
            if (search != null) value(msg, R.string.settings_search, Settings.engineName((String) search));
            if (home != null) value(msg, R.string.settings_home, act.settings.homeName((String) home));
        } else msg.append("• ").append(act.getString(R.string.backup_line_kept, act.getString(R.string.settings_title))).append('\n');
        msg.append('\n').append(act.getString(R.string.backup_no_undo));
        new AlertDialog.Builder(act)
                .setTitle(R.string.backup_import_ask)
                .setMessage(msg.toString())
                .setPositiveButton(R.string.backup_replace, (x, y) -> apply(d))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void line(StringBuilder msg, int part, boolean inFile, int now, String inFileCount) {
        String name = act.getString(part);
        msg.append("• ").append(inFile ? act.getString(R.string.backup_line, name, String.valueOf(now), inFileCount)
                : act.getString(R.string.backup_line_kept, name)).append('\n');
    }

    private void value(StringBuilder msg, int name, String value) {
        msg.append("   ").append(act.getString(R.string.backup_line_value, act.getString(name), value)).append('\n');
    }

    private void apply(BackupFile.Data d) {
        boolean recreate = false;
        if (d.settings != null) {
            android.content.SharedPreferences.Editor e = act.prefs.edit();
            for (Map.Entry<String, Object> s : d.settings.entrySet()) {
                if (s.getValue() instanceof Integer) e.putInt(s.getKey(), (Integer) s.getValue());
                else e.putString(s.getKey(), String.valueOf(s.getValue()));
            }
            recreate = d.settings.containsKey("dark") && !d.settings.get("dark").equals(act.prefs.getInt("dark", 0)); // the theme is set in onCreate
            e.apply();
            act.settings.load();
        }
        if (d.bookmarks != null) act.library.setMarks(d.bookmarks);
        if (d.history != null) act.library.history().replace(d.history);
        if (d.blocked != null) {
            act.blocker.lists.mine.clear();
            act.blocker.lists.mine.addAll(d.blocked);
            act.blocker.saveBlocked();
        }
        if (d.hidden != null) act.hider.replaceRules(d.hidden);
        if (d.tabs != null) replaceTabs(d.tabs, d.tab);
        else if (d.hidden != null && act.web != null) act.hider.applyHidden(act.web, act.web.getUrl());
        act.toast(R.string.backup_restored);
        if (recreate) act.recreate(); // onPause saves the new tabs first
    }

    // The file's tabs in place of the open ones. The new ones go in first and one of them is shown, so closing
    // the old ones never brings an old tab on screen.
    private void replaceTabs(String json, int at) {
        List<Tab> old = act.tabs.allTabs();
        List<Object> entries = SavedTabs.read(json);
        if (entries.isEmpty()) return;
        java.util.Set<Long> oldIds = new java.util.HashSet<>();
        for (Tab t : old) oldIds.add(t.id);
        List<Tab> fresh = new ArrayList<>();
        for (Object e : entries) fresh.addAll(Tabs.tabsOf(e));
        // a backup made on this phone holds the ids of tabs still open, and the switcher and the snapshots
        // need each id once
        for (Tab t : fresh) if (oldIds.contains(t.id)) t.id = Tab.newId();
        act.tabs.entries.addAll(entries);
        act.tabs.select(fresh.get(Math.max(0, Math.min(at, fresh.size() - 1))));
        for (Tab t : old) act.tabs.closeTab(t, false);
        act.switcher.updateTabUi();
        act.tabs.saveTabs();
    }
}
