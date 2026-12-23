package com.safebrowser;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * A data: URL as RFC 2397 writes it, data:[type][;param=value][;base64],payload, for saving one a page offers as a
 * download. Plain Java.
 */
final class DataUrl {
    final String mime; // lower case, without parameters; text/plain when the URL names none
    final boolean base64;
    private final String payload;

    private DataUrl(String mime, boolean base64, String payload) {
        this.mime = mime;
        this.base64 = base64;
        this.payload = payload;
    }

    // null when the text is not a data: URL with a comma before its payload
    static DataUrl parse(String url) {
        if (url == null || !url.regionMatches(true, 0, "data:", 0, 5)) return null;
        int comma = url.indexOf(',');
        if (comma < 0) return null;
        String[] head = url.substring(5, comma).split(";");
        String type = head[0].trim().toLowerCase(Locale.ROOT);
        boolean b64 = false;
        for (int i = 1; i < head.length; i++) if (head[i].trim().equalsIgnoreCase("base64")) b64 = true;
        if (!type.matches("[a-z0-9.+-]+/[a-z0-9.+-]+")) type = "text/plain";
        return new DataUrl(type, b64, url.substring(comma + 1));
    }

    // How many bytes the payload holds at most, without decoding it.
    long size() {
        return base64 ? (long) payload.length() * 3 / 4 : payload.length();
    }

    // The file. Throws IllegalArgumentException when base64 that isn't.
    byte[] bytes() {
        byte[] raw = percentDecode(payload);
        if (!base64) return raw;
        // spaces and line breaks are allowed in a data: URL and mean nothing
        String text = new String(raw, StandardCharsets.ISO_8859_1).replaceAll("\\s", "");
        return Base64.getDecoder().decode(text);
    }

    // %XX to the byte it names; every other character as its UTF-8 bytes
    private static byte[] percentDecode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); ) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length() && Character.digit(s.charAt(i + 1), 16) >= 0 && Character.digit(s.charAt(i + 2), 16) >= 0) {
                out.write(Character.digit(s.charAt(i + 1), 16) * 16 + Character.digit(s.charAt(i + 2), 16));
                i += 3;
            } else if (c < 0x80) {
                out.write(c);
                i++;
            } else {
                int end = i + Character.charCount(s.codePointAt(i));
                byte[] b = s.substring(i, end).getBytes(StandardCharsets.UTF_8);
                out.write(b, 0, b.length);
                i = end;
            }
        }
        return out.toByteArray();
    }
}
