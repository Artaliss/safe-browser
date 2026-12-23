package com.safebrowser;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * One compiled set of filter rules: host rules for {@link HostMatcher} and element-hiding rules. It is saved as a small
 * binary file that loads in one read at startup, with no parsing: the sorted hash arrays are copied straight into
 * long[]. Immutable once built.
 *
 * <p>File layout, little-endian: magic "SBF1", format version, build time, then four arrays (blocks, third-party
 * blocks, exceptions, $badfilter keys) each as a count and the longs, then the element-hiding rules as counted UTF-8
 * strings, and a CRC32 of everything before it.
 */
final class FilterSet {
    private static final int MAGIC = 0x31464253; // "SBF1" read as little-endian bytes
    private static final int VERSION = 1;
    private static final int MAX_FILE = 64 << 20;

    final HostMatcher hosts;
    // $badfilter keys, kept so a merge can also cancel the same rule when it comes from another list
    final long[] unblocks;
    final CosmeticRules cosmetic;
    final long builtAt;

    static final FilterSet EMPTY = new FilterSet(HostMatcher.EMPTY, new long[0], CosmeticRules.EMPTY, 0);

    FilterSet(HostMatcher hosts, long[] unblocks, CosmeticRules cosmetic, long builtAt) {
        this.hosts = hosts;
        this.unblocks = unblocks;
        this.cosmetic = cosmetic;
        this.builtAt = builtAt;
    }

    /** Parses one list. Returns the set and, in {@code rules[0]} if given, how many rules the parser took. */
    static FilterSet parse(BufferedReader in, PublicSuffix psl, long now, int[] rules) throws IOException {
        Builder b = new Builder();
        int n = FilterParser.parse(in, psl, b);
        if (rules != null) rules[0] = n;
        return b.build(now);
    }

    /** All the parts as one set. A $badfilter rule in any part cancels the same block in every part. */
    static FilterSet merge(Collection<FilterSet> parts, long now) {
        Builder b = new Builder();
        List<CosmeticRules> cosmetics = new ArrayList<>();
        for (FilterSet p : parts) {
            b.blocks.addAll(p.hosts.blocks);
            b.thirdParty.addAll(p.hosts.thirdParty);
            b.allows.addAll(p.hosts.allows);
            b.unblocks.addAll(p.unblocks);
            cosmetics.add(p.cosmetic);
        }
        return b.build(now, CosmeticRules.merge(cosmetics));
    }

    // ---- file

    /** Writes the set to {@code f} through a temporary file, so a crash mid-write leaves the old file whole. */
    void write(File f) throws IOException {
        Out o = new Out();
        o.putInt(MAGIC);
        o.putInt(VERSION);
        o.putLong(builtAt);
        o.putLongs(hosts.blocks);
        o.putLongs(hosts.thirdParty);
        o.putLongs(hosts.allows);
        o.putLongs(unblocks);
        o.putStrings(cosmetic.generic);
        o.putMap(cosmetic.byDomain);
        o.putMap(cosmetic.disabled);
        CRC32 crc = new CRC32();
        crc.update(o.b.array(), 0, o.b.position());
        o.putInt((int) crc.getValue());

        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(o.b.array(), 0, o.b.position());
            out.getFD().sync();
        }
        try {
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
    }

