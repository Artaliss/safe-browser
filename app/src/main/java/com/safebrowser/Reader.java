package com.safebrowser;

import android.app.AlertDialog;
import android.view.Menu;
import android.webkit.WebBackForwardList;
import android.webkit.WebView;

import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

// Reader mode (ReaderPage). After each page loads, a quick check asks whether it reads as an article; when it
// does, the menu offers "โหมดอ่าน". That runs Readability on a copy of the page and shows the article as one
// of the app's own pages (AppPages.showReader), a new entry in the tab's history, so back returns to the
// page. While it is up, the menu has the way out, the text size and the colours instead.
final class Reader {
    private final MainActivity act;

    Reader(MainActivity act) {
        this.act = act;
    }

    // the address each WebView had when the check said its page is an article
    private final Map<WebView, String> articles = new WeakHashMap<>();
    private String check, extract, template, css; // built from res/raw on first use

    // onPageFinished for a site's page in a tab
    void check(WebView v, String url) {
        articles.remove(v);
        if (!AppAction.isWeb(url)) return;
        v.evaluateJavascript(checkScript(), r -> {
            if ("true".equals(r) && url.equals(v.getUrl())) articles.put(v, url);
        });
    }

    // The menu's reader items. True when it added a text size of its own, so the site's one stays out.
    boolean addItems(Menu m) {
        WebView v = act.web;
        if (act.pages.inReader(v)) {
            Menus.add(m, act.getString(R.string.menu_reader_exit), () -> exit(v, act.pages.readerUrl(v)));
            Menus.add(m, act.getString(R.string.menu_text_size, String.valueOf(size())), this::chooseSize);
            Menus.add(m, act.getString(R.string.menu_reader_theme), this::chooseTheme);
            return true;
        }
        String url = v.getUrl();
        if (url != null && url.equals(articles.get(v)) && !act.pages.showing(v)) Menus.add(m, act.getString(R.string.menu_reader), () -> open(v));
        return false;
    }

    private void open(WebView v) {
        String url = v.getUrl();
        if (url == null) return;
        v.evaluateJavascript(extractScript(), r -> {
            if (!url.equals(v.getUrl()) || !act.tabs.tabOf.containsKey(v)) return; // the tab moved on meanwhile
            ReaderPage.Article a = ReaderPage.parse(r);
            if (a == null) {
                act.toast(R.string.reader_none);
                return;
            }
            String token = AppAction.newToken();
            String html = ReaderPage.build(act.pages.text, template(), css(), a, url, dark(), size(),
                    AppAction.url(AppAction.READER_EXIT, token, url), Html.newNonce());
            act.pages.showReader(v, url, token, html);
        });
    }

    // "กลับไปหน้าเว็บ": back to the page the article came from when it is the entry before, else load it
    void exit(WebView v, String url) {
        if (url == null) return;
        WebBackForwardList h = v.copyBackForwardList();
        int i = h.getCurrentIndex();
        if (i > 0 && PageRules.same(h.getItemAtIndex(i - 1).getUrl(), url)) v.goBack();
        else act.guard.appLoad(v, url);
    }

    private void chooseSize() {
        new AlertDialog.Builder(act)
                .setTitle(R.string.text_size_reader)
                .setSingleChoiceItems(SiteTextSize.labels(), SiteTextSize.choiceOf(size()), (d, i) -> {
                    act.prefs.edit().putInt("readerSize", SiteTextSize.CHOICES[i]).apply();
                    d.dismiss();
                    restyle(act.web);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void chooseTheme() {
        String[] names = {act.getString(R.string.reader_theme_app), act.getString(R.string.reader_theme_light),
                act.getString(R.string.reader_theme_dark)};
        new AlertDialog.Builder(act)
                .setTitle(R.string.menu_reader_theme)
                .setSingleChoiceItems(names, act.prefs.getInt("readerTheme", 0), (d, i) -> {
                    act.prefs.edit().putInt("readerTheme", i).apply();
                    d.dismiss();
                    restyle(act.web);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // The page on screen takes a new size or colours at once. Its policy lets no script of its own run, but
    // the app's evaluateJavascript still does, and setting a style property from a script is allowed.
    private void restyle(WebView v) {
        if (!act.pages.inReader(v)) return;
        String scale = String.format(Locale.ROOT, "%.2f", size() / 100.0);
        v.evaluateJavascript("(function(r){r.style.setProperty('--scale','" + scale + "');r.className='"
                + (dark() ? "dark" : "light") + "';})(document.documentElement)", null);
    }

    // readerTheme: 0 follows the app, 1 is light, 2 is dark
    private boolean dark() {
        int theme = act.prefs.getInt("readerTheme", 0);
        return theme == 2 || (theme == 0 && act.dark);
    }

    private int size() {
        return ReaderPage.clampSize(act.prefs.getInt("readerSize", ReaderPage.DEFAULT_SIZE));
    }

    // the check carries only the small readerable test, since it runs after every page
    private String checkScript() {
        if (check == null) check = ReaderPage.script(AppPages.raw(act, R.raw.readability_readerable), "",
                AppPages.raw(act, R.raw.reader_extract), true);
        return check;
    }

    private String extractScript() {
        if (extract == null) extract = ReaderPage.script(AppPages.raw(act, R.raw.readability_readerable),
                AppPages.raw(act, R.raw.readability), AppPages.raw(act, R.raw.reader_extract), false);
        return extract;
    }

    private String template() {
        if (template == null) template = AppPages.raw(act, R.raw.reader);
        return template;
    }

    private String css() {
        if (css == null) css = AppPages.raw(act, R.raw.reader_style);
        return css;
    }
}
