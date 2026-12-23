package com.safebrowser;

import android.app.AlertDialog;
import android.net.Uri;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.safebrowser.Urls.isWeb;

// The settings screen, and the search engine and home page it lets the user choose.
//
// The screen is a list of rows, each a title, a line saying what is set now, and what a tap does. To add a
// setting, add a row() to its section in rows(), or start a new section there with heading(). The tap can open
// any dialog of the part that owns the setting: the screen reads every summary again when it comes back into
// view, so the row shows the new value once that dialog closes. A setting kept in prefs also needs its key in
// BackupFile.SETTINGS, so backups carry it.
final class Settings {
    private final MainActivity act;

    Settings(MainActivity act) {
        this.act = act;
    }

    static final String SEARCH = "search", HOME = "home"; // prefs keys

    private static final class Row {
        final String title;
        final Supplier<String> summary; // null for a row with no summary line; may also give null
        final Runnable tap;

        Row(String title, Supplier<String> summary, Runnable tap) {
            this.title = title;
            this.summary = summary;
            this.tap = tap;
        }
    }

    // What the screen lists, in order: a String is a section heading, a Row a setting.
    private List<Object> rows() {
        List<Object> r = new ArrayList<>();

        heading(r, R.string.settings_section_browsing);
        row(r, R.string.settings_search, this::searchName, this::chooseSearch);
        row(r, R.string.settings_home, this::homeName, this::chooseHome);

        heading(r, R.string.settings_section_screen);
        row(r, R.string.dark_mode, this::darkName, act.menus::chooseDark);
        row(r, R.string.menu_video_search, this::videoSearchName, act.full::chooseVideoSearch);

        heading(r, R.string.settings_section_data);
        row(r, R.string.backup_export, () -> act.getString(R.string.backup_export_summary), act.backup::askExport);
        row(r, R.string.backup_import, () -> act.getString(R.string.backup_import_summary), act.backup::pickImport);
        row(r, R.string.clear_data, null, act.library::confirmClearData);

        heading(r, R.string.settings_section_app);
        r.add(new Row(act.getString(R.string.menu_check_update, String.valueOf(act.updater.installedVersion())), null,
                () -> act.updater.checkUpdate(true)));
        return r;
    }

    private void heading(List<Object> r, int title) {
        r.add(act.getString(title));
    }

    private void row(List<Object> r, int title, Supplier<String> summary, Runnable tap) {
        r.add(new Row(act.getString(title), summary, tap));
    }

    private AlertDialog screen; // the one open, if any

    // MainActivity.onDestroy: a dark mode change recreates the activity while this screen is open
    void close() {
        if (screen != null && screen.isShowing()) screen.dismiss();
        screen = null;
    }

