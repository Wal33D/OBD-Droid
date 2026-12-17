package com.obddroid.link;

/**
 * Debug logging hook for the link layer. The layer has no Android dependency, so the app
 * supplies an implementation (for example one that forwards to {@code android.util.Log}).
 * Raw adapter traffic is logged at debug level only (spec section 12).
 */
public interface LinkLogger {

    void debug(String message);

    /** Discards everything. */
    LinkLogger NONE = new LinkLogger() {
        @Override
        public void debug(String message) {
        }
    };
}
