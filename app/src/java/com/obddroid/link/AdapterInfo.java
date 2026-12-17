package com.obddroid.link;

import com.obddroid.link.elm.ElmProtocol;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What initialisation learned about the adapter (spec 2.2 {@code adapterInfo()}). */
public final class AdapterInfo {

    private static final Pattern IDENTITY = Pattern.compile("^(\\S+)\\s+v?([0-9][0-9A-Za-z.]*)");
    private static final Pattern VOLTAGE = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*V?", Pattern.CASE_INSENSITIVE);

    private final String identity;
    private final String description;
    private final Double voltage;
    private final ElmProtocol protocol;
    private final boolean protocolAutomatic;
    private final Set<String> unsupportedCommands;
    private final LinkOptions.AdaptiveTiming adaptiveTiming;

    AdapterInfo(String identity, String description, Double voltage, ElmProtocol protocol, boolean protocolAutomatic,
            Set<String> unsupportedCommands, LinkOptions.AdaptiveTiming adaptiveTiming) {
        this.identity = identity;
        this.description = description;
        this.voltage = voltage;
        this.protocol = protocol;
        this.protocolAutomatic = protocolAutomatic;
        this.unsupportedCommands = Collections.unmodifiableSet(new TreeSet<>(unsupportedCommands));
        this.adaptiveTiming = adaptiveTiming;
    }

    /** The identity line, for example {@code ELM327 v1.5}, or null. */
    public String identity() {
        return identity;
    }

    /** The chip name from the identity ({@code ELM327}), or null. */
    public String chip() {
        if (identity == null) {
            return null;
        }
        Matcher m = IDENTITY.matcher(identity.trim());
        return m.find() ? m.group(1) : identity.trim();
    }

    /**
     * The version text from the identity ({@code 1.5}, {@code 1.4b}), or null. Only a hint:
     * clones claim versions they do not implement (quirk Q-01).
     */
    public String version() {
        if (identity == null) {
            return null;
        }
        Matcher m = IDENTITY.matcher(identity.trim());
        return m.find() ? m.group(2) : null;
    }

    /** The {@code AT@1} device description, or null. */
    public String description() {
        return description;
    }

    /** Supply voltage from {@code ATRV}, or null if unknown (quirk Q-11). */
    public Double voltage() {
        return voltage;
    }

    /** The vehicle protocol, or null if not detected. */
    public ElmProtocol protocol() {
        return protocol;
    }

    /** True if the adapter found the protocol by searching ({@code ATDPN} prefix {@code A}). */
    public boolean protocolAutomatic() {
        return protocolAutomatic;
    }

    /** Commands answered {@code ?} this session (compact, upper case). */
    public Set<String> unsupportedCommands() {
        return unsupportedCommands;
    }

    /** False if the adapter answered {@code ?} to {@code ATS0}/{@code ATS1} (v1.0–1.2, spec 4.2 step 5). */
    public boolean spacesControlSupported() {
        return !unsupportedCommands.contains("ATS0") && !unsupportedCommands.contains("ATS1");
    }

    /** The timing mode in effect: the setting, or {@code APP} if the adapter rejected {@code ATAT}. */
    public LinkOptions.AdaptiveTiming adaptiveTiming() {
        return adaptiveTiming;
    }

    /** Parses an {@code ATRV} reply such as {@code 12.6V}; null if it is not a voltage. */
    public static Double parseVoltage(String line) {
        if (line == null) {
            return null;
        }
        Matcher m = VOLTAGE.matcher(line.trim());
        if (!m.matches()) {
            return null;
        }
        return Double.valueOf(m.group(1));
    }

    @Override
    public String toString() {
        return identity + ", " + (protocol == null ? "no protocol" : protocol.displayName())
                + (voltage == null ? "" : ", " + voltage + " V");
    }
}
