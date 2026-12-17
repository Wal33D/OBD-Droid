package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Ignore;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Every test vector of docs/protocol-spec.md (section 14.3 and the Q-xx rows of 4.7) is claimed
 * by at least one {@code @Test} method of this package (review R1-7). A method claims a vector
 * in one of two ways:
 * <ul>
 *   <li>its name spells the ID as whole underscore-separated parts: {@code m01_25_engineSpeed}
 *       claims M01-25, {@code sim03_engineSpeed} SIM-03, {@code q09_...} Q-09. In
 *       {@code m01_06_to_m01_24_...} only M01-06 and M01-24 are spelled;</li>
 *   <li>a {@link Vector} annotation lists it.</li>
 * </ul>
 * A comment or a string that mentions an ID does not count. A vector added to the spec fails
 * this test until a test method claims it, and a claim of an ID the spec does not have fails too.
 */
public class SpecVectorCoverageTest {

    private static final Pattern VECTOR_ROW = Pattern.compile("^\\| ([A-Z][A-Z0-9]*-[0-9]{2}) \\|", Pattern.MULTILINE);

    @Test
    public void everySpecVectorHasATestMethod() throws Exception {
        List<String> ids = specVectorIds();
        assertEquals("vector rows in the spec (121 in 14.3, 17 in 4.7)", 138, ids.size());

        Set<String> claimed = new LinkedHashSet<>();
        Set<String> annotated = new LinkedHashSet<>();
        for (Class<?> c : testClasses()) {
            for (Method method : c.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(Test.class) || method.isAnnotationPresent(Ignore.class)) {
                    continue;
                }
                for (String id : ids) {
                    if (nameClaims(method.getName(), id)) {
                        claimed.add(id);
                    }
                }
                Vector v = method.getAnnotation(Vector.class);
                if (v != null) {
                    Collections.addAll(claimed, v.value());
                    Collections.addAll(annotated, v.value());
                }
            }
        }

        List<String> missing = new ArrayList<>();
        for (String id : ids) {
            if (!claimed.contains(id)) {
                missing.add(id);
            }
        }
        assertTrue("vectors without a test method: " + missing, missing.isEmpty());

        List<String> unknown = new ArrayList<>(annotated);
        unknown.removeAll(ids);
        assertTrue("@Vector IDs not in the spec: " + unknown, unknown.isEmpty());
    }

    @Test
    public void methodNamesClaimWholeIdsOnly() {
        assertTrue(nameClaims("m01_25_engineSpeed", "M01-25"));
        assertTrue(nameClaims("m01_06_to_m01_24_oneByteFormulas", "M01-24"));
        assertTrue(nameClaims("sim03_engineSpeed", "SIM-03"));
        assertTrue(nameClaims("q09_searchingIsSkipped", "Q-09"));
        assertTrue(!nameClaims("m01_06_to_m01_24_oneByteFormulas", "M01-07"));
        assertTrue(!nameClaims("m01_250_x", "M01-25"));
        assertTrue(!nameClaims("xm01_25", "M01-25"));
        assertTrue(!nameClaims("unknownPidIsRawHex", "M01-25"));
    }

    /**
     * True when some run of whole underscore-separated parts of the method name, joined, equals
     * the ID without its hyphen (case ignored).
     */
    static boolean nameClaims(String methodName, String id) {
        String want = id.replace("-", "").toLowerCase(Locale.ROOT);
        String[] parts = methodName.toLowerCase(Locale.ROOT).split("_");
        for (int start = 0; start < parts.length; start++) {
            StringBuilder run = new StringBuilder();
            for (int end = start; end < parts.length && run.length() < want.length(); end++) {
                run.append(parts[end]);
                if (run.toString().equals(want)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> specVectorIds() throws IOException {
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
        return ids;
    }

    /** The compiled test classes whose sources are in this package's directory and below. */
    private List<Class<?>> testClasses() throws ClassNotFoundException {
        File root = TestSupport.file("src/test/java");
        File dir = new File(root, "com/obddroid/link");
        assertTrue("test sources not found at " + dir.getAbsolutePath(), dir.isDirectory());
        List<Class<?>> classes = new ArrayList<>();
        collect(root, dir, classes);
        assertTrue("no test classes found", classes.size() > 1);
        return classes;
    }

    private void collect(File root, File dir, List<Class<?>> out) throws ClassNotFoundException {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isDirectory()) {
                collect(root, f, out);
            } else if (f.getName().endsWith(".java")) {
                String rel = root.toURI().relativize(f.toURI()).getPath();
                String name = rel.substring(0, rel.length() - ".java".length()).replace('/', '.');
                if (!name.equals(getClass().getName())) {
                    out.add(Class.forName(name, false, getClass().getClassLoader()));
                }
            }
        }
    }
}
