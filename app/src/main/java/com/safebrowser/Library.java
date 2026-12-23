package com.safebrowser;

import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.safebrowser.Urls.isWeb;

// Bookmarks and history (both kept as JSON), the screens that list, search and edit them, and clearing
// everything the browser stored.
final class Library {
    private final MainActivity act;

    Library(MainActivity act) {
        this.act = act;
    }

    History history; // see history()

    // The menu's star: bookmarks the page on screen, or removes it. Bookmarks.java has the format.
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

    private String marksJson; // the pref as marks last parsed it
    private List<Bookmarks.Mark> marks;

    // the bookmarks, parsed again only after the pref changes
    List<Bookmarks.Mark> marks() {
        String json = act.prefs.getString("bookmarks", "[]");
        if (marks == null || !json.equals(marksJson)) {
            marks = Bookmarks.parse(json);
            marksJson = json;
        }
        return marks;
    }

    void setMarks(List<Bookmarks.Mark> list) {
        marksJson = Bookmarks.toJson(list);
        marks = new ArrayList<>(list);
        act.prefs.edit().putString("bookmarks", marksJson).apply();
    }

    // Bookmarks by folder, those in none first. Tap opens one, the handle on the right drags it within its
    // folder, and a long press edits, moves or deletes it. A long press on a folder's heading renames the folder
    // or takes its bookmarks out of it.
    void showBookmarks() {
        List<Bookmarks.Mark> list = new ArrayList<>(Bookmarks.grouped(marks()));
        float d = act.getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);
        List<Object> rows = new ArrayList<>(); // a String is a folder heading, a Mark a card
        AlertDialog[] dlg = new AlertDialog[1];
        TextView empty = new TextView(act);
        empty.setText(R.string.list_empty);
        empty.setPadding(Math.round(8 * d), pad, 0, pad);
        RecyclerView view = new RecyclerView(act);
        view.setLayoutManager(new LinearLayoutManager(act));
        view.setClipToPadding(false);
        RecyclerView.Adapter<RecyclerView.ViewHolder>[] adapter = new RecyclerView.Adapter[1];
        Runnable refresh = () -> {
            rows.clear();
            String folder = "";
            for (Bookmarks.Mark m : list) {
                if (!m.folder.equals(folder)) rows.add(folder = m.folder);
                rows.add(m);
            }
            empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
            adapter[0].notifyDataSetChanged();
        };
        ItemTouchHelper drag = new ItemTouchHelper(new ItemTouchHelper.Callback() {
            private boolean moved;

            @Override
            public int getMovementFlags(RecyclerView rv, RecyclerView.ViewHolder vh) {
                int at = vh.getBindingAdapterPosition();
                return at >= 0 && rows.get(at) instanceof Bookmarks.Mark ? makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) : 0;
            }

            @Override
            public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder from, RecyclerView.ViewHolder to) {
                int f = from.getBindingAdapterPosition(), t = to.getBindingAdapterPosition();
                if (f < 0 || t < 0 || !(rows.get(t) instanceof Bookmarks.Mark)) return false;
                if (!((Bookmarks.Mark) rows.get(t)).folder.equals(((Bookmarks.Mark) rows.get(f)).folder)) return false; // within its folder only
                rows.add(t, rows.remove(f));
                adapter[0].notifyItemMoved(f, t);
                moved = true;
                return true;
            }

