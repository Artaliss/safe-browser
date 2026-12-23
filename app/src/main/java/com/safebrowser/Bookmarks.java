package com.safebrowser;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

// The bookmarks as the "bookmarks" pref keeps them: a JSON array of [title, url], with a folder name as a third
// item for a bookmark in a folder. Lists saved before folders are plain [title, url] and read as bookmarks in
// no folder; an older build reading a list with folders skips the third item. Plain Java.
final class Bookmarks {
    private Bookmarks() {
    }

    static final class Mark {
        String title, url, folder; // folder "" for none

        Mark(String title, String url, String folder) {
            this.title = Urls.cap(title == null ? "" : title, History.MAX_TEXT);
            this.url = Urls.cap(url, SavedTabs.MAX_URL);
            this.folder = Urls.cap(folder == null ? "" : folder.trim(), 200);
        }
    }

    // A list that doesn't parse gives none; an entry with no URL is skipped.
    static List<Mark> parse(String json) {
        List<Mark> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < a.length(); i++) {
                JSONArray e = a.optJSONArray(i);
                if (e != null && !e.optString(1).isEmpty()) out.add(new Mark(e.optString(0), e.optString(1), e.optString(2)));
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    static String toJson(List<Mark> marks) {
        JSONArray a = new JSONArray();
        for (Mark m : marks) {
            JSONArray e = new JSONArray().put(m.title).put(m.url);
            if (!m.folder.isEmpty()) e.put(m.folder);
            a.put(e);
        }
        return a.toString();
    }

    static int indexOf(List<Mark> marks, String url) {
        for (int i = 0; i < marks.size(); i++) if (marks.get(i).url.equals(url)) return i;
        return -1;
    }

    // folder names in the order they first appear
    static List<String> folders(List<Mark> marks) {
        List<String> out = new ArrayList<>();
        for (Mark m : marks) if (!m.folder.isEmpty() && !out.contains(m.folder)) out.add(m.folder);
        return out;
    }

    // The order the bookmark screen shows and saves: those in no folder first, then each folder's in turn,
    // keeping the order they had within it.
    static List<Mark> grouped(List<Mark> marks) {
        List<Mark> out = new ArrayList<>();
        for (Mark m : marks) if (m.folder.isEmpty()) out.add(m);
        for (String f : folders(marks)) for (Mark m : marks) if (m.folder.equals(f)) out.add(m);
        return out;
    }

    // Moves a bookmark within its folder in a grouped list. false, and nothing moves, when to is in another folder.
    static boolean move(List<Mark> grouped, int from, int to) {
        if (from < 0 || to < 0 || from >= grouped.size() || to >= grouped.size()) return false;
        if (!grouped.get(from).folder.equals(grouped.get(to).folder)) return false;
        grouped.add(to, grouped.remove(from));
        return true;
    }

    static void renameFolder(List<Mark> marks, String from, String to) {
        for (Mark m : marks) if (m.folder.equals(from)) m.folder = Urls.cap(to.trim(), 200);
    }
}
