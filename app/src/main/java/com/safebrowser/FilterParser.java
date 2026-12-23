package com.safebrowser;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads ad block lists into host rules and element-hiding rules. The app blocks by host, so from the network rules
 * only those that cover a whole host are kept:
 * <ul>
 * <li>adblock rules {@code ||ads.example.com^}, with no options or only third-party, important, all, document or popup;</li>
 * <li>their exceptions {@code @@||ads.example.com^};</li>
 * <li>{@code $badfilter} rules, which cancel the same rule elsewhere in the lists;</li>
 * <li>hosts files ({@code 0.0.0.0 ads.example.com}) and plain lists with one domain per line.</li>
 * </ul>
 * Rules with a path, a wildcard, a regex or any other option are skipped, and so are scriptlets and extended CSS.
 * Element-hiding rules ({@code example.com##.banner}, {@code ##.banner}, {@code example.com#@#.banner}) are kept when the
 * selector is safe to put into a page's style sheet. Plain Java, so the unit tests run it on real lists.
 */
final class FilterParser {
    /** Receives what the parser finds. Hosts arrive normalized: lower case, punycode, no trailing dot. */
    interface Sink {
        void block(String host, boolean thirdPartyOnly);

        void allow(String host);

        /** a {@code $badfilter} rule: forget the block on this host, from whichever list it came */
        void unblock(String host);

        /**
         * An element-hiding rule. With no domains it applies on every site except those in {@code except}; with domains,
         * on those sites and their subdomains, minus the ones in {@code except}.
         */
        void hide(List<String> domains, List<String> except, String selector);

        /** {@code #@#}: the selector must not be hidden on these sites; an empty list means on any site */
        void unhide(List<String> domains, String selector);
    }

    // options that leave a rule about the host as a whole
    private static final Set<String> BLOCK_OPTIONS = setOf("third-party", "3p", "important", "all", "document", "doc", "popup");
    private static final Set<String> ALLOW_OPTIONS = setOf("important", "third-party", "3p");
    // where hosts files point a blocked name
    private static final Set<String> SINKS = setOf("0.0.0.0", "127.0.0.1", "::", "::1", "::0", "0");
    // names that show up in hosts files but are never ads
    private static final Set<String> LOCAL_NAMES = setOf("localhost.localdomain", "local.host", "255.255.255.255");
    // uBlock Origin and AdGuard extensions that browsers don't understand in a style sheet
    private static final String[] PROCEDURAL = {":-abp-", ":has-text(", ":contains(", ":xpath(", ":style(", ":remove(",
            ":remove-attr(", ":remove-class(", ":upward(", ":matches-", ":min-text-length(", ":watch-attr(", ":others(",
            ":if(", ":if-not(", ":nth-ancestor(", ":properties(", "[-ext-"};
    static final int MAX_SELECTOR = 1000;

    private FilterParser() {
    }

    // Set.of needs API 30 and the app still runs on 29
    private static Set<String> setOf(String... items) {
        return new HashSet<>(Arrays.asList(items));
    }

    /**
     * Reads a whole list. {@code psl} may be null; when given, a rule on a bare public suffix such as {@code co.th} or
     * {@code github.io} is dropped, since it would block every site under it. Returns how many rules were taken.
     */
    static int parse(BufferedReader in, PublicSuffix psl, Sink out) throws IOException {
        int taken = 0;
        for (String line; (line = in.readLine()) != null; ) if (parseLine(line, psl, out)) taken++;
        return taken;
    }

    static boolean parseLine(String raw, PublicSuffix psl, Sink out) {
        String line = raw.trim();
        if (line.isEmpty()) return false;
        char first = line.charAt(0);
        if (first == '!' || first == '[') return false; // adblock comments and the "[Adblock Plus 2.0]" header
        int hash = line.indexOf('#');
        if (hash >= 0 && isDomainList(line, hash)) {
            String rest = line.substring(hash);
            if (rest.startsWith("##")) return hide(line.substring(0, hash), rest.substring(2), false, psl, out);
            if (rest.startsWith("#@#")) return hide(line.substring(0, hash), rest.substring(3), true, psl, out);
            // #?#, #$#, #%#, #@?# and the like: extended CSS, style changes and scripts
            if (rest.length() > 2 && rest.indexOf('#', 1) > 0 && rest.indexOf('#', 1) <= 3) return false;
        }
        if (first == '#') return false; // a hosts file comment
        if (line.contains("$$") || line.contains("$@$")) return false; // AdGuard HTML filtering
        if (line.startsWith("@@")) return network(line.substring(2), true, psl, out);
        if (line.startsWith("||")) return network(line, false, psl, out);
        if (first == '|' || first == '/' || first == '.' || first == '-' || first == '_' || first == '*') return false;
        if (hash >= 0) line = line.substring(0, hash).trim(); // hosts files allow a comment after the entry
        if (line.indexOf('$') >= 0) return network(line, false, psl, out); // "example.com$badfilter"
        String[] words = line.split("\\s+");
        if (words.length == 1) return block(words[0], false, psl, out); // a plain list
        if (!SINKS.contains(words[0])) return false; // a hosts entry pointing somewhere real
        boolean any = false;
        for (int i = 1; i < words.length; i++) any |= block(words[i], false, psl, out); // one line may name several hosts
        return any;
    }

    private static boolean network(String rule, boolean allow, PublicSuffix psl, Sink out) {
        int opt = rule.indexOf('$');
        String pattern = opt < 0 ? rule : rule.substring(0, opt);
        boolean badfilter = false, thirdParty = false;
        if (opt >= 0) {
            for (String o : rule.substring(opt + 1).split(",")) {
                o = o.trim().toLowerCase(Locale.ROOT);
                if (o.equals("badfilter")) badfilter = true;
                else if (!(allow ? ALLOW_OPTIONS : BLOCK_OPTIONS).contains(o)) return false;
                else if (o.equals("third-party") || o.equals("3p")) thirdParty = true;
            }
        }
        String host;
        if (pattern.startsWith("||")) {
            // "||ads.example.com^", "||ads.example.com^|" and "||ads.example.com" all name the host and nothing after it
            int end = pattern.length();
            if (end > 2 && pattern.charAt(end - 1) == '|') end--;
            if (end > 2 && pattern.charAt(end - 1) == '^') end--;
            host = pattern.substring(2, end);
        } else if (badfilter && !allow) {
            host = pattern; // "example.com$badfilter" cancels the plain line "example.com"
        } else {
            return false; // without "||" an adblock rule matches anywhere in the address, not a host
        }
        String h = cleanHost(host, psl);
        if (h == null) return false;
        if (allow) {
            if (badfilter) return false;
            out.allow(h);
        } else if (badfilter) {
            out.unblock(h);
        } else {
            out.block(h, thirdParty);
        }
        return true;
    }

    private static boolean block(String host, boolean thirdParty, PublicSuffix psl, Sink out) {
        String h = cleanHost(host, psl);
        if (h == null) return false;
        out.block(h, thirdParty);
        return true;
    }

    /**
     * The host as the matcher stores it, or null when it isn't a plain host name: it has a wildcard, a path, a port or
     * a single label, it is a local name, or it is a public suffix.
     */
    static String cleanHost(String host, PublicSuffix psl) {
        String h = PublicSuffix.normalize(host);
        if (h == null || h.isEmpty() || h.length() > 253 || h.charAt(0) == '.' || h.charAt(0) == '-') return null;
        boolean dot = false, digitsOnly = true;
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (c == '.') {
                if (h.charAt(i - 1) == '.') return null;
                dot = true;
            } else if (c >= '0' && c <= '9') {
                continue;
            } else if ((c >= 'a' && c <= 'z') || c == '-' || c == '_') {
                digitsOnly = false;
            } else {
                return null;
            }
        }
        if (!dot || LOCAL_NAMES.contains(h)) return null;
        if (digitsOnly) { // an IPv4 address; 0.0.0.0 and 127.x are where hosts files send blocked names
            return h.startsWith("0.") || h.startsWith("127.") || h.split("\\.").length != 4 ? null : h;
        }
        if (psl != null && psl.registrable(h) == null) return null;
        return h;
    }

    private static boolean isDomainList(String line, int end) {
        for (int i = 0; i < end; i++) {
            char c = line.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == ','
                    || c == '~' || c == '-' || c == '_' || c == '*' || c >= 0x80;
            if (!ok) return false;
        }
        return true;
    }

    private static boolean hide(String domainList, String selector, boolean exception, PublicSuffix psl, Sink out) {
        // "## Section title" in a hosts file is a comment, not a selector
        if (selector.isEmpty() || Character.isWhitespace(selector.charAt(0))) return false;
        String sel = selector.trim();
        if (!safeSelector(sel)) return false;
        List<String> domains = new ArrayList<>(), except = new ArrayList<>();
        boolean wanted = false; // some site was named; if none of them is usable the rule must not turn generic
        if (!domainList.isEmpty()) {
            for (String d : domainList.split(",")) {
                d = d.trim();
                boolean not = d.startsWith("~");
                if (not) d = d.substring(1);
                else wanted = true;
                // "example.*" covers every TLD, which a host match can't do; skip that entry
                String h = d.indexOf('*') >= 0 ? null : PublicSuffix.normalize(d);
                if (h == null || h.isEmpty() || !validLabelChars(h)) continue;
                (not ? except : domains).add(h);
            }
        }
        if (wanted && domains.isEmpty()) return false;
        if (exception) {
            if (!except.isEmpty()) return false; // "~a.com#@#sel" has no clear meaning
            out.unhide(domains, sel);
        } else {
            out.hide(domains, except, sel);
        }
        return true;
    }

    private static boolean validLabelChars(String h) {
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_')) return false;
        }
        return h.charAt(0) != '.' && !h.contains("..");
    }

    /**
     * Whether a selector can go into a style sheet as {@code selector{display:none!important}} without breaking out of
     * its rule. Braces, semicolons and at-rules could add style of their own, a comment opener would swallow the rules
     * after it, and an unclosed quote or bracket would take the next rule with it.
     */
    static boolean safeSelector(String s) {
        if (s.isEmpty() || s.length() > MAX_SELECTOR) return false;
        if (s.startsWith("+js(") || s.startsWith("^") || s.contains("/*") || s.contains("*/")) return false;
        for (String p : PROCEDURAL) if (s.contains(p)) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '{' || c == '}' || c == ';' || c == '@' || c == '<') return false;
        }
        char quote = 0;
        int brackets = 0, parens = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++; // an escaped character never closes anything
                continue;
            }
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                brackets++;
            } else if (c == ']') {
                if (--brackets < 0) return false;
            } else if (c == '(') {
                parens++;
            } else if (c == ')') {
                if (--parens < 0) return false;
            }
        }
        return quote == 0 && brackets == 0 && parens == 0 && s.charAt(s.length() - 1) != '\\';
    }
}
