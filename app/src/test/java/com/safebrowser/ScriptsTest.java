package com.safebrowser;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

public class ScriptsTest {
    @Test public void stripDropsTheNotesAndTheLastLineBreak() {
        assertEquals("(function(){})()", Scripts.strip("// what it does\n// more\n(function(){})()\n"));
        assertEquals("(function(){})()", Scripts.strip("// on Windows\r\n(function(){})()\r\n"));
        assertEquals("a\nb", Scripts.strip("// two lines\na\nb\n"));
        // only the notes at the top go; a // inside the script stays
        assertEquals("var u='//x';", Scripts.strip("var u='//x';"));
        assertEquals("", Scripts.strip("// nothing but notes"));
    }

    // every page script has notes at the top and a script under them
    @Test public void everyScriptFileHasNotesAndAScript() throws IOException {
        File dir = new File("src/main/res/raw");
        if (!dir.exists()) dir = new File("app/src/main/res/raw");
        File[] files = dir.listFiles((d, name) -> name.endsWith(".js"));
        assertNotNull(files);
        assertTrue(files.length >= 11);
        for (File f : files) {
            // Mozilla's Readability files stay as upstream ships them, and reader_extract.js wraps them;
            // Reader reads all three whole (AppPages.raw), not through Scripts
            if (f.getName().startsWith("readability") || f.getName().equals("reader_extract.js")) continue;
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            assertTrue(f.getName(), text.startsWith("//"));
            String script = Scripts.strip(text);
            assertFalse(f.getName(), script.isEmpty());
            assertFalse(f.getName(), script.startsWith("//"));
        }
    }
}
