package com.obddroid.link.elm;

import java.util.Collections;
import java.util.List;

/** The adapter's complete answer to one command (everything up to the {@code >} prompt). */
public final class ElmReply {

    private final String command;
    private final ElmStatus status;
    private final List<String> lines;
    private final List<String> rawLines;
    private final int pendingCount;
    private final long elapsedMillis;

    ElmReply(String command, ElmStatus status, List<String> lines, List<String> rawLines,
            int pendingCount, long elapsedMillis) {
        this.command = command;
        this.status = status;
        this.lines = Collections.unmodifiableList(lines);
        this.rawLines = Collections.unmodifiableList(rawLines);
        this.pendingCount = pendingCount;
        this.elapsedMillis = elapsedMillis;
    }

    /** A reply that was never sent: a skipped or known-unsupported command, or a dead link. */
    public static ElmReply synthetic(String command, ElmStatus status) {
        return new ElmReply(command, status, new java.util.ArrayList<String>(),
                new java.util.ArrayList<String>(), 0, 0);
    }

    /** The command as sent, without the carriage return. */
    public String command() {
        return command;
    }

    public ElmStatus status() {
        return status;
    }

    public boolean isOk() {
        return status == ElmStatus.OK;
    }

    /**
     * Data lines: the echo, empty lines, informational lines ({@code SEARCHING...},
     * {@code BUS INIT: ...OK}), status words and response-pending ({@code 7F xx 78}) lines
     * removed.
     */
    public List<String> lines() {
        return lines;
    }

    /** Every non-empty line received, in order, before any filtering (spec C14). */
    public List<String> rawLines() {
        return rawLines;
    }

    /** How many response-pending ({@code 7F xx 78}) lines arrived (spec 4.4). */
    public int pendingCount() {
        return pendingCount;
    }

    public long elapsedMillis() {
        return elapsedMillis;
    }

    /** The first data line, or null. */
    public String firstLine() {
        return lines.isEmpty() ? null : lines.get(0);
    }

    @Override
    public String toString() {
        return command + " -> " + status + " " + lines;
    }
}
