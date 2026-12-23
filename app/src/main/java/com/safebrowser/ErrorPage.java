package com.safebrowser;

import android.net.http.SslError;
import android.webkit.WebViewClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * The Thai pages a tab shows instead of a raw "net::ERR_..." when its page cannot be shown: no internet, a
 * site that cannot be found, does not answer or refuses, a bad certificate, an http:// page, a site on the
 * user's block list, or a tab held after its page crashed twice.
 *
 * Make a Spec with one of the factories (forLoadError, forSsl, cleartext, blocked, held), then build() turns
 * it into HTML from res/raw/error_page.html. Buttons are safebrowser:// links (AppAction) for the app to catch.
 * A certificate problem never gets a button that opens the page anyway.
 *
 * The text comes from strings.xml through text (Context.getString in the app). The WebViewClient.ERROR_*,
 * SslError.SSL_* and R.string values are compile-time ints, so this stays plain Java for unit tests.
 */
final class ErrorPage {
    enum Kind { OFFLINE, DNS, TIMEOUT, REFUSED, SSL, CLEARTEXT, BLOCKED, HELD, REDIRECT_LOOP, UNSAFE, BAD_URL, GENERIC }

    private static final int MAX_URL = 300, MAX_DETAIL = 200;

    private ErrorPage() {}

    /** One button: an AppAction name and its label. The first button of a page is the main one. */
    static final class Button {
        final String action, label;

        Button(String action, String label) {
            this.action = action;
            this.label = label;
        }
    }

    /** What one error page says and offers. */
    static final class Spec {
        final Kind kind;
        final String url;     // the page that failed, as the tab had it
        final String title;   // plain text
        final String message; // plain text
        final String detail;  // the WebView's own description, for the curious; may be ""
        final List<Button> buttons;

        Spec(Kind kind, String url, String title, String message, String detail, List<Button> buttons) {
            this.kind = kind;
            this.url = url == null ? "" : url;
            this.title = title;
            this.message = message;
            this.detail = detail == null ? "" : detail;
            this.buttons = Collections.unmodifiableList(buttons);
        }

        /** The actions this page's buttons may ask for. */
        List<String> actions() {
            List<String> names = new ArrayList<>();
            for (Button b : buttons) names.add(b.action);
            return names;
        }
    }

    /**
     * Which page fits an onReceivedError for the main frame. errorCode is WebResourceError.getErrorCode(),
     * description its getDescription() ("net::ERR_NAME_NOT_RESOLVED"), online whether the phone has a
     * network at all. The WebView reports no internet as a failed host lookup, so description and online
     * tell the two apart.
     */
    static Kind classify(int errorCode, String description, boolean online) {
        String d = description == null ? "" : description.toUpperCase(Locale.ROOT);
        Kind k;
        if (d.contains("ERR_INTERNET_DISCONNECTED")) return Kind.OFFLINE;
        else if (d.contains("ERR_CLEARTEXT_NOT_PERMITTED")) return Kind.CLEARTEXT;
        else if (d.contains("ERR_CERT_") || d.contains("ERR_SSL_")) return Kind.SSL;
        else if (d.contains("ERR_NAME_NOT_RESOLVED") || d.contains("ERR_NAME_RESOLUTION_FAILED")) k = Kind.DNS;
        else if (d.contains("ERR_CONNECTION_TIMED_OUT") || d.contains("ERR_TIMED_OUT")) k = Kind.TIMEOUT;
        else if (d.contains("ERR_CONNECTION_REFUSED") || d.contains("ERR_ADDRESS_UNREACHABLE")) k = Kind.REFUSED;
        else if (d.contains("ERR_TOO_MANY_REDIRECTS")) return Kind.REDIRECT_LOOP;
        else {
            switch (errorCode) {
                case WebViewClient.ERROR_HOST_LOOKUP: k = Kind.DNS; break;
                case WebViewClient.ERROR_TIMEOUT: k = Kind.TIMEOUT; break;
                case WebViewClient.ERROR_CONNECT: k = Kind.REFUSED; break;
                case WebViewClient.ERROR_FAILED_SSL_HANDSHAKE: return Kind.SSL;
                case WebViewClient.ERROR_REDIRECT_LOOP: return Kind.REDIRECT_LOOP;
                case WebViewClient.ERROR_UNSAFE_RESOURCE: return Kind.UNSAFE;
                case WebViewClient.ERROR_BAD_URL:
                case WebViewClient.ERROR_UNSUPPORTED_SCHEME: return Kind.BAD_URL;
                default: k = Kind.GENERIC;
            }
        }
        return online ? k : Kind.OFFLINE; // without a network, any of these is really "no internet"
    }

