package com.safebrowser;

import android.net.http.SslError;
import android.webkit.WebViewClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Thai pages a tab shows instead of a raw "net::ERR_..." when its page cannot be shown: no internet, a
 * site that cannot be found, does not answer or refuses, a bad certificate, an http:// page, a site on the
 * user's block list, or a tab held after its page crashed twice.
 *
 * Make a Spec with one of the factories (forLoadError, forSsl, cleartext, blocked, held), then build() turns
 * it into HTML from res/raw/error_page.html. Buttons are safebrowser:// links (AppAction) for the app to catch.
 * A certificate problem never gets a button that opens the page anyway.
 *
 * The WebViewClient.ERROR_* and SslError.SSL_* constants are compile-time ints, so this stays plain Java
 * for unit tests.
 */
final class ErrorPage {
    enum Kind { OFFLINE, DNS, TIMEOUT, REFUSED, SSL, CLEARTEXT, BLOCKED, HELD, REDIRECT_LOOP, UNSAFE, BAD_URL, GENERIC }

    private static final int MAX_URL = 300, MAX_DETAIL = 200;

    private ErrorPage() {}

    /** One button: an AppAction name and its Thai label. The first button of a page is the main one. */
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
        final String title;   // Thai, plain text
        final String message; // Thai, plain text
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

    static Spec forLoadError(int errorCode, String description, boolean online, String url) {
        Kind kind = classify(errorCode, description, online);
        String host = ReaderPage.host(url), detail = Html.oneLine(description, MAX_DETAIL);
        switch (kind) {
            case OFFLINE:
                return new Spec(kind, url, "ไม่ได้ต่ออินเทอร์เน็ต",
                        "เครื่องนี้ยังไม่ได้ต่อเน็ต เปิด Wi-Fi หรือเน็ตมือถือแล้วกดลองใหม่ ถ้าเคยเปิดหน้านี้มาก่อน อาจเปิดจากแคชได้",
                        detail, buttons(AppAction.CACHE, "เปิดจากแคช", AppAction.RETRY, "ลองใหม่"));
            case DNS:
                return new Spec(kind, url, "หาเว็บนี้ไม่เจอ",
                        say("ไม่พบ@ ชื่อเว็บอาจพิมพ์ผิด หรือเว็บปิดไปแล้ว", host),
                        detail, buttons(AppAction.RETRY, "ลองใหม่"));
            case TIMEOUT:
                return new Spec(kind, url, "เว็บตอบช้าเกินไป",
                        say("รอ@นานแล้วยังไม่ตอบ เว็บอาจมีคนเข้าเยอะ หรือเน็ตช้าอยู่", host),
                        detail, buttons(AppAction.RETRY, "ลองใหม่", AppAction.CACHE, "เปิดจากแคช"));
            case REFUSED:
                return new Spec(kind, url, "เชื่อมต่อเว็บไม่ได้",
                        say("@ไม่รับการเชื่อมต่อ เว็บอาจปิดปรับปรุงอยู่ หรือเน็ตที่ใช้บล็อกเว็บนี้ไว้", host),
                        detail, buttons(AppAction.RETRY, "ลองใหม่"));
            case SSL:
                return ssl(-1, url, detail);
            case CLEARTEXT:
                return cleartext(url);
            case REDIRECT_LOOP:
                return new Spec(kind, url, "เว็บส่งต่อวนไม่จบ",
                        say("@ส่งต่อไปหน้าอื่นวนไปมาจนโหลดไม่ได้ ลองใหม่อีกทีภายหลัง", host),
                        detail, buttons(AppAction.RETRY, "ลองใหม่"));
            case UNSAFE:
                return new Spec(kind, url, "เว็บนี้อาจเป็นอันตราย",
                        say("Google Safe Browsing แจ้งว่า@อาจหลอกเอาข้อมูลหรือปล่อยมัลแวร์ แอปจึงไม่เปิดให้", host),
                        detail, buttons(AppAction.BACK, "กลับ"));
            case BAD_URL:
                return new Spec(kind, url, "เปิดที่อยู่นี้ไม่ได้",
                        "ที่อยู่เว็บนี้ไม่ถูกต้อง หรือเป็นลิงก์แบบที่แอปเปิดไม่ได้",
                        detail, buttons(AppAction.BACK, "กลับ"));
            default:
                return new Spec(kind, url, "เปิดหน้านี้ไม่ได้", say("โหลด@ไม่สำเร็จ ลองใหม่อีกครั้ง", host),
                        detail, buttons(AppAction.RETRY, "ลองใหม่"));
        }
    }

    /** For onReceivedSslError, after handler.cancel(). primaryError is SslError.getPrimaryError(). */
    static Spec forSsl(int primaryError, String url) {
        return ssl(primaryError, url, "");
    }