    void show() {
        float d = act.getResources().getDisplayMetrics().density;
        int pad = Math.round(20 * d);
        TypedValue ripple = new TypedValue();
        act.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, Math.round(8 * d));
        List<Runnable> summaries = new ArrayList<>();
        for (Object o : rows()) {
            if (o instanceof String) {
                TextView head = new TextView(act);
                head.setText((String) o);
                head.setTextSize(13);
                head.setTypeface(null, android.graphics.Typeface.BOLD);
                head.setAlpha(0.7f);
                head.setPadding(pad, Math.round(16 * d), pad, Math.round(4 * d));
                list.addView(head);
                continue;
            }
            Row row = (Row) o;
            LinearLayout item = new LinearLayout(act);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setMinimumHeight(Math.round(48 * d));
            item.setGravity(android.view.Gravity.CENTER_VERTICAL);
            item.setPadding(pad, Math.round(10 * d), pad, Math.round(10 * d));
            item.setBackgroundResource(ripple.resourceId);
            TextView title = new TextView(act), summary = new TextView(act);
            title.setText(row.title);
            title.setTextSize(16);
            summary.setTextSize(13);
            summary.setAlpha(0.65f);
            item.addView(title);
            item.addView(summary);
            item.setOnClickListener(v -> row.tap.run());
            summaries.add(() -> {
                String s = row.summary == null ? null : row.summary.get();
                summary.setText(s);
                summary.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
            });
            list.addView(item);
        }
        for (Runnable s : summaries) s.run();
        ScrollView scroll = new ScrollView(act);
        scroll.addView(list);
        AlertDialog dlg = screen = new AlertDialog.Builder(act).setTitle(R.string.settings_title).setView(scroll)
                .setNegativeButton(R.string.close, null).show();
        // back from a row's own dialog
        dlg.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
            if (has) for (Runnable s : summaries) s.run();
        });
    }

    // Onto Urls and the address bar, so they need no prefs. onCreate calls this before the tabs are restored.
    void load() {
        Urls.HOME = home();
        act.address.updateHint();
    }

    private static final String[] ENGINES = {Urls.GOOGLE, Urls.DUCKDUCKGO, Urls.BING};
    private static final String[] ENGINE_NAMES = {"Google", "DuckDuckGo", "Bing"};

    // the template the address bar searches with
    String search() {
        String t = act.prefs.getString(SEARCH, Urls.GOOGLE);
        return Urls.isSearchTemplate(t) ? t : Urls.GOOGLE;
    }

    String searchName() {
        return engineName(search());
    }

    static String engineName(String template) {
        int i = Arrays.asList(ENGINES).indexOf(template);
        return i >= 0 ? ENGINE_NAMES[i] : hostOf(template);
    }

    private void chooseSearch() {
        String[] names = Arrays.copyOf(ENGINE_NAMES, ENGINES.length + 1);
        names[ENGINES.length] = act.getString(R.string.settings_custom);
        int at = Arrays.asList(ENGINES).indexOf(search());
        new AlertDialog.Builder(act)
                .setTitle(R.string.settings_search)
                .setSingleChoiceItems(names, at < 0 ? ENGINES.length : at, (d, i) -> {
                    d.dismiss();
                    if (i < ENGINES.length) setSearch(ENGINES[i]);
                    else ask(R.string.settings_search_custom, R.string.settings_search_custom_note,
                            Arrays.asList(ENGINES).contains(search()) ? "https://" : search(),
                            t -> Urls.isSearchTemplate(t.trim()) ? t.trim() : null, R.string.settings_search_bad, this::setSearch);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void setSearch(String template) {
        act.prefs.edit().putString(SEARCH, template).apply();
        act.address.updateHint();
    }

    String home() {
        String h = act.prefs.getString(HOME, Urls.DEFAULT_HOME);
        return Urls.isHomePage(h) ? h : Urls.DEFAULT_HOME;
    }

    private String homeName() {
        return homeName(home());
    }

    String homeName(String h) {
        if (h.equals(Urls.DEFAULT_HOME)) return "Google";
        if (h.equals(Urls.BLANK)) return act.getString(R.string.settings_home_blank);
        return Suggest.bare(h);
    }

    private void chooseHome() {
        List<String> names = new ArrayList<>(), values = new ArrayList<>();
        names.add(act.getString(R.string.settings_home_default));
        values.add(Urls.DEFAULT_HOME);
        names.add(act.getString(R.string.settings_home_blank));
        values.add(Urls.BLANK);
        String page = act.web.getUrl();
        if (page != null && isWeb(Uri.parse(page)) && !values.contains(page)) {
            names.add(act.getString(R.string.settings_home_this, Suggest.bare(page)));
            values.add(page);
        }
        names.add(act.getString(R.string.settings_custom));
        int at = values.indexOf(home());
        new AlertDialog.Builder(act)
                .setTitle(R.string.settings_home)
                .setSingleChoiceItems(names.toArray(new String[0]), at < 0 ? values.size() : at, (d, i) -> {
                    d.dismiss();
                    if (i < values.size()) setHome(values.get(i));
                    else ask(R.string.settings_home_custom, 0, at < 0 ? home() : "", Urls::typedWebUrl, R.string.web_address_bad, this::setHome);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void setHome(String url) {
        act.prefs.edit().putString(HOME, url).apply();
        Urls.HOME = url;
    }

    private String darkName() {
        int[] names = {R.string.dark_system, R.string.dark_on, R.string.dark_off};
        int mode = act.prefs.getInt("dark", 0); // as MainActivity.onCreate reads it
        return mode >= 0 && mode < names.length ? act.getString(names[mode]) : null;
    }

    private String videoSearchName() {
        int[] names = {R.string.video_search_hold, R.string.video_search_button, R.string.video_search_off};
        int mode = act.full.videoSearchMode();
        return mode >= 0 && mode < names.length ? act.getString(names[mode]) : null;
    }

    // A box for one line of text. check gives the value to save, or null to say what is wrong and stay open.
    private void ask(int title, int note, String text, java.util.function.Function<String, String> check, int bad, Consumer<String> save) {
        EditText field = new EditText(act);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setText(text);
        field.setSelection(text.length());
        int p = Math.round(20 * act.getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(act);
        box.setPadding(p, p / 2, p, 0);
        box.addView(field);
        AlertDialog.Builder b = new AlertDialog.Builder(act).setTitle(title).setView(box)
                .setPositiveButton(R.string.save, null).setNegativeButton(R.string.cancel, null);
        if (note != 0) b.setMessage(note);
        AlertDialog dlg = b.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = check.apply(field.getText().toString());
            if (value == null) {
                field.setError(act.getString(bad));
                return;
            }
            save.accept(value);
            dlg.dismiss();
        });
    }

    // the host part of a URL template, to name a custom search engine
    private static String hostOf(String url) {
        String b = Suggest.bare(url);
        for (int i = 0; i < b.length(); i++) if ("/?#".indexOf(b.charAt(i)) >= 0) return b.substring(0, i);
        return b;
    }
}
