package com.safebrowser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Reads a file from res/raw, for tests that use the real templates and scripts. */
final class RawFiles {
    private RawFiles() {}

    static String read(String name) {
        // Gradle runs unit tests from the app folder; a plain java run from the project folder finds it too
        File f = new File("src/main/res/raw/" + name);
        if (!f.exists()) f = new File("app/src/main/res/raw/" + name);
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("cannot read " + f, e);
        }
    }
}
