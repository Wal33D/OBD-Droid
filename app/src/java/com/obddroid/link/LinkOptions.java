package com.obddroid.link;

import com.obddroid.link.elm.ElmProtocol;
import com.obddroid.link.elm.Hex;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The settings the layer honours (spec section 11). Immutable; build with {@link #builder()}. */
public final class LinkOptions {

    /** Setting {@code adaptive_timing_mode} (spec 4.4). */
    public enum AdaptiveTiming {
        /** {@code ATAT0}, default {@code ATST}. */
        OFF,
        /** {@code ATAT1}: the adapter learns. */
        ADAPTER,
        /** {@code ATAT2}: the adapter learns, more aggressively. */
        ADAPTER_AGGRESSIVE,
        /** {@code ATAT0}; the app tunes {@code ATST} itself. */
        APP
    }

    private final AdaptiveTiming adaptiveTiming;
    private final List<String> customInitCommands;
    private final Set<String> disabledCommands;
    private final int resetOnErrorCount;
    private final int dataDisableMax;
    private final ElmProtocol preferredProtocol;
    private final boolean spaces;
    private final boolean readVinAtInit;

    private LinkOptions(Builder b) {
        this.adaptiveTiming = b.adaptiveTiming;
        this.customInitCommands = Collections.unmodifiableList(new ArrayList<>(b.customInitCommands));
        this.disabledCommands = Collections.unmodifiableSet(new HashSet<>(b.disabledCommands));
        this.resetOnErrorCount = b.resetOnErrorCount;
        this.dataDisableMax = b.dataDisableMax;
        this.preferredProtocol = b.preferredProtocol;
        this.spaces = b.spaces;
        this.readVinAtInit = b.readVinAtInit;
    }

    public static LinkOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public AdaptiveTiming adaptiveTiming() {
        return adaptiveTiming;
    }

    /** Setting {@code elm_custom_init_cmds}: sent at init step 9, one per entry. */
    public List<String> customInitCommands() {
        return customInitCommands;
    }

    /**
     * True if setting {@code elm_cmd_disable} covers this command (spec section 11): the
     * command is a listed entry, or a listed entry followed only by hex digits (its
     * parameter). So {@code ATE} covers {@code ATE0}, but {@code ATS} does not cover
     * {@code ATSP6}. Spaces and case are ignored.
     */
    public boolean isDisabled(String command) {
        String c = Hex.compact(command);
        if (disabledCommands.contains(c)) {
            return true;
        }
        // Strip trailing hex digits one at a time; each shorter prefix is a candidate stem.
        for (int end = c.length(); end > 0 && isHexDigit(c.charAt(end - 1)); end--) {
            if (disabledCommands.contains(c.substring(0, end - 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHexDigit(char ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'A' && ch <= 'F');
    }

    /** Setting {@code elm_reset_on_nrc}: consecutive errors before re-init; 0 = never. */
    public int resetOnErrorCount() {
        return resetOnErrorCount;
    }

    /** Setting {@code data_disable_max}: failures before a PID is suspended (spec 5.2). */
    public int dataDisableMax() {
        return dataDisableMax;
    }

    /** The preferred protocol from the picker, or null for automatic. */
    public ElmProtocol preferredProtocol() {
        return preferredProtocol;
    }

    /** Ask for spaces in replies ({@code ATS1}) rather than none ({@code ATS0}). */
    public boolean spaces() {
        return spaces;
    }

    /** Read the VIN at init step 13. */
    public boolean readVinAtInit() {
        return readVinAtInit;
    }

    public static final class Builder {
        private AdaptiveTiming adaptiveTiming = AdaptiveTiming.ADAPTER;
        private final List<String> customInitCommands = new ArrayList<>();
        private final Set<String> disabledCommands = new HashSet<>();
        private int resetOnErrorCount = 0;
        private int dataDisableMax = 3;
        private ElmProtocol preferredProtocol;
        private boolean spaces = true;
        private boolean readVinAtInit = true;

        public Builder adaptiveTiming(AdaptiveTiming mode) {
            this.adaptiveTiming = mode;
            return this;
        }

        public Builder customInitCommand(String command) {
            String c = command.trim();
            if (!c.isEmpty()) {
                customInitCommands.add(c);
            }
            return this;
        }

        public Builder disableCommand(String command) {
            String c = Hex.compact(command);
            if (!c.isEmpty()) {
                disabledCommands.add(c);
            }
            return this;
        }

        public Builder resetOnErrorCount(int count) {
            this.resetOnErrorCount = Math.max(0, count);
            return this;
        }

        public Builder dataDisableMax(int count) {
            this.dataDisableMax = Math.max(1, count);
            return this;
        }

        public Builder preferredProtocol(ElmProtocol protocol) {
            this.preferredProtocol = protocol == ElmProtocol.AUTO ? null : protocol;
            return this;
        }

        public Builder spaces(boolean on) {
            this.spaces = on;
            return this;
        }

        public Builder readVinAtInit(boolean read) {
            this.readVinAtInit = read;
            return this;
        }

        public LinkOptions build() {
            return new LinkOptions(this);
        }
    }
}
