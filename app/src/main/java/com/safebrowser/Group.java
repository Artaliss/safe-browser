package com.safebrowser;

import java.util.ArrayList;
import java.util.List;

// A tab group: a name, a colour and its tabs, in order.
final class Group {
    // Chrome tab-group colours: grey, blue, red, yellow, green, pink, purple, cyan, orange
    static final int[] COLORS = {0xFF5F6368, 0xFF1A73E8, 0xFFD93025, 0xFFF9AB00, 0xFF1E8E3E,
            0xFFD01884, 0xFF9334E6, 0xFF007B83, 0xFFFA903E};

    long id = Tab.newId(); // kept in the saved tab list, so a group closed and reopened is the same group
    String name = "";
    int color;
    final List<Tab> tabs = new ArrayList<>();

    Group(int color) {
        this.color = color;
    }
}
