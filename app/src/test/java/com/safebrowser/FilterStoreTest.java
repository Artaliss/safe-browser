package com.safebrowser;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FilterStoreTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    static PublicSuffix psl;

    static final FilterStore.Source HOSTS = new FilterStore.Source("hosts", "https://lists.test/hosts.txt", 3);
    static final FilterStore.Source ADBLOCK = new FilterStore.Source("adblock", "https://lists.test/adblock.txt", 3);
    static final FilterStore.Source[] SOURCES = {HOSTS, ADBLOCK};
    static final String BUILTIN = "# built in\nexoclick.com\nimasdk.googleapis.com\n";

    /** A server that answers from a map and remembers what it was asked. */
    static final class FakeServer implements FilterStore.Fetcher {
        final Map<String, String> body = new HashMap<>();
        final Map<String, String> etag = new HashMap<>();
        final Map<String, IOException> fail = new HashMap<>();
        final List<String> asked = new ArrayList<>(); // "url etag"

        @Override public FilterStore.Response fetch(String url, String etag, String lastModified) throws IOException {
            asked.add(url + " " + etag);
            if (fail.containsKey(url)) throw fail.get(url);
            String tag = this.etag.get(url);
            if (etag != null && etag.equals(tag)) return new FilterStore.Response(true, null, etag, lastModified);
            String text = body.get(url);
            if (text == null) throw new IOException("404");
            InputStream in = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
            return new FilterStore.Response(false, in, tag, "Wed, 23 Dec 2026 14:09:55 GMT");
        }
    }

    FakeServer server;
    long now;
    File dir;

    @BeforeClass public static void loadList() throws IOException {
        psl = FilterParserTest.loadPsl();
    }

    @Before public void setUp() throws IOException {
        server = new FakeServer();
        server.body.put(HOSTS.url, "0.0.0.0 ads.example.net\n0.0.0.0 track.example.net\n0.0.0.0 pop.example.org\n");
        server.etag.put(HOSTS.url, "\"h1\"");
        server.body.put(ADBLOCK.url, "||doubleclick.net^\n@@||ok.doubleclick.net^\nclip33.com##.banner-img-au\n");
        server.etag.put(ADBLOCK.url, "\"a1\"");
        now = 1_800_000_000_000L;
        dir = new File(tmp.getRoot(), "filters"); // not there yet, as on a fresh install
    }

    FilterStore store() {
        FilterStore s = new FilterStore(dir, SOURCES, server, () -> now, psl);
        s.load(new ByteArrayInputStream(BUILTIN.getBytes(StandardCharsets.UTF_8)));
        return s;
    }

    @Test public void builtInListUntilTheFirstUpdate() {
        FilterStore s = store();
        assertTrue(s.hosts().blocks("syndication.exoclick.com"));
        assertFalse(s.hosts().blocks("ads.example.net"));
        assertEquals(0, s.lastChecked());
        assertTrue(s.due());
    }

    @Test public void firstUpdateThenLoadFromDisk() {
        FilterStore s = store();
        FilterStore.Result r = s.update(false);
        assertTrue(r.ran);
        assertTrue(r.changed);
        assertTrue(r.failed.isEmpty());
        assertTrue(s.hosts().blocks("ads.example.net"));
        assertTrue(s.hosts().blocks("stats.g.doubleclick.net"));
        assertFalse(s.hosts().blocks("ok.doubleclick.net"));
        assertTrue(s.hosts().blocks("exoclick.com")); // the built-in hosts stay
        assertEquals(".banner-img-au{display:none!important}\n", s.current().cosmetic.css("clip33.com", true));
        assertEquals(now, s.lastChecked());
        assertEquals(now, s.lastUpdated());
        assertFalse(s.due());
        assertTrue(new File(dir, "combined.bin").isFile());

        // the next start reads the saved set without asking the server
        server.asked.clear();
        FilterStore again = store();
        assertTrue(again.hosts().blocks("ads.example.net"));
        assertTrue(again.hosts().blocks("imasdk.googleapis.com"));
        assertEquals(now, again.lastChecked());
        assertFalse(again.due());
        assertTrue(server.asked.isEmpty());
    }

    @Test public void onceEverySevenDaysWithEtags() {
        FilterStore s = store();
        s.update(false);
        server.asked.clear();

        now += FilterStore.CHECK_EVERY - 1;
        assertFalse(s.due());
        assertFalse(s.update(false).changed);
        assertTrue(server.asked.isEmpty());

        now += 1;
        assertTrue(s.due());
        FilterStore.Result r = s.update(false);
        // both lists were asked with their ETag and answered 304
        assertEquals(Arrays.asList(HOSTS.url + " \"h1\"", ADBLOCK.url + " \"a1\""), server.asked);
        assertFalse(r.changed);
        assertTrue(r.failed.isEmpty());
        assertEquals(now, s.lastChecked());
        assertTrue(s.hosts().blocks("ads.example.net"));

        // a list that changed comes in whole and replaces the old one
        now += FilterStore.CHECK_EVERY;
        server.body.put(HOSTS.url, "0.0.0.0 new1.example.net\n0.0.0.0 new2.example.net\n0.0.0.0 new3.example.net\n");
        server.etag.put(HOSTS.url, "\"h2\"");
        r = s.update(false);
        assertTrue(r.changed);
        assertTrue(s.hosts().blocks("new2.example.net"));
        assertFalse(s.hosts().blocks("ads.example.net"));
        assertTrue(s.hosts().blocks("doubleclick.net"));
    }

    @Test public void forcedUpdateAsksEvenWhenFresh() {
        FilterStore s = store();
        s.update(false);
        server.asked.clear();
        now += FilterStore.DAY;
        FilterStore.Result r = s.update(true);
        assertEquals(2, server.asked.size());
        assertFalse(r.changed);
        assertEquals(now, s.lastChecked());
    }

    @Test public void failuresKeepThePreviousCopy() {
        FilterStore s = store();
        s.update(false);
        long firstCheck = now;

        now += FilterStore.CHECK_EVERY;
        server.fail.put(HOSTS.url, new IOException("no network"));
        // an error page parses to almost nothing
        server.body.put(ADBLOCK.url, "<html><body>Rate limited</body></html>\n||only.example.com^\n");
        server.etag.put(ADBLOCK.url, "\"a2\"");
        FilterStore.Result r = s.update(false);
        assertEquals(Arrays.asList("hosts", "adblock"), r.failed);
        assertFalse(r.changed);
        assertTrue(s.hosts().blocks("ads.example.net"));
        assertTrue(s.hosts().blocks("doubleclick.net"));
        assertFalse(s.hosts().blocks("only.example.com"));
        assertEquals(firstCheck, s.lastChecked());

        // an hour's rest before trying again, so an offline phone doesn't retry at every start
        assertFalse(s.due());
        now += FilterStore.RETRY_AFTER;
        assertTrue(s.due());

        // the copies on disk survive a restart too
        FilterStore again = store();
        assertTrue(again.hosts().blocks("ads.example.net"));
        assertTrue(again.hosts().blocks("doubleclick.net"));
    }

    @Test public void listThatShrankTooMuch() {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 40; i++) big.append("0.0.0.0 ad").append(i).append(".example.net\n");
        server.body.put(HOSTS.url, big.toString());
        FilterStore s = store();
        s.update(false);
        assertTrue(s.hosts().blocks("ad39.example.net"));

        // 3 rules where there were 40: over the minimum, but a sign the download went wrong
        now += FilterStore.CHECK_EVERY;
        server.body.put(HOSTS.url, "0.0.0.0 a.example.net\n0.0.0.0 b.example.net\n0.0.0.0 c.example.net\n");
        server.etag.put(HOSTS.url, "\"h2\"");
        assertEquals(Arrays.asList("hosts"), s.update(false).failed);
        assertTrue(s.hosts().blocks("ad39.example.net"));
        // asked by hand, the smaller list is taken
        assertTrue(s.update(true).failed.isEmpty());
        assertFalse(s.hosts().blocks("ad39.example.net"));
        assertTrue(s.hosts().blocks("b.example.net"));
    }

    @Test public void notModifiedWithoutACopyIsAFailure() throws IOException {
        FilterStore s = store();
        s.update(false);
        // the saved copy is lost, so the store must ask for the whole list rather than trust a 304
        Files.delete(new File(dir, "hosts.list").toPath());
        now += FilterStore.CHECK_EVERY;
        server.asked.clear();
        s.update(false);
        assertEquals(HOSTS.url + " null", server.asked.get(0));
        assertTrue(new File(dir, "hosts.list").isFile());
    }

    @Test public void damagedCombinedFileIsRebuiltFromTheParts() throws IOException {
        store().update(false);
        Files.write(new File(dir, "combined.bin").toPath(), new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17});
        FilterStore s = store();
        assertTrue(s.hosts().blocks("ads.example.net"));
        assertTrue(s.hosts().blocks("doubleclick.net"));
        assertTrue(s.hosts().blocks("exoclick.com"));
    }

    // the app reads the built-in list on the main thread and the saved lists later; an update that comes first
    // must still use the saved ETags rather than fetch every list whole
    @Test public void updateBeforeTheSavedListsAreRead() {
        store().update(false);
        now += FilterStore.CHECK_EVERY;
        server.asked.clear();
        FilterStore s = new FilterStore(dir, SOURCES, server, () -> now, psl);
        s.loadBuiltin(new ByteArrayInputStream(BUILTIN.getBytes(StandardCharsets.UTF_8)));
        assertTrue(s.hosts().blocks("exoclick.com"));
        assertFalse(s.hosts().blocks("ads.example.net"));
        s.update(false);
        assertEquals(Arrays.asList(HOSTS.url + " \"h1\"", ADBLOCK.url + " \"a1\""), server.asked);
        assertTrue(s.hosts().blocks("ads.example.net"));
        s.loadSaved(); // what the IO thread does after
        assertTrue(s.hosts().blocks("ads.example.net"));
        assertTrue(s.hosts().blocks("exoclick.com"));
    }

    @Test public void sizeCap() throws IOException {
        InputStream endless = new InputStream() {
            @Override public int read() {
                return 'a';
            }
        };
        byte[] buf = new byte[8192];
        try (InputStream in = new FilterStore.Capped(endless, 100_000)) {
            long total = 0;
            for (int n; (n = in.read(buf)) > 0; ) total += n;
            fail("read " + total + " bytes past the cap");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("MB"));
        }
        // a list under the cap reads through untouched
        try (InputStream in = new FilterStore.Capped(new ByteArrayInputStream(new byte[100_000]), 100_000)) {
            long total = 0;
            for (int n; (n = in.read(buf)) > 0; ) total += n;
            assertEquals(100_000, total);
        }
    }

    @Test public void backgroundUpdate() throws InterruptedException {
        FilterStore s = store();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<FilterStore.Result> result = new AtomicReference<>();
        assertTrue(s.updateInBackground(false, r -> {
            result.set(r);
            done.countDown();
        }));
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertTrue(result.get().changed);
        assertTrue(s.hosts().blocks("ads.example.net"));
        // nothing is due now, so no thread starts
        assertFalse(s.updateInBackground(false, null));
    }

    @Test public void onlyHttps() {
        try {
            new FilterStore.Https().fetch("http://pgl.yoyo.org/adservers/serverlist.php", null, null);
            fail("fetched over plain http");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().startsWith("not https"));
        }
        for (FilterStore.Source s : FilterStore.SOURCES) assertTrue(s.url, s.url.startsWith("https://"));
    }
}
