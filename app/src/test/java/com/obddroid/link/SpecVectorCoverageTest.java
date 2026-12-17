package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Every test vector of docs/protocol-spec.md (section 14.3 and the Q-xx rows of 4.7) is named
 * by at least one test in this package, as a test method name ({@code m01_25_...},
 * {@code q09_...}) or a comment ({@code // M01-25}). A vector added to the spec fails this test
 * until a test covers it.
 */
public class SpecVectorCoverageTest {

    private static final Pattern VECTOR_ROW = Pattern.compile("^\\| ([A-Z][A-Z0-9]*-[0-9]{2}) \\|", Pattern.MULTILINE);

    @Test
    public void everySpecVectorHasATest() throws IOException {
        File spec = TestSupport.file("../docs/protocol-spec.md");
        if (!spec.isFile()) {
            spec = new File("docs/protocol-spec.md");
        }
        assertTrue("spec not found from " + new File(".").getAbsolutePath(), spec.isFile());
        String text = new String(Files.readAllBytes(spec.toPath()), StandardCharsets.UTF_8);
        List<String> ids = new ArrayList<>();
        Matcher m = VECTOR_ROW.matcher(text);
        while (m.find()) {
            ids.add(m.group(1));
        }
        assertEquals("vector rows in the spec (121 in 14.3, 17 in 4.7)", 138, ids.size());

        File dir = TestSupport.file("src/test/java/com/obddroid/link");
        StringBuilder sources = new StringBuilder();
        File[] files = dir.listFiles();
        assertTrue("test sources not found", files != null && files.length > 0);
        for (File f : files) {
            if (f.getName().endsWith(".java") && !f.getName().equals(getClass().getSimpleName() + ".java")) {
                sources.append(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).append('\n');
            }
        }
        String haystack = normalize(sources.toString());
        List<String> missing = new ArrayList<>();
        for (String id : ids) {
            if (!haystack.contains(normalize(id))) {
                missing.add(id);
            }
        }
        assertTrue("vectors without a test: " + missing, missing.isEmpty());
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    }
}
