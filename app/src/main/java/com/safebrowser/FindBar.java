package com.safebrowser;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

// Find in page: the bar under the address bar, its count, and the WebView's own search. The page is searched
// as the user types, a moment after the last key; Enter goes to the next match.
final class FindBar {
    private final MainActivity act;

    FindBar(MainActivity act) {
        this.act = act;
    }

    private static final long TYPE_MS = 150; // typing faster than this searches once, for the whole word
    private EditText findText;
    private String searched = ""; // what the page was last searched for
    private final Runnable search = this::search;
    TextView findCount;
    View findBar;

    void setupFind() {
        findBar = act.findViewById(R.id.findbar);
        findText = act.findViewById(R.id.findtext);
        findCount = act.findViewById(R.id.findcount);
        findText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                act.ui.removeCallbacks(search);
                act.ui.postDelayed(search, TYPE_MS);
            }
        });
        findText.setOnEditorActionListener((v, id, ev) -> {
            act.ui.removeCallbacks(search);
            if (findText.getText().toString().equals(searched) && !searched.isEmpty()) act.web.findNext(true);
            else search();
            act.hideKeyboard(findText);
            return true;
        });
        act.findViewById(R.id.findprev).setOnClickListener(v -> act.web.findNext(false));
        act.findViewById(R.id.findnext).setOnClickListener(v -> act.web.findNext(true));
        act.findViewById(R.id.findclose).setOnClickListener(v -> closeFind());
    }

    private void search() {
        String q = findText.getText().toString();
        searched = q;
        if (act.web == null) return;
        if (q.isEmpty()) {
            act.web.clearMatches();
            findCount.setText("");
        } else act.web.findAllAsync(q);
    }

    void openFind() {
        findBar.setVisibility(View.VISIBLE);
        findText.requestFocus();
        ((InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(findText, 0);
    }

    void closeFind() {
        if (findBar.getVisibility() != View.VISIBLE) return;
        findBar.setVisibility(View.GONE);
        findText.setText("");
        act.ui.removeCallbacks(search); // the text just emptied asks for a search too
        searched = "";
        findCount.setText("");
        act.web.clearMatches();
        act.hideKeyboard(findText);
    }
}
