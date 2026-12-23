package com.safebrowser;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class DataUrlTest {
    @Test public void base64() {
        DataUrl d = DataUrl.parse("data:image/png;base64,aGVsbG8=");
        assertEquals("image/png", d.mime);
        assertTrue(d.base64);
        assertEquals("hello", new String(d.bytes(), StandardCharsets.UTF_8));
    }

    @Test public void plainTextAndParameters() {
        DataUrl d = DataUrl.parse("data:Text/CSV;charset=utf-8,a%2Cb%0A1,2");
        assertEquals("text/csv", d.mime);
        assertFalse(d.base64);
        assertEquals("a,b\n1,2", new String(d.bytes(), StandardCharsets.UTF_8));
        assertEquals("ก", new String(DataUrl.parse("data:,ก").bytes(), StandardCharsets.UTF_8));
    }

    @Test public void noTypeMeansTextPlain() {
        assertEquals("text/plain", DataUrl.parse("data:,hi").mime);
        assertEquals("text/plain", DataUrl.parse("data:;base64,aGk=").mime);
        assertEquals("text/plain", DataUrl.parse("data:<script>,hi").mime);
    }

    @Test public void base64WithSpacesAndEscapes() {
        assertEquals("hello", new String(DataUrl.parse("data:;base64,aGVs%0AbG8%3D").bytes(), StandardCharsets.UTF_8));
        assertEquals("hello", new String(DataUrl.parse("DATA:;BASE64,aGVs bG8=").bytes(), StandardCharsets.UTF_8));
    }

    @Test public void notDataUrls() {
        assertNull(DataUrl.parse(null));
        assertNull(DataUrl.parse("https://a.com"));
        assertNull(DataUrl.parse("data:text/plain"));
    }

    @Test(expected = IllegalArgumentException.class) public void brokenBase64() {
        DataUrl.parse("data:;base64,@@@").bytes();
    }

    @Test public void sizeWithoutDecoding() {
        assertEquals(6, DataUrl.parse("data:;base64,aGVsbG8=").size());
        assertEquals(2, DataUrl.parse("data:,hi").size());
    }
}
