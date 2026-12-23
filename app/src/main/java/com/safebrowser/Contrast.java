package com.safebrowser;

/**
 * Colour contrast as WCAG 2 measures it, so a colour the user picked (a group's) can still be read on the bars.
 * AA asks 4.5:1 for text and 3:1 for large text and for the parts of a control. Plain Java; colours are 0xAARRGGBB
 * and alpha is ignored.
 */
final class Contrast {
    private Contrast() {
    }

    static final double TEXT = 4.5, PARTS = 3.0;

    static double luminance(int color) {
        return 0.2126 * channel(color >> 16) + 0.7152 * channel(color >> 8) + 0.0722 * channel(color);
    }

    private static double channel(int v) {
        double c = (v & 0xFF) / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    static double ratio(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    // color itself when it reaches min against bg; otherwise color mixed with black on a light background, or with
    // white on a dark one, a step at a time until it does. Keeps the hue, so a yellow group stays yellowish.
    static int atLeast(int color, int bg, double min) {
        if (ratio(color, bg) >= min) return color;
        int toward = luminance(bg) > 0.18 ? 0xFF000000 : 0xFFFFFFFF;
        for (int step = 1; step <= 20; step++) {
            int c = mix(color, toward, step / 20.0);
            if (ratio(c, bg) >= min) return c;
        }
        return toward;
    }

    private static int mix(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
