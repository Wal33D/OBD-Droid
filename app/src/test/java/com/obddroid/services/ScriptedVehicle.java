package com.obddroid.services;

import static org.junit.Assert.assertTrue;

import com.obddroid.link.LinkLogger;
import com.obddroid.link.LinkOptions;
import com.obddroid.link.ObdClient;
import com.obddroid.link.ObdResult;
import com.obddroid.link.VirtualClock;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.PidTable;
import com.obddroid.link.transport.ScriptedTransport;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * The real engine on a CAN vehicle that answers from a script, so a test sees the results the app
 * gets for the bytes of a reply. Replies are written as the adapter shows them with headers on.
 */
public final class ScriptedVehicle {

    private final ScriptedTransport transport = new ScriptedTransport(new VirtualClock());
    private final ObdClient client;

    public ScriptedVehicle() throws Exception {
        String[] init = {"ATZ", "ATE0", "ATL0", "ATS1", "ATH0", "ATAT1", "ATSP0", "ATI", "AT@1", "ATRV"};
        for (String command : init) {
            transport.expect(command, command.equals("ATZ") || command.equals("ATI") ? "ELM327 v1.5\r\r>"
                : command.equals("AT@1") ? "?\r\r>"
                : command.equals("ATRV") ? "12.6V\r\r>" : "OK\r\r>");
        }
        transport.expect("0100", "41 00 BE 3E B8 10\r\r>").expect("ATDPN", "A6\r\r>")
            .expect("ATH1", "OK\r\r>").expect("0100", "7E8 06 41 00 BE 3E B8 10\r\r>").expect("ATH0", "OK\r\r>");
        transport.on("ATH1", "OK\r\r>").on("ATH0", "OK\r\r>");
        client = new ObdClient(transport, transport.clock(),
            LinkOptions.builder().readVinAtInit(false).build(), pids(), LinkLogger.NONE);
        assertTrue(client.initialize().vehicleConnected());
    }

    /** What the vehicle answers to a request, one line per frame. */
    public ScriptedVehicle on(String request, String... lines) {
        transport.on(request, String.join("\r", lines) + "\r\r>");
        return this;
    }

    public ObdClient client() {
        return client;
    }

    /** One fault code list, read as the app reads it, from a vehicle that sends these frames. */
    public static ObdResult<List<Dtc>> dtcs(Dtc.Kind kind, String... lines) throws Exception {
        return new ScriptedVehicle().on(String.format("%02X", kind.service()), lines)
            .client.readDtcs(kind, true);
    }

    private static PidTable pids() throws Exception {
        Path dir = Paths.get("src/resources/com/obddroid/link");
        if (!Files.exists(dir)) {
            dir = Paths.get("app").resolve(dir);
        }
        try (Reader pids = Files.newBufferedReader(dir.resolve("j1979-pids.tsv"), StandardCharsets.UTF_8);
             Reader enums = Files.newBufferedReader(dir.resolve("j1979-enums.tsv"), StandardCharsets.UTF_8)) {
            return PidTable.parse(pids, enums);
        }
    }
}
