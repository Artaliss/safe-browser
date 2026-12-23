package com.safebrowser;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

// Chrome's bottom bar for a tab in a group: one favicon button per tab of that group.
final class GroupStrip {
    private final MainActivity act;

    GroupStrip(MainActivity act) {
        this.act = act;
    }

    View groupBar;
    LinearLayout groupStrip;

    // the tab whose favicon just arrived or whose page finished: only its button in the strip changes
    void refreshStripFor(WebView view) {
        Tab t = act.tabs.tabOf.get(view);
        int i = t == null ? -1 : stripTabs.indexOf(t);
        if (i >= 0 && i < groupStrip.getChildCount()) stripIcon((TextView) groupStrip.getChildAt(i), t);
    }

    private final List<Tab> stripTabs = new ArrayList<>(); // the tabs the strip has buttons for, in order
    private Tab stripCur; // the tab the strip last marked as current
    private int stripColor;

    // Chrome's bottom bar: one favicon per tab of the current tab's group. Its buttons are only made again
    // when the group's tabs change; otherwise only the mark on the current tab moves.
    void refreshStrip() {
        Group g = act.cur == null ? null : act.tabs.groupOf(act.cur);
        groupBar.setVisibility(g == null ? View.GONE : View.VISIBLE);
        if (g == null) {
            if (!stripTabs.isEmpty()) groupStrip.removeAllViews();
            stripTabs.clear();
            return;
        }
        float d = act.getResources().getDisplayMetrics().density;
        if (!stripTabs.equals(g.tabs)) {
            groupStrip.removeAllViews();
            stripTabs.clear();
            stripTabs.addAll(g.tabs);
            for (Tab tab : stripTabs) {
                TextView t = new TextView(act);
                t.setGravity(Gravity.CENTER);
                int pad = Math.round(10 * d);
                t.setPadding(pad, 0, pad, 0);
                stripIcon(t, tab);
                t.setOnClickListener(v -> act.tabs.select(tab));
                groupStrip.addView(t, new LinearLayout.LayoutParams(Math.round(48 * d), ViewGroup.LayoutParams.MATCH_PARENT));
            }
            stripCur = null;
        }
        if (stripCur == act.cur && stripColor == g.color) return;
        stripCur = act.cur;
        stripColor = g.color;
        // a group's colour as the user picked it can be too pale on the bar (yellow on white), so it is darkened or
        // lightened as far as WCAG AA asks: 4.5:1 for the sign on the button, 3:1 for the ring around the current tab
        int bg = barBackground();
        ((TextView) act.findViewById(R.id.groupbaropen)).setTextColor(Contrast.atLeast(g.color, bg, Contrast.TEXT));
        int ring = Contrast.atLeast(g.color, bg, Contrast.PARTS);
        for (int i = 0; i < stripTabs.size(); i++) {
            groupStrip.getChildAt(i).setBackground(stripTabs.get(i) != act.cur ? null
                    : new InsetDrawable(act.box(0, ring, 2, 18), 0, Math.round(6 * d), 0, Math.round(6 * d)));
        }
    }

    private int barBackground() {
        android.content.res.TypedArray a = act.obtainStyledAttributes(new int[]{android.R.attr.colorBackground});
        int c = a.getColor(0, act.dark ? 0xFF303030 : 0xFFFAFAFA);
        a.recycle();
        return c;
    }

    private void stripIcon(TextView t, Tab tab) {
        t.setContentDescription(act.tabs.titleOf(tab));
        Bitmap icon = Tabs.live(tab) ? tab.view.getFavicon() : tab.icon;
        if (icon != null && icon == t.getTag()) return;
        t.setTag(icon);
        if (icon != null) {
            float d = act.getResources().getDisplayMetrics().density;
            BitmapDrawable b = new BitmapDrawable(act.getResources(), icon);
            b.setBounds(0, 0, Math.round(20 * d), Math.round(20 * d));
            t.setText("");
            t.setCompoundDrawables(b, null, null, null);
        } else {
            String host = Uri.parse(act.tabs.urlOf(tab)).getHost();
            t.setCompoundDrawables(null, null, null, null);
            String name = host == null ? "" : host.replaceFirst("^www\\.", ""); // a host of just "www." leaves nothing
            t.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
        }
    }
}
