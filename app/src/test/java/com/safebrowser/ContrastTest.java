package com.safebrowser;

import static org.junit.Assert.*;

import org.junit.Test;

public class ContrastTest {
    @Test public void ratios() {
        assertEquals(21.0, Contrast.ratio(0xFF000000, 0xFFFFFFFF), 0.01);
        assertEquals(1.0, Contrast.ratio(0xFF777777, 0xFF777777), 0.01);
        // Material's teal accent on a white dialog: why the app sets its own
        assertEquals(3.67, Contrast.ratio(0xFF009688, 0xFFFFFFFF), 0.01);
        assertTrue(Contrast.ratio(0xFF1967D2, 0xFFFFFFFF) >= Contrast.TEXT);
    }

    @Test public void aColourThatPassesStaysAsItIs() {
        assertEquals(0xFF1A73E8, Contrast.atLeast(0xFF1A73E8, 0xFFFAFAFA, Contrast.PARTS));
    }

    @Test public void paleColoursDarkenOnLightAndLightenOnDark() {
        int yellow = 0xFFF9AB00, light = 0xFFFAFAFA, dark = 0xFF303030;
        int onLight = Contrast.atLeast(yellow, light, Contrast.TEXT);
        assertTrue(Contrast.ratio(onLight, light) >= Contrast.TEXT);
        assertTrue(Contrast.luminance(onLight) < Contrast.luminance(yellow));
        int grey = 0xFF5F6368;
        int onDark = Contrast.atLeast(grey, dark, Contrast.PARTS);
        assertTrue(Contrast.ratio(onDark, dark) >= Contrast.PARTS);
        assertTrue(Contrast.luminance(onDark) > Contrast.luminance(grey));
    }

    @Test public void everyGroupColourPassesOnBothBars() {
        for (int c : Group.COLORS)
            for (int bg : new int[]{0xFFFAFAFA, 0xFF303030}) {
                assertTrue(Contrast.ratio(Contrast.atLeast(c, bg, Contrast.TEXT), bg) >= Contrast.TEXT);
                assertTrue(Contrast.ratio(Contrast.atLeast(c, bg, Contrast.PARTS), bg) >= Contrast.PARTS);
            }
    }
}
