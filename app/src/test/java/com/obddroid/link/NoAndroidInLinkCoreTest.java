package com.obddroid.link;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The new protocol core imports no Android class, so all of its tests stay plain JVM tests
 * (docs/rewrite/PLAN.md section 3.4). Android transports will live in their own package.
 */
public class NoAndroidInLinkCoreTest {

    @Test
    public void coreHasNoAndroidImports() throws IOException {
        File root = TestSupport.file("src/java/com/obddroid/link");
        assertTrue("sources not found from " + new File(".").getAbsolutePath(), root.isDirectory());
        List<String> offenders = new ArrayList<>();
        int files = scan(root, offenders);
        assertTrue("no sources scanned", files > 10);
        assertTrue("Android imports in the link core: " + offenders, offenders.isEmpty());
    }

    private static int scan(File dir, List<String> offenders) throws IOException {
        int count = 0;
        File[] children = dir.listFiles();
        if (children == null) {
            return 0;
        }
        for (File f : children) {
            if (f.isDirectory()) {
                if (!f.getName().equals("android")) {
                    count += scan(f, offenders);
                }
            } else if (f.getName().endsWith(".java")) {
                count++;
                for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (t.startsWith("import android.") || t.startsWith("import androidx.")
                            || t.startsWith("import static android.")) {
                        offenders.add(f.getName() + ": " + t);
                    }
                }
            }
        }
        return count;
    }
}
