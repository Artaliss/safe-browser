package com.safebrowser;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.Assume;
import org.junit.Test;

/**
 * Size and speed on the real lists. Skipped unless FILTER_LISTS_DIR names a folder holding the downloads as
 * adguard.txt, thai.txt and pgl.txt; CI has no such folder, so it never downloads anything. The numbers go to
 * build/reports/filter-bench.txt.
 */
public class FilterBenchmarkTest {
    @Test public void realLists() throws IOException {
        String path = System.getenv("FILTER_LISTS_DIR");
        Assume.assumeTrue("FILTER_LISTS_DIR not set", path != null && new File(path, "adguard.txt").isFile());
        File lists = new File(path);
        PublicSuffix psl = FilterParserTest.loadPsl();
        StringWriter text = new StringWriter();
        PrintWriter out = new PrintWriter(text);
        File work = Files.createTempDirectory("filter-bench").toFile();

        List<FilterSet> parts = new ArrayList<>();
        for (String name : new String[] {"adguard.txt", "thai.txt", "pgl.txt"}) {
            File f = new File(lists, name);
            int[] rules = new int[1];
            FilterSet set = null;
            long best = Long.MAX_VALUE;
            for (int i = 0; i < 3; i++) { // the first run warms up the JIT
                long t = System.nanoTime();
                try (BufferedReader in = reader(f)) {
                    set = FilterSet.parse(in, psl, 0, rules);
                }
                best = Math.min(best, System.nanoTime() - t);
            }
            File bin = new File(work, name + ".bin");
            set.write(bin);
            out.printf("%-12s %,10d bytes  %,8d rules  %,8d hosts (%,d third-party)  %,6d exceptions  %,5d hiding rules"
                            + "  parse %,d ms  compiled %,d bytes%n",
                    name, f.length(), rules[0], set.hosts.blocks.length, set.hosts.thirdParty.length, set.hosts.allows.length,
                    set.cosmetic.size(), best / 1_000_000, bin.length());
            parts.add(set);
        }

        FilterSet all = FilterSet.merge(parts, 0);
        File combined = new File(work, "combined.bin");
        long t0 = System.nanoTime();
        all.write(combined);
        long writeMs = (System.nanoTime() - t0) / 1_000_000;
        long bestRead = Long.MAX_VALUE;
        FilterSet loaded = null;
        for (int i = 0; i < 5; i++) {
            long t = System.nanoTime();
            loaded = FilterSet.read(combined);
            bestRead = Math.min(bestRead, System.nanoTime() - t);
        }
        assertArrayEquals(all.hosts.blocks, loaded.hosts.blocks);
        out.printf("combined: %,d hosts, %,d exceptions, compiled %,d bytes, write %d ms, read %.1f ms, "
                        + "host arrays %,d bytes in memory%n",
                all.hosts.size(), all.hosts.allows.length, combined.length(), writeMs, bestRead / 1e6,
                8L * (all.hosts.size() + all.hosts.allows.length + all.unblocks.length));

        // lookups: half are listed hosts under a made-up subdomain, half are hosts no list has
        List<String> listed = new ArrayList<>();
        try (BufferedReader in = reader(new File(lists, "adguard.txt"))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (line.startsWith("||") && line.endsWith("^") && line.indexOf('*') < 0) listed.add(line.substring(2, line.length() - 1));
            }
        }
        Random rnd = new Random(1);
        String[] hosts = new String[1 << 16];
        for (int i = 0; i < hosts.length; i++) {
            hosts[i] = i % 2 == 0 ? "cdn" + i + "." + listed.get(rnd.nextInt(listed.size()))
                    : "img" + i + ".static.site" + rnd.nextInt(5000) + ".co.th";
        }
        HostMatcher m = loaded.hosts;
        int hits = 0;
        for (int round = 0; round < 20; round++) for (String h : hosts) if (m.blocks(h)) hits++; // warm up
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 10; round++) {
            long t = System.nanoTime();
            for (String h : hosts) if (m.blocks(h)) hits++;
            best = Math.min(best, System.nanoTime() - t);
        }
        out.printf("lookup: %.0f ns per host on this PC (JVM, best of 10 rounds of %,d; %,d hits)%n",
                (double) best / hosts.length, hosts.length, hits);
        // the same with 256 hosts asked over and over, so the host strings sit in the CPU cache as a fresh request's do
        String[] few = Arrays.copyOf(hosts, 256);
        best = Long.MAX_VALUE;
        for (int round = 0; round < 200; round++) {
            long t = System.nanoTime();
            for (int k = 0; k < 64; k++) for (String h : few) if (m.blocks(h)) hits++;
            best = Math.min(best, System.nanoTime() - t);
        }
        out.printf("lookup, host strings in cache: %.0f ns per host%n", (double) best / (64 * few.length));
        long sink = 0;
        best = Long.MAX_VALUE;
        for (int round = 0; round < 200; round++) {
            long t = System.nanoTime();
            for (int k = 0; k < 64; k++) for (String h : few) sink += HostMatcher.hash(h);
            best = Math.min(best, System.nanoTime() - t);
        }
        out.printf("hashing the whole name alone: %.0f ns per host (%d)%n", (double) best / (64 * few.length), sink & 1);

        // what the public-suffix guard drops from AdGuard's list
        FilterParserTest.Recorder raw = new FilterParserTest.Recorder();
        try (BufferedReader in = reader(new File(lists, "adguard.txt"))) {
            FilterParser.parse(in, null, raw);
        }
        List<String> dropped = new ArrayList<>();
        for (String h : raw.blocks) if (FilterParser.cleanHost(h, psl) == null) dropped.add(h);
        out.printf("public-suffix guard dropped %d AdGuard blocks: %s%n", dropped.size(),
                dropped.subList(0, Math.min(40, dropped.size())));
        out.flush();

        System.out.print(text);
        File report = new File("build/reports/filter-bench.txt");
        report.getParentFile().mkdirs();
        Files.write(report.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        for (File f : work.listFiles()) f.delete();
        work.delete();
        assertTrue(all.hosts.size() > 100_000);
        assertTrue(Arrays.asList(all.cosmetic.byDomain.keySet().toArray()).contains("clip33.com"));
    }

    private static BufferedReader reader(File f) throws IOException {
        return new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
    }
}
