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
            String tag = act.blocker.isUserBlocked(h) ? "🚫 " : act.blocker.lists.isAd(h, site) ? "🛡 " : "";
            rows[i] = tag + h + "  (" + seen.get(h) + ")";
        }
        AlertDialog.Builder d = new AlertDialog.Builder(act)
                .setTitle(R.string.requested_title)
                .setNegativeButton(R.string.close, null);
        if (rows.length == 0) d.setMessage(R.string.requested_none);
        else d.setItems(rows, (dlg, i) -> {
            String h = hosts.get(i);
            if (act.blocker.isUserBlocked(h)) {
                new AlertDialog.Builder(act).setTitle(h)
                        .setMessage(R.string.requested_already_mine)
                        .setPositiveButton(R.string.ok, null).show();
                return;
            }
            if (act.blocker.lists.isAd(h, site)) {
                act.toast(R.string.requested_already_listed);
                return;
            }
            String base = baseDomain(h);
            new AlertDialog.Builder(act)
                    .setTitle(act.getString(R.string.requested_block_ask, h))
                    .setMessage(R.string.requested_block_note)
                    .setPositiveButton(R.string.requested_block_host, (x, y) -> {
                        act.blocker.blockHost(h);
                        act.web.reload();
                    })
                    .setNeutralButton(h.equals(base) ? null : act.getString(R.string.requested_block_site, base), h.equals(base) ? null : (x, y) -> {
                        act.blocker.blockHost(base);
                        act.web.reload();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
        d.show();
    }

    void showBlocked() {
        String[] sites = act.blocker.lists.mine.toArray(new String[0]);
        java.util.Arrays.sort(sites);
        AlertDialog.Builder d = new AlertDialog.Builder(act).setTitle(R.string.blocked_title).setNegativeButton(R.string.close, null);
        if (sites.length == 0) d.setMessage(R.string.blocked_none);
        else d.setItems(sites, (dlg, i) -> new AlertDialog.Builder(act)
                .setTitle(act.getString(R.string.blocked_unblock_ask, sites[i]))
                .setPositiveButton(R.string.blocked_unblock, (x, y) -> {
                    act.blocker.lists.mine.remove(sites[i]);
                    act.blocker.saveBlocked();
                })
                .setNegativeButton(R.string.cancel, null)
                .show());
        d.setNeutralButton(R.string.blocked_add, (dlg, i) -> {
            EditText in = new EditText(act);
            in.setHint(R.string.blocked_add_hint);
            in.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
            new AlertDialog.Builder(act)
                    .setTitle(R.string.blocked_add_title)
                    .setView(in)
                    .setPositiveButton(R.string.block, (x, y) -> {
                        String t = in.getText().toString().trim();
                        // a name in Thai or another script is stored as punycode (xn--...), the form pages load it by
                        String h = PublicSuffix.normalize(Uri.parse(t.contains("://") ? t : "https://" + t).getHost());
                        if (h == null || !h.contains(".") || !h.matches("[a-z0-9._-]+")) act.toast(R.string.blocked_add_invalid);
                        else act.blocker.blockSite(h);
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
        d.show();
    }
}
