package com.safebrowser;

import android.app.AlertDialog;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.safebrowser.Urls.HOME;

// Closing tabs with a way back: the bar that offers "เลิกทำ" for a few seconds after a close, and the list of
// recently closed tabs in the switcher's menu, which is saved with the tab list (see Tabs.saveTabs). A closed
// tab keeps its back history and desktop mode while the app runs, so an undo brings it back as it was; after a
// restart the list still reopens its address.
final class UndoClose {
    private final MainActivity act;

    UndoClose(MainActivity act) {
        this.act = act;
    }

    RecentlyClosed list = new RecentlyClosed();
    // what the bar on screen would undo, oldest close first; closes that come while it shows join it
    private final List<RecentlyClosed.Item> batch = new ArrayList<>();
    private boolean all; // the batch holds a "close all tabs"
    Tab spare; // the new tab a close opened because no tab was left; an undo closes it again if it is unused
    private final Runnable batchOver = this::endBatch;

    void load(String json) {
        list = RecentlyClosed.read(json);
    }

    boolean holds(Tab t) {
        return list.holds(t) || inBatch(t);
    }

    private boolean inBatch(Tab t) {
        for (RecentlyClosed.Item i : batch) if (i.tabs.contains(t)) return true;
        return false;
    }

    // Call while the tab, or the group with all its tabs, is still open: it notes where it is, and a live page
    // hands its address, title and back history to the Tab as it does before it sleeps.
    void remember(Object entry) {
        if (batch.isEmpty()) spare = null;
        List<Object> entries = act.tabs.entries;
        RecentlyClosed.Item i = new RecentlyClosed.Item();
        i.time = System.currentTimeMillis();
        if (entry instanceof Group) {
            Group g = (Group) entry;
            i.wholeGroup = true;
            noteGroup(i, g);
            i.at = entries.indexOf(g);
            for (Tab t : g.tabs) keep(i, t);
        } else {
            Tab t = (Tab) entry;
            Group g = act.tabs.groupOf(t);
            if (g != null) {
                noteGroup(i, g);
                i.at = entries.indexOf(g);
                i.inGroup = g.tabs.indexOf(t);
            } else i.at = entries.indexOf(t);
            keep(i, t);
        }
        if (i.at < 0 || i.tabs.isEmpty()) return; // not open
        for (Map.Entry<Tab, Tab> l : act.tabs.openedFrom.entrySet())
            if (i.tabs.contains(l.getKey()) || i.tabs.contains(l.getValue())) i.links.put(l.getKey(), l.getValue());
        batch.add(i);
        for (RecentlyClosed.Item gone : list.add(i)) if (!batch.contains(gone)) forget(gone);
        act.tabs.saveSoon();
    }

    // Every entry, as if closed one at a time from the last, so an undo puts them back first to last.
    void rememberAll() {
        List<Object> entries = new ArrayList<>(act.tabs.entries);
        for (int k = entries.size() - 1; k >= 0; k--) remember(entries.get(k));
        all = true;
    }

    private static void noteGroup(RecentlyClosed.Item i, Group g) {
        i.groupId = g.id;
        i.groupName = g.name;
        i.groupColor = g.color;
    }

    private void keep(RecentlyClosed.Item i, Tab t) {
        act.life.saveTab(t);
        i.tabs.add(t);
        if (t == act.cur) i.showing = t;
    }

    // Shows the bar for what was just closed, or brings its text up to date when it is already showing.
    void offerUndo() {
        if (batch.isEmpty()) return;
        act.snack.show(message(), act.getString(R.string.undo_close), this::undo, batchOver);
    }

    private String message() {
        if (all) return act.getString(R.string.closed_all_bar);
        int n = 0;
        for (RecentlyClosed.Item i : batch) n += i.tabs.size();
        if (batch.size() == 1 && batch.get(0).wholeGroup) return act.getString(R.string.closed_group_bar, groupLabel(batch.get(0)));
        return n == 1 ? act.getString(R.string.closed_tab_bar) : act.getString(R.string.closed_tabs_bar, String.valueOf(n));
    }

    private String groupLabel(RecentlyClosed.Item i) {
        return i.groupName.isEmpty() ? act.getString(R.string.group_tab_count, String.valueOf(i.tabs.size())) : i.groupName;
    }

    // The bar went: what it would have undone stays in the list, and snapshots of tabs that fell off the list go.
    private void endBatch() {
        List<RecentlyClosed.Item> was = new ArrayList<>(batch);
        batch.clear();
        all = false;
        spare = null;
        for (RecentlyClosed.Item i : was) if (!list.items.contains(i)) forget(i);
    }

    // Puts back everything the bar was for, last close first, so each lands where it was. Of the closed tabs
    // that were on screen as they closed, the first one closed comes back on screen.
    private void undo() {
        Tab show = null;
        for (int k = batch.size() - 1; k >= 0; k--) {
            RecentlyClosed.Item i = batch.get(k);
            list.items.remove(i);
            put(i);
            if (i.showing != null) show = i.showing;
        }
        List<Tab> open = act.tabs.allTabs();
        for (RecentlyClosed.Item i : batch)
            for (Map.Entry<Tab, Tab> l : i.links.entrySet())
                if (open.contains(l.getKey()) && open.contains(l.getValue())) act.tabs.openedFrom.put(l.getKey(), l.getValue());
        batch.clear();
        all = false;
        Tab unused = spare;
        spare = null;
        if (show != null && act.tabs.allTabs().contains(show)) act.tabs.select(show);
        if (unused != null && unused != act.cur && untouched(unused) && act.tabs.allTabs().contains(unused)) act.tabs.closeTab(unused, false);
        act.switcher.updateTabUi();
    }