    /**
     * Errors that need no page: ERR_ABORTED means the load was stopped on purpose (the user pressed stop,
     * the app took over the link, or it became a download), and the tab should keep what it shows.
     */
    static boolean ignorable(String description) {
        return description != null && description.toUpperCase(Locale.ROOT).contains("ERR_ABORTED");
    }

    static Spec forLoadError(IntFunction<String> text, int errorCode, String description, boolean online, String url) {
        Kind kind = classify(errorCode, description, online);
        String host = ReaderPage.host(url), detail = Html.oneLine(description, MAX_DETAIL);
        Page p = new Page(text, host);
        switch (kind) {
            case OFFLINE:
                return p.spec(kind, url, R.string.error_offline_title, R.string.error_offline_message, detail,
                        AppAction.CACHE, R.string.error_btn_cache, AppAction.RETRY, R.string.error_btn_retry);
            case DNS:
                return p.spec(kind, url, R.string.error_dns_title, R.string.error_dns_message, detail,
                        AppAction.RETRY, R.string.error_btn_retry);
            case TIMEOUT:
                return p.spec(kind, url, R.string.error_timeout_title, R.string.error_timeout_message, detail,
                        AppAction.RETRY, R.string.error_btn_retry, AppAction.CACHE, R.string.error_btn_cache);
            case REFUSED:
                return p.spec(kind, url, R.string.error_refused_title, R.string.error_refused_message, detail,
                        AppAction.RETRY, R.string.error_btn_retry);
            case SSL:
                return ssl(text, -1, url, detail);
            case CLEARTEXT:
                return cleartext(text, url);
            case REDIRECT_LOOP:
                return p.spec(kind, url, R.string.error_redirect_title, R.string.error_redirect_message, detail,
                        AppAction.RETRY, R.string.error_btn_retry);
            case UNSAFE:
                return p.spec(kind, url, R.string.error_unsafe_title, R.string.error_unsafe_message, detail,
                        AppAction.BACK, R.string.error_btn_back);
            case BAD_URL:
                return p.spec(kind, url, R.string.error_bad_url_title, R.string.error_bad_url_message, detail,
                        AppAction.BACK, R.string.error_btn_back);
            default:
                return p.spec(kind, url, R.string.error_generic_title, R.string.error_generic_message, detail,
                        AppAction.RETRY, R.string.error_btn_retry);
        }
    }

    /** For onReceivedSslError, after handler.cancel(). primaryError is SslError.getPrimaryError(). */
    static Spec forSsl(IntFunction<String> text, int primaryError, String url) {
        return ssl(text, primaryError, url, "");
    }

    private static Spec ssl(IntFunction<String> text, int primaryError, String url, String detail) {
        int why;
        boolean clock = false, wifi = false;
        switch (primaryError) {
            case SslError.SSL_NOTYETVALID: why = R.string.error_ssl_not_yet; clock = true; break;
            case SslError.SSL_EXPIRED: why = R.string.error_ssl_expired; clock = true; break;
            case SslError.SSL_IDMISMATCH: why = R.string.error_ssl_mismatch; wifi = true; break;
            case SslError.SSL_UNTRUSTED: why = R.string.error_ssl_untrusted; wifi = true; break;
            case SslError.SSL_DATE_INVALID: why = R.string.error_ssl_date; clock = true; break;
            default: why = R.string.error_ssl_failed; wifi = true;
        }
        Page p = new Page(text, ReaderPage.host(url));
        String message = p.say(why) + " " + text.apply(R.string.error_ssl_why)
                + (clock ? " " + text.apply(R.string.error_ssl_clock) : "")
                + (wifi ? " " + text.apply(R.string.error_ssl_wifi) : "");
        // no button opens the page anyway: back first, and a retry for when the clock or the Wi-Fi is fixed
        return new Spec(Kind.SSL, url, text.apply(R.string.error_ssl_title), message, detail,
                p.buttons(AppAction.BACK, R.string.error_btn_back, AppAction.RETRY, R.string.error_btn_retry));
    }

