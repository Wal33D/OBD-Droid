package com.obddroid.link.elm;

/** Receives every adapter line as it arrives, before header stripping or decoding (spec C14). */
public interface RawLineListener {

    /**
     * @param command the command outstanding when the line arrived, or null for unsolicited bytes
     * @param line one non-empty adapter line, control characters removed
     */
    void onLine(String command, String line);
}
