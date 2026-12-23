package com.safebrowser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Element-hiding rules from the lists: CSS selectors to hide on every site, and selectors to hide on certain sites
 * only. {@link #css} gives the style sheet for one page. Every selector has passed {@link FilterParser#safeSelector}.
 * Immutable once built.
 */
final class CosmeticRules {
    final String[] generic; // hidden on every site
    final Map<String, String[]> byDomain; // site -> selectors hidden there and on its subdomains
    // site -> selectors that stay visible there (from "#@#" and "~site"); the key "" means on every site
    final Map<String, String[]> disabled;

    static final CosmeticRules EMPTY = new CosmeticRules(new String[0], Collections.emptyMap(), Collections.emptyMap());

    CosmeticRules(String[] generic, Map<String, String[]> byDomain, Map<String, String[]> disabled) {
        this.generic = generic;
        this.byDomain = byDomain;
        this.disabled = disabled;
    }

    int size() {
        int n = generic.length;
        for (String[] s : byDomain.values()) n += s.length;
        return n;
    }

    /**
     * The selectors to hide on a page from {@code host}. Site rules count for subdomains too, so rules for
     * example.com also apply on m.example.com. {@code withGeneric} adds the rules meant for every site.
     */
    List<String> selectors(String host, boolean withGeneric) {
        String h = PublicSuffix.normalize(host);
        List<String> sites = new ArrayList<>();
        for (int i = 0; h != null && i < h.length(); ) { // m.example.com, example.com, com
            sites.add(h.substring(i));
            int dot = h.indexOf('.', i);
            if (dot < 0) break;
            i = dot + 1;
        }
        Set<String> out = new LinkedHashSet<>();
        if (withGeneric) Collections.addAll(out, generic);
        for (String site : sites) {
            String[] s = byDomain.get(site);
            if (s != null) Collections.addAll(out, s);
        }
        if (out.isEmpty()) return new ArrayList<>();
        removeAll(out, disabled.get(""));
        for (String site : sites) removeAll(out, disabled.get(site));
        return new ArrayList<>(out);
    }

    /** A style sheet that hides the page's elements, one rule per selector so one bad selector can't void the rest. */
    String css(String host, boolean withGeneric) {
        StringBuilder sb = new StringBuilder();
        for (String s : selectors(host, withGeneric)) sb.append(s).append("{display:none!important}\n");
        return sb.toString();
    }

    private static void removeAll(Set<String> from, String[] items) {
        if (items != null) for (String s : items) from.remove(s);
    }

    static CosmeticRules merge(Collection<CosmeticRules> parts) {
        Builder b = new Builder();
        for (CosmeticRules p : parts) {
            Collections.addAll(b.generic, p.generic);
            for (Map.Entry<String, String[]> e : p.byDomain.entrySet()) Collections.addAll(b.set(b.byDomain, e.getKey()), e.getValue());
            for (Map.Entry<String, String[]> e : p.disabled.entrySet()) Collections.addAll(b.set(b.disabled, e.getKey()), e.getValue());
        }
        return b.build();
    }

    static final class Builder {
        final Set<String> generic = new LinkedHashSet<>();
        final Map<String, Set<String>> byDomain = new HashMap<>();
        final Map<String, Set<String>> disabled = new HashMap<>();

        void hide(List<String> domains, List<String> except, String selector) {
            if (domains.isEmpty()) generic.add(selector);
            for (String d : domains) set(byDomain, d).add(selector);
            for (String d : except) set(disabled, d).add(selector);
        }

        void unhide(List<String> domains, String selector) {
            if (domains.isEmpty()) set(disabled, "").add(selector);
            for (String d : domains) set(disabled, d).add(selector);
        }

        private Set<String> set(Map<String, Set<String>> m, String key) {
            Set<String> s = m.get(key);
            if (s == null) m.put(key, s = new LinkedHashSet<>());
            return s;
        }

        CosmeticRules build() {
            return new CosmeticRules(generic.toArray(new String[0]), freeze(byDomain), freeze(disabled));
        }

        private static Map<String, String[]> freeze(Map<String, Set<String>> m) {
            Map<String, String[]> out = new HashMap<>();
            for (Map.Entry<String, Set<String>> e : m.entrySet()) out.put(e.getKey(), e.getValue().toArray(new String[0]));
            return Collections.unmodifiableMap(out);
        }
    }
}
