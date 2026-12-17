package com.obddroid.ui.model;

/**
 * The views a set of selected values can be shown in (docs/ui-spec.md 2.2). Replaces the view
 * mode enum that lived in the old main activity.
 */
public enum DataViewMode {
    /** Every value, as a list. */
    LIST,
    /** The list reduced to the selected values. */
    FILTERED,
    /** The selected values over time. */
    CHART,
    /** One gauge per selected value. */
    DASHBOARD,
    /** Large values for a windscreen reflection. */
    HEADUP
}
