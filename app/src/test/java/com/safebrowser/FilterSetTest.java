package com.safebrowser;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Arrays;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FilterSetTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @BeforeClass public static void loadList() throws IOException {
        HostMatcherTest.psl = FilterParserTest.loadPsl();
    }

    static FilterSet sample() throws IOException {
        return HostMatcherTest.set(
                "||doubleclick.net^",
                "||movie2free.com^$third-party",
                "@@||ad.10010.com^",
                "||10010.com^",
                "wykop.pl$badfilter",
                "ไทย.com",
                "clip33.com##.banner-img-au",
                "##[href=\"https://kingdom66.com/\"]",
                "~blognone.com##.advertorial",
                "news.example.com#@#.banner-img-au",
                "clip33.com##.ข่าว");
    }

    @Test public void roundTrip() throws IOException {
        FilterSet a = sample();
        File f = tmp.newFile("combined.bin");
        a.write(f);
        FilterSet b = FilterSet.read(f);
        assertArrayEquals(a.hosts.blocks, b.hosts.blocks);
        assertArrayEquals(a.hosts.thirdParty, b.hosts.thirdParty);
        assertArrayEquals(a.hosts.allows, b.hosts.allows);
        assertArrayEquals(a.unblocks, b.unblocks);
        assertEquals(a.builtAt, b.builtAt);
        assertArrayEquals(a.cosmetic.generic, b.cosmetic.generic);
        assertEquals(a.cosmetic.byDomain.keySet(), b.cosmetic.byDomain.keySet());
        for (String site : Arrays.asList("www.clip33.com", "blognone.com", "news.example.com", "example.org")) {
            assertEquals(a.cosmetic.css(site, true), b.cosmetic.css(site, true));
        }
        assertTrue(b.hosts.blocks("stats.g.doubleclick.net"));
        assertTrue(b.hosts.blocks("www.ไทย.com"));
        assertFalse(b.hosts.blocks("ad.10010.com"));
        assertFalse(b.hosts.blocks("cdn.movie2free.com", "movie2free.com"));
        assertFalse(new File(f.getPath() + ".tmp").exists());
        // writing over an existing file works (Windows refuses a plain rename onto it)
        a.write(f);
        assertArrayEquals(a.hosts.blocks, FilterSet.read(f).hosts.blocks);
    }

    @Test public void emptySetRoundTrip() throws IOException {
        File f = tmp.newFile("empty.bin");
        FilterSet.EMPTY.write(f);
        FilterSet b = FilterSet.read(f);
        assertEquals(0, b.hosts.size());
        assertFalse(b.hosts.blocks("example.com"));
        assertEquals("", b.cosmetic.css("example.com", true));
    }

    @Test public void damagedFilesAreRefused() throws IOException {
        File f = tmp.newFile("combined.bin");
        sample().write(f);
        byte[] good = Files.readAllBytes(f.toPath());

        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { // one flipped bit in the middle
            r.seek(good.length / 2);
            int b = r.read();
            r.seek(good.length / 2);
            r.write(b ^ 1);
        }
        assertUnreadable(f);

        Files.write(f.toPath(), Arrays.copyOf(good, good.length - 9)); // cut short
        assertUnreadable(f);

        Files.write(f.toPath(), new byte[3]);
        assertUnreadable(f);

        Files.write(f.toPath(), "||not.a.compiled.file^\n".getBytes("UTF-8"));
        assertUnreadable(f);

        assertUnreadable(new File(tmp.getRoot(), "missing.bin"));
    }

    private static void assertUnreadable(File f) {
        try {
            FilterSet.read(f);
            fail("read a bad file: " + f);
        } catch (IOException expected) {
        }
    }

    @Test public void cosmeticCss() throws IOException {
        CosmeticRules c = sample().cosmetic;
        assertEquals(Arrays.asList("[href=\"https://kingdom66.com/\"]", ".advertorial", ".banner-img-au", ".ข่าว"),
                c.selectors("www.clip33.com", true));
        assertEquals(Arrays.asList(".banner-img-au", ".ข่าว"), c.selectors("CLIP33.com.", false));
        assertEquals(".banner-img-au{display:none!important}\n.ข่าว{display:none!important}\n", c.css("clip33.com", false));
        // "~blognone.com##.advertorial" hides it everywhere but there
        assertEquals(Arrays.asList("[href=\"https://kingdom66.com/\"]"), c.selectors("m.blognone.com", true));
        assertTrue(c.selectors("example.org", true).contains(".advertorial"));
        assertTrue(c.selectors("example.org", false).isEmpty());
        assertEquals(4, c.size());
    }

    @Test public void cosmeticExceptionsAcrossLists() throws IOException {
        FilterSet a = HostMatcherTest.set("##.ad-box", "a.com##.promo");
        FilterSet b = HostMatcherTest.set("#@#.ad-box", "shop.a.com#@#.promo");
        CosmeticRules c = FilterSet.merge(Arrays.asList(a, b), 0).cosmetic;
        assertTrue(c.selectors("example.org", true).isEmpty());
        assertEquals(Arrays.asList(".promo"), c.selectors("www.a.com", true));
        assertTrue(c.selectors("shop.a.com", true).isEmpty());
    }
}
