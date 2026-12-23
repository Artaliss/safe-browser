package com.safebrowser;

import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

// The list under the address bar while the user types: the typed text as an address or a search, then open
// tabs, bookmarks and history that match (Suggest ranks them). The candidates are gathered when the bar gets
// focus, so a key press reads no file and only filters what is already in memory.
final class AddressBar {
    private final MainActivity act;

    AddressBar(MainActivity act) {
        this.act = act;
    }

    private ListPopupWindow popup;
    private List<Suggest.Entry> index; // built at the first key press after the bar gets focus
    private final List<Suggest.Entry> rows = new ArrayList<>();
    private final Rows adapter = new Rows();

    void setup() {
        act.bar.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                update();
            }
        });
        act.bar.setOnFocusChangeListener((v, has) -> {
            index = null; // tabs, bookmarks and history may change before the next time
            if (!has) hideSuggestions();
        });
    }

    // the hint names the search engine the bar will use
    void updateHint() {
        act.bar.setHint(act.getString(R.string.bar_hint_engine, act.settings.searchName()));
    }

    boolean suggestionsShowing() {
        return popup != null && popup.isShowing();
    }

    void hideSuggestions() {
        if (popup != null) popup.dismiss();
    }

    private void update() {
        String text = act.bar.getText().toString();
        // select() and the page callbacks set the text while the bar has no focus; only typing counts
        if (!act.bar.hasFocus() || text.trim().isEmpty()) {
            hideSuggestions();
            return;
        }
        if (index == null) index = buildIndex();
        rows.clear();
        String search = act.settings.search();
        if (Urls.isSearch(text)) rows.add(new Suggest.Entry(Suggest.SEARCH, text.trim(), Urls.toUrl(text, search), null));
        else rows.add(new Suggest.Entry(Suggest.GO, text.trim(), Urls.toUrl(text, search), null));
        rows.addAll(Suggest.rank(index, text, System.currentTimeMillis(), Suggest.MAX));
        // something that looks like an address can still be meant as a search
        if (rows.get(0).kind == Suggest.GO) rows.add(new Suggest.Entry(Suggest.SEARCH, text.trim(), Urls.searchUrl(search, text.trim()), null));
        show();
    }

    private List<Suggest.Entry> buildIndex() {
        List<Suggest.Entry> tabs = new ArrayList<>(), marks = new ArrayList<>();
        for (Tab t : act.tabs.allTabs()) if (t != act.cur) tabs.add(new Suggest.Entry(Suggest.TAB, Tabs.pageTitle(t), act.tabs.urlOf(t), t));
        for (Bookmarks.Mark m : act.library.marks()) marks.add(new Suggest.Entry(Suggest.BOOKMARK, m.title, m.url, null));
        return Suggest.index(tabs, marks, act.library.history().all());
    }

    private void show() {
        if (popup == null) {
            popup = new ListPopupWindow(act);
            popup.setAnchorView(act.findViewById(R.id.topbar));
            // the keyboard stays up and keeps typing into the bar
            popup.setInputMethodMode(ListPopupWindow.INPUT_METHOD_NEEDED);
            popup.setModal(false);
            popup.setAdapter(adapter);
            popup.setOnItemClickListener((p, v, i, id) -> {
                if (i < rows.size()) pick(rows.get(i));
            });
        }
        adapter.notifyDataSetChanged();
        popup.show(); // again while showing, so its height follows the rows
    }

    // A tab is switched to; anything else loads in this tab as if typed, so the guard trusts its redirects.
    private void pick(Suggest.Entry e) {
        hideSuggestions();
        if (e.kind == Suggest.TAB && e.ref instanceof Tab && act.tabs.allTabs().contains((Tab) e.ref)) {
            act.hideKeyboard(act.bar);
            act.tabs.select((Tab) e.ref);
            return;
        }
        act.hideKeyboard(act.bar);
        act.bar.setText(e.url);
        act.guard.appLoad(act.web, e.url);
        act.web.requestFocus();
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int i) {
            return rows.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View reuse, ViewGroup parent) {
            LinearLayout row = reuse instanceof LinearLayout ? (LinearLayout) reuse : newRow();
            Suggest.Entry e = rows.get(i);
            TextView icon = (TextView) row.getChildAt(0);
            LinearLayout texts = (LinearLayout) row.getChildAt(1);
            TextView title = (TextView) texts.getChildAt(0), sub = (TextView) texts.getChildAt(1);
            String what, line;
            switch (e.kind) {
                case Suggest.SEARCH:
                    icon.setText("🔍");
                    what = act.getString(R.string.suggest_search, e.title);
                    line = act.settings.searchName();
                    break;
                case Suggest.GO:
                    icon.setText("🌐");
                    what = act.getString(R.string.suggest_go, e.title);
                    line = e.url;
                    break;
                case Suggest.TAB:
                    icon.setText("⇄");
                    what = e.title.isEmpty() ? Suggest.bare(e.url) : e.title;
                    line = act.getString(R.string.suggest_switch_tab, Suggest.bare(e.url));
                    break;
                default:
                    icon.setText(e.marked ? "★" : "🕘");
                    what = e.title.isEmpty() ? Suggest.bare(e.url) : e.title;
                    line = Suggest.bare(e.url);
            }
            title.setText(what);
            sub.setText(line);
            return row;
        }

        private LinearLayout newRow() {
            float d = act.getResources().getDisplayMetrics().density;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(Math.round(52 * d));
            row.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
            TextView icon = new TextView(act);
            icon.setTextSize(16);
            icon.setGravity(Gravity.CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(icon, new LinearLayout.LayoutParams(Math.round(32 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout texts = new LinearLayout(act);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(Math.round(10 * d), 0, 0, 0);
            TextView title = new TextView(act);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTextSize(15);
            TextView sub = new TextView(act);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setTextSize(12);
            sub.setAlpha(0.6f);
            texts.addView(title);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            return row;
        }
    }
}
