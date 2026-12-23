package com.safebrowser;

import static org.junit.Assert.*;

import com.safebrowser.RedirectRules.Nav;
import com.safebrowser.RedirectRules.Verdict;

import java.util.Set;

import org.junit.Test;

public class RedirectRulesTest {
    private static final Set<String> NEWS = Set.of("news.com");

    @Test public void aTapPicksOnlyWhatIsUnderTheFinger() {
        assertTrue(RedirectRules.picked(true, false, NEWS, "news.com"));
        assertFalse(RedirectRules.picked(true, false, NEWS, "ads.net")); // the page sent the tap somewhere else
        assertFalse(RedirectRules.picked(false, false, NEWS, "news.com")); // a script, not a tap
        assertFalse(RedirectRules.picked(true, true, NEWS, "news.com")); // a server redirect is never a tap
        assertFalse(RedirectRules.picked(true, false, null, "news.com")); // no tap in the last few seconds
    }

    @Test public void sameSiteNeverNeedsACheck() {
        assertFalse(RedirectRules.needsCheck("news.com", "news.com", false, false, null, false));
        assertFalse(RedirectRules.needsCheck("news.com", "news.com", true, false, null, false));
    }

    @Test public void aPageWithNoSiteYetGoesAnywhere() {
        // a new tab's first page, or about:blank
        assertFalse(RedirectRules.needsCheck("", "news.com", false, false, null, false));
    }

    @Test public void anotherSiteWithoutAPickIsChecked() {
        assertTrue(RedirectRules.needsCheck("news.com", "ads.net", false, false, null, false));
        assertTrue(RedirectRules.needsCheck("news.com", "ads.net", true, false, "other.com", false));
        // a page that has no host is another site too
        assertTrue(RedirectRules.needsCheck("news.com", "", false, false, null, false));
    }

    @Test public void thePickedSiteGoesStraightThere() {
        assertFalse(RedirectRules.needsCheck("news.com", "ads.net", false, true, null, false));
    }

    @Test public void redirectsPassForTheTappedSiteOrAnAppLoad() {
        assertFalse(RedirectRules.needsCheck("news.com", "shop.com", true, false, "shop.com", false));
        assertFalse(RedirectRules.needsCheck("news.com", "shop.com", true, false, null, true));
        // without a redirect, neither one lets a script jump through
        assertTrue(RedirectRules.needsCheck("news.com", "shop.com", false, false, "shop.com", false));
        assertTrue(RedirectRules.needsCheck("news.com", "shop.com", false, false, null, true));
    }

    @Test public void hopsStopAtTheFirstBlock() {
        assertEquals(Verdict.GO, RedirectRules.hop(true, false, false));
        assertEquals(Verdict.BLOCK_APP, RedirectRules.hop(false, true, true));
        assertEquals(Verdict.BLOCK_USER, RedirectRules.hop(true, true, true));
        assertEquals(Verdict.BLOCK_AD, RedirectRules.hop(true, false, true));
    }

    @Test public void landing() {
        assertEquals(Verdict.GO, RedirectRules.landing(Set.of("news.com", "shop.com"), "shop.com", true, false));
        // picked sites go ahead even while another question is up
        assertEquals(Verdict.GO, RedirectRules.landing(NEWS, "news.com", true, true));
        assertEquals(Verdict.ASK, RedirectRules.landing(NEWS, "ads.net", true, false));
        assertEquals(Verdict.DROP, RedirectRules.landing(NEWS, "ads.net", true, true));
        assertEquals(Verdict.DROP, RedirectRules.landing(NEWS, "", false, false));
    }

    private static Nav nav(String site, int index, int size, String forward) {
        return new Nav(site, index, size, forward);
    }

    @Test public void aFormThatSendsTheTabToAnotherSite() {
        Nav before = nav("shop.com", 2, 3, null), now = nav("pay.com", 3, 4, null);
        assertTrue(RedirectRules.postedAway("https://pay.com/3ds", "https://pay.com/3ds", before, now));
        // the page the POST went to, with a fragment added on the way
        assertTrue(RedirectRules.postedAway("https://pay.com/3ds", "https://pay.com/3ds#done", before, now));
    }

