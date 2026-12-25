package com.obddroid.link;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.elm.EcuMessage;
import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.FrameAssembler;
import com.obddroid.link.elm.Hex;
import com.obddroid.link.transport.ScriptedTransport;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared helpers for the link-layer tests. No device, car, Bluetooth or socket is used. */
final class TestSupport {

    private static PidTable table;

    private TestSupport() {
    }

    /** The shipped PID table, from the class path or, failing that, from the source tree. */
    static synchronized PidTable table() {
        if (table != null) {
            return table;
        }
        try {
            table = PidTable.standard();
        } catch (IllegalStateException e) {
            File dir = file("src/resources/com/obddroid/link");
            try (InputStreamReader pids = new InputStreamReader(
                            new FileInputStream(new File(dir, "j1979-pids.tsv")), StandardCharsets.UTF_8);
                    InputStreamReader enums = new InputStreamReader(
                            new FileInputStream(new File(dir, "j1979-enums.tsv")), StandardCharsets.UTF_8)) {
                table = PidTable.parse(pids, enums);
            } catch (IOException io) {
                throw new AssertionError("cannot load the PID table from " + dir.getAbsolutePath(), io);
            }
        }
        return table;
    }

    /**
     * A path relative to the app module. Gradle runs unit tests with the module directory as the
     * working directory; a run from the repository root is also accepted.
     */
    static File file(String moduleRelative) {
        File f = new File(moduleRelative);
        if (f.exists()) {
            return f;
        }
        return new File("app", moduleRelative);
    }

    /** A headers-off message from payload hex. */
    static EcuMessage msg(String hex) {
        int[] bytes = Hex.parseBytes(hex);
        assertNotNull("bad hex in test: " + hex, bytes);
        return EcuMessage.of(EcuMessage.UNKNOWN_ECU, bytes);
    }

    /** Adapter lines with headers on, assembled for a protocol; expects exactly one good message. */
    static EcuMessage headed(ElmProtocol protocol, String... lines) {
        List<EcuMessage> messages = FrameAssembler.assemble(Arrays.asList(lines), true, protocol);
        assertEquals("messages from " + Arrays.toString(lines), 1, messages.size());
        assertTrue(messages.get(0).toString(), !messages.get(0).isMalformed());
        return messages.get(0);
    }

    static List<String> lines(String... lines) {
        return new ArrayList<>(Arrays.asList(lines));
    }

    /** Asserts a number against its expected display text, within one unit of the last digit shown. */
    static void assertNumber(String expected, double actual) {
        int dot = expected.indexOf('.');
        int decimals = dot < 0 ? 0 : expected.length() - dot - 1;
        double delta = Math.pow(10, -decimals);
        assertEquals(Double.parseDouble(expected), actual, delta);
    }

    static void assertNumber(String expected, DecodedValue value) {
        assertNotNull("no value", value);
        assertTrue(value + " has no number", value.hasNumber());
        assertNumber(expected, value.value());
    }

    static ObdClient client(ScriptedTransport t, LinkOptions options) {
        return new ObdClient(t, t.clock(), options, table(), LinkLogger.NONE);
    }

    static ScriptedTransport transport() {
        return new ScriptedTransport(new VirtualClock());
    }

    /** Spec 4.2 steps 2–10 for a well-behaved adapter with default options. */
    static ScriptedTransport expectAdapterInit(ScriptedTransport t) {
        return expectAdapterInit(t, "ATAT1");
    }

    /**
     * Spec 4.2 steps 2–10 with changes: {@code timingCommand} is the ATAT command the options
     * produce; {@code overrides} are pairs of command and reply, where a null reply means the
     * command is not sent (disabled).
     */
    static ScriptedTransport expectAdapterInit(ScriptedTransport t, String timingCommand, String... overrides) {
        Map<String, String> script = new LinkedHashMap<>();
        script.put("ATZ", "ATZ\r\r\rELM327 v1.5\r\r>");
        script.put("ATE0", "ATE0\rOK\r\r>");
        script.put("ATL0", "OK\r\r>");
        script.put("ATS1", "OK\r\r>");
        script.put("ATH0", "OK\r\r>");
        script.put(timingCommand, "OK\r\r>");
        script.put("ATSP0", "OK\r\r>");
        script.put("ATI", "ELM327 v1.5\r\r>");
        script.put("AT@1", "?\r\r>");
        script.put("ATRV", "12.6V\r\r>");
        for (int i = 0; i + 1 < overrides.length; i += 2) {
            script.put(overrides[i], overrides[i + 1]);
        }
        for (Map.Entry<String, String> e : script.entrySet()) {
            if (e.getValue() != null) {
                t.expect(e.getKey(), e.getValue());
            }
        }
        return t;
    }

    /**
     * The first detection of a connection on CAN: steps 11–12, then the request that learns the ECU
     * addresses (spec 4.5), answered by the ECU at 7E8.
     */
    static ScriptedTransport expectCanVehicle(ScriptedTransport t) {
        return expectEcuAddresses(expectCanVehicleAgain(t), "7E8 06 41 00 BE 3E B8 10\r\r>");
    }

    /** {@code 0100} with headers on, once per connection (spec 4.5). */
    static ScriptedTransport expectEcuAddresses(ScriptedTransport t, String reply) {
        return t.expect("ATH1", "OK\r\r>").expect("0100", reply).expect("ATH0", "OK\r\r>");
    }

    /**
     * Steps 11–12 on CAN 11-bit 500 kbaud, with a bitmap that does not continue past PID 20. Alone
     * this is a later run of the sequence on the same connection.
     */
    static ScriptedTransport expectCanVehicleAgain(ScriptedTransport t) {
        return t.expect("0100", "SEARCHING...\r41 00 BE 3E B8 10\r\r>")
                .expect("ATDPN", "A6\r\r>");
    }

    /** A client initialised against a CAN vehicle (no VIN read), ready for further steps. */
    static ObdClient connectedCan(ScriptedTransport t, LinkOptions.Builder options) {
        expectAdapterInit(t);
        expectCanVehicle(t);
        ObdClient client = client(t, options.readVinAtInit(false).build());
        InitResult r = client.initialize();
        assertTrue("init failed: " + r.error(), r.vehicleConnected());
        assertEquals(0, t.remainingExpectations());
        return client;
    }

    static ObdClient connectedCan(ScriptedTransport t) {
        return connectedCan(t, LinkOptions.builder());
    }
}
