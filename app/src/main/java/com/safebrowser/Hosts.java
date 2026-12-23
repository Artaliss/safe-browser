package com.safebrowser;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Host names and sites as the app compares them. Everything here is plain Java except uts46 and the default
 * urlHost, so the unit tests run the rest without Android.
 */
final class Hosts {
    private Hosts() {
    }

    // the Public Suffix List, read in onCreate; unit tests set it themselves
    static volatile PublicSuffix psl;

    // The host of a URL, as Android's Uri reads it. Unit tests, which have no Uri, set their own.
    static volatile UnaryOperator<String> urlHost = url -> android.net.Uri.parse(url).getHost();

    // true when the host or a domain above it is in the list: ads.example.com is in a list that has example.com
    static boolean listed(String host, Set<String> list) {
        if (host == null) return false;
        // "popads.net." is the same host as "popads.net"; left as it is, its suffixes would match no entry
        for (String h = PublicSuffix.normalize(host); ; h = h.substring(h.indexOf('.') + 1)) {
            if (list.contains(h)) return true;
            if (h.indexOf('.') < 0) return false;
        }
    }

    // The registrable domain: news.sanook.co.th gives sanook.co.th, and a.github.io stays a.github.io because
    // github.io hands out names to anyone. A host with none (an IP address, a bare suffix) stands for itself.
    static String baseDomain(String host) {
        String h = PublicSuffix.normalize(host);
        PublicSuffix list = psl;
        String site = list == null || h == null ? null : list.registrable(h);
        return site != null ? site : h;
    }

    // the site a URL belongs to, or "" when it has no host
    static String siteOf(String url) {
        String host = url == null ? null : urlHost.apply(url);
        return host == null ? "" : baseDomain(host);
    }

    static boolean sameSite(String a, String b) {
        return a != null && b != null && baseDomain(a).equals(baseDomain(b));
    }

    // what follows "google." in each domain of https://www.google.com/supported_domains
    private static final Set<String> GOOGLE_DOMAINS = new HashSet<>(Arrays.asList((
            "com ad ae com.af com.ag al am co.ao com.ar as at com.au az ba com.bd be bf bg com.bh bi bj com.bn com.bo "
            + "com.br bs bt co.bw by com.bz ca cd cf cg ch ci co.ck cl cm cn com.co co.cr com.cu cv com.cy cz de dj dk dm "
            + "com.do dz com.ec ee com.eg es com.et fi com.fj fm fr ga ge gg com.gh com.gi gl gm gr com.gt gy com.hk hn hr "
            + "ht hu co.id ie co.il im co.in iq is it je com.jm jo co.jp co.ke com.kh ki kg co.kr com.kw kz la com.lb li lk "
            + "co.ls lt lu lv com.ly co.ma md me mg mk ml com.mm mn com.mt mu mv mw com.mx com.my co.mz com.na com.ng com.ni "
            + "ne nl no com.np nr nu co.nz com.om com.pa com.pe com.pg com.ph com.pk pl pn com.pr ps pt com.py com.qa ro ru "
            + "rw com.sa com.sb sc se com.sg sh si sk com.sl sn so sm sr st com.sv td tg co.th com.tj tl tm tn to com.tr tt "
            + "com.tw co.tz com.ua co.ug co.uk com.uy co.uz com.vc co.ve co.vi com.vn vu ws rs co.za co.zm co.zw cat").split(" ")));

    // Google's own sites only; google.xyz.tv or google.github.io belong to someone else
    static boolean isGoogle(String host) {
        String site = baseDomain(host);
        return site != null && site.startsWith("google.") && GOOGLE_DOMAINS.contains(site.substring(7));
    }

    static boolean isYouTube(String host) {
        return host != null && (host.equals("youtube.com") || host.endsWith(".youtube.com"));
    }

    // Unicode host to punycode the way Chromium does it: UTS #46, nontransitional (see PublicSuffix.toAscii)
    static String uts46(String host) {
        StringBuilder out = new StringBuilder();
        android.icu.text.IDNA.Info info = new android.icu.text.IDNA.Info();
        Uts46.IDNA.nameToASCII(host, out, info);
        if (info.hasErrors()) throw new IllegalArgumentException("not a valid host: " + host);
        return out.toString();
    }

    // loaded on first use, so the unit tests, which run without Android, never touch it
    private static final class Uts46 {
        static final android.icu.text.IDNA IDNA = android.icu.text.IDNA.getUTS46Instance(
                android.icu.text.IDNA.NONTRANSITIONAL_TO_ASCII | android.icu.text.IDNA.NONTRANSITIONAL_TO_UNICODE);
    }
}
