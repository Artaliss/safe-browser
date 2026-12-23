package com.safebrowser;

import android.content.Context;

import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

// Find in page: the bar under the address bar, its count, and the WebView's own search.
final class FindBar {
    private final MainActivity act;

    FindBar(MainActivity act) {
        this.act = act;
    }

    private EditText findText;
    TextView findCount;
    View findBar;

    void setupFind() {
        findBar = act.findViewById(R.id.findbar);
        findText = act.findViewById(R.id.findtext);
        findCount = act.findViewById(R.id.findcount);
        findText.setOnEditorActionListener((v, id, ev) -> {
            act.web.findAllAsync(findText.getText().toString());
            act.hideKeyboard(findText);
            return true;
        });
        act.findViewById(R.id.findprev).setOnClickListener(v -> act.web.findNext(false));
        act.findViewById(R.id.findnext).setOnClickListener(v -> act.web.findNext(true));
        act.findViewById(R.id.findclose).setOnClickListener(v -> closeFind());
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
        findCount.setText("");
        act.web.clearMatches();
        act.hideKeyboard(findText);
    }
}
