package com.safebrowser;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.BeforeClass;
import org.junit.Test;

// Snippets are copied from the real lists (December 2026), plus a few made-up lines for edge cases.
public class FilterParserTest {
    static PublicSuffix psl;

    @BeforeClass public static void loadList() throws IOException {
        psl = loadPsl();
    }

    static PublicSuffix loadPsl() throws IOException {
        File f = new File("src/main/res/raw/public_suffix_list.txt");
        if (!f.exists()) f = new File("app/src/main/res/raw/public_suffix_list.txt");
        try (InputStream in = new FileInputStream(f)) {
            return PublicSuffix.load(in);
        }
    }

    /** Writes down everything the parser reports, in a form easy to compare. */
    static final class Recorder implements FilterParser.Sink {
        final List<String> blocks = new ArrayList<>(), thirdParty = new ArrayList<>(), allows = new ArrayList<>(),
                unblocks = new ArrayList<>(), hides = new ArrayList<>(), unhides = new ArrayList<>();
        int taken;

        @Override public void block(String host, boolean thirdPartyOnly) {
            (thirdPartyOnly ? thirdParty : blocks).add(host);
        }

        @Override public void allow(String host) {
            allows.add(host);
        }

        @Override public void unblock(String host) {
            unblocks.add(host);
        }

        @Override public void hide(List<String> domains, List<String> except, String selector) {
            hides.add(String.join(",", domains) + (except.isEmpty() ? "" : " ~" + String.join(",~", except)) + " ## " + selector);
        }

        @Override public void unhide(List<String> domains, String selector) {
            unhides.add(String.join(",", domains) + " #@# " + selector);
        }
    }

    static Recorder parse(String text) throws IOException {
        Recorder r = new Recorder();
        r.taken = FilterParser.parse(new BufferedReader(new StringReader(text)), psl, r);
        return r;
    }

    @Test public void adguardDns() throws IOException {
        Recorder r = parse(String.join("\n",
                "!",
                "! Title: AdGuard DNS filter",
                "! Last modified: 2026-12-23T14:09:17.839Z",
                "||obviouswait.com^",
                "||d7oc8z3lu6svo.cloudfront.net^",
                "||adsrvmedia.adk2.co^$important",
                "||deloton.com$important",
                "||clarity.ms^|",
                "@@||ad.10010.com^",
                "@@||tourism.visitorlando.com^|",
                "||pl.ua^$badfilter",
                "wykop.pl$badfilter",
                // skipped: regex, wildcard, start-anchored, leading dot, path-like and DNS-only options
                "/^88\\.208\\.22\\.[1234]$/",
                "@@/\\.(gif|jpe?g|png|webp)#(\\/?.+)?(\\/(ad)s?\\/|\\/ad-)/",
                "||ad-host-backup-*.aliyuncs.com^",
                "|a.klaviyo.com^",
                ".bbelements.com^",
                "://mine.torrent.pw^",
                "||example.org^$denyallow=example.com",
                "||example.org^$dnstype=AAAA",
                "@@||example.org^$document"));
        assertEquals(Arrays.asList("obviouswait.com", "d7oc8z3lu6svo.cloudfront.net", "adsrvmedia.adk2.co", "deloton.com", "clarity.ms"), r.blocks);
        assertEquals(Arrays.asList("ad.10010.com", "tourism.visitorlando.com"), r.allows);
        // pl.ua is a public suffix, so its badfilter has nothing to cancel and is dropped with it
        assertEquals(Arrays.asList("wykop.pl"), r.unblocks);
        assertTrue(r.thirdParty.isEmpty());
        assertEquals(8, r.taken);
    }

    @Test public void easylistThailand() throws IOException {
        Recorder r = parse(String.join("\n",
                "[Adblock Plus 2.0]",
                "! Title: EasyList Thailand",
                "! Adult",
                "clip33.com##.banner-img-au",
                "clip33.com##.content-widget:nth-of-type(2)",
                "##[href=\"https://kingdom66.com/\"]",
                "anime-waku.com##img.animekimi-banner, img[alt=\"Advertisement\"]",
                "dark-manga.com###sticky-bottom, #sticky-bottom2, #sticky-bottom3, .floating_content",
                "blognone.com#@#.advertorial",
                "||zookymatt.com",
                "||movie2free.com^$third-party",
                "||35.193.89.147^$popup",
                // skipped: a semicolon in the selector, extended CSS, a scriptlet, and rules tied to paths or other options
                "soccersuck.com##.content_main div[style=\"width:728px;height:90px;\"]",
                "animedd.xyz#?#.col_del:-abp-contains(ปิดป้ายนี้)",
                "fembeq.com##+js(aopr, open)",
                "||i.imgur.com$domain=animedd.xyz",
                "||image.cdend.com$image,domain=ranker-manga.com",
                "||tracking.shopee.co.th^$xmlhttprequest,domain=shopee.co.th,redirect=1x1.gif",
                "@@||gelbooru.com/ads.js?",
                "||www.am4th.com/wp-content/uploads/2017/*$image",
                "||xn--82c0bxcybxc2b.com/jab-ads/"));
        assertEquals(Arrays.asList("zookymatt.com", "35.193.89.147"), r.blocks);
        assertEquals(Arrays.asList("movie2free.com"), r.thirdParty);
        assertEquals(Arrays.asList(
                "clip33.com ## .banner-img-au",
                "clip33.com ## .content-widget:nth-of-type(2)",
                " ## [href=\"https://kingdom66.com/\"]",
                "anime-waku.com ## img.animekimi-banner, img[alt=\"Advertisement\"]",
                "dark-manga.com ## #sticky-bottom, #sticky-bottom2, #sticky-bottom3, .floating_content"), r.hides);
        assertEquals(Arrays.asList("blognone.com #@# .advertorial"), r.unhides);
        assertTrue(r.allows.isEmpty());
    }

