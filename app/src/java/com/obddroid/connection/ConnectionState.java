package com.obddroid.connection;

/**
 * State of the connection to the adapter (the transport), as the app's screens see it. The state
 * of the vehicle bus behind the adapter is reported separately, through
 * {@link ObdLink.Listener#onStatus(String)}.
 */
public enum ConnectionState {
    /** Nothing open and nothing tried yet. */
    NONE,
    /** Opening the transport. */
    CONNECTING,
    /** The transport is open. */
    CONNECTED,
    /** The transport closed, failed to open, or was lost. */
    OFFLINE;

    public boolean isConnected() {
        return this == CONNECTED;
    }
}
