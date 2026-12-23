package com.safebrowser;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Keeps the filter lists on the phone up to date and hands out the current rules.
 *
 * <p>Before the first update the rules come from the built-in res/raw/adhosts.txt. An update downloads each list over
 * HTTPS at most once every {@link #CHECK_EVERY}, asking the server for changes only (ETag and If-Modified-Since), parses
 * it and saves the result to {@code dir/<list>.list}. Every list is then merged into {@code dir/combined.bin}, which
 * the next start loads in one read. When a download fails, is too big, or parses to suspiciously few rules, that list
 * keeps its previous copy. The built-in hosts stay in the merged set too, since they were picked for the Thai sites
 * this browser is for.
 *
 * <p>Plain Java with no Android calls, so the tests run it with a fake server. {@link #hosts()} and {@link #current()}
 * are safe from any thread; {@link #load} and {@link #update} do file and network work and belong on a background
 * thread.
 */
final class FilterStore {
    static final long DAY = 24L * 60 * 60 * 1000;
    static final long CHECK_EVERY = 7 * DAY;
    static final long RETRY_AFTER = 60L * 60 * 1000; // after a failed try, so a phone that's offline doesn't retry on every start
    static final int MAX_BYTES = 10 << 20;

    static final class Source {
        final String id, url;
        final int minRules; // fewer than this means the download went wrong

        Source(String id, String url, int minRules) {
            this.id = id;
            this.url = url;
            this.minRules = minRules;
        }
    }

    static final Source[] SOURCES = {
            // ~208k hosts (Dec 2026): AdGuard's base, tracking and mobile filters plus EasyList, cut down to whole hosts
            new Source("adguard-dns", "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt", 50_000),
            // Thai ad hosts and about 600 element-hiding rules for Thai sites
            new Source("easylist-thailand",
                    "https://raw.githubusercontent.com/easylist-thailand/easylist-thailand/master/subscription/easylist-thailand.txt", 300),
            // ~3,600 ad and tracking hosts in hosts-file format
            new Source("peter-lowe", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext", 1_000),
    };

    /** One HTTP answer: 304 Not Modified, or 200 with the list in {@code body}. */
    static final class Response implements Closeable {
        final boolean notModified;
        final InputStream body;
        final String etag, lastModified;

        Response(boolean notModified, InputStream body, String etag, String lastModified) {
            this.notModified = notModified;
            this.body = body;
            this.etag = etag;
            this.lastModified = lastModified;
        }

        @Override
        public void close() throws IOException {
            if (body != null) body.close();
        }
    }

    interface Fetcher {
        /** {@code etag} and {@code lastModified} are from the last 200 answer, or null to ask for the whole list. */
        Response fetch(String url, String etag, String lastModified) throws IOException;
    }

    /** The outcome of one update run. */
    static final class Result {
        final boolean ran; // false when another update was already running
        final boolean changed; // the rules in use were replaced
        final List<String> failed; // ids of lists that kept their old copy
        final int hosts; // blocked hosts now in use

        Result(boolean ran, boolean changed, List<String> failed, int hosts) {
            this.ran = ran;
            this.changed = changed;
            this.failed = failed;
            this.hosts = hosts;
        }
    }

    private final File dir;
    private final Source[] sources;
    private final Fetcher fetcher;
    private final LongSupplier clock;
    private final PublicSuffix psl;
    private final Object lock = new Object(); // one load or update at a time
    private final AtomicBoolean queued = new AtomicBoolean();
    private boolean loaded; // loadSaved has run; guarded by lock

    private volatile FilterSet builtin = FilterSet.EMPTY;
    private volatile FilterSet current = FilterSet.EMPTY;
    // replaced whole, never changed in place, so readers on other threads see a finished copy
    private volatile Properties state = new Properties();

    /** {@code psl} may be null, but with it a list can't block a whole public suffix such as co.th. */
    FilterStore(File dir, PublicSuffix psl) {
        this(dir, SOURCES, new Https(), System::currentTimeMillis, psl);
    }

    FilterStore(File dir, Source[] sources, Fetcher fetcher, LongSupplier clock, PublicSuffix psl) {
        this.dir = dir;
        this.sources = sources;
        this.fetcher = fetcher;
        this.clock = clock;
        this.psl = psl;
    }

    /** The rules in use. Never null; read it once per request, since an update may swap it at any moment. */
    FilterSet current() {
        return current;
    }

    HostMatcher hosts() {
        return current.hosts;
    }

    /** Startup, both steps at once: {@link #loadBuiltin} and then {@link #loadSaved}. */
    void load(InputStream builtinList) {
        loadBuiltin(builtinList);
        loadSaved();
    }

    /**
     * Reads the built-in list, a few dozen lines, and uses it until {@link #loadSaved} has run. Quick enough for
     * the main thread, so the first pages after a start are never left with no rules.
     */
    void loadBuiltin(InputStream builtinList) {
        FilterSet b = FilterSet.EMPTY;
        if (builtinList != null) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(builtinList, StandardCharsets.UTF_8))) {
                b = FilterSet.parse(r, psl, clock.getAsLong(), null);
            } catch (IOException ignored) {
            }
        }
        synchronized (lock) {
            builtin = b;
            if (current == FilterSet.EMPTY) current = b;
        }
    }

    /** Reads the lists saved by the last update (about 2 MB) and puts them in use with the built-in list. */
    void loadSaved() {
        synchronized (lock) {
            loaded = true;
            state = readState();
            FilterSet lists = readOrNull(combinedFile());
            if (lists == null) lists = mergeParts(clock.getAsLong()); // combined.bin lost or from an older format; the parts may still be fine
            if (lists != null) current = FilterSet.merge(Arrays.asList(builtin, lists), lists.builtAt);
        }
    }

    /** Whether an automatic update would download anything now. */
    boolean due() {
        long now = clock.getAsLong();
        Properties st = state;
        for (Source s : sources) if (due(st, s, now)) return true;
        return false;
    }

    private static boolean due(Properties st, Source s, long now) {
        long checked = time(st, s.id + ".checked"), tried = time(st, s.id + ".tried");
        boolean stale = checked == 0 || now - checked >= CHECK_EVERY || checked > now; // a clock set back counts as stale
        boolean resting = tried != 0 && tried <= now && now - tried < RETRY_AFTER && tried > checked;
        return stale && !resting;
    }

    /** When the rules in use last changed because a list changed, or 0 if they never have. */
    long lastUpdated() {
        return time(state, "updated");
    }

    /** When every list was last confirmed up to date, or 0 if some list never has been. */
    long lastChecked() {
        long oldest = Long.MAX_VALUE;
        Properties st = state;
        for (Source s : sources) oldest = Math.min(oldest, time(st, s.id + ".checked"));
        return oldest == Long.MAX_VALUE ? 0 : oldest;
    }

    /**
     * Runs {@link #update} on a new low-priority thread, unless one is already running or, when {@code force} is false,
     * nothing is due. {@code done} runs on that thread. Returns whether a thread started.
     */
    boolean updateInBackground(boolean force, Consumer<Result> done) {
        if (!force && !due()) return false;
        if (!queued.compareAndSet(false, true)) return false;
        Thread t = new Thread(() -> {
            Result r;
            try {
                r = update(force);
            } finally {
                queued.set(false);
            }
            if (done != null) done.accept(r);
        }, "filter-update");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        t.start();
        return true;
    }

    /**
     * Checks the lists and swaps in new rules if any list changed. With {@code force} every list is asked (still with
     * ETag and If-Modified-Since, so an unchanged list costs one small request), and the check against the last rule
     * count is skipped: the person asked for this update, so a list that really shrank is taken. Blocks; call it off
     * the main thread.
     */
    Result update(boolean force) {
        synchronized (lock) {
            // without the saved state every list looks new and would be fetched whole
            if (!loaded) loadSaved();
            long now = clock.getAsLong();
            Properties st = new Properties();
            st.putAll(state);
            List<String> failed = new ArrayList<>();
            boolean changed = false;
            if (!dir.isDirectory()) dir.mkdirs(); // a failure shows up as every list failing to save
            for (Source s : sources) {
                if (!force && !due(st, s, now)) continue;
                st.setProperty(s.id + ".tried", Long.toString(now));
                try {
                    if (fetchList(s, st, now, force)) changed = true;
                    st.setProperty(s.id + ".checked", Long.toString(now));
                } catch (IOException | RuntimeException e) {
                    failed.add(s.id);
                }
            }
            if (changed || (current == builtin && anyPart())) {
                FilterSet lists = mergeParts(now);
                if (lists != null) {
                    try {
                        lists.write(combinedFile());
                    } catch (IOException ignored) { // still use it now; the next start merges the parts again
                    }
                    current = FilterSet.merge(Arrays.asList(builtin, lists), now);
                    st.setProperty("updated", Long.toString(now));
                    changed = true;
                }
            }
            try {
                writeState(st);
            } catch (IOException ignored) {
            }
            state = st;
            return new Result(true, changed, Collections.unmodifiableList(failed), current.hosts.size());
        }
    }

    // Fetches one list; returns true when a new copy was saved, false when the server said it hasn't changed.
    private boolean fetchList(Source s, Properties st, long now, boolean force) throws IOException {
        File part = partFile(s);
        // ask for changes only when there's a readable copy to fall back on
        boolean have = readOrNull(part) != null;
        String etag = have ? st.getProperty(s.id + ".etag") : null;
        String modified = have ? st.getProperty(s.id + ".modified") : null;
        try (Response r = fetcher.fetch(s.url, etag, modified)) {
            if (r.notModified) {
                if (!have) throw new IOException("304 for a list we don't have");
                return false;
            }
            int[] rules = new int[1];
            FilterSet set;
            try (BufferedReader in = new BufferedReader(new InputStreamReader(new Capped(r.body, MAX_BYTES), StandardCharsets.UTF_8))) {
                set = FilterSet.parse(in, psl, now, rules);
            }
            int before = (int) time(st, s.id + ".rules");
            if (rules[0] < s.minRules) throw new IOException(s.id + ": only " + rules[0] + " rules");
            if (!force && rules[0] < before / 4) throw new IOException(s.id + ": " + rules[0] + " rules, was " + before);
            set.write(part);
            put(st, s.id + ".etag", r.etag);
            put(st, s.id + ".modified", r.lastModified);
            st.setProperty(s.id + ".rules", Integer.toString(rules[0]));
            return true;
        }
    }

    private FilterSet mergeParts(long now) {
        List<FilterSet> parts = new ArrayList<>();
        for (Source s : sources) {
            FilterSet p = readOrNull(partFile(s));
            if (p != null) parts.add(p);
        }
        return parts.isEmpty() ? null : FilterSet.merge(parts, now);
    }

    private boolean anyPart() {
        for (Source s : sources) if (partFile(s).exists()) return true;
        return false;
    }

    private File partFile(Source s) {
        return new File(dir, s.id + ".list");
    }

    private File combinedFile() {
        return new File(dir, "combined.bin");
    }

    private static FilterSet readOrNull(File f) {
        if (!f.exists()) return null;
        try {
            return FilterSet.read(f);
        } catch (IOException e) {
            return null;
        }
    }

    private Properties readState() {
        Properties p = new Properties();
        File f = new File(dir, "state.properties");
        if (f.exists()) {
            try (InputStream in = new FileInputStream(f)) {
                p.load(in);
            } catch (IOException | IllegalArgumentException ignored) { // a damaged file: start over, the lists are re-fetched
                p = new Properties();
            }
        }
        return p;
    }

    private void writeState(Properties p) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("can't make " + dir);
        File f = new File(dir, "state.properties"), tmp = new File(dir, "state.properties.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            p.store(out, null);
            out.getFD().sync();
        }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static long time(Properties p, String key) {
        try {
            return Long.parseLong(p.getProperty(key, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void put(Properties p, String key, String value) {
        if (value == null) p.remove(key);
        else p.setProperty(key, value);
    }

    /** Throws once more than {@code max} bytes have been read, so a runaway download stops early. */
    static final class Capped extends FilterInputStream {
        private final long max;
        private long count;

        Capped(InputStream in, long max) {
            super(in);
            this.max = max;
        }

        @Override
        public int read() throws IOException {
            int c = super.read();
            if (c >= 0) count(1);
            return c;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count(n);
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(n);
            count(s);
            return s;
        }

        private void count(long n) throws IOException {
            count += n;
            if (count > max) throw new IOException("list is over " + (max >> 20) + " MB");
        }
    }

    /** Downloads with HttpURLConnection. Only https addresses; HttpURLConnection never follows a redirect to http. */
    static final class Https implements Fetcher {
        @Override
        public Response fetch(String url, String etag, String lastModified) throws IOException {
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol())) throw new IOException("not https: " + url);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            boolean ok = false;
            try {
                c.setConnectTimeout(20_000);
                c.setReadTimeout(30_000);
                c.setUseCaches(false);
                c.setRequestProperty("User-Agent", "SafeBrowser");
                if (etag != null) c.setRequestProperty("If-None-Match", etag);
                if (lastModified != null) c.setRequestProperty("If-Modified-Since", lastModified);
                int code = c.getResponseCode();
                if (!"https".equals(c.getURL().getProtocol())) throw new IOException("redirected off https");
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return new Response(true, null, etag, lastModified);
                if (code != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + code);
                if (c.getContentLengthLong() > MAX_BYTES) throw new IOException("list is over " + (MAX_BYTES >> 20) + " MB");
                InputStream body = new FilterInputStream(c.getInputStream()) {
                    @Override
                    public void close() throws IOException {
                        try {
                            super.close();
                        } finally {
                            c.disconnect();
                        }
                    }
                };
                ok = true;
                return new Response(false, body, c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"));
            } finally {
                if (!ok) c.disconnect();
            }
        }
    }
}
