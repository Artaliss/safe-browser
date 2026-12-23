package com.safebrowser;

import java.util.Arrays;

/**
 * Answers "is this host blocked?" for well over 100k listed hosts without keeping the names. Each listed host is kept as
 * a 64-bit hash in a sorted long[], about 8 bytes a host, where a HashSet of strings would need around 100. A lookup
 * hashes every parent suffix of the requested host (a.b.example.com, b.example.com, example.com, com) and looks each one
 * up with a binary search. Two different hosts share a hash with odds of roughly one in 10^13 per lookup. A small
 * index on the top bits of the hash (64 KB) narrows each search of the big array to a dozen keys, which saves most of
 * the cache misses a plain binary search over 1.7 MB would take.
 *
 * <p>Immutable once built, so the WebView network thread can read it while the app swaps in a newer one.
 */
final class HostMatcher {
    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    // all sorted, no repeats
    final long[] blocks; // blocked everywhere
    final long[] thirdParty; // $third-party rules: blocked unless the page is on the same site
    final long[] allows; // @@ exceptions, which beat any block
    // index[b] is where the keys of bucket b start in blocks; bucket b + 1 starts where it ends
    private final int[] index;
    private static final int INDEX_BITS = 14;

    static final HostMatcher EMPTY = new HostMatcher(new long[0], new long[0], new long[0]);

    /** The arrays must be sorted with no repeats; see {@link #sortedSet}. */
    HostMatcher(long[] blocks, long[] thirdParty, long[] allows) {
        this.blocks = blocks;
        this.thirdParty = thirdParty;
        this.allows = allows;
        int[] idx = null;
        if (blocks.length > 4096) { // a short list is searched quickly without it
            idx = new int[(1 << INDEX_BITS) + 1];
            for (long k : blocks) idx[bucket(k) + 1]++;
            for (int b = 0; b < 1 << INDEX_BITS; b++) idx[b + 1] += idx[b];
        }
        index = idx;
    }

    // the top bits of a key, shifted so that bucket order follows the signed order Arrays.sort gives
    private static int bucket(long key) {
        return (int) (key >> (64 - INDEX_BITS)) + (1 << (INDEX_BITS - 1));
    }

    private boolean listed(long key) {
        if (index == null) return Arrays.binarySearch(blocks, key) >= 0;
        int b = bucket(key);
        return Arrays.binarySearch(blocks, index[b], index[b + 1], key) >= 0;
    }

    int size() {
        return blocks.length + thirdParty.length;
    }

    boolean blocks(String host) {
        return blocks(host, null);
    }

    /**
     * Whether a request to {@code host} is blocked. {@code pageSite} is the registrable domain of the page making the
     * request (see MainActivity.baseDomain), or null when it isn't known. A rule marked third-party skips requests
     * that stay on the page's own site, so a list that blocks a movie site's ads elsewhere still lets the site itself
     * load. With no page, third-party rules block like the others.
     */
    boolean blocks(String host, String pageSite) {
        if (host == null) return false;
        int end = host.length();
        for (int i = 0; i < end; i++) {
            if (host.charAt(i) >= 0x80) { // a Unicode name; the lists hold punycode
                host = PublicSuffix.normalize(host);
                end = host.length();
                break;
            }
        }
        while (end > 0 && host.charAt(end - 1) == '.') end--; // "ads.example.com." is the same host
        if (end == 0) return false;
        boolean blocked = false, thirdPartyHit = false, dot = false;
        // Hash from the right, one character at a time; at each label start the running state is the hash of that suffix.
        long h = FNV_OFFSET;
        for (int i = end - 1; i >= 0; i--) {
            char c = host.charAt(i);
            h = (h ^ lower(c)) * FNV_PRIME;
            if (c == '.') dot = true;
            // the lists never hold a single label such as "com", so the last label alone isn't looked up
            if (!dot || (i > 0 && host.charAt(i - 1) != '.')) continue;
            long key = mix(h);
            if (allows.length > 0 && Arrays.binarySearch(allows, key) >= 0) return false;
            if (!blocked && listed(key)) blocked = true;
            if (!thirdPartyHit && thirdParty.length > 0 && Arrays.binarySearch(thirdParty, key) >= 0) thirdPartyHit = true;
        }
        return blocked || (thirdPartyHit && !sameSite(host, end, pageSite));
    }

    // whether host[0, end) is pageSite or one of its subdomains
    private static boolean sameSite(String host, int end, String pageSite) {
        if (pageSite == null || pageSite.isEmpty()) return false;
        int n = pageSite.length();
        if (end < n || !host.regionMatches(true, end - n, pageSite, 0, n)) return false;
        return end == n || host.charAt(end - n - 1) == '.';
    }

    /** The key a normalized host is stored under: same as a lookup computes for the whole name. */
    static long hash(String host) {
        long h = FNV_OFFSET;
        for (int i = host.length() - 1; i >= 0; i--) h = (h ^ lower(host.charAt(i))) * FNV_PRIME;
        return mix(h);
    }

    private static char lower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c;
    }

    // FNV-1a alone mixes short strings poorly in the high bits; MurmurHash3's finalizer spreads them out
    private static long mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }

    /** Sorts the first {@code n} keys and drops repeats, returning a new array of the right length. */
    static long[] sortedSet(long[] keys, int n) {
        long[] a = Arrays.copyOf(keys, n);
        Arrays.sort(a);
        int out = 0;
        for (int i = 0; i < a.length; i++) if (out == 0 || a[i] != a[out - 1]) a[out++] = a[i];
        return out == a.length ? a : Arrays.copyOf(a, out);
    }

    /** Keys of {@code a} that are not in {@code b}; both sorted. */
    static long[] minus(long[] a, long[] b) {
        if (b.length == 0) return a;
        long[] out = new long[a.length];
        int n = 0;
        for (long k : a) if (Arrays.binarySearch(b, k) < 0) out[n++] = k;
        return n == a.length ? a : Arrays.copyOf(out, n);
    }

    static boolean isSortedSet(long[] a) {
        for (int i = 1; i < a.length; i++) if (a[i - 1] >= a[i]) return false;
        return true;
    }
}
