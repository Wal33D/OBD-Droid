package com.obddroid.link;

/** Observable link states (spec section 10). The names are the spec's own. */
public enum LinkState {
    /** Start; after {@code close()}; after the link was lost and not yet reopened. */
    DISCONNECTED,
    /** The transport is opening. Set by whoever opens the transport. */
    CONNECTING,
    /** Transport open, initialisation sequence running (progress events). */
    ADAPTER_INIT,
    /** Initialisation done, no vehicle protocol yet. */
    ADAPTER_READY,
    /** Protocol detection running. */
    SEARCHING,
    /** Protocol detected, PID discovery done. */
    VEHICLE_CONNECTED,
    /** One ECU chosen for physical addressing. */
    ECU_SELECTED,
    /** The adapter works but no ECU answers. */
    NO_VEHICLE_DATA,
    /** The user stopped polling; the link stays open and the vehicle still answers requests. */
    STOPPED,
    /** Transport error. */
    LINK_LOST
}
