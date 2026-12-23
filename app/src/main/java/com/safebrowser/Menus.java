package com.safebrowser;

import android.content.Context;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Menu;
import android.view.View;
import android.webkit.WebView;
import android.widget.PopupMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.safebrowser.Hosts.baseDomain;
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
            Message msg = new Handler(Looper.getMainLooper(), m -> {
                linkActions(m.getData().getString("url"), extra);
                return true;
            }).obtainMessage();
            ((WebView) v).requestFocusNodeHref(msg);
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
            names.add("เปิดในแท็บใหม่ในกลุ่ม");
            acts.add(() -> act.tabs.newTab(l, act.tabs.ensureGroup(act.cur), false));
            names.add("เปิดในแท็บใหม่");
            acts.add(() -> {
                Tab from = act.cur, tab = act.tabs.newTab(l, act.tabs.groupOf(from), false);
                act.tabs.openedFrom.put(tab, from); // before select, which would otherwise count this as a switch to another tab
                act.tabs.select(tab);
            });
            names.add("คัดลอกลิงก์");
            acts.add(() -> copy(l));
            String host = Uri.parse(l).getHost();
            if (host != null && !act.blocker.isUserBlocked(host)) {
                names.add("บล็อกเว็บนี้ (" + baseDomain(host) + ")");
                acts.add(() -> {
                    act.blocker.blockSite(host);
                    // hide this site's boxes already on the page; the page holds the link, so it learns nothing new
                    act.blocker.tellBlocked(act.web, baseDomain(host));
                });
            }
        }
        names.add("ซ่อนโฆษณาตรงนี้");
        acts.add(() -> act.picker.startPickerAt(x, y));
        if (img != null) {
            names.add("เปิดรูปในแท็บใหม่");
            acts.add(() -> act.tabs.newTab(img, act.tabs.groupOf(act.cur), true));
            names.add("ค้นหาที่มาของรูปนี้");
            acts.add(() -> act.images.searchImageUrl(img, act.web.getUrl()));
            names.add("ค้นหารูปนี้ด้วย Yandex");
            acts.add(() -> act.tabs.newTab("https://yandex.com/images/search?rpt=imageview&url=" + Uri.encode(img)));
            names.add("ดาวน์โหลดรูป");
            acts.add(() -> act.downloads.confirmDownload(img, act.web.getSettings().getUserAgentString(), null, null, act.web.getUrl()));
            if (l == null) {
                names.add("คัดลอกที่อยู่รูป");
                acts.add(() -> copy(img));
            }
        }
        new AlertDialog.Builder(act)
                .setTitle(l != null ? l : img)
                .setItems(names.toArray(new String[0]), (d, i) -> acts.get(i).run())
                .show();
    }

    // ---- menu ----

    void showMenu(View anchor) {
        PopupMenu p = new PopupMenu(act, anchor);
        Menu m = p.getMenu();
        String url = act.web.getUrl();
        boolean marked = url != null && Library.indexOf(act.load("bookmarks"), url) >= 0;
        Tab tab = act.cur; // what the menu is for; a popup that lands while it is open becomes cur instead
        Group group = act.tabs.groupOf(tab);
        boolean desktop = tab.desktop;
        // everyday actions on top, the rest folded into three submenus
        if (act.web.canGoForward()) add(m, "ไปข้างหน้า", act.web::goForward);
        add(m, "แท็บใหม่", () -> act.tabs.newTab(HOME));
        add(m, marked ? "★ ลบบุ๊กมาร์ก" : "☆ เพิ่มบุ๊กมาร์ก", act.library::toggleBookmark);
        add(m, "บุ๊กมาร์ก", act.library::showBookmarks);
        add(m, "ประวัติ", act.library::showHistory);
        add(m, "ดาวน์โหลด", () -> act.startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)));
        add(m, "ค้นหาในหน้า", act.find::openFind);
        add(m, "แปลหน้านี้", this::chooseTranslate);
        add(m, "ค้นหาด้วยรูป", act.images::chooseImageSearch);

        Menu page = m.addSubMenu("หน้านี้ ›");
        add(page, "แชร์", this::share);
        add(page, desktop ? "✓ เวอร์ชันเดสก์ท็อป" : "เวอร์ชันเดสก์ท็อป", this::toggleDesktop);
        if (group == null) add(page, "เพิ่มแท็บลงในกลุ่ม", () -> act.switcher.chooseGroupFor(tab));
        else add(page, "เอาแท็บออกจากกลุ่ม", () -> act.tabs.removeFromGroup(group, tab));
        add(page, "ปิดแท็บนี้", () -> {
            if (act.tabs.allTabs().contains(tab)) act.tabs.closeTab(tab);
        });
        add(page, "หน้าแรก", () -> act.web.loadUrl(HOME));

        Menu ads = m.addSubMenu("โฆษณา / บล็อก ›");
        add(ads, "เอาสิ่งที่บังจอออก", () -> act.web.evaluateJavascript(act.scripts.uncoverAll,
                n -> act.toast("0".equals(n) ? "ไม่เจออะไรบังจอ" : "เอาออกแล้ว " + n + " ชิ้น")));
        add(ads, "แตะเลือกโฆษณาที่จะซ่อน", act.picker::startPicker);
        int hidden = act.hider.hiddenFor(act.web.getUrl()).length();
        if (hidden > 0) add(ads, "โฆษณาที่ซ่อนในเว็บนี้ (" + hidden + ")", act.hider::showHidden);
        add(ads, "เว็บที่หน้านี้โหลด (หาตัวโฆษณา)", act.blockDialogs::showRequested);
        add(ads, "เว็บที่บล็อกไว้", act.blockDialogs::showBlocked);

        Menu settings = m.addSubMenu("ตั้งค่า ›");
        add(settings, "โหมดมืด", this::chooseDark);
        add(settings, "ค้นหาภาพตอนดูวิดีโอ", act.full::chooseVideoSearch);
        add(settings, "เช็กอัปเดต (build " + act.updater.installedVersion() + ")", () -> act.updater.checkUpdate(true));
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
        if (url == null || !isWeb(Uri.parse(url))) return;
        Locale thai = new Locale("th");
        String[] names = new String[LANGS.length];
        for (int i = 0; i < LANGS.length; i++) {
            String n = Locale.forLanguageTag(LANGS[i]).getDisplayName(thai);
            names[i] = n.isEmpty() || n.equalsIgnoreCase(LANGS[i]) ? LANGS[i] : n + " (" + LANGS[i] + ")";
        }
        new AlertDialog.Builder(act)
                .setTitle("แปลหน้านี้เป็น")
                .setItems(names, (d, i) -> act.guard.appLoad(act.web, "https://translate.google.com/translate?sl=auto&tl="
                        + LANGS[i] + "&u=" + Uri.encode(url)))
                .setNegativeButton("ยกเลิก", null)
                .show();
    }

    private void chooseDark() {
        new AlertDialog.Builder(act)
                .setTitle("โหมดมืด")
                .setSingleChoiceItems(new String[]{"ตามระบบ", "เปิด", "ปิด"}, act.prefs.getInt("dark", 0), (d, i) -> {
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
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, act.web.getUrl());
        act.startActivity(Intent.createChooser(i, "แชร์ลิงก์"));
    }

    private void copy(String text) {
        ((ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("link", text));
        act.toast("คัดลอกแล้ว");
    }
}
