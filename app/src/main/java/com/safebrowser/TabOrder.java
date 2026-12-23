package com.safebrowser;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Where a tab that a link opened goes, like Chrome: right after the tab with the link and after the tabs that
// tab opened before, with the tabs those opened in turn. So a page that opens three links in a row gets them
// next to it in the order they were opened. Plain Java.
final class TabOrder {
    private TabOrder() {
    }

    // list is the switcher's entries or one group's tabs; anything in it that is not a Tab ends the run
    static int insertAt(List<?> list, Tab opener) {
        int i = list.indexOf(opener);
        if (i < 0) return list.size();
        Set<Long> family = new HashSet<>();
        family.add(opener.id);
        int at = i + 1;
        for (; at < list.size(); at++) {
            Object o = list.get(at);
            if (!(o instanceof Tab) || !family.contains(((Tab) o).openerId)) break;
            family.add(((Tab) o).id);
        }
        return at;
    }
}
