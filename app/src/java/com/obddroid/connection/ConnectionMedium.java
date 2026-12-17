package com.obddroid.connection;

/**
 * How the phone reaches the adapter. The order is stored in preferences (comm_medium holds the
 * ordinal), so new values go at the end.
 */
public enum ConnectionMedium {
    BLUETOOTH,
    USB,
    NETWORK
}