    // still the new tab it was opened as: nobody went from its first page to another
    private boolean untouched(Tab t) {
        if (t.view == null) return t.state == null && HOME.equals(act.tabs.urlOf(t));
        return t.view.copyBackForwardList().getSize() <= 1;
    }

    // Puts the item's tabs back where they were, as near as the tabs open now allow; a group that is gone comes
    // back with its name and colour. Tabs open again already are left out. Returns the first tab put back, or null.
    private Tab put(RecentlyClosed.Item i) {
        List<Tab> open = act.tabs.allTabs();
        List<Tab> back = new ArrayList<>();
        for (Tab t : i.tabs) if (!open.contains(t)) back.add(t);
        if (back.isEmpty()) return null;
        for (Tab t : back) {
            t.asking = t.idle = false;
            t.loadingUntil = 0;
        }
        List<Object> entries = act.tabs.entries;
        int at = Math.min(i.at, entries.size());
        if (i.groupId == 0) {
            entries.addAll(at, back);
            return back.get(0);
        }
        Group g = null;
        for (Object e : entries) if (e instanceof Group && ((Group) e).id == i.groupId) g = (Group) e;
        if (g == null) {
            g = new Group(i.groupColor);
            g.id = i.groupId;
            g.name = i.groupName;
            entries.add(at, g);
        }
        if (i.wholeGroup) g.tabs.addAll(back);
        else g.tabs.add(Math.min(i.inGroup, g.tabs.size()), back.get(0));
        return back.get(0);
    }

    // The item is gone for good: its snapshots go too, unless its tab is open again.
    private void forget(RecentlyClosed.Item i) {
        List<Tab> open = act.tabs.allTabs();
        for (Tab t : i.tabs) if (!open.contains(t) && !holds(t)) act.switcher.thumbs.remove(t.id);
    }

    // The recently closed list; tapping an item reopens it where it was and shows it.
    void showList() {
        if (list.items.isEmpty()) {
            act.toast(R.string.closed_none);
            return;
        }
        List<RecentlyClosed.Item> items = new ArrayList<>(list.items);
        CharSequence[] names = new CharSequence[items.size()];
        for (int k = 0; k < names.length; k++) names[k] = label(items.get(k));
        new AlertDialog.Builder(act)
                .setTitle(R.string.closed_title)
                .setItems(names, (d, k) -> {
                    if (list.items.contains(items.get(k))) reopen(items.get(k)); // still there if the dialog outlived a clear
                })
                .setNeutralButton(R.string.closed_clear, (d, w) -> clear())
                .setNegativeButton(R.string.close, null)
                .show();
    }

    // Two lines: the title (a group's name with its colour), then the site, or for a group how many tabs.
    private CharSequence label(RecentlyClosed.Item i) {
        SpannableStringBuilder s = new SpannableStringBuilder();
        Tab t = i.tabs.get(0);
        if (i.wholeGroup) {
            dot(s, i.groupColor);
            s.append(groupLabel(i));
        } else s.append(Urls.cap(t.title.isEmpty() ? t.url : t.title, 80));
        int from = s.length();
        s.append('\n');
        if (i.wholeGroup) s.append(act.getString(R.string.group_tab_count, String.valueOf(i.tabs.size())));
        else {
            if (i.groupId != 0) {
                dot(s, i.groupColor);
                if (!i.groupName.isEmpty()) s.append(i.groupName).append("  ");
            }
            String host = Uri.parse(t.url).getHost();
            s.append(host == null ? Urls.cap(t.url, 60) : host.replaceFirst("^www\\.", ""));
        }
        s.setSpan(new RelativeSizeSpan(0.85f), from, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.setSpan(new ForegroundColorSpan(act.dark ? 0xFF9AA0A6 : 0xFF5F6368), from, s.length(), Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        return s;
    }

    private static void dot(SpannableStringBuilder s, int color) {
        int at = s.length();
        s.append("●  ");
        s.setSpan(new ForegroundColorSpan(color), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void reopen(RecentlyClosed.Item i) {
        list.items.remove(i);
        if (batch.remove(i)) {
            if (batch.isEmpty()) act.snack.dismiss();
            else offerUndo(); // one fewer to undo
        }
        Tab t = put(i);
        if (t != null) {
            act.tabs.select(t);
            if (act.switcher.panel.getVisibility() == android.view.View.VISIBLE) act.switcher.hideSwitcher();
        }
        act.switcher.updateTabUi();
    }

    // Empties the list and what the bar would undo, e.g. when the user clears browsing data.
    void clear() {
        List<RecentlyClosed.Item> old = new ArrayList<>(list.items);
        old.addAll(batch);
        list.items.clear();
        if (!batch.isEmpty()) {
            batch.clear();
            act.snack.dismiss();
        }
        for (RecentlyClosed.Item i : old) forget(i);
        act.tabs.saveSoon();
    }
}
