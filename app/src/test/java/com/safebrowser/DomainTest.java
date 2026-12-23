package com.safebrowser;

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.IDN;
import java.util.Set;

import org.json.JSONArray;

import org.junit.BeforeClass;
import org.junit.Test;

public class DomainTest {
    @BeforeClass public static void loadList() throws IOException {
        TestHosts.setUp();
    }

    @Test public void baseDomain() {
        assertEquals("example.com", Hosts.baseDomain("m.www.example.com"));
        assertEquals("sanook.co.th", Hosts.baseDomain("news.sanook.co.th"));
        assertEquals("google.co.th", Hosts.baseDomain("www.google.co.th"));
        assertTrue(Hosts.sameSite("a.example.com", "b.example.com"));
        assertFalse(Hosts.sameSite("example.com", "evil-ads.net"));
        assertTrue(Hosts.isGoogle("www.google.com"));
    }

    @Test public void isAd() {
        java.util.Set<String> list = java.util.Set.of("doubleclick.net", "popads.net");
        assertTrue(Hosts.listed("doubleclick.net", list));
        assertTrue(Hosts.listed("stats.g.doubleclick.net", list));
        assertFalse(Hosts.listed("notdoubleclick.net", list));
        assertFalse(Hosts.listed("example.com", list));
        assertFalse(Hosts.listed(null, list));
    }

    // a trailing dot names the same host, so it must not slip past a block
    @Test public void trailingDotAndCase() {
        java.util.Set<String> list = java.util.Set.of("popads.net", "evil.com");
        assertTrue(Hosts.listed("popads.net.", list));
        assertTrue(Hosts.listed("cdn.popads.net.", list));
        assertTrue(Hosts.listed("cdn.popads.net..", list));
        assertTrue(Hosts.listed("EVIL.COM.", list));
        assertTrue(Hosts.listed("WWW.Evil.Com", list));
        assertFalse(Hosts.listed(".", list));
        assertFalse(Hosts.listed("", list));
        assertEquals("evil.com", Hosts.baseDomain("www.evil.com."));
        assertTrue(Hosts.sameSite("evil.com.", "EVIL.com"));
        assertEquals("popads.net", PublicSuffix.normalize("PopAds.NET."));
    }

    @Test public void publicSuffixList() {
        // the old guess kept a third label for any 2-letter TLD under a short name, so www.abc.to was its own site
        assertEquals("abc.to", Hosts.baseDomain("www.abc.to"));
        assertEquals("xyz.tv", Hosts.baseDomain("google.xyz.tv"));
        // github.io hands out names to anyone, so each one is a site of its own
        assertEquals("a.github.io", Hosts.baseDomain("a.github.io"));
        assertFalse(Hosts.sameSite("a.github.io", "b.github.io"));
        assertTrue(Hosts.sameSite("x.a.github.io", "a.github.io"));
        assertEquals("example.com.au", Hosts.baseDomain("www.example.com.au"));
        assertEquals("bbc.co.uk", Hosts.baseDomain("news.bbc.co.uk"));
        // no registrable domain: the host stands for itself
        assertEquals("co.th", Hosts.baseDomain("co.th"));
        assertEquals("192.168.1.10", Hosts.baseDomain("192.168.1.10"));
        assertEquals("localhost", Hosts.baseDomain("localhost"));
        assertNull(Hosts.baseDomain(null));
        // the user's list is stored as punycode
        assertEquals("xn--o3cw4h.com", Hosts.baseDomain("www.ไทย.com"));
    }

