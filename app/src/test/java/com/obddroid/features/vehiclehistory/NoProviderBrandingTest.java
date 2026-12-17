package com.obddroid.features.vehiclehistory;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The app has no licence for the AutoCheck trademark (review P-6), so no resource the user can see may
 * name it. Class and resource ids may keep the old name; displayed text may not.
 */
public class NoProviderBrandingTest {

    @Test
    public void noResourceShowsTheAutoCheckName() throws IOException {
        File res = new File("src/main/res");
        assertTrue("src/main/res not found from " + new File(".").getAbsolutePath(), res.isDirectory());
        List<String> hits = new ArrayList<>();
        try (Stream<Path> files = Files.walk(res.toPath())) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".xml"))::iterator) {
                List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    // Capitalised as a brand; lower-case ids such as @+id/autocheck_score are not shown.
                    if (lines.get(i).contains("AutoCheck")) {
                        hits.add(p + ":" + (i + 1));
                    }
                }
            }
        }
        assertTrue("AutoCheck named in " + hits, hits.isEmpty());
    }
}
