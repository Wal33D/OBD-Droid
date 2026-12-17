package com.obddroid.ui.picker;

/** The three kinds of adapter the picker offers, one tab each (ui-spec 3.7). */
public enum PickerTab {
    /** Paired Bluetooth Classic adapters. */
    BLUETOOTH,
    /** USB serial adapters attached to the phone. */
    USB,
    /** Wi-Fi adapters reached by address and port. */
    NETWORK
}