    /** Reads a file {@link #write} made. Throws IOException when it is missing, cut short, changed or from another version. */
    static FilterSet read(File f) throws IOException {
        long size = f.length();
        if (size < 16 || size > MAX_FILE) throw new IOException("bad size " + size);
        byte[] bytes = Files.readAllBytes(f.toPath());
        int body = bytes.length - 4;
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, body);
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(body) != (int) crc.getValue()) throw new IOException("checksum mismatch");
        b.limit(body);
        try {
            if (b.getInt() != MAGIC || b.getInt() != VERSION) throw new IOException("not a filter file of this version");
            long builtAt = b.getLong();
            long[] blocks = getLongs(b), thirdParty = getLongs(b), allows = getLongs(b), unblocks = getLongs(b);
            String[] generic = getStrings(b);
            Map<String, String[]> byDomain = getMap(b), disabled = getMap(b);
            if (b.hasRemaining()) throw new IOException("trailing bytes");
            return new FilterSet(new HostMatcher(blocks, thirdParty, allows), unblocks,
                    new CosmeticRules(generic, byDomain, disabled), builtAt);
        } catch (RuntimeException e) { // BufferUnderflowException and the like from a file that passed the checksum by chance
            throw new IOException("damaged filter file", e);
        }
    }

    private static long[] getLongs(ByteBuffer b) throws IOException {
        int n = b.getInt();
        if (n < 0 || n > b.remaining() / 8) throw new IOException("bad count " + n);
        long[] a = new long[n];
        b.asLongBuffer().get(a);
        b.position(b.position() + 8 * n);
        // binary search needs this; it costs one pass
        if (!HostMatcher.isSortedSet(a)) throw new IOException("keys out of order");
        return a;
    }

    private static String getString(ByteBuffer b) throws IOException {
        int n = b.getInt();
        if (n < 0 || n > b.remaining()) throw new IOException("bad string length " + n);
        String s = new String(b.array(), b.arrayOffset() + b.position(), n, StandardCharsets.UTF_8);
        b.position(b.position() + n);
        return s;
    }

    private static String[] getStrings(ByteBuffer b) throws IOException {
        int n = b.getInt();
        if (n < 0 || n > b.remaining() / 4) throw new IOException("bad count " + n);
        String[] a = new String[n];
        for (int i = 0; i < n; i++) a[i] = getString(b);
        return a;
    }

    private static Map<String, String[]> getMap(ByteBuffer b) throws IOException {
        int n = b.getInt();
        if (n < 0 || n > b.remaining() / 8) throw new IOException("bad count " + n);
        Map<String, String[]> m = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String key = getString(b);
            m.put(key, getStrings(b));
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    // a growable little-endian buffer
    private static final class Out {
        ByteBuffer b = ByteBuffer.allocate(1 << 16).order(ByteOrder.LITTLE_ENDIAN);

        void need(int n) {
            if (b.remaining() >= n) return;
            ByteBuffer bigger = ByteBuffer.allocate(Math.max(b.capacity() * 2, b.position() + n)).order(ByteOrder.LITTLE_ENDIAN);
            b.flip();
            bigger.put(b);
            b = bigger;
        }

        void putInt(int v) {
            need(4);
            b.putInt(v);
        }

        void putLong(long v) {
            need(8);
            b.putLong(v);
        }

        void putLongs(long[] a) {
            putInt(a.length);
            need(8 * a.length);
            b.asLongBuffer().put(a);
            b.position(b.position() + 8 * a.length);
        }

        void putString(String s) {
            byte[] u = s.getBytes(StandardCharsets.UTF_8);
            putInt(u.length);
            need(u.length);
            b.put(u);
        }

        void putStrings(String[] a) {
            putInt(a.length);
            for (String s : a) putString(s);
        }

        void putMap(Map<String, String[]> m) {
            putInt(m.size());
            for (Map.Entry<String, String[]> e : m.entrySet()) {
                putString(e.getKey());
                putStrings(e.getValue());
            }
        }
    }

    // ---- building

    /** Collects what {@link FilterParser} finds, as hash keys; strings are only kept for element hiding. */
    static final class Builder implements FilterParser.Sink {
        final Keys blocks = new Keys(), thirdParty = new Keys(), allows = new Keys(), unblocks = new Keys();
        final CosmeticRules.Builder cosmetic = new CosmeticRules.Builder();

        @Override
        public void block(String host, boolean thirdPartyOnly) {
            (thirdPartyOnly ? thirdParty : blocks).add(HostMatcher.hash(host));
        }

        @Override
        public void allow(String host) {
            allows.add(HostMatcher.hash(host));
        }

        @Override
        public void unblock(String host) {
            unblocks.add(HostMatcher.hash(host));
        }

        @Override
        public void hide(List<String> domains, List<String> except, String selector) {
            cosmetic.hide(domains, except, selector);
        }

        @Override
        public void unhide(List<String> domains, String selector) {
            cosmetic.unhide(domains, selector);
        }

        FilterSet build(long now) {
            return build(now, cosmetic.build());
        }

        FilterSet build(long now, CosmeticRules rules) {
            long[] un = unblocks.sorted();
            long[] b = HostMatcher.minus(blocks.sorted(), un);
            // a host blocked everywhere needn't also wait in the third-party array
            long[] tp = HostMatcher.minus(HostMatcher.minus(thirdParty.sorted(), un), b);
            return new FilterSet(new HostMatcher(b, tp, allows.sorted()), un, rules, now);
        }
    }

    // a growable long array
    static final class Keys {
        private long[] a = new long[256];
        private int n;

        void add(long k) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = k;
        }

        void addAll(long[] ks) {
            if (n + ks.length > a.length) a = Arrays.copyOf(a, Math.max(a.length * 2, n + ks.length));
            System.arraycopy(ks, 0, a, n, ks.length);
            n += ks.length;
        }

        long[] sorted() {
            return HostMatcher.sortedSet(a, n);
        }
    }
}
