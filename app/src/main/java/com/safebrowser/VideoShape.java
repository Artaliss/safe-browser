package com.safebrowser;

// What video_state.js says about a fullscreen video: its size, 0 by 0 while the page doesn't know it, and
// whether a video in the page plays. Plain Java, so the shape rules run in the JVM tests.
final class VideoShape {
    static final VideoShape UNKNOWN = new VideoShape(0, 0, false);
    // Android refuses a picture-in-picture window wider than 2.39:1 or taller than 1:2.39. The limits here sit
    // a little inside that, so float rounding at the edge can't push a ratio out.
    private static final int[] WIDEST = {238, 100}, TALLEST = {100, 238};
    private static final int[] WIDE = {16, 9}; // the window's shape while the size isn't known

    final int width, height;
    final boolean playing;

    VideoShape(int width, int height, boolean playing) {
        this.width = width;
        this.height = height;
        this.playing = playing;
    }

    // evaluateJavascript's answer, such as [1920,1080,true]; anything else (null after a script error) is UNKNOWN
    static VideoShape parse(String answer) {
        if (answer == null || !answer.startsWith("[") || !answer.endsWith("]")) return UNKNOWN;
        String[] p = answer.substring(1, answer.length() - 1).split(",");
        if (p.length != 3) return UNKNOWN;
        try {
            int w = (int) Math.round(Double.parseDouble(p[0].trim())), h = (int) Math.round(Double.parseDouble(p[1].trim()));
            return w > 0 && h > 0 ? new VideoShape(w, h, "true".equals(p[2].trim())) : new VideoShape(0, 0, "true".equals(p[2].trim()));
        } catch (NumberFormatException e) {
            return UNKNOWN;
        }
    }

    boolean known() {
        return width > 0 && height > 0;
    }

    // wider than tall, so the screen turns to landscape for it
    boolean landscape() {
        return known() && width > height;
    }

    // {width, height} for PictureInPictureParams, inside the shapes Android accepts
    int[] pipRatio() {
        if (!known()) return WIDE;
        if (width > height * 2.38) return WIDEST;
        if (height > width * 2.38) return TALLEST;
        return new int[]{width, height};
    }
}
