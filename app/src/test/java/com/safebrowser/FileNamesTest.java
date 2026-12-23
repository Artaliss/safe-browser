package com.safebrowser;

import static org.junit.Assert.*;

import org.junit.Test;

public class FileNamesTest {
    @Test public void keepsAGoodName() {
        assertEquals("report.pdf", FileNames.clean("report.pdf", "pdf"));
        assertEquals("รายงาน.csv", FileNames.clean("รายงาน.csv", null));
    }

    @Test public void addsTheExtensionWhenThereIsNone() {
        assertEquals("report.pdf", FileNames.clean("report", "pdf"));
        assertEquals("download.png", FileNames.clean("", "png"));
        assertEquals("download", FileNames.clean(null, null));
        assertEquals("report", FileNames.clean("report", ""));
    }

    @Test public void dropsWhatCouldMisleadOrEscape() {
        // U+202E would show "photo<RLO>gpj.apk" as "photokpa.jpg"
        assertEquals("photogpj.apk", FileNames.clean("photo\u202Egpj.apk", null));
        assertEquals("_.._etc_passwd", FileNames.clean("/../etc/passwd", null));
        assertEquals("a_b.txt", FileNames.clean("a\nb.txt".replace("\n", ":"), null));
        assertEquals("ab.txt", FileNames.clean("a\u0000b.txt", null));
        assertEquals("hidden", FileNames.clean(".hidden", null));
        assertEquals("name", FileNames.clean("name. . ", null));
    }

    @Test public void longNamesKeepTheirExtension() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 300; i++) b.append('x');
        String n = FileNames.clean(b + ".pdf", null);
        assertEquals(240, n.length());
        assertTrue(n.endsWith("x.pdf"));
    }

    @Test public void longNamesAreCutByBytesOnWholeCharacters() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 200; i++) b.append('ก'); // 3 bytes each in UTF-8
        String n = FileNames.clean(b + ".pdf", null);
        assertTrue(FileNames.bytes(n) <= 240);
        assertEquals(78, n.length() - 4); // (240 - 4) / 3 whole characters
        assertTrue(n.endsWith("ก.pdf"));
        // an emoji, two chars in Java, is never cut in half
        StringBuilder e = new StringBuilder();
        for (int i = 0; i < 100; i++) e.append("\uD83D\uDE00");
        String m = FileNames.clean(e.toString(), null);
        assertFalse(Character.isHighSurrogate(m.charAt(m.length() - 1)));
        assertTrue(FileNames.bytes(m) <= 240);
    }

    @Test public void extensions() {
        assertTrue(FileNames.hasExtension("a.pdf"));
        assertFalse(FileNames.hasExtension("a"));
        assertFalse(FileNames.hasExtension("a."));
        assertFalse(FileNames.hasExtension(".a"));
        assertFalse(FileNames.hasExtension("version 1.0 of the thing"));
    }
}
