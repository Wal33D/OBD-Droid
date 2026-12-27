package com.obddroid.connection;

import android.bluetooth.BluetoothDevice;
import android.content.Context;

import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.obddroid.link.ClearConfirmation;
import com.obddroid.link.ClearResult;
import com.obddroid.link.FreezeFrame;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.ControlTestId;
import com.obddroid.link.decode.DecodedValue;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.MonitorTest;
import com.obddroid.link.decode.SupportedPids;
import com.obddroid.link.decode.VehicleInfo;
import com.obddroid.link.value.ValueStore;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Stands in for the app's link in {@link LinkService#get()}, for tests of screens and services. It
 * polls nothing; it knows whether it was asked to, and a test says when it connects. Requests are
 * never answered.
 */
public final class FakeLink extends AbstractObdLink {

    /** Live data was started and not stopped since. */
    public boolean polling;
    public boolean demo;
    public String adapter;

    private FakeLink() {
        super(Runnable::run);
    }

    /** Makes a new one the app's link until {@link #remove}. */
    public static FakeLink install(Context app) {
        FakeLink link = new FakeLink();
        set("appContext", app);
        LinkService.get().adopt(link);
        return link;
    }

    /** Leaves the app without a link, as it is before the first one. */
    public void remove() {
        connection(ConnectionState.OFFLINE);
        set("active", null);
        set("appContext", null);
        set("vehicleStatus", VehicleStatus.NONE);
    }

    /** The adapter connection came to this state. */
    public void connection(ConnectionState state) {
        setState(state);
    }

    private static void set(String field, Object value) {
        try {
            Field f = LinkService.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(LinkService.get(), value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public ProtocolEngine engine() {
        return ProtocolEngine.NEW;
    }

    @Override
    public String adapterId() {
        return adapter;
    }

    @Override
    public boolean isDemoRunning() {
        return demo;
    }

    @Override
    public void startLiveData() {
        polling = true;
    }

    @Override
    public void stopActivity() {
        polling = false;
    }

    @Override
    public boolean isActive() {
        return polling;
    }

    @Override
    public Set<Integer> ecuAddresses() {
        return Collections.emptySet();
    }

    @Override
    public ValueStore values() {
        return LinkService.get().values();
    }

    @Override
    public void connectBluetooth(BluetoothDevice device, boolean secure) {
    }

    @Override
    public void connectUsb(UsbSerialPort port) {
    }

    @Override
    public void connectNetwork(String host, int port) {
    }

    @Override
    public void disconnect() {
    }

    @Override
    public void initialize() {
    }

    @Override
    public void sleep() {
    }

    @Override
    public void startDemo() {
    }

    @Override
    public void stopDemo() {
    }

    @Override
    public void clearEcuSelection() {
    }

    @Override
    public void sendRaw(String command) {
    }

    @Override
    public void setCustomValues(List<CustomValue> customValues) {
    }

    @Override
    public void readDtcs(Dtc.Kind kind, Callback<ObdResult<List<Dtc>>> callback) {
    }

    @Override
    public void clearDtcs(ClearConfirmation confirmation, Callback<ObdResult<ClearResult>> callback) {
    }

    @Override
    public void freezeFrame(int frame, Callback<ObdResult<FreezeFrame>> callback) {
    }

    @Override
    public void vehicleInfo(int infoType, Callback<ObdResult<List<VehicleInfo>>> callback) {
    }

    @Override
    public void readCurrent(int[] pids, Callback<ObdResult<List<DecodedValue>>> callback) {
    }

    @Override
    public void discoverSupported(int service, Callback<ObdResult<SupportedPids>> callback) {
    }

    @Override
    public void allMonitorTests(Callback<ObdResult<List<MonitorTest>>> callback) {
    }

    @Override
    public void supportedControlTests(Callback<ObdResult<List<ControlTestId>>> callback) {
    }

    @Override
    public void selectEcu(int ecu, Callback<ObdResult<Integer>> callback) {
    }

    @Override
    public void dispose() {
    }
}
