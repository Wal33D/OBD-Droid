package com.obddroid.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;

import com.obddroid.connection.ObdLink;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Test;

/** obd-llp0: a scan asked for without a scan screen runs in the service, and the answer says so. */
public class ScanServiceStarterTest {

    private static final int WAIT_SECONDS = 10;
    private static final ScanConfiguration ASKED = ScanConfiguration.getDefault();

    private final Service service = new Service();
    private final Binding context = new Binding();

    /** The scan service without Android, whose scan only waits for its end. */
    private static final class Service extends ScanOrchestrator {
        final List<ScanConfiguration> scanned = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch running = new CountDownLatch(1);
        final CountDownLatch goOn = new CountDownLatch(1);
        ObdLink link = (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(),
                new Class<?>[]{ObdLink.class}, (proxy, method, args) -> null);
        boolean refuseForeground;

        @Override
        void enterForeground() {
            if (refuseForeground) {
                throw new IllegalStateException("not allowed");
            }
        }

        @Override
        void leaveForeground() {
        }

        @Override
        ObdLink vehicleLink() {
            return link;
        }

        @Override
        void executeScan(ObdLink scannedLink, ScanConfiguration configuration) {
            scanned.add(configuration);
            running.countDown();
            try {
                goOn.await(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Connects the service on a thread of its own, as Android does on the main thread. */
    private final class Binding extends ContextWrapper {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        boolean found = true;
        boolean connects = true;
        ServiceConnection connection;

        Binding() {
            super(null);
        }

        @Override
        public boolean bindService(Intent intent, ServiceConnection connection, int flags) {
            calls.add("bind " + (flags == Context.BIND_AUTO_CREATE));
            this.connection = connection;
            if (found && connects) {
                new Thread(this::connect).start();
            }
            return found;
        }

        void connect() {
            connection.onServiceConnected(null, service.onBind(null));
        }

        @Override
        public void unbindService(ServiceConnection connection) {
            calls.add("unbind");
        }
    }

    @After
    public void tearDown() {
        service.goOn.countDown();
        service.onDestroy();
    }

    private ScanStart start(long waitMillis) throws InterruptedException {
        return new ScanServiceStarter(waitMillis).start(context, ASKED);
    }

    private ScanStart start() throws InterruptedException {
        return start(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
    }

    @Test
    public void theScanAskedForRunsAndTheServiceIsLetGo() throws Exception {
        assertEquals(ScanStart.STARTED, start());

        assertEquals(true, service.running.await(WAIT_SECONDS, TimeUnit.SECONDS));
        assertSame(ASKED, service.scanned.get(0));
        assertEquals(Arrays.asList("bind true", "unbind"), context.calls);
    }

    @Test
    public void aSecondScanIsNotStartedWhileOneRuns() throws Exception {
        assertEquals(ScanStart.STARTED, start());
        assertEquals(true, service.running.await(WAIT_SECONDS, TimeUnit.SECONDS));

        assertEquals(ScanStart.ALREADY_RUNNING, start());
        assertEquals(1, service.scanned.size());
    }

    @Test
    public void withoutAVehicleNothingStarts() throws Exception {
        service.link = null;

        assertEquals(ScanStart.NO_VEHICLE, start());
        assertEquals(Collections.emptyList(), service.scanned);
    }

    @Test
    public void whatAndroidRefusesIsNotCalledStarted() throws Exception {
        service.refuseForeground = true;

        assertEquals(ScanStart.NOT_ALLOWED, start());
        assertEquals(Collections.emptyList(), service.scanned);
        assertEquals(Arrays.asList("bind true", "unbind"), context.calls);
    }

    @Test
    public void aServiceThatIsNotFoundIsReported() throws Exception {
        context.found = false;

        assertEquals(ScanStart.NO_SERVICE, start());
        assertEquals(Arrays.asList("bind true", "unbind"), context.calls);
    }

    /** Otherwise the user is told that no scan runs, and then one does. */
    @Test
    public void aServiceThatConnectsTooLateStartsNothing() throws Exception {
        context.connects = false;

        assertEquals(ScanStart.NO_SERVICE, start(1));
        context.connect();

        assertEquals(false, service.isScanning());
        assertEquals(Collections.emptyList(), service.scanned);
    }
}
