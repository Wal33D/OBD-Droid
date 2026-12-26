package com.obddroid.custompid;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the rows of a custom PID CSV file. A field in quotes may hold commas, line
 * breaks and quotes; a quote in it is written twice.
 *
 * @author Wal33D
 */
final class CustomPidCsv {

    /** One row of the file. */
    static final class Row {
        /** The line of the file the row starts in, from 1. */
        final int line;
        final List<String> fields = new ArrayList<>();
        /** False if the file ends inside a quoted field: the row holds the rest of the file. */
        boolean closed = true;

        Row(int line) {
            this.line = line;
        }
    }

    private final String text;
    private int at = 0;
    private int line = 1;

    private CustomPidCsv(String text) {
        this.text = text;
    }

    /** The rows of a CSV text, without the empty lines. */
    static List<Row> read(String text) {
        CustomPidCsv reader = new CustomPidCsv(text);
        List<Row> rows = new ArrayList<>();
        while (reader.at < text.length()) {
            Row row = reader.readRow();
            if (row.fields.size() > 1 || !row.fields.get(0).trim().isEmpty()) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** Adds one row to a CSV text, every field in quotes. A null field is written empty. */
    static void append(StringBuilder csv, String... fields) {
        for (int i = 0; i < fields.length; i++) {
            String field = fields[i] == null ? "" : fields[i];
            csv.append(i == 0 ? "\"" : ",\"").append(field.replace("\"", "\"\"")).append('"');
        }
        csv.append('\n');
    }

    /** Reads up to and including the line end. */
    private Row readRow() {
        Row row = new Row(line);
        StringBuilder field = new StringBuilder();
        while (at < text.length()) {
            char c = text.charAt(at++);
            if (c == '"' && field.toString().trim().isEmpty()) {
                field.setLength(0);
                row.closed = readQuoted(field);
                // only blanks can stand between the closing quote and the end of the field
                at = skipBlanks(at);
                row.fields.add(field.toString());
                field.setLength(0);
                if (at == text.length()) {
                    return row;
                }
                c = text.charAt(at++);
            } else if (c == ',' || isLineEnd(c)) {
                row.fields.add(field.toString());
                field.setLength(0);
            } else {
                field.append(c);
                continue;
            }
            if (isLineEnd(c)) {
                if (c == '\r' && at < text.length() && text.charAt(at) == '\n') {
                    at++;
                }
                line++;
                return row;
            }
        }
        row.fields.add(field.toString());
        return row;
    }

    /** Reads up to and including the closing quote. False if there is none. */
    private boolean readQuoted(StringBuilder field) {
        while (at < text.length()) {
            char c = text.charAt(at++);
            if (c == '"') {
                if (at < text.length() && text.charAt(at) == '"') {
                    at++;
                } else if (endsField(at)) {
                    return true;
                }
                // else a quote that was not doubled, as earlier versions wrote it in the units
            } else if (c == '\n') {
                line++;
            }
            field.append(c);
        }
        return false;
    }

    private boolean endsField(int from) {
        int next = skipBlanks(from);
        return next == text.length() || text.charAt(next) == ',' || isLineEnd(text.charAt(next));
    }

    private int skipBlanks(int from) {
        int next = from;
        while (next < text.length() && (text.charAt(next) == ' ' || text.charAt(next) == '\t')) {
            next++;
        }
        return next;
    }

    private static boolean isLineEnd(char c) {
        return c == '\n' || c == '\r';
    }
}
