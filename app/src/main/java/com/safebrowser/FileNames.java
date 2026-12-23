package com.safebrowser;

/**
 * Names for downloaded files: what a page or a server suggested, made safe to show and to save. Plain Java.
 */
final class FileNames {
    private FileNames() {
    }

    private static final int MAX = 120; // characters; file systems allow 255 bytes, and Thai takes 3 a character
    static final String FALLBACK = "download";

    // Characters that flip the direction of the text after them: "photo<RLO>gpj.apk" shows as "photokpa.jpg".
    private static final String BIDI_CONTROLS = "[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]";

    // The name without direction marks, control characters or path separators, never empty, at most MAX
    // characters with its extension kept. A name with no extension gets ext, when there is one.
    static String clean(String name, String ext) {
        String n = name == null ? "" : name.replaceAll(BIDI_CONTROLS, "").replaceAll("\\p{Cc}", "")
                .replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        // dots and spaces at either end hide the file or lose its extension on some systems
        n = n.replaceAll("^[.\\s]+|[.\\s]+$", "");
        if (n.isEmpty()) n = FALLBACK;
        if (ext != null && !ext.isEmpty() && !hasExtension(n)) n = n + "." + ext;
        if (n.length() > MAX) {
            int dot = n.lastIndexOf('.');
            String tail = dot > 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            n = Urls.cap(n, MAX - tail.length()) + tail;
        }
        return n;
    }

    static boolean hasExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 && name.length() - dot <= 10;
    }
}
