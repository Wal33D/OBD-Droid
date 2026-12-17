package com.obddroid.ui.settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One entry of the settings screen (docs/ui-spec.md 3.2): where it sits, the preference key it
 * stores under, what kind of control it is, its choices and its default. Immutable.
 */
public final class SettingDefinition {

    /** The screen's sections, in order. */
    public enum Section {
        GENERAL,
        CONNECTION,
        REMOTE_TELEMETRY,
        CSV_EXPORT,
        COPILOT,
        ADAPTER,
        AI,
        DEBUGGING
    }

    /** The kind of control. */
    public enum Kind {
        /** On or off; stored as a boolean. */
        SWITCH,
        /** One line of text; stored as a string. */
        TEXT,
        /** Several lines of text, one entry per line; stored as a string. */
        MULTILINE_TEXT,
        /** A whole number typed as text; stored as a string. */
        NUMBER,
        /** A secret kept only in {@code SecurePreferences}; never stored here, never shown. */
        SECRET,
        /** One of {@link #choices()}; stores the choice's value string. */
        SINGLE_CHOICE,
        /** Any of {@link #choices()}; stores a string set of choice values. */
        MULTI_CHOICE,
        /** Any of the known values; stores a string set of {@code ValueKey} strings. */
        VALUE_LIST,
        /** Read-only text built from other stored keys. */
        STATUS,
        /** Opens another screen or page. */
        OPEN,
        /** Runs an action after asking. */
        ACTION,
        /** Static text. */
        NOTE
    }

    /** One choice of a single or multiple choice entry. */
    public static final class Choice {
        private final String value;
        private final int labelRes;
        private final String literalLabel;

        private Choice(String value, int labelRes, String literalLabel) {
            this.value = value;
            this.labelRes = labelRes;
            this.literalLabel = literalLabel;
        }

        /** A choice shown with a string resource. */
        public static Choice of(String value, int labelRes) {
            return new Choice(value, labelRes, null);
        }

        /** A choice shown as an identifier that is not translated (a command or model name). */
        public static Choice literal(String value, String label) {
            return new Choice(value, 0, label);
        }

        /** The stored value. */
        public String value() {
            return value;
        }

        /** The label's string resource, or 0 for a literal label. */
        public int labelRes() {
            return labelRes;
        }

        /** The label when {@link #labelRes()} is 0. */
        public String literalLabel() {
            return literalLabel;
        }
    }

    private final Section section;
    private final String key;
    private final Kind kind;
    private final int titleRes;
    private final int descriptionRes;
    private final List<Choice> choices;
    private final Object defaultValue;
    private final String dependsOn;
    private final int minNumber;
    private final int maxNumber;

    private SettingDefinition(Builder b) {
        this.section = b.section;
        this.key = b.key;
        this.kind = b.kind;
        this.titleRes = b.titleRes;
        this.descriptionRes = b.descriptionRes;
        this.choices = Collections.unmodifiableList(new ArrayList<>(b.choices));
        this.defaultValue = b.defaultValue;
        this.dependsOn = b.dependsOn;
        this.minNumber = b.minNumber;
        this.maxNumber = b.maxNumber;
    }

    public static Builder builder(Section section, String key, Kind kind, int titleRes) {
        return new Builder(section, key, kind, titleRes);
    }

    public Section section() {
        return section;
    }

    /** The preference key, or for {@link Kind#SECRET} the {@code SecurePreferences} key. */
    public String key() {
        return key;
    }

    public Kind kind() {
        return kind;
    }

    public int titleRes() {
        return titleRes;
    }

    /** A longer explanation, or 0. */
    public int descriptionRes() {
        return descriptionRes;
    }

    public List<Choice> choices() {
        return choices;
    }

    /** The choice stored as {@code value}, or null. */
    public Choice choice(String value) {
        for (Choice c : choices) {
            if (c.value.equals(value)) {
                return c;
            }
        }
        return null;
    }

    /** The values of {@link #choices()}, in order. */
    public List<String> choiceValues() {
        List<String> out = new ArrayList<>(choices.size());
        for (Choice c : choices) {
            out.add(c.value);
        }
        return out;
    }

    /**
     * The value of a fresh install: a {@link Boolean} for switches, a {@link String} for text,
     * numbers and single choices, a {@link Set} of strings for multiple choices, or null for
     * "not set" (and for value lists, where nothing saved means all values).
     */
    public Object defaultValue() {
        return defaultValue;
    }

    /** The key of the switch that must be on for this entry to be enabled, or null. */
    public String dependsOn() {
        return dependsOn;
    }

    /** The smallest number accepted by a {@link Kind#NUMBER} entry. */
    public int minNumber() {
        return minNumber;
    }

    /** The largest number accepted by a {@link Kind#NUMBER} entry. */
    public int maxNumber() {
        return maxNumber;
    }

    /** True for entries that keep a value in the default preferences. */
    public boolean storesPreference() {
        switch (kind) {
            case SWITCH:
            case TEXT:
            case MULTILINE_TEXT:
            case NUMBER:
            case SINGLE_CHOICE:
            case MULTI_CHOICE:
            case VALUE_LIST:
                return true;
            default:
                return false;
        }
    }

    @Override
    public String toString() {
        return section + "/" + key + " (" + kind + ")";
    }

    public static final class Builder {
        private final Section section;
        private final String key;
        private final Kind kind;
        private final int titleRes;
        private int descriptionRes;
        private final List<Choice> choices = new ArrayList<>();
        private Object defaultValue;
        private String dependsOn;
        private int minNumber = 0;
        private int maxNumber = Integer.MAX_VALUE;

        private Builder(Section section, String key, Kind kind, int titleRes) {
            this.section = section;
            this.key = key;
            this.kind = kind;
            this.titleRes = titleRes;
        }

        public Builder description(int res) {
            this.descriptionRes = res;
            return this;
        }

        public Builder choice(Choice choice) {
            choices.add(choice);
            return this;
        }

        public Builder defaultValue(boolean value) {
            this.defaultValue = value;
            return this;
        }

        public Builder defaultValue(String value) {
            this.defaultValue = value;
            return this;
        }

        public Builder defaultEmptySet() {
            this.defaultValue = Collections.unmodifiableSet(new LinkedHashSet<String>());
            return this;
        }

        public Builder dependsOn(String switchKey) {
            this.dependsOn = switchKey;
            return this;
        }

        public Builder range(int min, int max) {
            this.minNumber = min;
            this.maxNumber = max;
            return this;
        }

        public SettingDefinition build() {
            return new SettingDefinition(this);
        }
    }
}
