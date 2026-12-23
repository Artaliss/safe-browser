package com.safebrowser;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

public class SiteTextSizeTest {
    @Test public void keepsOneSizePerSite() throws Exception {
        JSONObject sizes = new JSONObject();
        assertEquals(100, SiteTextSize.get(sizes, "example.co.th"));
        SiteTextSize.set(sizes, "example.co.th", 130);
        assertEquals(130, SiteTextSize.get(sizes, "example.co.th"));
        assertEquals(100, SiteTextSize.get(sizes, "other.com"));
        // back to 100 leaves nothing behind
        SiteTextSize.set(sizes, "example.co.th", 100);
        assertEquals(0, sizes.length());
        assertEquals(100, SiteTextSize.get(sizes, null));
    }

    @Test public void oddSavedValuesCountAsDefault() throws Exception {
        JSONObject sizes = new JSONObject("{\"a.com\": 5, \"b.com\": 9000, \"c.com\": \"big\", \"d.com\": 150}");
        assertEquals(100, SiteTextSize.get(sizes, "a.com"));
        assertEquals(100, SiteTextSize.get(sizes, "b.com"));
        assertEquals(100, SiteTextSize.get(sizes, "c.com"));
        assertEquals(150, SiteTextSize.get(sizes, "d.com"));
    }

    @Test public void zoomScalesThePhonesOwnSize() {
        assertEquals(130, SiteTextSize.zoom(100, 130));
        assertEquals(150, SiteTextSize.zoom(115, 130));
        assertEquals(115, SiteTextSize.zoom(115, 100));
        assertEquals(10, SiteTextSize.zoom(1, 70));
    }

    @Test public void dialogRows() {
        String[] labels = SiteTextSize.labels();
        assertEquals(SiteTextSize.CHOICES.length, labels.length);
        assertEquals("100%", labels[SiteTextSize.choiceOf(100)]);
        assertEquals("130%", labels[SiteTextSize.choiceOf(135)]);
        assertEquals("70%", labels[SiteTextSize.choiceOf(10)]);
        assertEquals("200%", labels[SiteTextSize.choiceOf(999)]);
    }
}
