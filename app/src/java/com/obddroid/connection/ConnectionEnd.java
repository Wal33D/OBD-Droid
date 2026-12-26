package com.obddroid.connection;

/**
 * How the last adapter connection ended, when it ended by itself. The link decides it together
 * with the message it shows ({@link ObdLink.Listener#onMessage}), and keeps it, so a screen that
 * was not listening at the time can still ask ({@link ObdLink#connectionEnd()}).
 */
public enum ConnectionEnd {
    /**
     * Nothing to tell: no connection yet, one is opening or open, or the user closed the last one.
     */
    NONE,
    /** The transport never opened ("unable to connect"). */
    NEVER_OPENED,
    /** The transport opened, but the adapter did not answer its setup ("adapter not responding"). */
    ADAPTER_SILENT,
    /** The transport was open and is gone, during the adapter's setup or later ("connection lost"). */
    LOST
}
