package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.obddroid.link.decode.PidDefinition;
import com.obddroid.link.decode.PidField;
import com.obddroid.link.decode.PidTable;

import org.junit.Test;

import java.io.IOException;
import java.io.StringReader;

/** The shipped PID table covers every row of docs/protocol-spec.md section 6.2 and is well formed. */
public class PidTableTest {

    private final PidTable table = TestSupport.table();

    @Test
    public void everySpecPidIsInTheTable() {
        for (int pid = 0x00; pid <= 0x63; pid++) {
            assertNotNull(String.format("PID %02X missing", pid), table.definition(pid));
        }
        for (int pid : new int[] {0x80, 0xA0, 0xA6, 0xC0, 0xE0}) {
            assertNotNull(String.format("PID %02X missing", pid), table.definition(pid));
        }
    }

    @Test
    public void lengthsMatchTheStandard() {
        assertEquals(4, table.dataLength(0x00));
        assertEquals(4, table.dataLength(0x01));
        assertEquals(2, table.dataLength(0x0C));
        assertEquals(1, table.dataLength(0x0D));
        assertEquals(2, table.dataLength(0x14));
        assertEquals(4, table.dataLength(0x24));
        assertEquals(4, table.dataLength(0x34));
        assertEquals(4, table.dataLength(0x4F));
        assertEquals(4, table.dataLength(0x50));
        assertEquals(4, table.dataLength(0xA6));
        assertEquals(-1, table.dataLength(0xFD));
    }

    @Test
    public void fieldsFitTheirPid() {
        for (int pid : table.pids()) {
            PidDefinition d = table.definition(pid);
            for (PidField f : d.fields()) {
                assertTrue(f.key(), f.offset() + f.length() <= d.length());
                if (f.kind() == PidField.Kind.ENUM) {
                    assertNotNull(f.enumSet());
                }
            }
        }
    }

    @Test
    public void supportedBitmapsAtEveryRange() {
        for (int base = 0; base <= 0xE0; base += 0x20) {
            assertEquals(PidField.Kind.BITMAP, table.definition(base).fields().get(0).kind());
        }
    }

    @Test
    public void unknownEnumValueShowsItsCode() {
        assertEquals("code 99", table.enumLabel("fuel_type", 0x99));
    }

    @Test
    public void malformedTableIsRejected() {
        String header = "pid\tbytes\tfield\tkind\toffset\tlength\tsign\tmul\tdiv\tadd\tunit\tdecimals\tna_raw\tname\n";
        String enums = "set\tvalue\tlabel\n";
        try {
            PidTable.parse(new StringReader(header + "0C\t2\tvalue\tlinear\t1\t2\tu\t1\t4\t0\trpm\t2\t-\tx\n"),
                    new StringReader(enums));
            fail("a field past the end of its PID must be rejected");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("line"));
        }
    }
}
