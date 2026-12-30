package com.obddroid.ui.activities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.obddroid.R;
import com.obddroid.connection.LinkService;
import com.obddroid.connection.ProtocolEngine;
import com.obddroid.ecu.EcuDataPv;
import com.obddroid.link.OldCarAdapter;
import com.obddroid.link.OldCarAdapter.Mode9;
import com.obddroid.obd.ObdProt;
import com.obddroid.services.VehicleManager;
import com.obddroid.utils.FakeVinWeb;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.fakes.RoboMenuItem;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * obd-ndcx: the home screen the app starts, on the new engine, connected to a simulated old car. It
 * has to ask for the VIN, and the cover over the dashboard has to go, with a VIN and without one.
 * <p>
 * The adapter is a server on this machine, reached the way the user reaches a Wi-Fi adapter. The
 * screen's clock moves only where a test moves it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainActivityVehicleInfoTest {

    /** What the footer says of a car that works but gives no VIN. */
    private static final String NO_VIN = "This car does not give its VIN";
    private static final String VIN = "1HGBH41JXMN109186"; // the standard test VIN

    /** The VIN requests of a connection that asks once: the engine's own, as it starts, and the screen's. */
    private static final int ONCE = 2;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private FakeVinWeb web;
    private Adapter adapter;
    private ActivityController<MainActivity> controller;
    private MainActivity home;

    @Before
    public void setUp() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        // The VIN database counts as fresh, so nothing is downloaded, and no VIN leaves the machine
        app.getSharedPreferences("database_updates", Context.MODE_PRIVATE).edit()
                .putLong("last_update_timestamp", System.currentTimeMillis()).commit();
        web = new FakeVinWeb(folder.newFile());
        ReflectionHelpers.setField(VehicleManager.getInstance(), "vinDecoder", web.newDecoder());

        controller = Robolectric.buildActivity(MainActivity.class).setup();
        home = controller.get();
        idle();
    }

    @After
    public void tearDown() throws Exception {
        if (controller != null) {
            controller.pause().stop().destroy();
            pass(2_000);
        }
        if (adapter != null) {
            adapter.close();
        }
        // The next test has another application
        ReflectionHelpers.setField(LinkService.get(), "appContext", null);
        ReflectionHelpers.setField(LinkService.get(), "active", null);
        ReflectionHelpers.<List<?>>getField(LinkService.get(), "listeners").clear();
        ReflectionHelpers.setStaticField(VehicleManager.class, "instance", null);
    }

    @Test
    public void aCarWithAVinIsDecodedAndTheCoverGoes() throws Exception {
        connectTo(Mode9.VIN);
        assertVehicleShown();
        assertEquals("the VIN is asked for once", ONCE, adapter.vinRequests());
    }

    @Test
    public void aCarWithoutAVinSaysSoAndTheCoverGoes() throws Exception {
        connectTo(Mode9.NO_DATA);
        assertNoVinShown();
        assertEquals("the VIN is asked for once", ONCE, adapter.vinRequests());
    }

    @Test
    public void aCarWithAVinAfterAListAndBack() throws Exception {
        connectTo(Mode9.VIN);
        assertVehicleShown();
        openAListAndGoBack();
        assertVehicleShown();
        assertEquals("the VIN is asked for once", ONCE, adapter.vinRequests());
    }

    @Test
    public void aCarWithoutAVinAfterAListAndBack() throws Exception {
        connectTo(Mode9.NO_DATA);
        assertNoVinShown();
        openAListAndGoBack();
        assertNoVinShown();
        assertEquals("the VIN is asked for once", ONCE, adapter.vinRequests());
    }

    @Test
    public void aCarWithAVinAfterAReconnect() throws Exception {
        connectTo(Mode9.VIN);
        assertVehicleShown();
        reconnect();
        assertVehicleShown();
        assertEquals("the VIN is asked for on each connection", 2 * ONCE, adapter.vinRequests());
    }

    @Test
    public void aCarWithoutAVinAfterAReconnect() throws Exception {
        connectTo(Mode9.NO_DATA);
        assertNoVinShown();
        reconnect();
        assertNoVinShown();
        assertEquals("the VIN is asked for on each connection", 2 * ONCE, adapter.vinRequests());
    }

    @Test
    public void aVinNobodyCanDecodeLeavesACoverThatATapTakesAway() throws Exception {
        web.offlineMake = null;
        web.turn(false);
        connectTo(Mode9.VIN);
        await("the decode fails", () -> VehicleManager.getInstance().isVehicleInfoUnavailable());
        assertEquals(View.VISIBLE, cover().getVisibility());
        cover().performClick();
        assertCoverGone();
        openAListAndGoBack();
        assertCoverGone();
    }

    @Test
    public void theCoverIsBackWhenTheLinkIsLost() throws Exception {
        connectTo(Mode9.VIN);
        assertVehicleShown();
        adapter.close();
        LinkService.get().link().startLiveData(); // the next thing sent finds the link dead
        await("the link is lost", () -> cover().getVisibility() == View.VISIBLE);
        assertEquals(home.getString(R.string.connection_required_title), coverText());
        cover().performClick();
        idle();
        assertEquals("only a failure goes with a tap", View.VISIBLE, cover().getVisibility());
    }

    /** obd-cn6m: the demo has nothing to connect, and its VIN is no real car's. */
    @Test
    public void theDemoHasNoCoverAndSaysItIsADemoCar() throws Exception {
        startDemo();
        assertDemoShown();
        openAListAndGoBack();
        assertDemoShown();
    }

    @Test
    public void afterTheDemoAnAdapterIsConnectedAsBefore() throws Exception {
        startDemo();
        assertDemoShown();
        disconnectByHand();
        assertEquals("nothing is connected", View.VISIBLE, cover().getVisibility());
        assertEquals(home.getString(R.string.connection_required_title), coverText());
        assertTrue(footerText(), footerText().contains("No Vehicle Connected"));

        home.onOptionsItemSelected(new RoboMenuItem(R.id.secure_connect_scan));
        idle();
        assertEquals("the picker is open", View.VISIBLE, cover().getVisibility());
        adapter = new Adapter(Mode9.VIN);
        pick(networkAdapter());
        assertEquals("the adapter connects", View.VISIBLE, cover().getVisibility());
        awaitVehicle(1);
        assertVehicleShown();
        assertEquals("the VIN is asked for once", ONCE, adapter.vinRequests());
    }

    /**
     * obd-hs4x: the backup VIN request, 3 s after an adapter was picked, comes when the demo runs.
     * It asks only when an ECU counts as selected. Only the old engine reports that, so it is set by
     * hand here.
     */
    @Test
    public void theDemoPickedRightAfterAnAdapterIsNotAskedForItsVin() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            pick(networkAdapter(silent.getLocalPort()));
            pass(1_000);
            home.onOptionsItemSelected(new RoboMenuItem(R.id.secure_connect_scan)); // gives up on it
            idle();
            pickDemo();
            VehicleManager.getInstance().setECUSelected(true);
            pass(5_000);
            assertDemoShown();
        }
    }

    /** The demo ends without the dashboard being loaded again. */
    @Test
    public void theCoverIsBackWhenTheDemoEnds() throws Exception {
        startDemo();
        assertDemoShown();
        home.onActivityResult(requestCode(), Activity.RESULT_CANCELED, null);
        idle();
        assertEquals(View.VISIBLE, cover().getVisibility());
        assertEquals(home.getString(R.string.connection_required_title), coverText());
    }

    /** obd-uvuj: left with Back and opened again while the process lives. */
    @Test
    public void theScreenOpensAgainInTheSameProcess() {
        controller.pause().stop().destroy();
        // What the old engine leaves in the list as it is made, unless another test cleared it
        ObdProt.PidPvs.put(0, new EcuDataPv());
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        home = controller.get();
        idle();
        assertEquals(View.VISIBLE, cover().getVisibility());
    }

    // ---- what the user does --------------------------------------------------------------------

    /** Picks the adapter by hand, and waits until the car answers and the VIN request was due. */
    private void connectTo(Mode9 mode9) throws Exception {
        adapter = new Adapter(mode9);
        pick(networkAdapter());
        awaitVehicle(1);
    }

    private Intent networkAdapter() {
        return networkAdapter(adapter.port());
    }

    private static Intent networkAdapter(int port) {
        return new Intent()
                .putExtra(UnifiedAdapterSelectionActivity.EXTRA_ADAPTER_TYPE, "NETWORK")
                .putExtra(UnifiedAdapterSelectionActivity.EXTRA_NETWORK_IP, "127.0.0.1")
                .putExtra(UnifiedAdapterSelectionActivity.EXTRA_NETWORK_PORT, port);
    }

    /** Picks the demo, and waits until its car answers and a VIN request would have been due. */
    private void startDemo() throws Exception {
        pickDemo();
        pass(5_000);
    }

    private void pickDemo() throws Exception {
        pick(new Intent().putExtra(UnifiedAdapterSelectionActivity.EXTRA_ADAPTER_TYPE, "DEMO"));
        await("the demo car answers", () -> LinkService.get().vehicleStatus().isVehicleConnected());
    }

    /** The disconnect icon, and yes to its question. */
    private void disconnectByHand() {
        home.onOptionsItemSelected(new RoboMenuItem(R.id.disconnect));
        idle();
        ShadowDialog.getLatestDialog().findViewById(R.id.btn_confirm).performClick();
        idle();
    }

    private void pick(Intent picked) {
        home.onActivityResult(requestCode(), Activity.RESULT_OK, picked);
    }

    private static int requestCode() {
        return ReflectionHelpers.<Integer>getStaticField(MainActivity.class, "REQUEST_CONNECT_UNIFIED");
    }

    private void reconnect() throws Exception {
        home.reconnectToLastAdapter();
        awaitVehicle(2);
    }

    private void awaitVehicle(int connections) throws Exception {
        assertEquals("the engine of a release build", ProtocolEngine.NEW,
                LinkService.get().current().engine());
        await("connection " + connections + " finds the car", () -> adapter.connections() == connections
                && LinkService.get().vehicleStatus().isVehicleConnected());
        pass(3_500); // the VIN request goes out 3 s after the car answered
    }

    private void openAListAndGoBack() {
        home.setObdService(ObdProt.OBD_SVC_DATA, "Data");
        pass(1_000);
        assertEquals("the list has no cover", null, home.findViewById(R.id.connection_loading_overlay));
        home.onOptionsItemSelected(new RoboMenuItem(android.R.id.home));
        pass(1_000);
    }

    // ---- what the user sees --------------------------------------------------------------------

    private void assertVehicleShown() throws Exception {
        await("the footer shows the vehicle", () -> footerText().contains("VIN: 109186"));
        assertEquals(VIN, VehicleManager.getInstance().getCurrentVIN());
        assertCoverGone();
    }

    private void assertNoVinShown() throws Exception {
        await("the VIN request ends without a VIN", () -> VehicleManager.getInstance().isVehicleInfoUnavailable());
        assertCoverGone();
        assertTrue(footerText(), footerText().contains("ECU Connected") && footerText().contains(NO_VIN));
    }

    private void assertDemoShown() {
        assertCoverGone();
        assertTrue(footerText(), footerText().contains("ECU Connected") && footerText().contains("Demo car"));
        assertNull("the demo's VIN is not asked for", VehicleManager.getInstance().getCurrentVIN());
    }

    /** Gone at once and still gone when every timeout has run out. */
    private void assertCoverGone() {
        idle();
        assertEquals("the cover is gone, not: " + coverText(), View.GONE, cover().getVisibility());
        pass(20_000);
        assertEquals("the cover stays gone, not: " + coverText(), View.GONE, cover().getVisibility());
    }

    private View cover() {
        return home.findViewById(R.id.connection_loading_overlay);
    }

    private String coverText() {
        return home.<TextView>findViewById(R.id.connection_loading_text).getText().toString();
    }

    private String footerText() {
        StringBuilder text = new StringBuilder();
        collectText(home.findViewById(R.id.vehicle_footer), text);
        return text.toString();
    }

    private static void collectText(View view, StringBuilder text) {
        if (view instanceof TextView) {
            text.append(((TextView) view).getText()).append(" | ");
        } else if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                collectText(((ViewGroup) view).getChildAt(i), text);
            }
        }
    }

    // ---- time ----------------------------------------------------------------------------------

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Moves the screen's clock. */
    private static void pass(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /** Waits for the link's and the decoder's threads; the screen's clock stands still meanwhile. */
    private void await(String what, BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + 15_000_000_000L;
        idle();
        while (!done.getAsBoolean()) {
            assertTrue(what + "; footer: " + footerText() + " cover " + (cover().getVisibility() == View.VISIBLE
                    ? "shown: " + coverText() : "gone") + "; commands: " + (adapter != null ? adapter.commands : "no adapter"),
                    System.nanoTime() < end);
            Thread.sleep(5);
            idle();
        }
    }

    /** A Wi-Fi adapter in an {@link OldCarAdapter} car. */
    private static final class Adapter {
        final List<String> commands = new CopyOnWriteArrayList<>();
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private final ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));

        Adapter(Mode9 mode9) throws IOException {
            Thread accepting = new Thread(() -> {
                try {
                    while (true) {
                        Socket socket = server.accept();
                        sockets.add(socket);
                        Thread serving = new Thread(() -> serve(socket, new OldCarAdapter('3', mode9, 100)));
                        serving.setDaemon(true);
                        serving.start();
                    }
                } catch (IOException closed) {
                    // the test is over
                }
            }, "test-adapter");
            accepting.setDaemon(true);
            accepting.start();
        }

        int port() {
            return server.getLocalPort();
        }

        int connections() {
            return sockets.size();
        }

        int vinRequests() {
            int count = 0;
            for (String command : commands) {
                count += command.startsWith("0902") ? 1 : 0;
            }
            return count;
        }

        /** Hands each command to the car, and its answer up to the prompt back. */
        private void serve(Socket socket, OldCarAdapter car) {
            try {
                InputStream in = socket.getInputStream();
                StringBuilder command = new StringBuilder();
                byte[] answer = new byte[256];
                for (int c = in.read(); c >= 0; c = in.read()) {
                    if (c != '\r') {
                        command.append((char) c);
                        continue;
                    }
                    commands.add(command.toString().replace(" ", ""));
                    car.write(command.append('\r').toString().getBytes(StandardCharsets.US_ASCII));
                    command.setLength(0);
                    int n;
                    do {
                        n = car.read(answer, 60_000);
                        socket.getOutputStream().write(answer, 0, n);
                    } while (n > 0 && answer[n - 1] != '>');
                }
            } catch (IOException closed) {
                // the app closed the connection
            }
        }

        void close() throws IOException {
            server.close();
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }
}
