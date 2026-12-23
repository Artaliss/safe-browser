package com.safebrowser;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class BackupFileTest {
    private static BackupFile.Data full() throws Exception {
        BackupFile.Data d = new BackupFile.Data();
        d.created = 1234;
        Tab a = new Tab("https://a.com/", "A"), b = new Tab("https://b.com/", "B"), c = new Tab("about:blank", "");
        b.desktop = true;
        Group g = new Group(Group.COLORS[2]);
        g.name = "งาน";
        g.tabs.add(b);
        g.tabs.add(c);
        List<Object> entries = new ArrayList<>(List.of(a, g));
        d.tabs = SavedTabs.write(entries, t -> t.url, t -> t.title);
        d.tab = 2;
        d.bookmarks = new ArrayList<>(List.of(new Bookmarks.Mark("Mail", "https://mail.example/", ""),
                new Bookmarks.Mark("Docs", "https://docs.example/", "งาน")));
        List<History.Visit> history = new ArrayList<>();
        History.append(history, "A", "https://a.com/", 10);
        History.append(history, "B", "https://b.com/", 20);
        d.history = history;
        d.blocked = new ArrayList<>(List.of("ads.example", "xn--72c1a.com"));
        d.hidden = new JSONObject().put("news.example", new JSONArray().put(".banner").put("#side-ad"));
        d.settings = new LinkedHashMap<>();
        d.settings.put("dark", 1);
        d.settings.put("videoSearch", 2);
        d.settings.put(Settings.SEARCH, Urls.DUCKDUCKGO);
        d.settings.put(Settings.HOME, "about:blank");
        return d;
    }

    @Test public void roundTrip() throws Exception {
        BackupFile.Data d = full();
        BackupFile.Data back = BackupFile.read(BackupFile.write(d));
        assertEquals(1234, back.created);
        assertEquals(d.tabs, back.tabs);
        assertEquals(2, back.tab);
        assertEquals(3, back.tabCount);
        assertEquals(1, back.groupCount);
        List<Object> entries = SavedTabs.read(back.tabs);
        assertEquals("งาน", ((Group) entries.get(1)).name);
        assertTrue(((Group) entries.get(1)).tabs.get(0).desktop);
        assertEquals(Bookmarks.toJson(d.bookmarks), Bookmarks.toJson(back.bookmarks));
        assertEquals(History.toJson(d.history), History.toJson(back.history));
        assertEquals(d.blocked, back.blocked);
        assertEquals(d.hidden.toString(), back.hidden.toString());
        assertEquals(2, back.hiddenCount());
        assertEquals(d.settings, back.settings);
    }

    @Test public void partsLeftOutStayOut() throws Exception {
        BackupFile.Data d = full();
        d.history = null;
        d.hidden = null;
        BackupFile.Data back = BackupFile.read(BackupFile.write(d));
        assertNull(back.history);
        assertNull(back.hidden);
        assertNotNull(back.bookmarks);
        assertFalse(BackupFile.write(d).contains("\"history\""));
    }

    @Test(expected = BackupFile.BadFile.class)
    public void notJson() throws Exception {
        BackupFile.read("hello");
    }

    private static int why(String json) {
        try {
            BackupFile.read(json);
            return -1;
        } catch (BackupFile.BadFile e) {
            return e.why;
        }
    }

    @Test public void refusesWhatIsNotABackup() {
        assertEquals(BackupFile.BadFile.NOT_BACKUP, why("hello"));
        assertEquals(BackupFile.BadFile.NOT_BACKUP, why("[1,2]"));
        assertEquals(BackupFile.BadFile.NOT_BACKUP, why("{\"bookmarks\": []}"));
        assertEquals(BackupFile.BadFile.NOT_BACKUP, why("{\"app\": \"other-app\", \"version\": 1, \"bookmarks\": []}"));
        assertEquals(BackupFile.BadFile.NOT_BACKUP, why("{\"app\": \"safe-browser-backup\", \"bookmarks\": []}"));
        assertEquals(BackupFile.BadFile.TOO_NEW, why("{\"app\": \"safe-browser-backup\", \"version\": 99, \"bookmarks\": []}"));
        assertEquals(BackupFile.BadFile.EMPTY, why("{\"app\": \"safe-browser-backup\", \"version\": 1}"));
        // a part of the wrong type means the file is broken, and nothing of it is used
        assertEquals(BackupFile.BadFile.BROKEN, why("{\"app\": \"safe-browser-backup\", \"version\": 1, \"bookmarks\": {}}"));
        assertEquals(BackupFile.BadFile.BROKEN, why("{\"app\": \"safe-browser-backup\", \"version\": 1, \"hidden\": []}"));
        assertEquals(BackupFile.BadFile.BROKEN, why("{\"app\": \"safe-browser-backup\", \"version\": 1, \"settings\": 5}"));
    }

    private static final String HEAD = "{\"app\": \"safe-browser-backup\", \"version\": 1, ";

    @Test public void dropsTabsThatAreNotWebPages() throws Exception {
        BackupFile.Data d = BackupFile.read(HEAD + "\"tabs\": [[\"javascript:alert(1)\", \"x\"], [\"https://a.com/\", \"A\"],"
                + " {\"n\": \"g\", \"c\": 1, \"u\": [[\"file:///sdcard/x\", \"\"]]},"
                + " {\"n\": \"h\", \"c\": 1, \"u\": [[\"data:text/html,x\", \"\"], [\"https://b.com/\", \"B\"]]}], \"tab\": 4}");
        List<Object> entries = SavedTabs.read(d.tabs);
        assertEquals(2, entries.size()); // the group left empty went
        assertEquals("https://a.com/", ((Tab) entries.get(0)).url);
        assertEquals(1, ((Group) entries.get(1)).tabs.size());
        assertEquals(2, d.tabCount);
        assertEquals(1, d.groupCount);
        // the tab on screen was https://b.com/, the fifth in the file and the second kept
        assertEquals(1, d.tab);
    }

    @Test public void aFileWithNoTabLeftHasNoTabsPart() throws Exception {
        BackupFile.Data d = BackupFile.read(HEAD + "\"tabs\": [[\"javascript:x\", \"\"]], \"bookmarks\": []}");
        assertNull(d.tabs);
        assertNotNull(d.bookmarks);
    }

    @Test public void theTabOnScreenStaysInRange() throws Exception {
        assertEquals(0, BackupFile.read(HEAD + "\"tabs\": [[\"https://a.com/\", \"\"]], \"tab\": -3}").tab);
        assertEquals(0, BackupFile.read(HEAD + "\"tabs\": [[\"https://a.com/\", \"\"]], \"tab\": 50}").tab);
    }

    @Test public void dropsBadBookmarksHistoryAndSites() throws Exception {
        BackupFile.Data d = BackupFile.read(HEAD
                + "\"bookmarks\": [[\"x\", \"javascript:alert(1)\"], [\"ok\", \"https://ok.example/\", \"f\"]],"
                + " \"history\": [[\"x\", \"data:text/html,1\", 5], [\"ok\", \"https://ok.example/\", 6]],"
                + " \"blocklist\": [\"Ads.Example.\", \"ads.example\", \"bad host\", 5, \"\", \"-x.com\", \"ok-site.co.th\"]}");
        assertEquals(1, d.bookmarks.size());
        assertEquals("f", d.bookmarks.get(0).folder);
        assertEquals(1, d.history.size());
        assertEquals(6, d.history.get(0).time);
        assertEquals(List.of("ads.example", "ok-site.co.th"), d.blocked);
    }

    // only what the hider would take itself: a selector that could start CSS of its own is refused
    @Test public void dropsUnsafeHideRules() throws Exception {
        BackupFile.Data d = BackupFile.read(HEAD + "\"hidden\": {\"news.example\": [\".ad\", \"a{}body{display:none\", 5, \"\"],"
                + " \"bad key!\": [\".x\"], \"only.bad\": [\"@import\"], \"list.example\": \"not a list\"}}");
        assertEquals("{\"news.example\":[\".ad\"]}", d.hidden.toString());
        assertEquals(1, d.hiddenCount());
    }

    @Test public void keepsOnlyKnownSettingsWithGoodValues() throws Exception {
        BackupFile.Data d = BackupFile.read(HEAD + "\"settings\": {\"dark\": 2, \"videoSearch\": 7, \"search\": \"javascript:%s\","
                + " \"home\": \"https://home.example/\", \"somethingElse\": true}}");
        assertEquals(2, d.settings.size());
        assertEquals(2, d.settings.get("dark"));
        assertEquals("https://home.example/", d.settings.get(Settings.HOME));
    }

    @Test public void wholeNumbersOfAnyKindCount() throws Exception {
        BackupFile.Data d = BackupFile.read(HEAD + "\"settings\": {\"dark\": 1.0, \"videoSearch\": 1.5}}");
        assertEquals(1, d.settings.get("dark"));
        assertNull(d.settings.get("videoSearch"));
    }

    @Test public void hostNames() {
        assertEquals("abc.to", BackupFile.host(" ABC.to. "));
        assertEquals("xn--72c1a.com", BackupFile.host("xn--72c1a.com"));
        assertNull(BackupFile.host("ร้าน.com")); // the list keeps hosts in ASCII
        assertNull(BackupFile.host("a..b"));
        assertNull(BackupFile.host("a_b.com"));
        assertNull(BackupFile.host(null));
        assertNull(BackupFile.host(12));
    }

    @Test public void importableRules() {
        assertTrue(BackupFile.importable(".ad-box"));
        assertTrue(BackupFile.importable("div[data-ad=\"top\"] > a:nth-child(2)"));
        assertTrue(BackupFile.importable(".md\\:hidden"));
        // the whole page
        assertFalse(BackupFile.importable("*"));
        assertFalse(BackupFile.importable("BODY"));
        assertFalse(BackupFile.importable("html > body"));
        // a comment, string or bracket left open swallows the rules after it
        assertFalse(BackupFile.importable(".a/*"));
        assertFalse(BackupFile.importable("[title=\"x]"));
        assertFalse(BackupFile.importable("a[href"));
        assertFalse(BackupFile.importable(":not(.a"));
        assertFalse(BackupFile.importable(".a\\"));
    }

    // nested lists where tabs should be hold no tab (a file nested thousands deep overflows the parser's stack,
    // which Backup.load catches on its io thread)
    @Test public void nestedJunkHoldsNoTab() {
        StringBuilder deep = new StringBuilder(HEAD + "\"tabs\": ");
        for (int i = 0; i < 200; i++) deep.append('[');
        for (int i = 0; i < 200; i++) deep.append(']');
        assertEquals(BackupFile.BadFile.EMPTY, why(deep.append('}').toString()));
    }
}
