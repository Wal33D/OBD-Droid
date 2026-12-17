package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.PidDefinition;
import com.obddroid.link.decode.PidField;
import com.obddroid.link.decode.PidTable;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code j1979-enums.tsv} holds exactly the rows of docs/protocol-spec.md section 6.2.1, where
 * each set is cited to its J1979-DA PID (review R1-4), and every {@code enum:<set>} field of the
 * PID table has labels there.
 */
public class EnumTableSpecTest {

    private static final Pattern SPEC_ROW = Pattern.compile("^\\| ([a-z_]+) \\| ([0-9A-F]{2}) \\| (.+) \\|$", Pattern.MULTILINE);

    @Test
    public void enumFileEqualsSpecTable() throws IOException {
        assertEquals(specRows(), fileRows());
    }

    @Test
    public void everyEnumFieldHasLabels() throws IOException {
        Set<String> sets = new LinkedHashSet<>();
        for (String row : fileRows()) {
            sets.add(row.substring(0, row.indexOf('\t')));
        }
        PidTable table = TestSupport.table();
        Set<String> used = new LinkedHashSet<>();
        for (int pid : table.pids()) {
            PidDefinition d = table.definition(pid);
            for (PidField f : d.fields()) {
                if (f.kind() == PidField.Kind.ENUM) {
                    assertTrue(String.format("PID %02X uses set %s, which has no labels", pid, f.enumSet()),
                            sets.contains(f.enumSet()));
                    used.add(f.enumSet());
                }
            }
        }
        assertEquals("every label set is used by a PID", sets, used);
    }

    @Test
    public void emissionRequirementsAreRawBits() {
        PidField f = TestSupport.table().definition(0x5F).fields().get(0);
        assertEquals(PidField.Kind.BITS, f.kind());
    }

    private static List<String> specRows() throws IOException {
        File spec = TestSupport.file("../docs/protocol-spec.md");
        if (!spec.isFile()) {
            spec = new File("docs/protocol-spec.md");
        }
        assertTrue("spec not found", spec.isFile());
        String text = new String(Files.readAllBytes(spec.toPath()), StandardCharsets.UTF_8);
        int start = text.indexOf("### 6.2.1 ");
        int end = text.indexOf("### 6.3 ");
        assertTrue("spec section 6.2.1 not found", start >= 0 && end > start);
        List<String> rows = new ArrayList<>();
        Matcher m = SPEC_ROW.matcher(text.substring(start, end));
        while (m.find()) {
            rows.add(m.group(1) + "\t" + m.group(2) + "\t" + m.group(3));
        }
        assertTrue("no rows in spec 6.2.1", !rows.isEmpty());
        return rows;
    }

    private static List<String> fileRows() throws IOException {
        File f = new File(TestSupport.file("src/resources/com/obddroid/link"), "j1979-enums.tsv");
        List<String> rows = new ArrayList<>();
        boolean header = true;
        for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.trim().isEmpty()) {
                continue;
            }
            if (header) {
                header = false;
                continue;
            }
            rows.add(line);
        }
        return rows;
    }
}
