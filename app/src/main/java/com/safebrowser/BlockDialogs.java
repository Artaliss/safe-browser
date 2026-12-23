package com.safebrowser;

import android.app.AlertDialog;
import android.net.Uri;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.safebrowser.Hosts.baseDomain;
import static com.safebrowser.Hosts.siteOf;

// The two block-list screens: the hosts the current page pulled from, with a way to block one, and the user's own
// list of blocked sites to add to or remove from.
final class BlockDialogs {
    private final MainActivity act;

    BlockDialogs(MainActivity act) {
        this.act = act;
    }

    // Every outside server the current page pulled from, busiest first, so ad servers can be spotted and blocked.
    void showRequested() {
        Map<String, Integer> counting = act.blocker.requested.get(act.web);
        // a copy, since the network thread keeps counting and the sort needs counts that hold still
        Map<String, Integer> seen = counting == null ? new HashMap<>() : new HashMap<>(counting);
        String site = siteOf(act.web.getUrl());
        List<String> hosts = new ArrayList<>();
        for (String h : seen.keySet()) if (!baseDomain(h).equals(site)) hosts.add(h);
        hosts.sort((a, b) -> seen.get(b) - seen.get(a));
        String[] rows = new String[hosts.size()];
        for (int i = 0; i < rows.length; i++) {
            String h = hosts.get(i);
            String tag = act.blocker.isUserBlocked(h) ? "🚫 " : act.blocker.lists.isAd(h) ? "🛡 " : "";
            rows[i] = tag + h + "  (" + seen.get(h) + ")";
        }
        AlertDialog.Builder d = new AlertDialog.Builder(act)
                .setTitle("เว็บที่หน้านี้โหลด")
                .setNegativeButton("ปิด", null);
        if (rows.length == 0) d.setMessage("หน้านี้ไม่ได้โหลดอะไรจากเว็บอื่น");
        else d.setItems(rows, (dlg, i) -> {
            String h = hosts.get(i);
            if (act.blocker.isUserBlocked(h)) {
                new AlertDialog.Builder(act).setTitle(h)
                        .setMessage("บล็อกอยู่ เลิกบล็อกได้ที่เมนู \"เว็บที่บล็อกไว้\"")
                        .setPositiveButton("ตกลง", null).show();
                return;
            }
            if (act.blocker.lists.isAd(h)) {
                act.toast("ลิสต์ในแอปบล็อกตัวนี้อยู่แล้ว");
                return;
            }
            String base = baseDomain(h);
            new AlertDialog.Builder(act)
                    .setTitle("บล็อก " + h + "?")
                    .setMessage("บล็อกแล้วจะโหลดหน้านี้ใหม่ ถ้าหน้าเว็บพัง ให้เลิกบล็อกที่เมนู \"เว็บที่บล็อกไว้\"")
                    .setPositiveButton("บล็อกตัวนี้", (x, y) -> {
                        act.blocker.blockHost(h);
                        act.web.reload();
                    })
                    .setNeutralButton(h.equals(base) ? null : "บล็อกทั้ง " + base, h.equals(base) ? null : (x, y) -> {
                        act.blocker.blockHost(base);
                        act.web.reload();
                    })
                    .setNegativeButton("ยกเลิก", null)
                    .show();
        });
        d.show();
    }

    void showBlocked() {
        String[] sites = act.blocker.lists.mine.toArray(new String[0]);
        java.util.Arrays.sort(sites);
        AlertDialog.Builder d = new AlertDialog.Builder(act).setTitle("เว็บที่บล็อกไว้").setNegativeButton("ปิด", null);
        if (sites.length == 0) d.setMessage("ยังไม่ได้บล็อกเว็บไหน\n\nกดค้างที่ลิงก์แล้วเลือก \"บล็อกเว็บนี้\" หรือกด \"เพิ่มเอง\"");
        else d.setItems(sites, (dlg, i) -> new AlertDialog.Builder(act)
                .setTitle("เลิกบล็อก " + sites[i] + "?")
                .setPositiveButton("เลิกบล็อก", (x, y) -> {
                    act.blocker.lists.mine.remove(sites[i]);
                    act.blocker.saveBlocked();
                })
                .setNegativeButton("ยกเลิก", null)
                .show());
        d.setNeutralButton("เพิ่มเอง", (dlg, i) -> {
            EditText in = new EditText(act);
            in.setHint("เช่น badsite.com");
            in.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
            new AlertDialog.Builder(act)
                    .setTitle("บล็อกเว็บ")
                    .setView(in)
                    .setPositiveButton("บล็อก", (x, y) -> {
                        String t = in.getText().toString().trim();
                        // a name in Thai or another script is stored as punycode (xn--...), the form pages load it by
                        String h = PublicSuffix.normalize(Uri.parse(t.contains("://") ? t : "https://" + t).getHost());
                        if (h == null || !h.contains(".") || !h.matches("[a-z0-9._-]+")) act.toast("ชื่อเว็บไม่ถูกต้อง");
                        else act.blocker.blockSite(h);
                    })
                    .setNegativeButton("ยกเลิก", null)
                    .show();
        });
        d.show();
    }
}