    @Test public void hostsFiles() throws IOException {
        Recorder r = parse(String.join("\n",
                // Peter Lowe's list
                "# Blocklist for use with hosts files to block ads, trackers, and other nasty things",
                "#",
                "# entries:                3580",
                "127.0.0.1 1-1ads.com",
                "127.0.0.1 101com.com",
                "127.0.0.1 180hits.de",
                // the usual header of other hosts files, which must not block anything
                "127.0.0.1 localhost",
                "127.0.0.1 localhost.localdomain",
                "255.255.255.255 broadcasthost",
                "::1 localhost ip6-localhost ip6-loopback",
                "0.0.0.0 0.0.0.0",
                "## Section heading in a hosts file",
                // tabs, a trailing comment, several names on one line, a real address
                "0.0.0.0\tads.example.net  # tracker",
                "0.0.0.0 a.example.net b.example.net",
                "192.168.1.10 printer.example.net"));
        assertEquals(Arrays.asList("1-1ads.com", "101com.com", "180hits.de", "ads.example.net", "a.example.net", "b.example.net"), r.blocks);
        assertTrue(r.hides.isEmpty());
    }

    @Test public void plainList() throws IOException {
        Recorder r = parse(String.join("\n",
                "# Ad / popunder / redirect networks. Subdomains are blocked too. One host per line.",
                "doubleclick.net",
                "  PopAds.NET.  ",
                "ไทย.com",
                "imasdk.googleapis.com",
                // a bare public suffix or a one-label name would block far too much
                "co.th",
                "github.io",
                "localhost",
                "*.example.com",
                "bad host.com"));
        assertEquals(Arrays.asList("doubleclick.net", "popads.net", "xn--o3cw4h.com", "imasdk.googleapis.com"), r.blocks);
    }

    @Test public void withoutPublicSuffixList() {
        assertEquals("co.th", FilterParser.cleanHost("co.th", null));
        assertNull(FilterParser.cleanHost("co.th", psl));
        assertNull(FilterParser.cleanHost("localhost", null));
        assertNull(FilterParser.cleanHost("0.0.0.0", null));
        assertNull(FilterParser.cleanHost("127.0.0.1", null));
        assertNull(FilterParser.cleanHost("1.2.3", null));
        assertEquals("1.2.3.4", FilterParser.cleanHost("1.2.3.4", psl));
        assertNull(FilterParser.cleanHost("ads.example.com:8080", null));
        assertNull(FilterParser.cleanHost("ads..example.com", null));
        assertNull(FilterParser.cleanHost(".example.com", null));
        assertEquals("ads.example.com", FilterParser.cleanHost("ADS.Example.com..", psl));
    }

    @Test public void cosmeticDomains() throws IOException {
        Recorder r = parse(String.join("\n",
                "~example.com##.ad-box",
                "a.com,~shop.a.com,B.COM##.promo",
                "example.*##.everywhere-tld", // can't be matched by host, and must not turn into a rule for every site
                "~a.com,example.*##.mixed",
                "#@#.ad-box",
                "~a.com#@#.unclear"));
        assertEquals(Arrays.asList(" ~example.com ## .ad-box", "a.com,b.com ~shop.a.com ## .promo"), r.hides);
        assertEquals(Arrays.asList(" #@# .ad-box"), r.unhides);
    }

    @Test public void unsafeSelectors() {
        assertTrue(FilterParser.safeSelector(".ad"));
        assertTrue(FilterParser.safeSelector("div[class^=\"ads-\"] > a"));
        assertTrue(FilterParser.safeSelector("div:has(> a[href*=\"casino\"])"));
        assertTrue(FilterParser.safeSelector(".md\\:hidden"));
        assertFalse(FilterParser.safeSelector("a[title=\"} not a brace\"]")); // refused even inside quotes
        assertFalse(FilterParser.safeSelector(".a{display:block}"));
        assertFalse(FilterParser.safeSelector(".a}body{background:url(//evil)"));
        assertFalse(FilterParser.safeSelector(".a;color:red"));
        assertFalse(FilterParser.safeSelector("@import url(x)"));
        assertFalse(FilterParser.safeSelector(".a</style><script>"));
        assertFalse(FilterParser.safeSelector(".a /* rest"));
        assertFalse(FilterParser.safeSelector("a[href=\"x]"));
        assertFalse(FilterParser.safeSelector("a[href=\"x\""));
        assertFalse(FilterParser.safeSelector(":not(.a"));
        assertFalse(FilterParser.safeSelector(".a)"));
        assertFalse(FilterParser.safeSelector(".a\nbody"));
        assertFalse(FilterParser.safeSelector("div:has-text(Sponsored)"));
        assertFalse(FilterParser.safeSelector("div[-ext-has=\".ad\"]"));
        assertFalse(FilterParser.safeSelector(""));
    }
}