    /** An http:// page, which the app does not load (usesCleartextTraffic is off). */
    static Spec cleartext(IntFunction<String> text, String url) {
        Page p = new Page(text, ReaderPage.host(url));
        List<Button> b = httpsOf(url) != null
                ? p.buttons(AppAction.HTTPS, R.string.error_btn_https, AppAction.BACK, R.string.error_btn_back)
                : p.buttons(AppAction.BACK, R.string.error_btn_back);
        return new Spec(Kind.CLEARTEXT, url, text.apply(R.string.error_cleartext_title), p.say(R.string.error_cleartext_message), "", b);
    }

    /** A page on the user's block list. site is the entry that matched, such as "example.com". */
    static Spec blocked(IntFunction<String> text, String url, String site) {
        Page p = new Page(text, site == null || site.isEmpty() ? ReaderPage.host(url) : site);
        return p.spec(Kind.BLOCKED, url, R.string.error_blocked_title, R.string.error_blocked_message, "",
                AppAction.BACK, R.string.error_btn_back, AppAction.UNBLOCK, R.string.error_btn_unblock);
    }

    /** A tab whose page lost its renderer twice in a row, so the app stopped loading it. */
    static Spec held(IntFunction<String> text, String url) {
        return new Page(text, "").spec(Kind.HELD, url, R.string.error_held_title, R.string.error_held_message, "",
                AppAction.RETRY, R.string.error_btn_reload, AppAction.CLOSE, R.string.error_btn_close);
    }

    /**
     * The page as one HTML string. token is AppAction.newToken(), kept beside the tab to check the buttons'
     * links against; nonce is Html.newNonce(). Both are new for every page.
     */
    static String build(String template, Spec s, String token, boolean dark, String nonce) {
        StringBuilder actions = new StringBuilder();
        for (int i = 0; i < s.buttons.size(); i++) {
            Button b = s.buttons.get(i);
            String target = b.action.equals(AppAction.HTTPS) ? httpsOf(s.url) : s.url;
            actions.append("<a class=\"button").append(i == 0 ? " primary" : "").append("\" href=\"")
                    .append(Html.escape(AppAction.url(b.action, token, target))).append("\">")
                    .append(Html.escape(b.label)).append("</a>");
        }
        Map<String, String> v = new HashMap<>();
        v.put("nonce", Html.checkNonce(nonce));
        v.put("theme", dark ? "dark" : "light");
        v.put("title", Html.escape(s.title));
        v.put("message", Html.escape(s.message));
        v.put("url", Html.escape(Html.oneLine(s.url, MAX_URL)));
        v.put("actions", actions.toString());
        v.put("detail", Html.escape(s.detail));
        return Html.fill(template, v);
    }

    /** The https:// form of an http:// address, or null when it is not one. */
    static String httpsOf(String url) {
        return url != null && url.regionMatches(true, 0, "http://", 0, 7) ? "https://" + url.substring(7) : null;
    }

    // The text of one page, with the host it is about.
    private static final class Page {
        private final IntFunction<String> text;
        private final String host;

        Page(IntFunction<String> text, String host) {
            this.text = text;
            this.host = host == null ? "" : Html.oneLine(host, 80);
        }

        // A message with the host in its %1$s: " example.com " between Thai words, or "เว็บนี้" when there is none.
        String say(int message) {
            String who = host.isEmpty() ? text.apply(R.string.error_this_site) : " " + host + " ";
            return String.format(Locale.ROOT, text.apply(message), who).replaceAll(" {2,}", " ").trim();
        }

        Spec spec(Kind kind, String url, int title, int message, String detail, Object... actionThenLabel) {
            return new Spec(kind, url, text.apply(title), say(message), detail, buttons(actionThenLabel));
        }

        List<Button> buttons(Object... actionThenLabel) {
            List<Button> list = new ArrayList<>();
            for (int i = 0; i < actionThenLabel.length; i += 2)
                list.add(new Button((String) actionThenLabel[i], text.apply((Integer) actionThenLabel[i + 1])));
            return list;
        }
    }
}
