package com.safebrowser;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;

// What the app sets up in onCreate before it compares hosts, done without Android.
final class TestHosts {
    private TestHosts() {
    }

    static void setUp() throws IOException {
        // Gradle runs unit tests from the app folder; a plain java run from the project folder finds it too
        File f = new File("src/main/res/raw/public_suffix_list.txt");
        if (!f.exists()) f = new File("app/src/main/res/raw/public_suffix_list.txt");
        try (InputStream in = new FileInputStream(f)) {
            Hosts.psl = PublicSuffix.load(in);
        }
        // java.net.URI is stricter than android.net.Uri, which is fine for the plain URLs the tests use
        Hosts.urlHost = url -> {
            try {
                return new URI(url).getHost();
            } catch (URISyntaxException e) {
                return null;
            }
        };
    }
}
