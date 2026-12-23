package com.safebrowser;

import static org.junit.Assert.*;

import java.io.IOException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;

public class HideRulesTest {
    @BeforeClass public static void setUp() throws IOException {
        TestHosts.setUp();
    }

    @Test public void plainSelectorsPass() {
        assertTrue(HideRules.safeSelector("body > div.ad:nth-of-type(2)"));
        assertTrue(HideRules.safeSelector("#banner"));
        assertTrue(HideRules.safeSelector("[data-x=\"a b\"]"));
        assertTrue(HideRules.safeSelector(""));
    }

    // any of these could end the rule and start CSS of the page's choosing
    @Test public void selectorsThatCouldEscapeAreRefused() {
        assertFalse(HideRules.safeSelector("div{}body{display:none}"));
        assertFalse(HideRules.safeSelector("div}"));
        assertFalse(HideRules.safeSelector("a;b"));
        assertFalse(HideRules.safeSelector("@import url(x)"));
    }

    @Test public void cssSkipsRefusedRules() {
        String css = HideRules.css(new JSONArray().put("#ad").put("x{}y").put(".box"));
        assertTrue(css.startsWith("ins.adsbygoogle{display:none!important}"));
        assertTrue(css.endsWith("#ad{display:none!important}.box{display:none!important}"));
        assertFalse(css.contains("x{}y"));
    }

    // where the user turned the ad lists off, only the site's own rules are left
    @Test public void cssWithoutCommonRules() {
        assertEquals("#ad{display:none!important}", HideRules.css(new JSONArray().put("#ad"), false));
        assertEquals(HideRules.css(new JSONArray().put("#ad")), HideRules.css(new JSONArray().put("#ad"), true));
    }

    @Test public void oldRulesAreKeyedBySite() throws JSONException {
        JSONObject old = new JSONObject()
                .put("www.abc.to", new JSONArray().put("#a").put("#b"))
                .put("abc.to", new JSONArray().put("#b").put("#c"))
                .put("news.sanook.co.th", new JSONArray().put(".x"))
                .put("broken", "not a list");
        JSONObject now = HideRules.bySite(old);
        assertEquals(2, now.length());
        // the order of the merged list depends on the order of the keys, so only its contents are checked
        JSONArray abc = now.getJSONArray("abc.to");
        assertEquals(3, abc.length());
        java.util.Set<String> got = new java.util.HashSet<>();
        for (int i = 0; i < abc.length(); i++) got.add(abc.getString(i));
        assertEquals(java.util.Set.of("#a", "#b", "#c"), got);
        assertEquals(".x", now.getJSONArray("sanook.co.th").getString(0));
    }
}
