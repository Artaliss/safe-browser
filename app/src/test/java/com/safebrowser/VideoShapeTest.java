package com.safebrowser;

import static org.junit.Assert.*;

import org.junit.Test;

public class VideoShapeTest {
    @Test public void readsTheScriptsAnswer() {
        VideoShape s = VideoShape.parse("[1920,1080,true]");
        assertEquals(1920, s.width);
        assertEquals(1080, s.height);
        assertTrue(s.playing);
        assertFalse(VideoShape.parse("[640, 360, false]").playing);
        assertEquals(1081, VideoShape.parse("[1920.4,1080.6,false]").height); // a size may come back as a decimal
    }

    @Test public void anythingElseIsUnknown() {
        for (String a : new String[]{null, "null", "", "[]", "[1,2]", "[a,b,true]", "{\"w\":1}", "[1,2,true,4]"}) {
            VideoShape s = VideoShape.parse(a);
            assertFalse(a, s.known());
            assertFalse(a, s.playing);
        }
    }

    // a video whose size the page doesn't know yet can still be playing
    @Test public void noSizeYetStillTellsWhetherItPlays() {
        VideoShape s = VideoShape.parse("[0,0,true]");
        assertFalse(s.known());
        assertTrue(s.playing);
        assertFalse(VideoShape.parse("[-5,10,true]").known());
    }

    @Test public void onlyAWideVideoTurnsTheScreen() {
        assertTrue(VideoShape.parse("[1920,1080,true]").landscape());
        assertFalse(VideoShape.parse("[1080,1920,true]").landscape()); // a phone video stays as the phone is held
        assertFalse(VideoShape.parse("[500,500,true]").landscape());
        assertFalse(VideoShape.parse("[0,0,true]").landscape()); // unknown: wait for the size
    }

    @Test public void pictureInPictureStaysInsideAndroidsLimits() {
        assertArrayEquals(new int[]{1920, 1080}, VideoShape.parse("[1920,1080,true]").pipRatio());
        assertArrayEquals(new int[]{16, 9}, VideoShape.UNKNOWN.pipRatio());
        for (String a : new String[]{"[5000,100,true]", "[100,5000,true]", "[2390,1000,true]", "[1000,2390,true]"}) {
            int[] r = VideoShape.parse(a).pipRatio();
            float ratio = (float) r[0] / r[1];
            assertTrue(a, ratio <= 2.39f && ratio >= 1 / 2.39f + 0.001f);
        }
    }
}
