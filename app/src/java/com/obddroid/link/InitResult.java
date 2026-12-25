package com.obddroid.link;

import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;

import java.util.Collections;
import java.util.List;

/** The outcome of the initialisation sequence (spec 4.2). */
public final class InitResult {

    private final LinkState state;
    private final ObdError error;
    private final AdapterInfo adapter;
    private final SupportedPids supportedPids;
    private final List<VehicleInfo> vin;
    private final List<EcuFailure> walkFailures;

    InitResult(LinkState state, ObdError error, AdapterInfo adapter, SupportedPids supportedPids,
            List<VehicleInfo> vin) {
        this(state, error, adapter, supportedPids, vin, Collections.<EcuFailure>emptyList());
    }

    /** @param walkFailures what failed in the walk that read {@code supportedPids} */
    InitResult(LinkState state, ObdError error, AdapterInfo adapter, SupportedPids supportedPids,
            List<VehicleInfo> vin, List<EcuFailure> walkFailures) {
        this.state = state;
        this.error = error;
        this.adapter = adapter;
        this.supportedPids = supportedPids;
        this.vin = vin == null ? Collections.<VehicleInfo>emptyList() : vin;
        this.walkFailures = Collections.unmodifiableList(walkFailures);
    }

    /** {@code VEHICLE_CONNECTED}, {@code NO_VEHICLE_DATA}, {@code DISCONNECTED} or {@code LINK_LOST}. */
    public LinkState state() {
        return state;
    }

    /** True if a vehicle answered. */
    public boolean vehicleConnected() {
        return state == LinkState.VEHICLE_CONNECTED;
    }

    /** True if the adapter itself answered (steps 1–10 done). */
    public boolean adapterReady() {
        return adapter != null;
    }

    /** Why the vehicle (or adapter) is not connected, or null. */
    public ObdError error() {
        return error;
    }

    public AdapterInfo adapter() {
        return adapter;
    }

    /** Service 01 supported PIDs per ECU, or null if no vehicle answered. */
    public SupportedPids supportedPids() {
        return supportedPids;
    }

    /**
     * The failures of the walk that read {@link #supportedPids()}, such as a later range that got
     * no answer ("01 20: BUS_ERROR"); empty if there were none.
     */
    List<EcuFailure> walkFailures() {
        return walkFailures;
    }

    /** The VIN answers read at step 13, per ECU; empty if none (partial results allowed). */
    public List<VehicleInfo> vin() {
        return vin;
    }
}
