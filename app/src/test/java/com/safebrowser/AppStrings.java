package com.safebrowser;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The app's strings from res/values/strings.xml, looked up by R.string id the way Context.getString does,
 * for tests of code that takes an IntFunction of the app's text.
 */
final class AppStrings {
    private AppStrings() {}

    static final IntFunction<String> TEXT = AppStrings::get;

    private static Map<Integer, String> byId;

    static synchronized String get(int id) {
        if (byId == null) byId = load();
        String s = byId.get(id);
        if (s == null) throw new AssertionError("no string with id " + id);
        return s;
    }

    private static Map<Integer, String> load() {
        File f = new File("src/main/res/values/strings.xml");
        if (!f.exists()) f = new File("app/src/main/res/values/strings.xml");
        Map<String, String> byName = new HashMap<>();
        try {
            NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("string");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                byName.put(e.getAttribute("name"), unescape(e.getTextContent()));
            }
            Map<Integer, String> ids = new HashMap<>();
            for (Field field : R.string.class.getFields()) {
                String value = byName.get(field.getName());
                if (value != null) ids.put(field.getInt(null), value);
            }
            return ids;
        } catch (Exception e) {
            throw new AssertionError("cannot read " + f, e);
        }
    }

    // what aapt does to a string's text: quotes keep spaces, other runs of space become one, and \ escapes
    static String unescape(String raw) {
        StringBuilder out = new StringBuilder();
        boolean quoted = false, space = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length()) {
                char n = raw.charAt(++i);
                out.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
                space = false;
            } else if (c == '"') {
                quoted = !quoted;
            } else if (!quoted && Character.isWhitespace(c)) {
                if (!space) out.append(' ');
                space = true;
            } else {
                out.append(c);
                space = false;
            }
        }
        return out.toString().trim();
    }
}
