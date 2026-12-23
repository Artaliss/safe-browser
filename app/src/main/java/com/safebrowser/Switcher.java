package com.safebrowser;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.HapticFeedbackConstants;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.safebrowser.Urls.HOME;
import static com.safebrowser.Urls.cap;

// The tab switcher: the grid of tab and group cards with their snapshots, the sheet of one group's tabs, picking
// several tabs to group, and the drag gestures that reorder, group and close. updateTabUi brings every tab view in
// line with the model.
final class Switcher {
    private final MainActivity act;

    Switcher(MainActivity act) {
        this.act = act;
    }

    private static final int BLUE = 0xFF1A73E8;
    private Button tabCount;
    View panel; // the switcher
    View groupSelected, groupOverlay, removeZone, groupDot;
    private TextView switcherTitle;
    private EditText groupName;
    private RecyclerView tabGrid, groupGrid;
    Group openGroup; // group whose sheet is showing
    boolean selecting;
    final List<Object> selected = new ArrayList<>();
    ThumbCache thumbs; // switcher snapshots (see snapshot)
    private EditText tabSearch;
    private Button searchButton;
    private TextView searchNone;
    private String[] words = TabFilter.NONE; // what the search field asks for; none shows every card

    private void confirmCloseAll() {
        new AlertDialog.Builder(act)
                .setTitle(act.getString(R.string.close_all_ask, String.valueOf(act.tabs.allTabs().size())))
                .setMessage(R.string.close_all_note)
                .setPositiveButton(R.string.close_all_confirm, (d, w) -> act.tabs.closeAllTabs())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void groupSelected() {
        List<Tab> picked = new ArrayList<>();
        int at = act.tabs.entries.size();
        for (Object e : new ArrayList<>(act.tabs.entries)) {
            if (!selected.contains(e)) continue;
            at = Math.min(at, act.tabs.entries.indexOf(e));
            picked.addAll(Tabs.tabsOf(e));
        }
        if (picked.size() < 2) {
            act.toast(R.string.group_pick_two);
            return;
        }
        act.tabs.entries.removeAll(selected);
        Group g = new Group(act.tabs.nextColor());
        g.tabs.addAll(picked);
        act.tabs.entries.add(Math.min(at, act.tabs.entries.size()), g);
        setSelecting(false);
        act.toast(act.getString(R.string.group_made, String.valueOf(picked.size())));
    }

    // t is the tab the menu was opened for; a popup that lands meanwhile becomes cur instead
    void chooseGroupFor(Tab t) {
        List<Group> groups = new ArrayList<>();
        for (Object e : act.tabs.entries) if (e instanceof Group) groups.add((Group) e);
        CharSequence[] names = new CharSequence[groups.size() + 1];
        names[0] = act.getString(R.string.group_new);
        for (int i = 0; i < groups.size(); i++) names[i + 1] = dotted(act.tabs.groupTitle(groups.get(i)), groups.get(i).color);
        new AlertDialog.Builder(act)
                .setTitle(R.string.add_to_group)
                .setItems(names, (d, i) -> {
                    if (!act.tabs.entries.contains(t)) return; // closed, or put in a group, since the dialog opened
                    if (i == 0) act.tabs.ensureGroup(t);
                    else if (act.tabs.entries.contains(groups.get(i - 1))) {
                        act.tabs.entries.remove(t);
                        groups.get(i - 1).tabs.add(t);
                        updateTabUi();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void chooseColor(Group g) {
        CharSequence[] names = new CharSequence[Group.COLORS.length];
        String[] colorNames = act.getResources().getStringArray(R.array.group_colors); // in the order of Group.COLORS
        for (int i = 0; i < names.length; i++) names[i] = dotted(colorNames[i], Group.COLORS[i]);
        new AlertDialog.Builder(act)
                .setTitle(R.string.group_color)
                .setItems(names, (d, i) -> {
                    g.color = Group.COLORS[i];
                    updateTabUi();
                })
                .show();
    }

    private static CharSequence dotted(String label, int color) {
        SpannableString s = new SpannableString("●  " + label);
        s.setSpan(new ForegroundColorSpan(color), 0, 1, 0);
        return s;
    }

    void setupTabViews() {
        tabCount = act.findViewById(R.id.tabs);
        tabCount.setOnClickListener(v -> showTabs());
        int ink = tabCount.getCurrentTextColor();
        tabCount.setBackground(new InsetDrawable(act.box(0, ink, 2, 5), Math.round(12 * act.getResources().getDisplayMetrics().density)));
        panel = act.findViewById(R.id.switcher);
        switcherTitle = act.findViewById(R.id.switchertitle);
        groupSelected = act.findViewById(R.id.groupselected);
        groupOverlay = act.findViewById(R.id.groupoverlay);
        act.strip.groupBar = act.findViewById(R.id.groupbar);
        act.strip.groupStrip = act.findViewById(R.id.groupstrip);
        removeZone = act.findViewById(R.id.removezone);
        groupDot = act.findViewById(R.id.groupdot);
        groupName = act.findViewById(R.id.groupname);
        tabGrid = act.findViewById(R.id.tabgrid);
        groupGrid = act.findViewById(R.id.groupgrid);

        tabGrid.setLayoutManager(new GridLayoutManager(act, 2));
        tabGrid.setAdapter(new CardAdapter(act.tabs.entries, false));
        new ItemTouchHelper(new DragHelper(false)).attachToRecyclerView(tabGrid);
        groupGrid.setLayoutManager(new GridLayoutManager(act, 2));
        new ItemTouchHelper(new DragHelper(true)).attachToRecyclerView(groupGrid);

        act.findViewById(R.id.newtab).setOnClickListener(v -> {
            act.tabs.newTab(HOME);
            hideSwitcher();
        });
        groupSelected.setOnClickListener(v -> groupSelected());
        act.findViewById(R.id.switchermenu).setOnClickListener(v -> {
            PopupMenu p = new PopupMenu(act, v);
            if (selecting) Menus.add(p.getMenu(), act.getString(R.string.select_cancel), () -> setSelecting(false));
            else Menus.add(p.getMenu(), act.getString(R.string.select_title), () -> {
                setSelecting(true);
                act.snack.show(act.getString(R.string.select_hint));
            });
            Menus.add(p.getMenu(), act.getString(R.string.closed_title), act.closed::showList);
            Menus.add(p.getMenu(), act.getString(R.string.close_all), this::confirmCloseAll);
            p.show();
        });
        setupSearch();

        groupOverlay.setOnClickListener(v -> closeGroupSheet());
        act.findViewById(R.id.groupsheet).setBackground(act.box(act.dark ? 0xFF202124 : 0xFFFFFFFF, 0, 0, 16));
        groupDot.setOnClickListener(v -> chooseColor(openGroup));
        groupName.setOnEditorActionListener((v, id, ev) -> {
            openGroup.name = groupName.getText().toString().trim();
            act.hideKeyboard(groupName);
            updateTabUi();
            return true;
        });
        act.findViewById(R.id.groupnew).setOnClickListener(v -> {
            Group g = openGroup;
            closeGroupSheet();
            hideSwitcher();
            act.tabs.newTab(HOME, g, true);
        });
        act.findViewById(R.id.groupmenu).setOnClickListener(v -> {
            Group g = openGroup;
            PopupMenu p = new PopupMenu(act, v);
            Menus.add(p.getMenu(), act.getString(R.string.group_rename), () -> {
                groupName.requestFocus();
                ((InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(groupName, 0);
            });
            Menus.add(p.getMenu(), act.getString(R.string.group_recolor), () -> chooseColor(g));
            Menus.add(p.getMenu(), act.getString(R.string.group_ungroup), () -> act.tabs.ungroup(g));
            Menus.add(p.getMenu(), act.getString(R.string.group_close), () -> {
                closeGroupSheet();
                if (act.tabs.entries.contains(g)) act.tabs.closeEntry(g); // an ungrouped group still lists its old tabs
            });
            p.show();
        });

        act.findViewById(R.id.groupbaropen).setOnClickListener(v -> {
            showTabs();
            openGroupSheet(act.tabs.groupOf(act.cur));
        });
        act.findViewById(R.id.groupbarnew).setOnClickListener(v -> act.tabs.newTab(HOME, act.tabs.groupOf(act.cur), true));
    }

    // The search field in the switcher's top row, in place of the title while it is open. Each letter typed
    // narrows the grid; cards that drop out are never bound, so their snapshots aren't read.
    private void setupSearch() {
        tabSearch = act.findViewById(R.id.tabsearch);
        searchButton = act.findViewById(R.id.tabsearchbutton);
        searchNone = act.findViewById(R.id.tabsearchnone);
        searchButton.setOnClickListener(v -> {
            if (tabSearch.getVisibility() == View.VISIBLE) stopSearch();
            else {
                tabSearch.setVisibility(View.VISIBLE);
                switcherTitle.setVisibility(View.GONE);
                searchButton.setText("✕");
                searchButton.setContentDescription(act.getString(R.string.tab_search_close));
                tabSearch.requestFocus();
                ((InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(tabSearch, 0);
            }
        });
        tabSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence c, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence c, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                String[] now = TabFilter.words(e.toString());
                if (Arrays.equals(now, words)) return;
                words = now;
                refreshCards();
                tabGrid.scrollToPosition(0);
            }
        });
        tabSearch.setOnEditorActionListener((v, id, ev) -> {
            if (id != EditorInfo.IME_ACTION_SEARCH) return false;
            act.hideKeyboard(tabSearch);
            return true;
        });
    }

    private boolean searching() {
        return words.length > 0;
    }

    private void stopSearch() {
        if (tabSearch.getVisibility() != View.VISIBLE) return;
        tabSearch.setText(""); // refreshes the grid through the watcher
        act.hideKeyboard(tabSearch);
        tabSearch.setVisibility(View.GONE);
        switcherTitle.setVisibility(View.VISIBLE);
        searchButton.setText(R.string.tab_search_icon);
        searchButton.setContentDescription(act.getString(R.string.tab_search));
        searchNone.setVisibility(View.GONE);
    }

    // What the grid shows while searching: groups whose name matches, and each other tab whose title or address
    // matches, taken out of its group so it is one tap away.
    private List<Object> found() {
        List<Object> out = new ArrayList<>();
        for (Object e : act.tabs.entries) {
            if (e instanceof Group && TabFilter.matches(words, ((Group) e).name, "")) {
                out.add(e);
                continue;
            }
            for (Tab t : Tabs.tabsOf(e)) if (TabFilter.matches(words, Tabs.pageTitle(t), act.tabs.urlOf(t))) out.add(t);
        }
        return out;
    }

    // Chrome-style grid of tab and group cards
    private void showTabs() {
        if (act.cur != null) snapshot(act.cur); // before the switcher covers the page
        act.hideKeyboard(act.bar);
        panel.setVisibility(View.VISIBLE);
        ((CardAdapter) tabGrid.getAdapter()).reset(); // it wasn't kept up to date while hidden
        updateTabUi();
        Group g = act.tabs.groupOf(act.cur);
        tabGrid.scrollToPosition(Math.max(0, act.tabs.entries.indexOf(g != null ? g : act.cur)));
    }

    void hideSwitcher() {
        dropGroupSheet();
        stopSearch();
        selecting = false;
        selected.clear();
        panel.setVisibility(View.GONE);
        updateTabUi();
    }

    void setSelecting(boolean on) {
        if (on) stopSearch(); // picking works on whole cards, and a search splits groups up
        selecting = on;
        selected.clear();
        updateTabUi();
    }

    private void openGroupSheet(Group g) {
        if (g == null) return;
        openGroup = g;
        groupName.setText(g.name);
        groupGrid.setAdapter(new CardAdapter(g.tabs, true));
        groupOverlay.setVisibility(View.VISIBLE);
        updateTabUi();
    }

    void closeGroupSheet() {
        dropGroupSheet();
        updateTabUi();
    }

    private void dropGroupSheet() {
        if (openGroup != null) openGroup.name = groupName.getText().toString().trim();
        act.hideKeyboard(groupName);
        openGroup = null;
        groupOverlay.setVisibility(View.GONE);
    }

    // Brings every tab view (counter, switcher, group sheet, bottom strip) in line with the model. The grids
    // only change the cards that differ, and not at all while hidden (showTabs catches up).
    void updateTabUi() {
        int total = act.tabs.allTabs().size();
        tabCount.setText(String.valueOf(total));
        tabCount.setContentDescription(act.getString(R.string.a11y_tab_count, String.valueOf(total)));
        selected.retainAll(act.tabs.entries);
        switcherTitle.setText(selecting ? act.getString(R.string.selected_count, String.valueOf(selected.size())) : act.getString(R.string.tab_count_title, String.valueOf(total)));
        groupSelected.setVisibility(selecting ? View.VISIBLE : View.GONE);
        searchButton.setVisibility(selecting ? View.GONE : View.VISIBLE);
        if (openGroup != null && !act.tabs.entries.contains(openGroup)) dropGroupSheet();
        if (openGroup != null) {
            groupName.setHint(act.getString(R.string.group_tab_count, String.valueOf(openGroup.tabs.size())));
            // a 16dp dot in the middle of a 48dp touch target
            int inset = Math.round(16 * act.getResources().getDisplayMetrics().density);
            groupDot.setBackground(new InsetDrawable(circle(openGroup.color), inset));
        }
        refreshCards();
        act.strip.refreshStrip();
        if (act.cur != act.bars.barsTab) act.bars.showBarsFor(act.cur);
        act.tabs.saveSoon(); // every change to the tabs comes through here
    }

    // updates the cards on screen whose tab or group changed, e.g. once a snapshot is ready
    void refreshCards() {
        if (panel.getVisibility() == View.VISIBLE && tabGrid.getAdapter() != null) {
            CardAdapter a = (CardAdapter) tabGrid.getAdapter();
            a.refresh();
            searchNone.setVisibility(searching() && a.shown.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (openGroup != null && groupGrid.getAdapter() != null) ((CardAdapter) groupGrid.getAdapter()).refresh();
    }

    private static final int THUMB_W = 270; // snapshot width in pixels; the height follows the card's shape

    // Copies the top of the tab's page, at the shape of a switcher card and small, from the frame already on
    // screen. PixelCopy reads what the GPU drew, where drawing the WebView again in software blocked the main
    // thread and left video black. So only a page actually on screen can be copied; a tab that hasn't loaded
    // keeps whatever snapshot it had.
    void snapshot(Tab t) {
        WebView w = t.view;
        if (act.life.inBackground || w == null || t.blank || t.held || w.getWidth() == 0 || w.getHeight() == 0 || !w.isAttachedToWindow()) return;
        if (panel.getVisibility() == View.VISIBLE || act.full.customView != null || act.images.cropLayer != null) return; // they cover the page
        int[] at = new int[2];
        w.getLocationInWindow(at);
        Rect src = new Rect(at[0], at[1], at[0] + w.getWidth(), at[1] + w.getHeight());
        View root = act.getWindow().getDecorView();
        if (!src.intersect(0, 0, root.getWidth(), root.getHeight())) return;
        float d = act.getResources().getDisplayMetrics().density;
        // the card's picture: half the grid less its padding (6dp), the card's margins (6dp) and padding (3dp), 200dp high
        float cardW = (act.getResources().getDisplayMetrics().widthPixels - 12 * d) / 2 - 18 * d;
        int h = Math.round(THUMB_W * Math.max(0.5f, Math.min(2f, 200 * d / Math.max(1, cardW))));
        if ((long) src.width() * h > (long) src.height() * THUMB_W) src.right = src.left + src.height() * THUMB_W / h;
        else src.bottom = src.top + src.width() * h / THUMB_W;
        Bitmap shot = Bitmap.createBitmap(THUMB_W, h, Bitmap.Config.ARGB_8888);
        long id = t.id;
        try {
            PixelCopy.request(act.getWindow(), src, shot, r -> {
                if (r != PixelCopy.SUCCESS || !act.tabs.allTabs().contains(t)) return;
                thumbs.put(id, shot);
                refreshCards();
            }, act.ui);
        } catch (IllegalArgumentException e) {
            // the window has no surface to copy from right now (Android 10 to 13 throw instead of reporting it)
        }
    }

    // For onTrimMemory: snapshots still only in memory go to disk, and memory keeps none of them.
    void trimThumbnails() {
        thumbs.trim();
    }

    // null while the tab has no snapshot in memory; one on disk is read in the background and its card updates then
    private Bitmap thumbOf(Tab t) {
        Bitmap b = thumbs.get(t.id);
        if (b == null) thumbs.load(t.id, this::refreshCards);
        return b;
    }

    // what a card without a snapshot shows, like a tab restored at startup that nobody has looked at yet
    private String siteName(Tab t) {
        String url = act.tabs.urlOf(t), host = Uri.parse(url).getHost();
        return host == null ? cap(url, 60) : host.replaceFirst("^www\\.", "");
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    private void cardClicked(Object entry, boolean inSheet) {
        if (selecting && !inSheet) {
            if (!selected.remove(entry)) selected.add(entry);
            updateTabUi();
        } else if (entry instanceof Group) openGroupSheet((Group) entry);
        else {
            act.tabs.select((Tab) entry);
            hideSwitcher();
        }
    }

    // What a card shows, as text: when it changes, the card is bound again.
    private String cardKey(Object entry, boolean inSheet) {
        StringBuilder k = new StringBuilder();
        boolean picking = selecting && !inSheet;
        List<Tab> ts = Tabs.tabsOf(entry);
        k.append(picking).append(picking && selected.contains(entry)).append(ts.contains(act.cur));
        if (entry instanceof Group) k.append(((Group) entry).color).append('|').append(act.tabs.groupTitle((Group) entry)).append('|').append(ts.size());
        else k.append(dotOf((Tab) entry, inSheet)).append('|').append(act.tabs.titleOf((Tab) entry));
        for (int i = 0; i < Math.min(4, ts.size()); i++) k.append('|').append(thumbs.version(ts.get(i).id)).append(siteName(ts.get(i)));
        return k.toString();
    }

    // A search shows tabs out of their groups; each keeps its group's colour as a dot. 0 for no dot.
    private int dotOf(Tab t, boolean inSheet) {
        if (inSheet || !searching()) return 0;
        Group g = act.tabs.groupOf(t);
        return g == null ? 0 : g.color;
    }

    // One card. Its views and drawables are found and made once, when RecyclerView creates the holder.
    private class CardHolder extends RecyclerView.ViewHolder {
        final TextView title, close, more;
        final View dot, mosaic;
        final ImageView thumb;
        final ImageView[] tiles = new ImageView[4];
        final ThumbCache.SiteTile thumbName;
        final ThumbCache.SiteTile[] tileNames = new ThumbCache.SiteTile[4];
        final GradientDrawable[] tileBacks = new GradientDrawable[4];
        final GradientDrawable dotBack = circle(0), plain, ring;

        CardHolder(View v, boolean inSheet) {
            super(v);
            title = v.findViewById(R.id.cardtitle);
            close = v.findViewById(R.id.cardclose);
            more = v.findViewById(R.id.cardmore);
            dot = v.findViewById(R.id.carddot);
            mosaic = v.findViewById(R.id.cardmosaic);
            thumb = v.findViewById(R.id.cardthumb);
            int tile = act.dark ? 0xFF3C4043 : 0xFFF1F3F4, ink = act.dark ? 0xFFE8EAED : 0xFF5F6368;
            thumbName = new ThumbCache.SiteTile(tile, ink);
            int[] ids = {R.id.m0, R.id.m1, R.id.m2, R.id.m3};
            for (int i = 0; i < 4; i++) {
                tiles[i] = v.findViewById(ids[i]);
                tileNames[i] = new ThumbCache.SiteTile(tile, ink);
                tileBacks[i] = act.box(tile, 0, 0, 8);
            }
            dot.setBackground(dotBack);
            plain = act.box(act.dark ? 0xFF303134 : 0xFFFFFFFF, act.dark ? 0xFF5F6368 : 0xFFDADCE0, 1, 12);
            // a lighter blue on dark cards, where BLUE falls under the 3:1 a control's outline needs
            ring = act.box(act.dark ? 0xFF303134 : 0xFFFFFFFF, act.dark ? 0xFF8AB4F8 : BLUE, 3, 12);
            v.setOnClickListener(x -> {
                Object e = entry();
                if (e != null) cardClicked(e, inSheet);
            });
            close.setOnClickListener(x -> {
                Object e = entry();
                if (e == null) return;
                if (selecting && !inSheet) cardClicked(e, inSheet);
                else act.tabs.closeEntry(e);
            });
        }

        Object entry() {
            int pos = getBindingAdapterPosition();
            RecyclerView.Adapter<?> a = getBindingAdapter(); // null while the card animates out
            if (pos < 0 || !(a instanceof CardAdapter)) return null;
            List<Object> shown = ((CardAdapter) a).shown;
            return pos < shown.size() ? shown.get(pos) : null;
        }

        void bind(Object entry, boolean inSheet) {
            boolean isGroup = entry instanceof Group;
            List<Tab> ts = Tabs.tabsOf(entry);
            boolean picking = selecting && !inSheet;
            boolean picked = selected.contains(entry);
            int tabDot = isGroup ? 0 : dotOf((Tab) entry, inSheet);
            dot.setVisibility(isGroup || tabDot != 0 ? View.VISIBLE : View.GONE);
            if (tabDot != 0) dotBack.setColor(tabDot);
            thumb.setVisibility(isGroup ? View.GONE : View.VISIBLE);
            mosaic.setVisibility(isGroup ? View.VISIBLE : View.GONE);
            if (isGroup) {
                Group g = (Group) entry;
                title.setText(act.tabs.groupTitle(g));
                dotBack.setColor(g.color);
                for (int i = 0; i < 4; i++) {
                    boolean has = i < ts.size() && !(i == 3 && ts.size() > 4);
                    if (has) showThumb(tiles[i], tileNames[i], ts.get(i));
                    else tiles[i].setImageDrawable(null);
                    tiles[i].setBackground(i < ts.size() ? tileBacks[i] : null);
                }
                // like Chrome: past four tabs the last tile shows how many more there are
                more.setVisibility(ts.size() > 4 ? View.VISIBLE : View.GONE);
                more.setText("+" + (ts.size() - 3));
            } else {
                Tab t = (Tab) entry;
                title.setText(act.tabs.titleOf(t));
                showThumb(thumb, thumbName, t);
                thumb.setContentDescription(act.tabs.titleOf(t));
            }
            close.setText(picking ? (picked ? "☑" : "☐") : "✕");
            String name = title.getText().toString();
            close.setContentDescription(picking ? act.getString(picked ? R.string.a11y_picked : R.string.a11y_pick, name)
                    : act.getString(isGroup ? R.string.a11y_close_group : R.string.a11y_close_tab, name));
            itemView.setBackground((picking ? picked : ts.contains(act.cur)) ? ring : plain);
            itemView.setForeground(null);
        }

        private void showThumb(ImageView v, ThumbCache.SiteTile name, Tab t) {
            Bitmap b = thumbOf(t);
            if (b != null) v.setImageBitmap(b);
            else {
                name.setName(siteName(t));
                v.setImageDrawable(name);
            }
        }
    }

    // Shows a copy of its list (entries or a group's tabs) and catches up with refresh(), which tells
    // RecyclerView only which cards were added, removed, moved or changed.
    private class CardAdapter extends RecyclerView.Adapter<CardHolder> {
        final List<?> items; // the model's list
        final List<Object> shown = new ArrayList<>(); // what the grid shows
        final List<String> keys = new ArrayList<>(); // cardKey of each shown card
        final boolean inSheet;

        CardAdapter(List<?> items, boolean inSheet) {
            this.items = items;
            this.inSheet = inSheet;
            setHasStableIds(true);
            take();
        }

        private void take() {
            shown.clear();
            keys.clear();
            if (!inSheet && searching()) shown.addAll(found());
            else shown.addAll(items);
            for (Object e : shown) keys.add(cardKey(e, inSheet));
        }

        @SuppressWarnings("NotifyDataSetChanged")
        void reset() {
            take();
            notifyDataSetChanged();
        }

        void refresh() {
            List<Object> was = new ArrayList<>(shown);
            List<String> wasKeys = new ArrayList<>(keys);
            take();
            DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override
                public int getOldListSize() {
                    return was.size();
                }

                @Override
                public int getNewListSize() {
                    return shown.size();
                }

                @Override
                public boolean areItemsTheSame(int o, int n) {
                    return was.get(o) == shown.get(n);
                }

                @Override
                public boolean areContentsTheSame(int o, int n) {
                    return wasKeys.get(o).equals(keys.get(n));
                }
            }).dispatchUpdatesTo(this);
        }

        // a drag already moved the card in the model's list
        void moved(int from, int to) {
            if (from < to) for (int i = from; i < to; i++) {
                Collections.swap(shown, i, i + 1);
                Collections.swap(keys, i, i + 1);
            }
            else for (int i = from; i > to; i--) {
                Collections.swap(shown, i, i - 1);
                Collections.swap(keys, i, i - 1);
            }
            notifyItemMoved(from, to);
        }

        @Override
        public long getItemId(int pos) {
            Object e = shown.get(pos);
            return e instanceof Group ? ((Group) e).id : ((Tab) e).id;
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }

        @Override
        public CardHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new CardHolder(act.getLayoutInflater().inflate(R.layout.tab_card, parent, false), inSheet);
        }

        @Override
        public void onBindViewHolder(CardHolder h, int pos) {
            h.bind(shown.get(pos), inSheet);
        }
    }

    /**
     * Chrome's tab-grid gestures. Long-press then drag reorders; holding a card over the middle of another
     * card highlights it and dropping there groups the two. Swiping sideways closes. Inside a group sheet,
     * dropping on the bottom zone takes the tab out of the group.
     */
    private class DragHelper extends ItemTouchHelper.Callback {
        final boolean inSheet;
        View hoverView;
        boolean overZone;

        DragHelper(boolean inSheet) {
            this.inSheet = inSheet;
        }

        @Override
        public int getMovementFlags(RecyclerView rv, RecyclerView.ViewHolder vh) {
            if (selecting && !inSheet) return 0;
            // a group card doesn't swipe away: one stray swipe would close every tab in it
            int pos = vh.getBindingAdapterPosition();
            List<Object> shown = ((CardAdapter) rv.getAdapter()).shown;
            boolean group = pos >= 0 && pos < shown.size() && shown.get(pos) instanceof Group;
            // search results aren't the list's order, so they don't drag
            int drag = !inSheet && searching() ? 0 : ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT;
            return makeMovementFlags(drag, group ? 0 : ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
        }

        @Override
        public float getMoveThreshold(RecyclerView.ViewHolder vh) {
            return 0.1f; // chooseDropTarget decides between move and merge
        }

        private boolean inMiddle(View t, float x, float y) {
            float w = t.getWidth() * 0.15f, h = t.getHeight() * 0.15f;
            return x > t.getLeft() + w && x < t.getRight() - w && y > t.getTop() + h && y < t.getBottom() - h;
        }

        View edgeOf;
        long edgeSince;
        static final long EDGE_REST_MS = 400;

        @Override
        public RecyclerView.ViewHolder chooseDropTarget(RecyclerView.ViewHolder dragged, List<RecyclerView.ViewHolder> targets, int curX, int curY) {
            float cx = curX + dragged.itemView.getWidth() / 2f, cy = curY + dragged.itemView.getHeight() / 2f;
            for (RecyclerView.ViewHolder t : targets) {
                View v = t.itemView;
                boolean inside = cx >= v.getLeft() && cx <= v.getRight() && cy >= v.getTop() && cy <= v.getBottom();
                if (!inside) continue;
                if (inSheet) return t;
                // over the middle = "group with it"; never reorder there
                if (inMiddle(v, cx, cy)) break;
                // a card's edge only reorders after resting on it, otherwise passing over the edge on the way
                // to the middle would swap the target away from under the finger
                long now = android.os.SystemClock.uptimeMillis();
                if (edgeOf != v) {
                    edgeOf = v;
                    edgeSince = now;
                    return null;
                }
                if (now - edgeSince < EDGE_REST_MS) return null;
                edgeOf = null;
                return t;
            }
            edgeOf = null;
            return null;
        }

        @Override
        public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder vh, RecyclerView.ViewHolder target) {
            int from = vh.getBindingAdapterPosition(), to = target.getBindingAdapterPosition();
            if (from < 0 || to < 0) return false;
            CardAdapter a = (CardAdapter) rv.getAdapter();
            if (from >= a.shown.size() || to >= a.shown.size()) return false;
            List<?> items = a.items;
            if (from < to) for (int i = from; i < to; i++) Collections.swap(items, i, i + 1);
            else for (int i = from; i > to; i--) Collections.swap(items, i, i - 1);
            a.moved(from, to);
            return true;
        }

        @Override
        public void onSwiped(RecyclerView.ViewHolder vh, int dir) {
            int pos = vh.getBindingAdapterPosition();
            List<Object> shown = ((CardAdapter) (inSheet ? groupGrid : tabGrid).getAdapter()).shown;
            if (pos >= 0 && pos < shown.size()) act.tabs.closeEntry(shown.get(pos));
        }

        @Override
        public void onSelectedChanged(RecyclerView.ViewHolder vh, int state) {
            super.onSelectedChanged(vh, state);
            if (state == ItemTouchHelper.ACTION_STATE_DRAG && inSheet) removeZone.setVisibility(View.VISIBLE);
        }

        @Override
        public void onChildDraw(Canvas c, RecyclerView rv, RecyclerView.ViewHolder vh, float dX, float dY, int state, boolean active) {
            super.onChildDraw(c, rv, vh, dX, dY, state, active);
            if (state != ItemTouchHelper.ACTION_STATE_DRAG || !active) return;
            View d = vh.itemView;
            float cx = d.getLeft() + dX + d.getWidth() / 2f, cy = d.getTop() + dY + d.getHeight() / 2f;
            if (inSheet) {
                overZone = cy > rv.getHeight() - removeZone.getHeight();
                removeZone.setAlpha(overZone ? 1f : 0.7f);
                return;
            }
            View hit = null;
            for (int i = 0; i < rv.getChildCount(); i++) {
                View t = rv.getChildAt(i);
                if (t != d && inMiddle(t, cx, cy)) hit = t;
            }
            if (hit == hoverView) return;
            if (hoverView != null) {
                hoverView.setForeground(null);
                hoverView.animate().scaleX(1f).scaleY(1f).setDuration(120);
            }
            hoverView = hit;
            d.setAlpha(hit != null ? 0.75f : 1f);
            if (hit != null) {
                hit.setForeground(act.box(0x332196F3, BLUE, 4, 12));
                hit.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120);
                hit.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }

        @Override
        public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
            super.clearView(rv, vh);
            int from = vh.getBindingAdapterPosition();
            View hover = hoverView;
            hoverView = null;
            if (hover != null) {
                hover.setForeground(null);
                hover.setScaleX(1f);
                hover.setScaleY(1f);
            }
            vh.itemView.setAlpha(1f);
            edgeOf = null;
            removeZone.setVisibility(View.GONE);
            List<Object> shown = ((CardAdapter) rv.getAdapter()).shown;
            if (from < 0 || from >= shown.size()) return;
            if (inSheet) {
                if (overZone && openGroup != null && openGroup.tabs.contains(shown.get(from))) act.tabs.removeFromGroup(openGroup, (Tab) shown.get(from));
                overZone = false;
                return;
            }
            int to = hover == null ? -1 : rv.getChildAdapterPosition(hover);
            if (to >= 0 && to != from && to < shown.size()) {
                Tab first = Tabs.tabsOf(shown.get(from)).get(0);
                act.tabs.mergeEntries(shown.get(from), shown.get(to));
                Group g = act.tabs.groupOf(first);
                act.snack.show(act.getString(R.string.group_dropped), act.getString(R.string.group_name_action), () -> {
                    if (g == null || !act.tabs.entries.contains(g) || panel.getVisibility() != View.VISIBLE) return;
                    openGroupSheet(g);
                    groupName.requestFocus();
                    ((InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(groupName, 0);
                });
            } else act.tabs.saveSoon(); // the drag may have moved the card
        }
    }
}