    @Test public void isGoogle() {
        assertTrue(Hosts.isGoogle("www.google.co.th"));
        assertTrue(Hosts.isGoogle("lens.google.com"));
        assertTrue(Hosts.isGoogle("www.google.com."));
        assertFalse(Hosts.isGoogle("google.xyz.tv"));
        assertFalse(Hosts.isGoogle("google.github.io"));
        assertFalse(Hosts.isGoogle("google.evil.com"));
        assertFalse(Hosts.isGoogle("google.com.evil.net"));
        assertFalse(Hosts.isGoogle(null));
        // every domain Google lists for itself is a site of its own under the list, so none is missed
        for (String d : ("com ad ae com.af com.ag al am co.ao com.ar as at com.au az ba com.bd be bf bg com.bh bi bj "
                + "com.bn com.bo com.br bs bt co.bw by com.bz ca cd cf cg ch ci co.ck cl cm cn com.co co.cr com.cu cv "
                + "com.cy cz de dj dk dm com.do dz com.ec ee com.eg es com.et fi com.fj fm fr ga ge gg com.gh com.gi gl "
                + "gm gr com.gt gy com.hk hn hr ht hu co.id ie co.il im co.in iq is it je com.jm jo co.jp co.ke com.kh ki "
                + "kg co.kr com.kw kz la com.lb li lk co.ls lt lu lv com.ly co.ma md me mg mk ml com.mm mn com.mt mu mv mw "
                + "com.mx com.my co.mz com.na com.ng com.ni ne nl no com.np nr nu co.nz com.om com.pa com.pe com.pg com.ph "
                + "com.pk pl pn com.pr ps pt com.py com.qa ro ru rw com.sa com.sb sc se com.sg sh si sk com.sl sn so sm sr "
                + "st com.sv td tg co.th com.tj tl tm tn to com.tr tt com.tw co.tz com.ua co.ug co.uk com.uy co.uz com.vc "
                + "co.ve co.vi com.vn vu ws rs co.za co.zm co.zw cat").split(" "))
            assertTrue(d, Hosts.isGoogle("www.google." + d));
    }

    // tests/test_psl.txt from https://github.com/publicsuffix/list (public domain); null means "no registrable domain"
    @Test public void pslProjectCases() {
        check(null, null);
        check("COM", null);
        check("example.COM", "example.com");
        check("WwW.example.COM", "example.com");
        check(".com", null);
        check(".example", null);
        check(".example.com", null);
        check(".example.example", null);
        check("example", null);
        check("example.example", "example.example");
        check("b.example.example", "example.example");
        check("a.b.example.example", "example.example");
        check("biz", null);
        check("domain.biz", "domain.biz");
        check("b.domain.biz", "domain.biz");
        check("a.b.domain.biz", "domain.biz");
        check("com", null);
        check("example.com", "example.com");
        check("b.example.com", "example.com");
        check("a.b.example.com", "example.com");
        check("uk.com", null);
        check("example.uk.com", "example.uk.com");
        check("b.example.uk.com", "example.uk.com");
        check("a.b.example.uk.com", "example.uk.com");
        check("test.ac", "test.ac");
        check("mm", null);
        check("c.mm", null);
        check("b.c.mm", "b.c.mm");
        check("a.b.c.mm", "b.c.mm");
        check("jp", null);
        check("test.jp", "test.jp");
        check("www.test.jp", "test.jp");
        check("ac.jp", null);
        check("test.ac.jp", "test.ac.jp");
        check("www.test.ac.jp", "test.ac.jp");
        check("kyoto.jp", null);
        check("test.kyoto.jp", "test.kyoto.jp");
        check("ide.kyoto.jp", null);
        check("b.ide.kyoto.jp", "b.ide.kyoto.jp");
        check("a.b.ide.kyoto.jp", "b.ide.kyoto.jp");
        check("c.kobe.jp", null);
        check("b.c.kobe.jp", "b.c.kobe.jp");
        check("a.b.c.kobe.jp", "b.c.kobe.jp");
        check("city.kobe.jp", "city.kobe.jp");
        check("www.city.kobe.jp", "city.kobe.jp");
        check("ck", null);
        check("test.ck", null);
        check("b.test.ck", "b.test.ck");
        check("a.b.test.ck", "b.test.ck");
        check("www.ck", "www.ck");
        check("www.www.ck", "www.ck");
        check("us", null);
        check("test.us", "test.us");
        check("www.test.us", "test.us");
        check("ak.us", null);
        check("test.ak.us", "test.ak.us");
        check("www.test.ak.us", "test.ak.us");
        check("k12.ak.us", null);
        check("test.k12.ak.us", "test.k12.ak.us");
        check("www.test.k12.ak.us", "test.k12.ak.us");
        check("食狮.com.cn", "食狮.com.cn");
        check("食狮.公司.cn", "食狮.公司.cn");
        check("www.食狮.公司.cn", "食狮.公司.cn");
        check("shishi.公司.cn", "shishi.公司.cn");
        check("公司.cn", null);
        check("食狮.中国", "食狮.中国");
        check("www.食狮.中国", "食狮.中国");
        check("shishi.中国", "shishi.中国");
        check("中国", null);
        check("xn--85x722f.com.cn", "xn--85x722f.com.cn");
        check("xn--85x722f.xn--55qx5d.cn", "xn--85x722f.xn--55qx5d.cn");
        check("www.xn--85x722f.xn--55qx5d.cn", "xn--85x722f.xn--55qx5d.cn");
        check("shishi.xn--55qx5d.cn", "shishi.xn--55qx5d.cn");
        check("xn--55qx5d.cn", null);
        check("xn--85x722f.xn--fiqs8s", "xn--85x722f.xn--fiqs8s");
        check("www.xn--85x722f.xn--fiqs8s", "xn--85x722f.xn--fiqs8s");
        check("shishi.xn--fiqs8s", "shishi.xn--fiqs8s");
        check("xn--fiqs8s", null);
    }

