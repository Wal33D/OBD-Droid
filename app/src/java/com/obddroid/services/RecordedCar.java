package com.obddroid.services;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink;

/**
 * Tells whose readings a CSV recording gets, so that no file holds two cars, or a car and the demo
 * (obd-9nms). After a new connection it is the same car if the VIN is known on both sides and the
 * same, or, while a VIN is not known, if the same adapter is back within a minute. Everything else
 * counts as another car.
 */
final class RecordedCar {

    /** Whose a reading is, as seen from the file that is being written. */
    enum Verdict {
        /** It belongs in the file. */
        SAME,
        /** A new file begins with it. */
        ANOTHER,
        /** The VIN may still tell, so the reading is not to be written yet. */
        UNDECIDED
    }

    /** How long after the last reading the same adapter is still taken to be in the same car. */
    static final long SAME_ADAPTER_MS = 60_000;
    /** How long readings wait for the VIN, which is read right after the vehicle is found. */
    static final long VIN_WAIT_MS = 10_000;

    /** What the app reads from at one moment. */
    static final class Source {
        private final boolean demo;
        private final String connection;
        private final String adapter;
        private final String vin;

        private Source(boolean demo, String connection, String adapter, String vin) {
            this.demo = demo;
            this.connection = connection;
            this.adapter = adapter;
            this.vin = vin;
        }

        static Source demo() {
            return new Source(true, null, null, null);
        }

        /** @param adapter null if it cannot be told from others; the VIN null while it is not known */
        static Source car(String connection, String adapter, String vin) {
            return new Source(false, connection, adapter, vin);
        }

        /** The connection open now, or null without one. */
        static Source now() {
            ObdLink link = LinkService.get().current();
            if (link != null && link.isDemoRunning()) {
                return demo();
            }
            String connection = LinkService.get().connectionId();
            return link == null || connection == null ? null
                    : car(connection, link.adapterId(), VehicleManager.getInstance().getCurrentVIN());
        }
    }

    /** What the file's last reading came from, with the VIN if it was known at any time since the file began. */
    private Source file;
    private long lastReading;
    /** What the readings that wait for a decision come from, or null. */
    private Source waiting;
    private long waitingSince;
    private long lastWaiting;

    /**
     * A vehicle reading came; readings of the phone's own sensors do not count.
     *
     * @param source where it came from, or null if that is not known any more
     */
    Verdict reading(Source source, long nowMillis) {
        if (source == null) {
            return waiting != null ? Verdict.UNDECIDED : Verdict.SAME;
        }
        Verdict verdict = judge(source, nowMillis);
        if (verdict == Verdict.UNDECIDED) {
            if (waiting == null) {
                waitingSince = nowMillis;
            }
            waiting = source;
            lastWaiting = nowMillis;
            return verdict;
        }
        waiting = null;
        lastReading = nowMillis;
        boolean keepVin = verdict == Verdict.SAME && source.vin == null && file != null;
        file = keepVin ? new Source(source.demo, source.connection, source.adapter, file.vin) : source;
        return verdict;
    }

    private Verdict judge(Source source, long nowMillis) {
        if (file == null || (file.demo && source.demo)) {
            return Verdict.SAME;
        }
        if (file.demo != source.demo) {
            return Verdict.ANOTHER;
        }
        if (file.vin != null && source.vin != null) {
            return file.vin.equals(source.vin) ? Verdict.SAME : Verdict.ANOTHER;
        }
        if (file.connection.equals(source.connection)) {
            return Verdict.SAME;
        }
        if (source.adapter != null && source.adapter.equals(file.adapter)
                && nowMillis - lastReading <= SAME_ADAPTER_MS) {
            return Verdict.SAME;
        }
        boolean vinMayCome = file.vin != null && (waiting == null || nowMillis - waitingSince < VIN_WAIT_MS);
        return vinMayCome ? Verdict.UNDECIDED : Verdict.ANOTHER;
    }

    /** Whether readings have waited for the VIN for as long as they may. */
    boolean waitIsOver(long nowMillis) {
        return waiting != null && nowMillis - waitingSince >= VIN_WAIT_MS;
    }

    /** No VIN will come for the readings that wait: they are taken for another car's. */
    void stopWaiting() {
        if (waiting != null) {
            file = waiting;
            lastReading = lastWaiting;
            waiting = null;
        }
    }
}
