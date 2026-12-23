package com.safebrowser;

import java.nio.charset.StandardCharsets;

/**
 * Names for downloaded files: what a page or a server suggested, made safe to show and to save. Plain Java.
 */
final class FileNames {
    private FileNames() {
    }

    // UTF-8 bytes; file systems allow 255, and a Thai character takes 3, so names are cut by bytes, not characters.
    // DownloadManager and MediaStore may add " (1)" to a name that is taken, so this leaves room for that.
    private static final int MAX_BYTES = 240;
    static final String FALLBACK = "download";

    // Characters that flip the direction of the text after them: "photo<RLO>gpj.apk" shows as "photokpa.jpg".
    private static final String BIDI_CONTROLS = "[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]";

    // The name without direction marks, control characters or path separators, never empty, at most MAX_BYTES
    // in UTF-8 with its extension kept. A name with no extension gets ext, when there is one.
    static String clean(String name, String ext) {
        String n = name == null ? "" : name.replaceAll(BIDI_CONTROLS, "").replaceAll("\\p{Cc}", "")
                .replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        // dots and spaces at either end hide the file or lose its extension on some systems
        n = n.replaceAll("^[.\\s]+|[.\\s]+$", "");
        if (n.isEmpty()) n = FALLBACK;
        if (ext != null && !ext.isEmpty() && !hasExtension(n)) n = n + "." + ext;
        if (bytes(n) > MAX_BYTES) {
            int dot = n.lastIndexOf('.');
            String tail = dot > 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            String head = n.substring(0, n.length() - tail.length());
            int room = MAX_BYTES - bytes(tail), end = 0;
            // whole code points only, so a Thai character or an emoji is never cut in half
            for (int used = 0; end < head.length(); ) {
                int cp = head.codePointAt(end), size = bytes(new String(Character.toChars(cp)));
                if (used + size > room) break;
                used += size;
                end += Character.charCount(cp);
            }
            n = head.substring(0, end) + tail;
        }
        return n;
    }

    static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    static boolean hasExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 && name.length() - dot <= 10;
    }
}
