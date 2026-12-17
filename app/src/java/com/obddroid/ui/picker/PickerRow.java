package com.obddroid.ui.picker;

import java.util.Locale;

/**
 * One row of the picker's Bluetooth or USB list, free of Android types so the list logic is
 * testable on the JVM. The view turns it into text: {@link #title()} null means "unknown
 * device", and {@link #recent()} and {@link #usable()} pick the badge and the dimming.
 */
public final class PickerRow {

    private final PickerTab tab;
    private final String key;
    private final String title;
    private final String reportedName;
    private final String detail;
    private final boolean recent;
    private final boolean usable;
    private final boolean likelyObd;

    private PickerRow(PickerTab tab, String key, String title, String reportedName, String detail,
            boolean recent, boolean usable, boolean likelyObd) {
        this.tab = tab;
        this.key = key;
        this.title = title;
        this.reportedName = reportedName;
        this.detail = detail;
        this.recent = recent;
        this.usable = usable;
        this.likelyObd = likelyObd;
    }

    /**
     * A paired Bluetooth device.
     *
     * @param nickname the user's name for it, or null or blank for none
     * @param recent   it is the adapter the app connected to last
     */
    static PickerRow bluetooth(DeviceSource.Paired d, String nickname, boolean recent) {
        String reported = blankToNull(d.name);
        String shown = blankToNull(nickname) != null ? nickname.trim() : reported;
        return new PickerRow(PickerTab.BLUETOOTH, d.address, shown, reported, d.address, recent, true,
                looksLikeObdAdapter(reported) || looksLikeObdAdapter(nickname));
    }

    /** An attached USB device; usable only when a serial driver recognised it. */
    static PickerRow usb(DeviceSource.Attached d) {
        String ids = String.format(Locale.ROOT, "%04X:%04X", d.vendorId & 0xFFFF, d.productId & 0xFFFF);
        String product = blankToNull(d.productName);
        return new PickerRow(PickerTab.USB, d.deviceName, product, product, ids + "  " + d.deviceName, false,
                d.port != null, d.port != null);
    }

    /** Which list the row belongs to. */
    public PickerTab tab() {
        return tab;
    }

    /** The Bluetooth address, or the system's USB device name: what choosing the row sends. */
    public String key() {
        return key;
    }

    /** The nickname, else the name the device reports; null when there is neither. */
    public String title() {
        return title;
    }

    /** The name the device reports, or null; shown under a nickname so both are visible. */
    public String reportedName() {
        return reportedName;
    }

    /** The second line: the Bluetooth address, or USB vendor:product IDs and device name. */
    public String detail() {
        return detail;
    }

    /** The adapter the app used last. */
    public boolean recent() {
        return recent;
    }

    /** False for a USB device no serial driver recognises; such a row cannot be chosen. */
    public boolean usable() {
        return usable;
    }

    /** The name suggests an OBD adapter (ELM327 and its clones), for the device-kind label. */
    public boolean likelyObd() {
        return likelyObd;
    }

    /** True when a nickname hides the reported name, so the view shows both. */
    public boolean hasNickname() {
        return title != null && reportedName != null && !title.equals(reportedName);
    }

    private static final String[] OBD_WORDS = {"obd", "elm", "vlink", "v-link", "vgate", "veepeak", "konnwei"};

    static boolean looksLikeObdAdapter(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String w : OBD_WORDS) {
            if (lower.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static String blankToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s;
    }

    @Override
    public String toString() {
        return tab + " " + key + " '" + title + "'" + (recent ? " recent" : "") + (usable ? "" : " unusable");
    }
}
