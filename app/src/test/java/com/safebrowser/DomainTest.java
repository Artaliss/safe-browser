package com.safebrowser;

import static org.junit.Assert.*;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.IDN;

import org.junit.BeforeClass;
import org.junit.Test;

public class DomainTest {
    @BeforeClass public static void loadList() throws IOException {
        // Gradle runs unit tests from the app folder; a plain java run from the project folder finds it too
        File f = new File("src/main/res/raw/public_suffix_list.txt");
        if (!f.exists()) f = new File("app/src/main/res/raw/public_suffix_list.txt");
        try (InputStream in = new FileInputStream(f)) {
            MainActivity.psl = PublicSuffix.load(in);
        }
    }

    @Test public void baseDomain() {
        assertEquals("example.com", MainActivity.baseDomain("m.www.example.com"));
        assertEquals("sanook.co.th", MainActivity.baseDomain("news.sanook.co.th"));
        assertEquals("google.co.th", MainActivity.baseDomain("www.google.co.th"));
        assertTrue(MainActivity.sameSite("a.example.com", "b.example.com"));
        assertFalse(MainActivity.sameSite("example.com", "evil-ads.net"));
        assertTrue(MainActivity.isGoogle("www.google.com"));
    }

    @Test public void isAd() {
        java.util.Set<String> list = java.util.Set.of("doubleclick.net", "popads.net");
        assertTrue(MainActivity.isAd("doubleclick.net", list));
        assertTrue(MainActivity.isAd("stats.g.doubleclick.net", list));
        assertFalse(MainActivity.isAd("notdoubleclick.net", list));
        assertFalse(MainActivity.isAd("example.com", list));
        assertFalse(MainActivity.isAd(null, list));
    }

    // a trailing dot names the same host, so it must not slip past a block
    @Test public void trailingDotAndCase() {
        java.util.Set<String> list = java.util.Set.of("popads.net", "evil.com");
        assertTrue(MainActivity.isAd("popads.net.", list));
        assertTrue(MainActivity.isAd("cdn.popads.net.", list));
        assertTrue(MainActivity.isAd("cdn.popads.net..", list));
        assertTrue(MainActivity.isAd("EVIL.COM.", list));
        assertTrue(MainActivity.isAd("WWW.Evil.Com", list));
        assertFalse(MainActivity.isAd(".", list));
        assertFalse(MainActivity.isAd("", list));
        assertEquals("evil.com", MainActivity.baseDomain("www.evil.com."));
        assertTrue(MainActivity.sameSite("evil.com.", "EVIL.com"));
        assertEquals("popads.net", PublicSuffix.normalize("PopAds.NET."));
    }

    @Test public void publicSuffixList() {
        // the old guess kept a third label for any 2-letter TLD under a short name, so www.abc.to was its own site
        assertEquals("abc.to", MainActivity.baseDomain("www.abc.to"));
        assertEquals("xyz.tv", MainActivity.baseDomain("google.xyz.tv"));
        // github.io hands out names to anyone, so each one is a site of its own
        assertEquals("a.github.io", MainActivity.baseDomain("a.github.io"));
        assertFalse(MainActivity.sameSite("a.github.io", "b.github.io"));
        assertTrue(MainActivity.sameSite("x.a.github.io", "a.github.io"));
        assertEquals("example.com.au", MainActivity.baseDomain("www.example.com.au"));
        assertEquals("bbc.co.uk", MainActivity.baseDomain("news.bbc.co.uk"));
        // no registrable domain: the host stands for itself
        assertEquals("co.th", MainActivity.baseDomain("co.th"));
        assertEquals("192.168.1.10", MainActivity.baseDomain("192.168.1.10"));
        assertEquals("localhost", MainActivity.baseDomain("localhost"));
        assertNull(MainActivity.baseDomain(null));
        // the user's list is stored as punycode
        assertEquals("xn--o3cw4h.com", MainActivity.baseDomain("www.ไทย.com"));
    }

    @Test public void isGoogle() {
        assertTrue(MainActivity.isGoogle("www.google.co.th"));
        assertTrue(MainActivity.isGoogle("lens.google.com"));
        assertTrue(MainActivity.isGoogle("www.google.com."));
        assertFalse(MainActivity.isGoogle("google.xyz.tv"));
        assertFalse(MainActivity.isGoogle("google.github.io"));
        assertFalse(MainActivity.isGoogle("google.evil.com"));
        assertFalse(MainActivity.isGoogle("google.com.evil.net"));
        assertFalse(MainActivity.isGoogle(null));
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
            assertTrue(d, MainActivity.isGoogle("www.google." + d));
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
        assertEquals(String.valueOf(host), want, MainActivity.psl.registrable(host));
    }
}
