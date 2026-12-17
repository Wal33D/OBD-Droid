package com.obddroid.ui.model;

/**
 * Where the main screen's data comes from (docs/ui-spec.md 2.1). Replaces the mode enum that
 * lived in the old main activity.
 */
public enum OperatingMode {
    /** No link. */
    OFFLINE,
    /** A real adapter is linked over Bluetooth, USB or Wi-Fi. */
    ONLINE,
    /** The demo source feeds the link. */
    DEMO,
    /** A recorded data file is replayed. */
    FILE;

    /** True when the toolbar shows the "connected" icon: every mode that has a data source. */
    public boolean showsConnected() {
        return this != OFFLINE;
    }
}
