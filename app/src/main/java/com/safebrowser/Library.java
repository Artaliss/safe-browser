package com.safebrowser;

import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.safebrowser.Urls.isWeb;

// Bookmarks and history (both kept as JSON), the history list, and clearing everything the browser stored.
final class Library {
    private final MainActivity act;

    Library(MainActivity act) {
        this.act = act;
    }

    History history; // see history()

    // ---- bookmarks & history (stored as JSON arrays of [title, url]) ----

    void toggleBookmark() {
        String url = act.web.getUrl();
        if (url == null) return;
        JSONArray b = act.load("bookmarks");
        int i = indexOf(b, url);
        if (i >= 0) b.remove(i);
        else b.put(new JSONArray().put(String.valueOf(act.web.getTitle())).put(url));
        act.save("bookmarks", b);
        act.toast(i >= 0 ? act.getString(R.string.bookmark_removed) : act.getString(R.string.bookmark_added));
    }

    void showBookmarks() {
        showList(act.getString(R.string.bookmarks), act.load("bookmarks"), false, null, null);
    }

    History history() {
        if (history == null) history = new History(new File(act.getFilesDir(), "history.json"), MainActivity.IO, act.ui, act.prefs, "history");
        return history;
    }

    // Newest first, split into day sections, one card per visit. Tap opens, long-press removes. A RecyclerView
    // makes cards only for the rows on screen, not all 300 visits at once.
    void showHistory() {
        History h = history();
        float d = act.getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);
        java.text.DateFormat dayFmt = new java.text.SimpleDateFormat("EEEE d MMM yyyy", new Locale("th", "TH"));
        java.text.DateFormat timeFmt = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault());
        List<Object> rows = new ArrayList<>(); // a String is a day heading, a Visit a card
        Runnable fill = () -> {
            rows.clear();
            String lastDay = null;
            List<History.Visit> all = h.all();
            for (int i = all.size() - 1; i >= 0; i--) {
                History.Visit v = all.get(i);
                String day = v.time == 0 ? act.getString(R.string.history_earlier) : dayLabel(v.time, dayFmt);
                if (!day.equals(lastDay)) rows.add(lastDay = day);
                rows.add(v);
            }
        };
        fill.run();
        AlertDialog[] dlg = new AlertDialog[1];
        RecyclerView list = new RecyclerView(act);
        list.setLayoutManager(new LinearLayoutManager(act));
        list.setPadding(pad, 0, pad, pad);
        list.setClipToPadding(false);
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() {
                return rows.size();
            }

            @Override
            public int getItemViewType(int i) {
                return rows.get(i) instanceof String ? 0 : 1;
            }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                RecyclerView.ViewHolder[] holder = new RecyclerView.ViewHolder[1];
                if (type == 0) {
                    TextView head = new TextView(act);
                    head.setTypeface(null, android.graphics.Typeface.BOLD);
                    head.setPadding(Math.round(4 * d), pad, 0, Math.round(6 * d));
                    head.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    return new RecyclerView.ViewHolder(head) {
                    };
                }
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(pad, Math.round(10 * d), pad, Math.round(10 * d));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0x22888888);
                bg.setCornerRadius(12 * d);
                card.setBackground(bg);
                TextView name = new TextView(act);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setTextSize(15);
                TextView sub = new TextView(act);
                sub.setSingleLine(true);
                sub.setTextSize(12);
                sub.setAlpha(0.6f);
                card.addView(name);
                card.addView(sub);
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Math.round(6 * d);
                card.setLayoutParams(lp);
                card.setOnClickListener(x -> {
                    History.Visit v = visitAt(holder[0]);
                    if (v == null) return;
                    dlg[0].dismiss();
                    act.guard.appLoad(act.web, v.url);
                });
                card.setOnLongClickListener(x -> {
                    History.Visit v = visitAt(holder[0]);
                    if (v == null) return true;
                    h.remove(v);
                    fill.run();
                    notifyDataSetChanged(); // a day heading may go with the card
                    if (rows.isEmpty()) dlg[0].dismiss();
                    act.toast(R.string.history_removed);
                    return true;
                });
                return holder[0] = new RecyclerView.ViewHolder(card) {
                };
            }

            private History.Visit visitAt(RecyclerView.ViewHolder vh) {
                int pos = vh.getBindingAdapterPosition();
                return pos >= 0 && pos < rows.size() && rows.get(pos) instanceof History.Visit ? (History.Visit) rows.get(pos) : null;
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder vh, int i) {
                Object row = rows.get(i);
                if (row instanceof String) {
                    ((TextView) vh.itemView).setText((String) row);
                    return;
                }
                History.Visit v = (History.Visit) row;
                LinearLayout card = (LinearLayout) vh.itemView;
                ((TextView) card.getChildAt(0)).setText(v.title.isEmpty() ? v.url : v.title);
                String host = Uri.parse(v.url).getHost();
                ((TextView) card.getChildAt(1)).setText((v.time == 0 ? "" : timeFmt.format(new java.util.Date(v.time)) + "  ·  ") + (host == null ? v.url : host));
            }
        });
        AlertDialog.Builder b = new AlertDialog.Builder(act).setTitle(R.string.history).setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.clear_data, (x, y) -> confirmClearData());
        if (rows.isEmpty()) b.setMessage(R.string.list_empty);
        else b.setView(list);
        dlg[0] = b.show();
    }

    private void confirmClearData() {
        new AlertDialog.Builder(act)
                .setTitle(R.string.clear_data_ask)
                .setMessage(R.string.clear_data_note)
                .setPositiveButton(R.string.clear_data_confirm, (d, w) -> clearData())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void clearData() {
        history().clear();
        act.prefs.edit().remove("history").apply();
        CookieManager.getInstance().removeAllCookies(null);
        WebStorage.getInstance().deleteAllData();
        act.web.clearCache(true);
        // a sleeping tab's back history and every switcher snapshot hold pages seen too
        for (Tab t : act.tabs.allTabs()) {
            t.state = null;
            if (t.view != null) t.view.clearHistory();
        }
        act.switcher.thumbs.clear();
        act.toast(R.string.clear_data_done);
    }

    private static final long DAY_MS = 86_400_000L;

    private String dayLabel(long t, java.text.DateFormat fmt) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        long today = c.getTimeInMillis();
        if (t >= today) return act.getString(R.string.today);
        if (t >= today - DAY_MS) return act.getString(R.string.yesterday);
        return fmt.format(new java.util.Date(t));
    }

    private void showList(String title, JSONArray items, boolean newestFirst, String extra, Runnable extraAction) {
        int n = items.length();
        String[] names = new String[n];
        String[] urls = new String[n];
        for (int i = 0; i < n; i++) {
            JSONArray e = items.optJSONArray(newestFirst ? n - 1 - i : i);
            urls[i] = e.optString(1);
            names[i] = e.optString(0).isEmpty() ? urls[i] : e.optString(0);
        }
        AlertDialog.Builder d = new AlertDialog.Builder(act).setTitle(title).setNegativeButton(R.string.close, null);
        if (n == 0) d.setMessage(R.string.list_empty);
        else d.setItems(names, (dlg, i) -> act.guard.appLoad(act.web, urls[i]));
        if (extra != null) d.setNeutralButton(extra, (dlg, i) -> extraAction.run());
        d.show();
    }

    void addHistory(String title, String url) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        history().add(String.valueOf(title), url);
    }

    static int indexOf(JSONArray list, String url) {
        for (int i = 0; i < list.length(); i++) if (url.equals(list.optJSONArray(i).optString(1))) return i;
        return -1;
    }
}