            @Override
            public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false; // a long press opens the menu; the handle drags
            }

            @Override
            public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                if (!moved) return;
                moved = false;
                list.clear();
                for (Object r : rows) if (r instanceof Bookmarks.Mark) list.add((Bookmarks.Mark) r);
                setMarks(list);
            }
        });
        adapter[0] = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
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
                    head.setOnLongClickListener(x -> {
                        int at = holder[0].getBindingAdapterPosition();
                        if (at >= 0 && rows.get(at) instanceof String) folderActions((String) rows.get(at), list, refresh);
                        return true;
                    });
                    return holder[0] = new RecyclerView.ViewHolder(head) {
                    };
                }
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(android.view.Gravity.CENTER_VERTICAL);
                card.setPadding(pad, Math.round(6 * d), 0, Math.round(6 * d));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0x22888888);
                bg.setCornerRadius(12 * d);
                card.setBackground(bg);
                LinearLayout texts = new LinearLayout(act);
                texts.setOrientation(LinearLayout.VERTICAL);
                TextView name = new TextView(act);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setTextSize(15);
                TextView sub = new TextView(act);
                sub.setSingleLine(true);
                sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
                sub.setTextSize(12);
                sub.setAlpha(0.6f);
                texts.addView(name);
                texts.addView(sub);
                card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView handle = new TextView(act);
                handle.setText("≡");
                handle.setTextSize(22);
                handle.setGravity(android.view.Gravity.CENTER);
                handle.setContentDescription(act.getString(R.string.bookmark_drag));
                handle.setOnTouchListener((x, ev) -> {
                    if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) drag.startDrag(holder[0]);
                    return false;
                });
                card.addView(handle, new LinearLayout.LayoutParams(Math.round(48 * d), Math.round(44 * d)));
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Math.round(6 * d);
                card.setLayoutParams(lp);
                card.setOnClickListener(x -> {
                    Bookmarks.Mark m = markAt(holder[0]);
                    if (m == null) return;
                    dlg[0].dismiss();
                    act.guard.appLoad(act.web, m.url);
                });
                card.setOnLongClickListener(x -> {
                    Bookmarks.Mark m = markAt(holder[0]);
                    if (m != null) markActions(m, list, refresh);
                    return true;
                });
                return holder[0] = new RecyclerView.ViewHolder(card) {
                };
            }

            private Bookmarks.Mark markAt(RecyclerView.ViewHolder vh) {
                int pos = vh.getBindingAdapterPosition();
                return pos >= 0 && pos < rows.size() && rows.get(pos) instanceof Bookmarks.Mark ? (Bookmarks.Mark) rows.get(pos) : null;
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder vh, int i) {
                Object row = rows.get(i);
                if (row instanceof String) {
                    ((TextView) vh.itemView).setText(act.getString(R.string.bookmark_folder_heading, row));
                    return;
                }
                Bookmarks.Mark m = (Bookmarks.Mark) row;
                LinearLayout texts = (LinearLayout) ((LinearLayout) vh.itemView).getChildAt(0);
                ((TextView) texts.getChildAt(0)).setText(m.title.isEmpty() ? m.url : m.title);
                ((TextView) texts.getChildAt(1)).setText(Suggest.bare(m.url));
            }
        };
        view.setAdapter(adapter[0]);
        drag.attachToRecyclerView(view);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, 0, pad, pad);
        box.addView(empty);
        box.addView(view);
        refresh.run();
        dlg[0] = new AlertDialog.Builder(act).setTitle(R.string.bookmarks).setView(box)
                .setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.bookmark_add, null)
                .show();
        // set after show, so adding one leaves this screen open
        dlg[0].getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(x -> editMark(null, list, refresh));
    }

    private void markActions(Bookmarks.Mark m, List<Bookmarks.Mark> list, Runnable refresh) {
        String[] names = {act.getString(R.string.bookmark_edit), act.getString(R.string.bookmark_up),
                act.getString(R.string.bookmark_down), act.getString(R.string.bookmark_delete)};
        new AlertDialog.Builder(act)
                .setTitle(m.title.isEmpty() ? m.url : m.title)
                .setItems(names, (x, i) -> {
                    if (i == 0) {
                        editMark(m, list, refresh);
                        return;
                    }
                    int at = list.indexOf(m);
                    if (i == 3) {
                        list.remove(m);
                        act.toast(R.string.bookmark_removed);
                    } else if (!Bookmarks.move(list, at, i == 1 ? at - 1 : at + 1)) return; // already first or last in its folder
                    setMarks(list);
                    refresh.run();
                })
                .show();
    }

    private void folderActions(String folder, List<Bookmarks.Mark> list, Runnable refresh) {
        new AlertDialog.Builder(act)
                .setTitle(folder)
                .setItems(new String[]{act.getString(R.string.bookmark_folder_rename), act.getString(R.string.bookmark_folder_remove)}, (x, i) -> {
                    if (i == 1) {
                        regroup(list, folder, "");
                        refresh.run();
                        return;
                    }
                    EditText name = new EditText(act);
                    name.setSingleLine(true);
                    name.setText(folder);
                    name.setSelection(folder.length());
                    new AlertDialog.Builder(act)
                            .setTitle(R.string.bookmark_folder_rename)
                            .setView(padded(name))
                            .setPositiveButton(R.string.save, (y, j) -> {
                                regroup(list, folder, name.getText().toString());
                                refresh.run();
                            })
                            .setNegativeButton(R.string.cancel, null)
                            .show();
                })
                .show();
    }

    // renames a folder ("" takes its bookmarks out of it) and saves; a name already in use merges the two
    private void regroup(List<Bookmarks.Mark> list, String from, String to) {
        Bookmarks.renameFolder(list, from, to);
        List<Bookmarks.Mark> g = Bookmarks.grouped(list);
        list.clear();
        list.addAll(g);
        setMarks(list);
    }

    // Adds a bookmark (m null, filled in from the page on screen) or edits one. One bookmark per address: saving
    // an address another bookmark has replaces that one.
    private void editMark(Bookmarks.Mark m, List<Bookmarks.Mark> list, Runnable refresh) {
        boolean adding = m == null;
        EditText title = new EditText(act), url = new EditText(act);
        android.widget.AutoCompleteTextView folder = new android.widget.AutoCompleteTextView(act);
        title.setSingleLine(true);
        title.setHint(R.string.bookmark_title_hint);
        url.setSingleLine(true);
        url.setHint(R.string.bookmark_url_hint);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        folder.setSingleLine(true);
        folder.setHint(R.string.bookmark_folder_hint);
        List<String> folders = Bookmarks.folders(list);
        folder.setAdapter(new android.widget.ArrayAdapter<>(act, android.R.layout.simple_dropdown_item_1line, folders));
        folder.setThreshold(1);
        folder.setOnFocusChangeListener((v, has) -> {
            if (has && !folders.isEmpty()) folder.showDropDown();
        });
        if (adding) {
            String u = act.web.getUrl();
            if (u != null && isWeb(Uri.parse(u))) {
                url.setText(u);
                title.setText(act.web.getTitle());
            }
        } else {
            title.setText(m.title);
            url.setText(m.url);
            folder.setText(m.folder);
        }
        LinearLayout form = new LinearLayout(act);
        form.setOrientation(LinearLayout.VERTICAL);
        form.addView(title);
        form.addView(url);
        form.addView(folder);
        AlertDialog e = new AlertDialog.Builder(act)
                .setTitle(adding ? R.string.bookmark_add : R.string.bookmark_edit_title)
                .setView(padded(form))
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .show();
        e.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(x -> {
            String u = Urls.typedWebUrl(url.getText().toString());
            if (u == null) {
                url.setError(act.getString(R.string.web_address_bad));
                return;
            }
            String f = folder.getText().toString().trim();
            int at = adding ? -1 : list.indexOf(m);
            if (!adding) list.remove(m);
            int dup = Bookmarks.indexOf(list, u);
            if (dup >= 0) {
                list.remove(dup);
                if (at > dup) at--;
            }
            Bookmarks.Mark n = new Bookmarks.Mark(title.getText().toString().trim(), u, f);
            // an edit stays where it was unless it moved to another folder, which puts it last there
            if (at >= 0 && f.equals(m.folder)) list.add(at, n);
            else list.add(n);
            List<Bookmarks.Mark> g = Bookmarks.grouped(list);
            list.clear();
            list.addAll(g);
            setMarks(list);
            e.dismiss();
            refresh.run();
            act.toast(adding ? R.string.bookmark_added : R.string.bookmark_saved);
        });
    }

    private View padded(View v) {
        int p = Math.round(20 * act.getResources().getDisplayMetrics().density);
        android.widget.FrameLayout f = new android.widget.FrameLayout(act);
        f.setPadding(p, Math.round(p / 2f), p, 0);
        f.addView(v);
        return f;
    }

    History history() {
        if (history == null) history = new History(new File(act.getFilesDir(), "history.json"), MainActivity.IO, act.ui, act.prefs, "history");
        return history;
    }

    // Newest first, split into day sections, one card per visit, with a search field over them that filters by
    // title and URL. Tap opens, long-press removes. A RecyclerView makes cards only for the rows on screen, not
    // all 300 visits at once.
    void showHistory() {
        History h = history();
        float d = act.getResources().getDisplayMetrics().density;
        int pad = Math.round(12 * d);
        java.text.DateFormat dayFmt = new java.text.SimpleDateFormat("EEEE d MMM yyyy", new Locale("th", "TH"));
        java.text.DateFormat timeFmt = new java.text.SimpleDateFormat("HH:mm", Locale.getDefault());
        List<Object> rows = new ArrayList<>(); // a String is a day heading, a Visit a card
        String[] query = {""};
        Runnable fill = () -> {
            rows.clear();
            String lastDay = null;
            List<History.Visit> all = h.all();
            for (int i = all.size() - 1; i >= 0; i--) {
                History.Visit v = all.get(i);
                if (!History.matches(v, query[0])) continue;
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
                    if (h.all().isEmpty()) dlg[0].dismiss();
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
        else b.setView(withSearch(list, pad, q -> {
            query[0] = q;
            fill.run();
            list.getAdapter().notifyDataSetChanged();
            return !rows.isEmpty();
        }));
        dlg[0] = b.show();
    }

    // The list under a search field. filter gets the text after every change and answers whether anything
    // matched; when nothing did, a line says so in place of the list.
    private View withSearch(RecyclerView list, int pad, java.util.function.Predicate<String> filter) {
        EditText search = new EditText(act);
        search.setSingleLine(true);
        search.setHint(R.string.history_search_hint);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        TextView none = new TextView(act);
        none.setText(R.string.history_search_none);
        none.setPadding(pad + Math.round(pad / 3f), pad, pad, pad);
        none.setVisibility(View.GONE);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                none.setVisibility(filter.test(s.toString()) ? View.GONE : View.VISIBLE);
            }
        });
        search.setOnEditorActionListener((v, id, ev) -> {
            act.hideKeyboard(v);
            return true;
        });
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Math.round(pad / 2f), 0, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = lp.rightMargin = pad; // the list pads its cards the same
        box.addView(search, lp);
        box.addView(none);
        box.addView(list);
        return box;
    }

    void confirmClearData() {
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
        act.closed.clear(); // the recently closed list names pages seen too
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

    void addHistory(String title, String url) {
        if (url == null || !isWeb(Uri.parse(url))) return;
        history().add(String.valueOf(title), url);
    }

    static int indexOf(JSONArray list, String url) {
        for (int i = 0; i < list.length(); i++) if (url.equals(list.optJSONArray(i).optString(1))) return i;
        return -1;
    }
}