    @Test public void formsThatStayOrLandElsewhereAreLeftAlone() {
        Nav before = nav("shop.com", 2, 3, null);
        assertFalse(RedirectRules.postedAway(null, "https://pay.com/", before, nav("pay.com", 3, 4, null))); // no POST
        assertFalse(RedirectRules.postedAway("https://pay.com/a", "https://pay.com/b", before, nav("pay.com", 3, 4, null)));
        assertFalse(RedirectRules.postedAway("https://shop.com/cart", "https://shop.com/cart", before, nav("shop.com", 3, 4, null)));
        assertFalse(RedirectRules.postedAway("https://pay.com/", "https://pay.com/", null, nav("pay.com", 0, 1, null))); // first page
        assertFalse(RedirectRules.postedAway("https://pay.com/", "https://pay.com/", nav("", 0, 1, null), nav("pay.com", 1, 2, null)));
        assertFalse(RedirectRules.postedAway("about:blank", "about:blank", before, nav("", 3, 4, null)));
    }

    @Test public void backAndForwardSendTheFormAgainOnPurpose() {
        // back onto a page that came from a form
        assertFalse(RedirectRules.postedAway("https://pay.com/", "https://pay.com/", nav("shop.com", 3, 4, null), nav("pay.com", 2, 4, null)));
        // forward onto it: same history length, and the URL was the one ahead
        assertFalse(RedirectRules.postedAway("https://pay.com/", "https://pay.com/",
                nav("shop.com", 2, 4, "https://pay.com/"), nav("pay.com", 3, 4, null)));
        // a new page at the same index is no forward step
        assertTrue(RedirectRules.postedAway("https://pay.com/", "https://pay.com/",
                nav("shop.com", 2, 4, "https://other.com/"), nav("pay.com", 3, 4, null)));
    }

    @Test public void alwaysGoLetsItsOwnPairLand() {
        AlwaysGo always = new AlwaysGo();
        always.add("news.com", "shop.com");
        assertEquals(Verdict.GO, RedirectRules.landing(NEWS, "news.com", "shop.com", true, false, always));
        // even while another question is up, like a picked site
        assertEquals(Verdict.GO, RedirectRules.landing(NEWS, "news.com", "shop.com", true, true, always));
        // another source, the other direction, or another destination still asks
        assertEquals(Verdict.ASK, RedirectRules.landing(Set.of("other.com"), "other.com", "shop.com", true, false, always));
        assertEquals(Verdict.ASK, RedirectRules.landing(Set.of("shop.com"), "shop.com", "news.com", true, false, always));
        assertEquals(Verdict.ASK, RedirectRules.landing(NEWS, "news.com", "ads.net", true, false, always));
        // a page with no host has no pair
        assertEquals(Verdict.DROP, RedirectRules.landing(NEWS, "news.com", "", false, false, always));
        // no pairs at all is the old rule
        assertEquals(Verdict.ASK, RedirectRules.landing(NEWS, "news.com", "shop.com", true, false, null));
    }

    @Test public void alwaysGoAfterAPostButABlockStillWins() {
        assertEquals(Verdict.GO, RedirectRules.afterPost(false, false, false, true, false));
        assertEquals(Verdict.GO, RedirectRules.afterPost(false, false, false, true, true));
        assertEquals(Verdict.BLOCK_USER, RedirectRules.afterPost(true, false, false, true, false));
        assertEquals(Verdict.BLOCK_AD, RedirectRules.afterPost(false, true, false, true, false));
        assertEquals(Verdict.ASK, RedirectRules.afterPost(false, false, false, false, false));
    }

    @Test public void afterPost() {
        assertEquals(Verdict.BLOCK_USER, RedirectRules.afterPost(true, true, true, true));
        assertEquals(Verdict.BLOCK_AD, RedirectRules.afterPost(false, true, true, true));
        assertEquals(Verdict.GO, RedirectRules.afterPost(false, false, true, true));
        assertEquals(Verdict.DROP, RedirectRules.afterPost(false, false, false, true));
        assertEquals(Verdict.ASK, RedirectRules.afterPost(false, false, false, false));
    }
}