    private static Spec ssl(int primaryError, String url, String detail) {
        String host = ReaderPage.host(url), why;
        boolean clock = false, wifi = false;
        switch (primaryError) {
            case SslError.SSL_NOTYETVALID:
                why = "ใบรับรองความปลอดภัยของ@ยังไม่ถึงวันเริ่มใช้";
                clock = true;
                break;
            case SslError.SSL_EXPIRED:
                why = "ใบรับรองความปลอดภัยของ@หมดอายุแล้ว";
                clock = true;
                break;
            case SslError.SSL_IDMISMATCH:
                why = "ใบรับรองที่ได้มาไม่ใช่ของ@ อาจมีคนดักกลางทาง หรือเว็บตั้งค่าผิด";
                wifi = true;
                break;
            case SslError.SSL_UNTRUSTED:
                why = "ใบรับรองของ@ออกโดยผู้ที่เครื่องนี้ไม่เชื่อถือ";
                wifi = true;
                break;
            case SslError.SSL_DATE_INVALID:
                why = "วันที่ในใบรับรองของ@ใช้ไม่ได้";
                clock = true;
                break;
            default:
                why = "เชื่อมต่อแบบเข้ารหัสกับ@ไม่สำเร็จ";
                wifi = true;
        }
        String message = say(why, host) + " แอปจึงไม่เปิดหน้านี้ เพราะยืนยันไม่ได้ว่าเป็นเว็บตัวจริง ข้อมูลที่ส่งไปอาจถูกคนอื่นอ่านได้"
                + (clock ? " ถ้าวันเวลาในเครื่องตั้งไว้ผิด ให้แก้แล้วกดลองใหม่" : "")
                + (wifi ? " ถ้าใช้ Wi-Fi สาธารณะ อาจต้องล็อกอิน Wi-Fi ก่อนแล้วกดลองใหม่" : "");
        // no button opens the page anyway: back first, and a retry for when the clock or the Wi-Fi is fixed
        return new Spec(Kind.SSL, url, "การเชื่อมต่อไม่ปลอดภัย", message, detail,
                buttons(AppAction.BACK, "กลับ", AppAction.RETRY, "ลองใหม่"));
    }

    /** An http:// page, which the app does not load (usesCleartextTraffic is off). */
    static Spec cleartext(String url) {
        List<Button> b = new ArrayList<>();
        if (httpsOf(url) != null) b.add(new Button(AppAction.HTTPS, "เปิดแบบ https"));
        b.add(new Button(AppAction.BACK, "กลับ"));
        return new Spec(Kind.CLEARTEXT, url, "หน้านี้ไม่ได้เข้ารหัส",
                say("@ใช้ http ที่ไม่เข้ารหัส คนในเน็ตเดียวกันดูหรือแก้ข้อมูลระหว่างทางได้ แอปจึงไม่เปิดให้ ถ้าเว็บนี้มีแบบ https ก็ลองเปิดแบบนั้นแทน",
                        ReaderPage.host(url)), "", b);
    }

    /** A page on the user's block list. site is the entry that matched, such as "example.com". */
    static Spec blocked(String url, String site) {
        String name = site == null || site.isEmpty() ? ReaderPage.host(url) : site;
        return new Spec(Kind.BLOCKED, url, "คุณบล็อกเว็บนี้ไว้",
                say("@อยู่ในรายการเว็บที่คุณบล็อกไว้ แอปเลยไม่เปิดให้", name), "",
                buttons(AppAction.BACK, "กลับ", AppAction.UNBLOCK, "เลิกบล็อกเว็บนี้"));
    }

    /** A tab whose page lost its renderer twice in a row, so the app stopped loading it. */
    static Spec held(String url) {
        return new Spec(Kind.HELD, url, "หน้านี้ค้างบ่อย",
                "หน้านี้ล่มไปสองครั้งในเวลาไม่กี่วินาที แอปเลยหยุดโหลดไว้ก่อน จะได้ไม่ค้างทั้งแอป กดโหลดใหม่เมื่ออยากลองอีกครั้ง",
                "", buttons(AppAction.RETRY, "โหลดใหม่", AppAction.CLOSE, "ปิดแท็บนี้"));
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

    // Puts the host where the message has '@': " example.com " between Thai words, or "เว็บนี้" when there is no host.
    private static String say(String message, String host) {
        String h = host == null ? "" : Html.oneLine(host, 80);
        return message.replace("@", h.isEmpty() ? "เว็บนี้" : " " + h + " ").replaceAll(" {2,}", " ").trim();
    }

    private static List<Button> buttons(String... actionThenLabel) {
        List<Button> list = new ArrayList<>();
        for (int i = 0; i < actionThenLabel.length; i += 2) list.add(new Button(actionThenLabel[i], actionThenLabel[i + 1]));
        return list;
    }
}
