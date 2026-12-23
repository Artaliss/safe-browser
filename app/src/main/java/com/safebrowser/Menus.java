package com.safebrowser;

import android.content.Context;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.view.Menu;
import android.view.View;
import android.webkit.WebView;
import android.widget.PopupMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.safebrowser.Hosts.baseDomain;
import static com.safebrowser.Hosts.sameSite;
import static com.safebrowser.Urls.HOME;
import static com.safebrowser.Urls.isWeb;

// The main menu and what is in it (translate, dark mode, desktop mode, share), and the long-press menu for links
// and images.
final class Menus {
    private final MainActivity act;

    Menus(MainActivity act) {
        this.act = act;
    }

    // A long press on a page (each tab's WebView is registered for a context menu): what was pressed decides what
    // the user is offered.
    void longPress(View v) {
        WebView.HitTestResult h = ((WebView) v).getHitTestResult();
        int type = h.getType();
        String extra = h.getExtra();
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) linkActions(extra, null);
        else if (type == WebView.HitTestResult.IMAGE_TYPE) linkActions(null, extra);
        else if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            // a picture inside a link (video covers, thumbnails): extra is only the picture, so ask for the link too
            WebViews.linkUnderTouch((WebView) v, link -> linkActions(link, extra));
        } else if (type == WebView.HitTestResult.UNKNOWN_TYPE) {
            // ads in iframes or plain boxes give no link or image; offer to hide them unless it's ordinary text
            String x = String.valueOf(act.fingers.touchX), y = String.valueOf(act.fingers.touchY);
            ((WebView) v).evaluateJavascript(act.scripts.adAt + "(" + x + "," + y + ")",
                    r -> {
                        if ("true".equals(r)) act.picker.startPickerAt(act.fingers.touchX, act.fingers.touchY);
                    });
        }
    }

    // Long-press actions; link first because a covered link (video thumbnail) is usually what was meant.
    private void linkActions(String link, String image) {
        if (link != null && !isWeb(Uri.parse(link))) link = null;
        if (image != null && !isWeb(Uri.parse(image))) image = null;
        if (link == null && image == null) return;
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        String l = link, img = image;
        float x = act.fingers.touchX, y = act.fingers.touchY;
        if (l != null) {
            names.add(act.getString(R.string.link_open_in_group));
            acts.add(() -> {
                Tab from = act.cur;
                // a new tab takes its opener's desktop mode; it loads later, set up for it (see TabLife.pumpLoads)
                act.tabs.newTab(l, act.tabs.ensureGroup(from), false, from).desktop = from.desktop;
            });
            names.add(act.getString(R.string.link_open));
            acts.add(() -> {
                Tab from = act.cur, tab = act.tabs.newTab(l, act.tabs.groupOf(from), false, from);
                tab.desktop = from.desktop;
                act.tabs.openedFrom.put(tab, from); // before select, which would otherwise count this as a switch to another tab
                act.tabs.select(tab);
            });
            names.add(act.getString(R.string.link_copy));
            acts.add(() -> copy(l));
            names.add(act.getString(R.string.link_share));
            acts.add(() -> share(l));
            String host = Uri.parse(l).getHost(), page = act.web.getUrl();
            // a link to the page's own site is no ad to block
            boolean own = page != null && sameSite(host, Uri.parse(page).getHost());
            if (host != null && !own && !act.blocker.isUserBlocked(host)) {
                names.add(act.getString(R.string.link_block_site, baseDomain(host)));
                acts.add(() -> {
                    act.blocker.blockSite(host);
                    // hide this site's boxes already on the page; the page holds the link, so it learns nothing new
                    act.blocker.tellBlocked(act.web, baseDomain(host));
                });
            }
        }
        names.add(act.getString(R.string.link_hide_ad));
        acts.add(() -> act.picker.startPickerAt(x, y));
        if (img != null) {
            names.add(act.getString(R.string.image_open));
            acts.add(() -> act.tabs.newTab(img, act.tabs.groupOf(act.cur), true, act.cur));
            names.add(act.getString(R.string.image_find_source));
            acts.add(() -> act.images.searchImageUrl(img, act.web.getUrl()));
            names.add(act.getString(R.string.image_yandex));
            acts.add(() -> act.tabs.newTab("https://yandex.com/images/search?rpt=imageview&url=" + Uri.encode(img)));
            names.add(act.getString(R.string.image_download));
            acts.add(() -> act.downloads.confirmDownload(img, act.web.getSettings().getUserAgentString(), null, null, act.web.getUrl()));
            if (l == null) {
                names.add(act.getString(R.string.image_copy_url));
                acts.add(() -> copy(img));
            }
        }
        new AlertDialog.Builder(act)
                .setTitle(l != null ? l : img)
                .setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run())
                .show();
    }

    void showMenu(View anchor) {
        PopupMenu p = new PopupMenu(act, anchor);
        Menu m = p.getMenu();
        String url = act.web.getUrl();
        boolean marked = url != null && Library.indexOf(act.load("bookmarks"), url) >= 0;
        Tab tab = act.cur; // what the menu is for; a popup that lands while it is open becomes cur instead
        Group group = act.tabs.groupOf(tab);
        boolean desktop = tab.desktop;
        // everyday actions on top, the rest folded into three submenus
        if (act.web.canGoForward()) add(m, act.getString(R.string.menu_forward), () -> act.guard.appHistory(act.web, 1));
        add(m, act.getString(R.string.new_tab), () -> act.tabs.newTab(HOME));
        add(m, marked ? act.getString(R.string.menu_bookmark_remove) : act.getString(R.string.menu_bookmark_add), act.library::toggleBookmark);
        add(m, act.getString(R.string.bookmarks), act.library::showBookmarks);
        add(m, act.getString(R.string.history), act.library::showHistory);
        add(m, act.getString(R.string.download), () -> act.startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)));
        add(m, act.getString(R.string.menu_find), act.find::openFind);
        add(m, act.getString(R.string.menu_translate), this::chooseTranslate);
        // page tools: Thai in one tap, reload or stop, reader mode and text size (Reader, TextSizes, AppPages)
        if (canTranslate(url) && !act.pages.showing(act.web)) add(m, act.getString(R.string.menu_translate_thai), () -> translate(url, "th"));
        if (act.progress.getVisibility() == View.VISIBLE) add(m, act.getString(R.string.menu_stop), this::stop);
        else add(m, act.getString(R.string.menu_reload), () -> act.pages.reload(tab));
        if (!act.reader.addItems(m)) act.textSizes.addItem(m);
        add(m, act.getString(R.string.image_search), act.images::chooseImageSearch);

        Menu page = m.addSubMenu(act.getString(R.string.menu_page));
        add(page, act.getString(R.string.menu_share), this::share);
        add(page, desktop ? act.getString(R.string.menu_desktop_on) : act.getString(R.string.menu_desktop), this::toggleDesktop);
        if (group == null) add(page, act.getString(R.string.add_to_group), () -> act.switcher.chooseGroupFor(tab));
        else add(page, act.getString(R.string.menu_remove_from_group), () -> act.tabs.removeFromGroup(group, tab));
        add(page, act.getString(R.string.menu_close_tab), () -> {
            if (act.tabs.allTabs().contains(tab)) act.tabs.closeTab(tab);
        });
        add(page, act.getString(R.string.menu_home), () -> act.guard.appLoad(act.web, HOME));

        Menu ads = m.addSubMenu(act.getString(R.string.menu_ads));
        add(ads, act.getString(R.string.menu_uncover), () -> act.web.evaluateJavascript(act.scripts.uncoverAll,
                n -> act.toast("0".equals(n) ? act.getString(R.string.uncover_none) : act.getString(R.string.uncover_done, n))));
        add(ads, act.getString(R.string.menu_pick_ad), act.picker::startPicker);
        int hidden = act.hider.hiddenFor(act.web.getUrl()).length();
        if (hidden > 0) add(ads, act.getString(R.string.menu_hidden, String.valueOf(hidden)), act.hider::showHidden);
        add(ads, act.getString(R.string.menu_requested), act.blockDialogs::showRequested);
        add(ads, act.getString(R.string.blocked_title), act.blockDialogs::showBlocked);
        // the ad lists: what they blocked on this page, the switch for this site, and an update by hand
        add(ads, act.getString(R.string.lists_page_count, String.valueOf(act.blocker.blockedOnPage(act.web))), act.blockDialogs::showRequested);
        if (url != null && isWeb(Uri.parse(url))) add(ads, act.getString(act.blocker.listsOff(url) ? R.string.lists_site_on : R.string.lists_site_off), () -> act.blocker.toggleLists(url));
        add(ads, act.getString(R.string.lists_update, act.blocker.listsCheckedText()), act.blocker::updateListsNow);

        add(m, act.getString(R.string.settings_title), act.settings::show); // dark mode, video search and the rest are in there
        p.show();
    }

    // Google Translate language codes; the most used ones first
    private static final String[] LANGS = ("th en zh-CN zh-TW ja ko vi id ms lo km my fr de es it pt ru ar hi "
            + "af sq am hy as ay az bm eu be bn bho bs bg ca ceb ny co hr cs da dv doi nl eo et ee tl fi fy gl ka el "
            + "gn gu ht ha haw iw hmn hu is ig ilo ga jw kn kk rw gom kri ku ckb ky la lv ln lt lg lb mk mai mg ml mt "
            + "mi mr mni-Mtei lus mn ne no or om ps fa pl pa qu ro sm sa gd nso sr st sn sd si sk sl so su sw sv tg "
            + "ta tt te ti ts tr tk ak uk ur ug uz cy xh yi yo zu").split(" ");

    // Whole-page translation through Google's translate proxy (pages come back on *.translate.goog)
    private void chooseTranslate() {
        String url = act.web.getUrl();
        if (!canTranslate(url)) return;
        Locale thai = new Locale("th");
        String[] names = new String[LANGS.length];
        for (int i = 0; i < LANGS.length; i++) {
            String n = Locale.forLanguageTag(LANGS[i]).getDisplayName(thai);
            names[i] = n.isEmpty() || n.equalsIgnoreCase(LANGS[i]) ? LANGS[i] : n + " (" + LANGS[i] + ")";
        }
        new AlertDialog.Builder(act)
                .setTitle(R.string.translate_title)
                .setItems(names, (d, i) -> translate(url, LANGS[i]))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // a page that Google's proxy already translated comes from *.translate.goog, and it has nothing to translate again
    private static boolean canTranslate(String url) {
        if (url == null || !isWeb(Uri.parse(url))) return false;
        String host = Uri.parse(url).getHost();
        return host != null && !host.endsWith(".translate.goog");
    }

    private void translate(String url, String lang) {
        act.guard.appLoad(act.web, "https://translate.google.com/translate?sl=auto&tl=" + lang + "&u=" + Uri.encode(url));
    }

    // the menu's "หยุดโหลด": the bar and the pull-down spinner go at once, as the page stops where it is
    private void stop() {
        act.web.stopLoading();
        act.progress.setVisibility(View.GONE);
        act.pull.setRefreshing(false);
    }

    void chooseDark() {
        new AlertDialog.Builder(act)
                .setTitle(R.string.dark_mode)
                .setSingleChoiceItems(new String[]{act.getString(R.string.dark_system), act.getString(R.string.dark_on), act.getString(R.string.dark_off)}, act.prefs.getInt("dark", 0), (d, i) -> {
                    act.prefs.edit().putInt("dark", i).apply();
                    d.dismiss();
                    act.recreate(); // onPause saves the open tabs first
                })
                .show();
    }

    static void add(Menu m, String title, Runnable action) {
        m.add(title).setOnMenuItemClickListener(i -> { action.run(); return true; });
    }

    private void toggleDesktop() {
        act.cur.desktop = !act.cur.desktop;
        act.tabs.applyDesktop(act.cur);
        act.web.reload();
    }

    private void share() {
        share(act.web.getUrl());
    }

    private void share(String url) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url);
        act.startActivity(Intent.createChooser(i, act.getString(R.string.share_title)));
    }

    private void copy(String text) {
        ((ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("link", text));
        act.toast(R.string.copied);
    }
}
