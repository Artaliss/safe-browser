package com.safebrowser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

// CSS selectors for page parts to hide: a few common ad slots on every site, and the ones the user picked,
// kept per site.
final class HideRules {
    private HideRules() {
    }

    // Common ad slots, hidden on every site (each its own rule so one selector the engine rejects can't void the rest)
    private static final String[] GENERIC_HIDE = {"ins.adsbygoogle", ".adsbygoogle", "[id^=div-gpt-ad]", "[id^=google_ads_iframe]",
            "[data-ad-slot]", "[data-ad-unit]", "[data-google-query-id]", "amp-ad", "amp-embed", "[id^=taboola]", ".OUTBRAIN",
            ".ad-banner", ".banner-ad", ".ads-banner", ".adsbox", ".ad-container", ".ad_container", "[id^=ad-slot]",
            "[class^=ad-slot]", "[aria-label=Advertisement]", "[aria-label=โฆษณา]"};
    private static final String HIDE = "{display:none!important}";
    private static final String GENERIC_CSS;

    static {
        StringBuilder css = new StringBuilder();
        for (String sel : GENERIC_HIDE) css.append(sel).append(HIDE);
        GENERIC_CSS = css.toString();
    }

    // The page answers the picker itself and can answer anything, so a rule that could close the selector
    // and start CSS of its own ({ } ; @) is refused.
    static boolean safeSelector(String s) {
        for (int i = 0; i < s.length(); i++) if ("{};@".indexOf(s.charAt(i)) >= 0) return false;
        return true;
    }

    // the style sheet for a site: the common rules, then the site's own, skipping any that aren't safe
    static String css(JSONArray selectors) {
        return css(selectors, true);
    }

    // common is false on a site where the user turned the ad lists off
    static String css(JSONArray selectors, boolean common) {
        StringBuilder css = new StringBuilder(common ? GENERIC_CSS : "");
        for (int i = 0; i < selectors.length(); i++) if (safeSelector(selectors.optString(i))) css.append(selectors.optString(i)).append(HIDE);
        return css.toString();
    }

    // Rules saved before the Public Suffix List could be keyed by a host or by a site the old guess got wrong.
    // This keys them all by site, merging lists that land on the same site, each selector once.
    static JSONObject bySite(JSONObject rules) {
        JSONObject bySite = new JSONObject();
        try {
            for (Iterator<String> keys = rules.keys(); keys.hasNext(); ) {
                String key = keys.next();
                JSONArray from = rules.optJSONArray(key);
                if (from == null) continue;
                String site = Hosts.baseDomain(key);
                JSONArray to = bySite.optJSONArray(site);
                if (to == null) bySite.put(site, to = new JSONArray());
                Set<String> have = new HashSet<>();
                for (int i = 0; i < to.length(); i++) have.add(to.optString(i));
                for (int i = 0; i < from.length(); i++) if (have.add(from.optString(i))) to.put(from.optString(i));
            }
        } catch (JSONException e) {
            return rules;
        }
        return bySite;
    }
}