    // the app works on punycode, so a Unicode answer is compared in that form
    private static void check(String host, String expected) {
        String want = expected == null ? null : IDN.toASCII(expected, IDN.ALLOW_UNASSIGNED);
        assertEquals(String.valueOf(host), want, Hosts.psl.registrable(host));
    }

    @Test public void siteOf() {
        assertEquals("sanook.co.th", Hosts.siteOf("https://news.sanook.co.th/a?b=c#d"));
        assertEquals("example.com", Hosts.siteOf("http://user@WWW.Example.COM:8080/"));
        assertEquals("", Hosts.siteOf("about:blank"));
        assertEquals("", Hosts.siteOf(null));
    }

    @Test public void isYouTube() {
        assertTrue(Hosts.isYouTube("youtube.com"));
        assertTrue(Hosts.isYouTube("m.youtube.com"));
        assertFalse(Hosts.isYouTube("notyoutube.com"));
        assertFalse(Hosts.isYouTube("youtube.com.evil.net"));
        assertFalse(Hosts.isYouTube(null));
    }

    // the user's list and the app's are checked apart: some code needs to know which one blocked a host
    @Test public void blockList() {
        BlockList b = new BlockList();
        b.ads.add("doubleclick.net");
        b.mine.add("badsite.com");
        assertTrue(b.isAd("ad.doubleclick.net"));
        assertFalse(b.isMine("ad.doubleclick.net"));
        assertTrue(b.isMine("www.badsite.com."));
        assertFalse(b.isAd("www.badsite.com"));
        assertTrue(b.blocks("doubleclick.net"));
        assertTrue(b.blocks("BADSITE.com"));
        assertFalse(b.blocks("example.com"));
        assertFalse(b.blocks(null));
    }

    // with the ad lists in place: third-party rules, and the switch that turns the lists off on one site
    @Test public void blockListWithFilters() throws IOException {
        BlockList b = new BlockList();
        java.io.File dir = java.nio.file.Files.createTempDirectory("filters").toFile();
        FilterStore f = new FilterStore(dir, Hosts.psl);
        f.loadBuiltin(new java.io.ByteArrayInputStream(
                "doubleclick.net\n||movie2free.com^$third-party\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        b.filters = f;
        b.mine.add("badsite.com");
        assertTrue(b.isAd("stats.g.doubleclick.net"));
        assertTrue(b.blocks("doubleclick.net", "sanook.com"));
        assertTrue(b.isAd("movie2free.com", "sanook.com"));
        assertFalse(b.isAd("cdn.movie2free.com", "movie2free.com"));
        b.off.add("sanook.com");
        assertFalse(b.isAd("doubleclick.net", "sanook.com"));
        assertTrue(b.blocks("badsite.com", "sanook.com")); // the user's own list stays on
        assertTrue(b.isAd("doubleclick.net", "kapook.com"));
        assertTrue(b.isAd("doubleclick.net")); // no page, no switch
        dir.delete();
    }

    // block lists saved before the Public Suffix List came in
    @Test public void migrateBlockList() {
        JSONArray old = new JSONArray().put("www.abc.to").put("ABC.to.").put(" Evil.com ").put("www.co.th").put("")
                .put("news.www.example.com").put("www.ไทย.com");
        assertEquals(new JSONArray().put("abc.to").put("evil.com").put("www.co.th").put("news.www.example.com")
                .put("xn--o3cw4h.com").toString(), BlockList.migrate(old).toString());
    }
}
