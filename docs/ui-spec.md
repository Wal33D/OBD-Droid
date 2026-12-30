# OBD-Droid user interface: behaviour specification for the P6 rewrite

Bead: obd-7ba.8 (PLAN.md 4.3, R6s). Written 2026-12-17 against `main` at `397d482`.
This is a specification only. It writes no code. It is the input for the clean screen
beads R6a–R6f ([`rewrite/PLAN.md`](rewrite/PLAN.md) section 4.3), which replace the 16
derived user-interface files and their resources. The integrator bead obd-7ba.9 (R6z)
then switches the app to the new screens and deletes the old ones.

**Implementers:** work from this file, [`protocol-spec.md`](protocol-spec.md), the
`com.obddroid.link` packages, the app-side link interface from obd-7ba.3, and
OBD-Droid's own code outside `rewrite/derived-paths.txt`. Never open a path in
`rewrite/derived-paths.txt` (PLAN.md section 5.2). Search the tree only with the
exclusions given at the top of that file.

## 0. How this spec was written (provenance)

- **Sources.** This spec was written from these sources only:
  - the running app, observed as a black box: a debug build of `main` at `397d482`,
    installed on a local Android emulator, in demo mode (no adapter, no car). The author
    took screenshots and dumped the visible text of the screens. The settings screen was
    walked end to end, and every list setting was opened to record its choices;
  - the screenshots in `docs/screenshots/`;
  - OBD-Droid's own code that launches, feeds or replaces the derived screens: the
    controllers already split out of the main screen (`MainConnectionState`,
    `MainMenuController`, `ConnectionOverlayController`, `DashboardCards`,
    `DashboardUiHelper`, `AutoReconnectCountdown`), `LiveDataActivity`,
    `UnifiedAdapterSelectionActivity`, `FaultCodeUiHelper`, `ObdRecyclerAdapter`, the
    telemetry managers, `OpenScreenTool`, `RemoteTelemetryUiCoordinator`,
    `CsvLoggingService`, `ScanOrchestrator`, `StateManager`, `SecurePreferences`, and
    their unit tests;
  - `AndroidManifest.xml` (the entries for the derived activities);
  - `app/build.gradle` (the chart and gauge libraries);
  - `rewrite/PLAN.md`, `rewrite/PROVENANCE.md`, `protocol-spec.md` and the
    `com.obddroid.link` packages.
- **What the author did not read.** The author did not open the bodies of the 16
  derived files or of the derived resources (layouts, menus, `xml/settings.xml`,
  drawables). Contact with them was limited to:
  - the top-level class declaration line of each of the 16 files (class name,
    `extends`), which PLAN.md 5.1 allows spec writers;
  - the line statistics already in PLAN.md and PROVENANCE.md;
  - one mistaken search whose path exclusions did not apply: it listed derived file
    names with hit counts for a class-name pattern. The hit lines were written to a
    scratch file that the author deleted without reading;
  - six visible labels (`app_name`, `select_device`, `chart`, `dashboard`, `settings`,
    `customize_display`), read from `strings.xml` because the manifest names them as
    activity titles;
  - the one-line exception headline from the emulator's crash log when the chart
    screen crashed (3.5). The stack frames were not read.
- **Structure.** The section order, the names in this document (view modes, display
  preferences, test identifiers) and the screen split are new. They follow what the
  user sees and what OBD-Droid's own call sites need, not the structure of any derived
  class. Where this spec names a derived class, it does so only to say which file a
  section replaces.
- **Wording.** Setting titles and screen texts below are this document's own
  descriptions. The new screens write their own strings (section 9); they do not copy
  the strings of the derived screens.
- **Writer.** The writer of this spec implements none of P6 (PLAN.md 5.1).
- **Added later.** The "Stored medium" and "Connection states" paragraphs of 3.7 and
  open question 8 (bead obd-vpt, 2026-12-24, `main` at `96de927`) were written from
  OBD-Droid's own `ConnectionMedium.java` and `ConnectionState.java`, and from the
  lines of `ProtocolEngineTest.java` that pin the order of the media. The writer
  searched with `tools/provenance/clean_grep` only, opened no path in
  `rewrite/derived-paths.txt`, and implements nothing.

## 1. Scope

### 1.1 What is replaced

| Derived file (today) | Replaced by | Bead |
|---|---|---|
| `ui/activities/MainActivity` | a small main activity plus feature-owned controllers (section 3.1) | R6b |
| `ui/activities/SettingsActivity` | a new settings screen (3.2) | R6c |
| `ui/activities/DashBoardActivity`, `ui/adapters/ObdGaugeAdapter` | gauge dashboard (3.3) | R6d |
| head-up display (inside `MainActivity` and `DashBoardActivity` today) | head-up display (3.4) | R6d |
| `ui/activities/ChartActivity` | chart (3.5) | R6d |
| `ui/activities/CustomPidActivity` | value display editor (3.6) | R6e |
| `ui/adapters/ColorAdapter` | colour palette and picker (3.6, 3.10) | R6a |
| `ui/activities/BtDeviceListActivity`, `ui/activities/UsbDeviceListActivity` | folded into `UnifiedAdapterSelectionActivity` (3.7) | R6f |
| `ui/adapters/ObdItemAdapter` | value list item (3.8) | R6f |
| `ui/adapters/TestResultAdapter` | test list item (3.8) | R6f |
| `ui/adapters/FaultCodeAdapter` | fault code list item (3.8) | R6f |
| `utils/ExportTask` | data export (3.9) | R6a |
| `utils/FileHelper` | recording files (3.9) | R6a |
| `ui/components/AutoHider` | auto-hide of on-screen controls (3.10) | R6a |
| `ui/components/MirrorRelativeLayout` | mirrored container for the head-up display (3.10) | R6a |

The derived resources in `derived-paths.txt` (the layouts, the four menus,
`xml/settings.xml`, `xml/device_filter.xml`, `xml/provider_paths.xml` and the five
drawables) are replaced as section 9 says.

### 1.2 What stays

These are OBD-Droid's own and are **reused**, not rewritten. Their tests stay green:

- `MainConnectionState` and `MainConnectionStateTest`: operating mode, ECU state, the
  reconnect cooldown, the disconnect guard, the once-per-session auto-reconnect
  decision, the reconnect plan and the negative-response table.
- `MainMenuController` and `MainMenuControllerTest`: the main toolbar's items.
- `ConnectionOverlayController` and its test: the overlay shown while connecting.
- `DashboardCards`, `DashboardUiHelper` and `DashboardCardsTest`: the home cards.
- `AutoReconnectCountdown` and its test; `ui/helpers/StateCleanupDialog`;
  `ui/components/VehicleInfoFooter`, `VehicleDetailsPanel`, `VehicleInfoHeader`.
- `LiveDataActivity`, `ObdRecyclerAdapter`, `FaultCodesActivity`, `FaultCodeUiHelper`
  (except its `MainActivity` overloads), `UnifiedAdapterSelectionActivity`,
  `DeviceAdapter`, `CustomPidManagerActivity`, `HelpDialogUtils`, `SnackbarHelper`,
  `EdgeToEdgeInsets`, `SecurePreferences`, `PermissionManager`.

Several of these name types that live in derived files today: `MainActivity.MODE`,
`MainActivity.DATA_VIEW_MODE`, `MainActivity.PREF_FULLSCREEN`,
`SettingsActivity.KEY_DATA_ITEMS`, `ChartActivity.POSITIONS`,
`DashBoardActivity.POSITIONS`, `ColorAdapter.getItemColor`, and the protocol state
enum. The clean beads define replacements in new, OBD-Droid-owned classes (section 2);
the integrator (obd-7ba.9) repoints the reused classes at them.

### 1.3 Data sources

The new screens read vehicle data only through:

- `com.obddroid.link.value.ValueStore` (values, unavailable marks, clears),
  `ValueDefinition` (label, units, decimals, min, max) and `DecodedValue`
  (`hasNumber()`, `isAvailable()`, `display(UnitSystem)`);
- the app-side link interface and `LinkService` from obd-7ba.3 (connect, disconnect,
  link state, medium, ECU selection, services), or `VehicleLink` where that interface
  passes it through;
- `VehicleManager` events for the decoded vehicle (already used by
  `ConnectionOverlayController` and the footer).

They never name `EcuDataPv`, `ProcessVariables`, `ElmProt`, `ObdProt` or any other
derived class.

## 2. Shared concepts

These are new names. Put them in one small package (for example `com.obddroid.ui.model`)
so the reused classes in 1.2 can depend on them instead of on the derived files.

### 2.1 Operating mode

| Mode | Meaning | Toolbar shows "connected" |
|---|---|---|
| OFFLINE | no link | no |
| ONLINE | a real adapter is linked (Bluetooth, USB or Wi-Fi) | yes |
| DEMO | the demo source feeds the link (protocol-spec 3.5) | yes |
| FILE | a recorded data file is being replayed (3.9) | yes |

`MainMenuController.showsConnected` already encodes the last column.

### 2.2 Data view modes

The views a set of selected values can be shown in:

| View | What it shows | Section |
|---|---|---|
| LIST | the value list (`LiveDataActivity` today) | (own) |
| FILTERED | the list reduced to the selected values | (own: `LiveDataActivity.applyFilter`) |
| CHART | values over time | 3.5 |
| DASHBOARD | one gauge per value | 3.3 |
| HEADUP | large values for a windscreen reflection | 3.4 |

`MainMenuController.viewModeForAction` maps the selection-mode actions to these.

### 2.3 Value selection hand-off

Today `LiveDataActivity` passes the chosen values to the chart and dashboard through a
static adapter plus an `int[]` of positions in an intent extra. The new screens take
instead:

- an intent extra holding the selected values as an ordered list of `ValueKey`
  strings (service, PID, field; ECU when an ECU is selected);
- nothing static. A screen started without the extra, or with keys the store does not
  know, shows an empty state with a short message and a way back. It never crashes.

The order of the list is the order the user selected the values in the list. That
order decides gauge order, legend order and colour order.

These screens do not start the live data polling: Live Data has. They say that they need it
while they are open, also across a rotation, so it goes on when Android destroys Live Data
below them, and it stops when the last screen or recording that needs it closes (obd-a08z).

### 2.4 Display preferences of a value

What the user can change about how one value is shown. Stored per `ValueKey` by the
app (not by `com.obddroid.link`), for example in a small JSON preference or table:

| Field | Default |
|---|---|
| colour | from the palette (2.5) |
| label | `ValueDefinition.label()` |
| scale minimum, scale maximum | `ValueDefinition.min()`, `max()`; when both are 0 or equal, derive a range from the first values seen and widen it as values arrive |
| shown in the list | yes (the `data_items` setting, 3.2) |

### 2.5 Colours

- Every value has a colour. The live data list paints the value text in it
  (`ObdRecyclerAdapter` today calls `ColorAdapter.getItemColor`), the chart draws the
  value's line and legend entry in it, and the gauge tints its scale in it (all three
  seen in demo mode).
- Without a user choice the colour comes from a fixed palette of at least 12 colours
  that read well on the app's dark background. Assign them so that the same value gets
  the same colour every time (for example by a stable hash of the `ValueKey`, or by
  the value's place in the definition table).
- The palette and the lookup are one small class with a static or injectable
  `colourFor(ValueKey)`; that replaces `ColorAdapter.getItemColor`.

### 2.6 Units and numbers

- Values are shown in the unit system of the `measure_system` setting (3.2) through
  `DecodedValue.display(UnitSystem)` and `ValueDefinition.unitMetric/unitImperial`.
  Changing the setting takes effect on screens already open.
- A value that is not available (`!isAvailable()` or `!hasNumber()`) shows "n/a" with
  its unit in the list (as today). Chart and gauge treat it as a gap: no point is
  added and the needle stays where it was. **This is a fix:** today the chart crashes
  on start when a selected value is "n/a" (3.5).
- Numbers are formatted with the value's decimals and the device locale.

### 2.7 Threads

Link and store events arrive on background threads (protocol-spec 10). Screens post
to the main thread before touching views, and stop observing in `onPause` or
`onStop` (whichever the screen documents) so no listener outlives its screen.

### 2.8 Look

- Dark theme, as the rest of the app: the toolbar style of the main screen and the
  card style of Live Data (see `docs/screenshots/`). The dashboard today has a light
  background; the new one follows the dark theme.
- Icons: Material Symbols (Apache-2.0) or OBD-Droid's own. Do not reuse
  `ic_speedometer`, `ic_headup`, `ic_filter` or `ic_chart`.
- The immersive setting (3.2) hides the system bars on every screen of this spec;
  a swipe from the edge shows them for a moment (transient bars).

## 3. Screens

Each section gives the purpose, how the screen is reached, what it does, the states it
has, and a test list. Tests named `UI-…` are JVM unit tests of plain classes
(controllers, mappers, formatters) with fakes for the link and the store. A view-level
test may use Robolectric if the bead adds it as a test dependency and says why. No
test uses a device, an emulator, an adapter or a car (rig rules).

### 3.1 Main screen and navigation (R6b; replaces `MainActivity`)

**Purpose.** The home screen: connection control, the grid of feature cards, the
vehicle footer, and the host for the Test Control view.

**Reached from.**

- the launcher (`MAIN`/`LAUNCHER`);
- a USB adapter being plugged in (`USB_DEVICE_ATTACHED`, filtered by the device filter
  in 9.2): open the main screen and offer to connect to that device. Each attach is
  offered once: a screen that the system creates again with the same intent (a
  configuration change, a restore from saved state, a reopen from the recent apps
  list) does not ask a second time. Accepting the offer opens the picker with a request
  for that device (3.7, "Start request"), so the connection starts without the user
  finding the USB tab and the device again;
- notifications: the CSV logging service and the full-scan service open the main
  screen with `SINGLE_TOP | CLEAR_TOP`. A new intent while the screen runs must not
  restart or drop the connection;
- Up from the activities that name the main screen as their parent (four entries in
  the manifest).

The manifest also gives the main screen a bare `VIEW` filter today; see 3.9 and open
question 4.

**Layout** (see `docs/screenshots/dashboard.png`):

- toolbar: app icon; title "OBD-Droid"; a subtitle with the connection status (2 lines
  below); one action icon that is "connect" when not connected and a green
  "connected" icon when connected; an overflow menu with Help and Settings;
- the card grid of `DashboardCards.ALL`, two columns, in table order. A tap opens the
  card's activity; a long press shows the card's explanation (`DashboardUiHelper`);
- the vehicle footer (`VehicleInfoFooter`), which expands into the vehicle details
  panel (`docs/screenshots/dashboard-footer.png`);
- the connection overlay over the grid (`ConnectionOverlayController`).

**Connection status subtitle.** Driven by the link state (protocol-spec 10) through
`MainConnectionState.onProtocolState` and `serviceStatus`:

| Situation | Subtitle (meaning; write your own words) |
|---|---|
| OFFLINE | not connected |
| CONNECTING, ADAPTER_INIT | connecting to the adapter |
| ADAPTER_READY, SEARCHING | adapter ready, looking for the vehicle |
| VEHICLE_CONNECTED (and DEMO, FILE) | vehicle connected (seen in demo mode) |
| ECU_SELECTED | ECU selected |
| NO_VEHICLE_DATA | no answer from the vehicle (suggest ignition on) |
| LINK_LOST | connection lost |
| the adapter connection never opened | could not connect to the adapter |
| it opened, and the adapter did not answer its setup | the adapter did not respond |

The last three rows are the ways a connection ends without the user asking. The link shows a
message for each (unable to connect, the adapter did not respond, connection lost), and the
subtitle says the same as that message. The link keeps how the connection ended
(`LinkService.connectionEnd()`), and the screen reads it, also for an end it did not see (it was
not in front). A connection that fails while the adapter is being set up is "connection lost".
Only when the link has nothing to tell does the screen name the end by how far it saw the
connection get, and an end it did not see "connection lost".

Rules kept from `MainConnectionState`: in demo mode the adapter status is not shown;
while fault codes are on screen, NO_DATA and CONNECTING keep the last good status;
once the user selected an ECU, CONNECTED does not overwrite "ECU selected", and
ECU_DETECTED shows as "ECU selected".

**Connect.** The connect icon drops any connection and opens
`UnifiedAdapterSelectionActivity` for a result. Its extras (`adapter_type`:
BLUETOOTH, USB, NETWORK or DEMO; `device_address`; `network_ip`; `network_port`;
`usb_port`) say what to connect to. The main screen saves the last adapter (type
under `LAST_ADAPTER_TYPE`, the Bluetooth address under `LAST_DEV_ADDRESS`, the network
address under `DEVICE_ADDRESS`/`DEVICE_PORT`), asks `LinkService` to connect, and sets
the mode to ONLINE or DEMO. The overlay then follows CONNECTING → DECODING →
FINALIZING → READY (or FAILED), with the 15 s vehicle timeout it already has.
When nothing could be started (the picker left no USB port, the phone has no
Bluetooth, or the Bluetooth address is not one), no link event will follow, so the
mode goes back to OFFLINE and a message says that no adapter was chosen. A Bluetooth
pick that started nothing does not replace the saved last adapter.

**Disconnect.** The connected icon asks for confirmation. On yes: stop the link, mode
OFFLINE, forget the ECU (`resetEcu`), overlay OFFLINE, footer back to "no vehicle".
Only one disconnect runs at a time (`beginDisconnect`/`endDisconnect`).

**Auto-reconnect.** Once per process, on the first resume, run
`checkAutoReconnect` with the `auto_reconnect_on_startup` setting, the last adapter,
and whether the link is already up. On COUNTDOWN show `AutoReconnectCountdown`
naming the adapter (`adapterDisplayName`), then reconnect according to
`planReconnect`: Bluetooth and Wi-Fi reconnect directly; USB opens the picker; a
missing address shows a message and opens the picker. A Bluetooth reconnect that the
phone cannot start (no Bluetooth, or a saved address that is not one) leaves the mode
OFFLINE, shows a message and opens the picker. A manual reconnect is refused
for 15 s after the last one (`reconnectCooldownSecondsLeft`), with a message giving
the seconds left; a reconnect that started nothing does not count as the last one.

**Test Control view.** The Test Control card (allowed when
`DashboardCards.testControlAllowed`) switches to a list of the vehicle's on-board
tests (OBD service 08, supported TIDs; protocol-spec C11 and open question 6). Each
row is a test list item (3.8). The toolbar title becomes "Test Control". In demo mode
the list shows the demo's tests; tapping a row or its run icon does nothing visible
today. Running a test is out of scope until the owner answers protocol-spec question
6; until then the run icon is hidden or shows "not supported yet". Leaving the view
(Back, Up or Home) runs the state cleanup with its progress dialog
(`StateCleanupDialog`, seen as a short "Resetting … step n of m" dialog) and returns to
the card grid. R6b may move this view into its own activity or controller.

**Negative responses.** Apply `MainConnectionState.nrcAction`: VIN unsupported →
the footer reports the VIN as unavailable and the service ends; Test Control
unsupported → a message and back to the grid; a single unsupported PID in service 01
→ nothing; anything else → a message with the response text.

**Other behaviour.**

- Rotation and other configuration changes keep the connection: the link lives in
  `LinkService`, not in the activity; a recreated activity re-reads the state
  (`ALREADY_CONNECTED`).
- A recreated activity shows the overlay its connection is at, and does not wait for
  the vehicle a second time. When the wait already failed on this connection (a
  decoding error, or the 15 s timeout with a VIN), the new screen shows FAILED again
  until the user taps it away, and stays READY after that. A car that gives no VIN is
  no failure: the overlay goes to READY. A decode that starts later, and the
  next connection, are waited for as usual.
- Help shows a dialog about the home screen (`HelpDialogUtils`).
- The immersive setting applies (2.8).
- Logging uses OBD-Droid's own logger name and log file name. The logging-level
  setting (3.2) sets the level of the app's `java.util.logging` root logger.
- Service views that today live inside the main screen but cannot be reached in the
  current app (the service 01 value list and the fault code list inside the main
  screen; the hidden "service" menu items) are **not** rebuilt: Live Data and Fault
  Codes have their own activities. `FaultCodeUiHelper`'s `MainActivity` overloads go
  with the old screen (obd-7ba.9). See open question 1.

**Tests.**

- UI-MAIN-01: the toolbar icon shows "connect" in OFFLINE and "connected" in ONLINE,
  DEMO and FILE (keep `MainMenuControllerTest`).
- UI-MAIN-02: each link state maps to the subtitle row above; demo mode shows no
  adapter states; the ECU-selected rules hold (keep and extend
  `MainConnectionStateTest`).
- UI-MAIN-03: a picker result for each adapter type saves the right last-adapter
  preferences and calls connect with the right medium and address on a fake
  `LinkService`.
- UI-MAIN-04: disconnect asks first; confirming stops the link once even when
  triggered twice; mode becomes OFFLINE; ECU state resets.
- UI-MAIN-05: auto-reconnect runs at most once per process; each `ReconnectPlan`
  leads to the right action (direct reconnect, picker, message).
- UI-MAIN-06: a manual reconnect inside 15 s is refused with the seconds left.
- UI-MAIN-07: Test Control starts only when allowed; otherwise the "ECU not ready"
  warning; leaving it runs the cleanup and returns to the grid.
- UI-MAIN-08: each `NrcAction` leads to the behaviour above.
- UI-MAIN-09: a `SINGLE_TOP` notification intent while connected neither disconnects
  nor reconnects; a USB attach intent is offered once, and not again when the screen
  is recreated with it.
- UI-MAIN-10: every card in `DashboardCards.ALL` opens its target; long press shows
  its explanation (keep `DashboardCardsTest`).

### 3.2 Settings (R6c; replaces `SettingsActivity` and `xml/settings.xml`)

**Purpose.** One screen with all app settings, grouped in sections. Built on
`androidx.preference` (already a dependency), with a toolbar holding the title and a
back button.

**Reached from.** The main screen's overflow menu, the CoPilot `OpenScreenTool`
(`"settings"`), and the remote telemetry "not configured" dialog
(`RemoteTelemetryUiCoordinator`). All three start the class by name, so the new class
either keeps a stable name or the integrator repoints these three call sites.

**Rules.**

- Every entry shows its current value (or "not set") as its summary, and updates the
  summary when it changes.
- Secrets (the remote telemetry password and the OpenAI API key) are stored only
  through `SecurePreferences`, never in plain preferences, and are never shown back:
  the summary says only whether one is set.
- After a secret is typed, a short message says whether it was saved. When it could not
  be saved, the message says so, and both the secret stored before and any plain copy
  left by an old version stay (obd-dcxk).
- On a phone without a working key store, one note above all other entries says that
  passwords and keys are weakly protected there, and no text says "securely" (obd-dcxk).
- A setting that another setting switches off (for example the CoPilot voice and AI
  model entries while CoPilot or AI analysis is off) is shown disabled, not hidden.
- A build without CoPilot (`CoPilotFeature.isBuilt()` is false: the release default)
  leaves out the CoPilot and AI sections whole, titles included. Nothing in such a
  build reads those settings, and the CoPilot screens close themselves there. The
  other sections keep their entries and their order. This is the one case where
  entries are hidden rather than disabled (obd-pzx).
- Changing a setting that the link uses (adapter section) takes effect at the next
  connection; say so in the summary or with a short message.

**Entries, in order.** "Key" gives the preference key where OBD-Droid's own code or
protocol-spec section 11 already fixes it; those keys must stay as they are. Where the
key says "new", the bead picks a name and obd-7ba.9 migrates the old value (open
question 3). Defaults are the values observed on a fresh install.

| Section | Entry (meaning) | Type and choices | Default | Key | Read by |
|---|---|---|---|---|---|
| General | measurement units | single choice: metric (km/h, °C, kPa, km) / imperial (mph, °F, psi, miles) | metric | `measure_system` | value display (2.6), link |
| General | immersive mode: hide the system bars | switch | off | new (replaces `MainActivity.PREF_FULLSCREEN`; also read by `UnifiedAdapterSelectionActivity`) | all screens (2.8) |
| Connection | reconnect to the last adapter at start | switch | on | `auto_reconnect_on_startup` | main screen (3.1) |
| Remote telemetry | server host | text | not set | `remote_telemetry_host` | `RemoteTelemetryManager` |
| Remote telemetry | server port (the connection is always TLS; there is no protocol choice) | number | 8883 | `remote_telemetry_port` | same |
| Remote telemetry | topic prefix | text | `obddroid/` | `remote_telemetry_prefix` | same |
| Remote telemetry | user name | text | not set | `remote_telemetry_username` | same |
| Remote telemetry | password | secret text | not set | `remote_telemetry_password` (in `SecurePreferences`) | same |
| Remote telemetry | status | read-only text: last attempt, time and message | "no attempts yet" | `remote_telemetry_last_status_*` | same |
| Remote telemetry | client identifier | text | not set | `remote_telemetry_client_id` | same |
| Remote telemetry | delivery guarantee (MQTT QoS) | single choice: QoS 0 / 1 / 2 | QoS 0 | `remote_telemetry_qos` | same |
| Remote telemetry | publish interval | single choice: 5 / 10 / 30 / 60 s | 30 s | `remote_telemetry_update_period` | same |
| Remote telemetry | retain messages | switch | on | `remote_telemetry_retain` | same |
| Remote telemetry | values to publish | multi-select over all known values (2.4 labels); summary "n selected" | all | `remote_telemetry_selected_items` | same |
| CSV export | field separator | single choice: tab / comma / semicolon | comma | new | export (3.9) |
| CSV export | line separator | single choice: CR / LF / CR LF | LF | new | export (3.9) |
| CSV export | quote text fields | switch | off | new | export (3.9) |
| CSV export | offer to share after export | switch | off | new | export (3.9) |
| CoPilot | enable CoPilot | switch | off | `copilot_enabled` | CoPilot |
| CoPilot | conversation history | opens the CoPilot thread list | — | — | CoPilot |
| CoPilot | delete all conversations | action, with a confirmation dialog | — | — | CoPilot |
| CoPilot | spoken replies | switch | on | `copilot_tts_enabled` | `CoPilotActivity` |
| CoPilot | voice | single choice of the available voices | (disabled while CoPilot is off) | as read by the CoPilot code | CoPilot |
| CoPilot | speak replies automatically | switch | on | `copilot_tts_auto_play` | `CoPilotActivity` |
| Adapter | values to show and poll | multi-select over all known values; summary says what it does | all | `data_items` (replaces `SettingsActivity.KEY_DATA_ITEMS`) | Live Data, link polling, GPS and motion telemetry |
| Adapter | extra initialisation commands | text, one command per line | empty | `elm_custom_init_cmds` | link (protocol-spec 4.2 step 9) |
| Adapter | adaptive timing | single choice: off / adapter mode 1 / adapter mode 2 / app-side | none preselected today; default off | `adaptive_timing_mode` | link (protocol-spec 4.4) |
| Adapter | reset the adapter after errors | switch | off | `elm_reset_on_nrc` (see open question 5) | link (protocol-spec 9) |
| Adapter | failures before a value is suspended | number | 3 | `data_disable_max` | link (protocol-spec 5.2) |
| Adapter | adapter commands never to send | multi-select over the AT commands the init sequence and session use | none | `elm_cmd_disable` | link (protocol-spec 4.2) |
| AI | analyse scan results automatically | switch | off | as read by the AI analysis code | scan, `OpenAiService` |
| AI | OpenAI API key | secret text | not set | `openai_api_key` (in `SecurePreferences`) | `OpenAiService`, `AgentApiClient` |
| AI | model | single choice of the supported models | (disabled while AI analysis is off) | as read by `OpenAiService` | same |
| AI | attach scan reports to CoPilot | switch | on | as read by the CoPilot code | CoPilot |
| AI | how to get an API key | opens a help page or dialog | — | — | — |
| AI | privacy notice | static text: scan data including the VIN go to OpenAI with the user's own key; nothing passes through OBD-Droid servers | — | — | — |
| Debugging | logging level | single choice: off, severe, warning, info, config, fine, finer, finest, all | info | new | logging (3.1) |

Keys marked "as read by …" are read by OBD-Droid's own code; find them with the
exclusion search from `derived-paths.txt`. Settings that live in the adapter picker's
own dialogs (`bt_secure_connection`, `protocol`, `comm_baudrate`, the device address
and port) are not on this screen and stay with the picker.

There is no wake word entry: nothing in the app listens for one, so the switch was removed.
A value an earlier version stored under `copilot_wake_word` is left alone and not read
(obd-09e).

**The value lists** (the two "values to …" entries) list every `ValueDefinition`
registered in the `ValueStore`, including custom PIDs and the GPS and motion values,
by label. The stored entries are `ValueKey` strings. Today the stored entries use the
old engine's item names, and the GPS and motion telemetry managers add their own
entries to `data_items` when the user has a saved selection; obd-7ba.9 moves those
managers onto the new format.
The custom PIDs are registered at app start and again after each change in the custom PID
manager, so the lists hold them whether or not Live Data was opened (obd-6mg).
Each manager adds its values once: the first time its sensor is switched on
while a selection is saved, and it remembers that in a setting of its own
(`gps_telemetry_values_offered`, `sensor_telemetry_values_offered`). A later switch-on
adds nothing, so a value the user unticked stays unticked. With no saved selection
nothing is written and nothing is remembered (obd-0d4).
A custom PID does the same: its value is added the first time the custom PID is switched on
while a selection is saved, and `custom_pid_value_offered_F180` (one setting for each reserved
number) remembers it. Loading the custom PIDs at app start and editing one that is on already
add nothing. Deleting the custom PID removes the setting with its other saved choices
(obd-md5).

In both lists, ticking every value and ticking none mean the same: every value. Neither
is stored (the key is removed), so for "values to publish" no tick publishes everything.
After OK the dialog and the summary show the selection as it was saved: a list left
with no tick opens again with every value ticked, under the summary for all values
(obd-hns).

**What "values to show and poll" limits** (decided 2026-12-23, obd-4c4). The
selection limits the Live Data list, and what the link polls when no feature screen is
open. A feature screen always gets the values it needs while it is open, whatever is
ticked: it asks the link for its own PIDs when it comes to the front, the link polls them
in addition to the selection, and drops them when the screen closes (protocol-spec 11).
The Live Data list still shows only the ticked values. The feature screens and their PIDs
(Service 01):

| Screen | PIDs it asks for |
|---|---|
| Fuel Economy | 04 engine load, 0B manifold pressure, 0C engine speed, 0D vehicle speed, 0F intake air temperature, 11 throttle position, 2F fuel tank level |
| Track Mode | 04 engine load, 05 coolant temperature, 0C engine speed, 0D vehicle speed, 0F intake air temperature, 11 throttle position |

A new screen that reads live values on its own (not through the Live Data list) asks for
its PIDs the same way.

**Tests.**

- UI-SET-01: every entry in the table exists with its key, type, choices and default
  (a table-driven test over the preference definitions).
- UI-SET-02: a summary shows the current value and changes when the value changes.
- UI-SET-03: setting the password or the API key writes through `SecurePreferences`
  and leaves no plain preference behind; the summary never contains the secret.
- UI-SET-03a: with a store that refuses to save, setting a secret says it could not be
  saved, and the old secret and the plain copy stay.
- UI-SET-03b: without a key store the weak protection note is on the screen once, with
  one it is absent.
- UI-SET-04: switching CoPilot off disables the voice entry; switching AI analysis
  off disables the model entry.
- UI-SET-05: the value lists offer every registered definition, store `ValueKey`
  strings, and treat "no saved selection" as "all".
- UI-SET-05a: with a saved selection that leaves out a PID a feature screen asks for, the
  PID is polled while that screen has live data started, the Live Data list does not show
  it, and a plain start afterwards polls the selection only (link-level, fake adapter).
- UI-SET-06: delete-all-conversations asks first and does nothing on cancel.
- UI-SET-07: changing `measure_system` changes the unit shown by an open list
  (store-level fake).
- UI-SET-08: with CoPilot built the screen's list is the whole table; without it the
  list is the table without the CoPilot and AI rows, in the same order, and no shown
  entry depends on a hidden one (table-driven, both cases).

### 3.3 Dashboard: gauges (R6d; replaces `DashBoardActivity` and `ObdGaugeAdapter`)

**Purpose.** Show the selected values as round gauges, large enough to read while the
car is moving.

**Reached from.** The Live Data selection mode's dashboard action
(`LiveDataActivity.launchDashboardView`), with the selection hand-off of 2.3. When no
value is selected, Live Data warns and does not open the screen (own code, keep).

**Behaviour** (seen in demo mode):

- one gauge per selected value, in selection order: one column in portrait, two in
  landscape (more columns on wide screens are allowed);
- each gauge is a half circle (the speedometer style of `speedviewlib`, Apache-2.0,
  already a dependency; any equivalent is fine). The scale runs from the value's scale
  minimum to its maximum (2.4) with labelled major ticks (about eight) and minor
  ticks between them; the major ticks are tinted in the value's colour (2.5);
- the current value and its unit are written in the middle of the gauge, the label
  under it. The needle moves to each new value with a short animation;
- a value outside the scale pins the needle at the end of the scale; the text still
  shows the real number;
- an unavailable value shows "n/a" and leaves the needle where it was (2.6);
- the vehicle footer stays at the bottom as on other screens;
- new requirements (not observed today): the screen stays on while it is shown, the
  immersive setting applies, and the controls (back, overflow with Help) hide
  themselves after a few seconds without touch and come back on a tap (3.10
  auto-hide).

**Tests.**

- UI-DASH-01: the screen builds one gauge model per `ValueKey` in the hand-off, in
  order; unknown keys are skipped with a message; an empty hand-off shows the empty
  state.
- UI-DASH-02: the scale of a gauge comes from the display preferences, and a value
  with no range gets a derived range that widens as values arrive.
- UI-DASH-03: an update from the store moves only its own gauge; an unavailable value
  shows "n/a" and does not move the needle.
- UI-DASH-04: values outside the range pin the needle and keep the true text.
- UI-DASH-05: the column count is 1 in portrait and 2 in landscape (pure function of
  width and orientation).
- UI-DASH-06: observation stops when the screen is paused.

### 3.4 Head-up display (R6d)

**Purpose.** A mode for a phone lying under the windscreen: the values are drawn very
large and mirrored left-to-right, so their reflection in the glass reads the right way
round.

**Reached from.** The `HEADUP` view mode (`hud_selected` in Live Data's selection
mode). Today Live Data only shows "HUD view needs adapter compatibility update", and
the old head-up view inside the main screen cannot be reached, so the user cannot
reach any head-up display now. Rebuild it as a Live Data selection action that opens
the new screen with the hand-off of 2.3 (open question 2).

**Behaviour** (a new design: the old head-up display could not be observed).

- black background, one row per selected value: the value in very large digits in
  the value's colour, the unit and the label smaller beside it;
- the whole content is mirrored horizontally (3.10 mirrored container); a menu entry
  or a tap toggles mirroring off, for reading the screen directly;
- screen stays on; maximum brightness while shown is optional; system bars hidden;
  controls auto-hide (3.10);
- unavailable values show "n/a".

**Tests.**

- UI-HUD-01: one row per selected value, in order, with value, unit and label from the
  store and the display preferences.
- UI-HUD-02: mirroring is on by default and the toggle flips it.
- UI-HUD-03: updates and "n/a" as in UI-DASH-03.

### 3.5 Chart (R6d; replaces `ChartActivity`)

**Purpose.** Plot the selected values over time to spot trends and dropouts.

**Reached from.** Live Data's chart action (`LiveDataActivity.launchChartView`) with
the hand-off of 2.3.

**Behaviour seen today** (demo mode): a full-screen line chart (`MPAndroidChart`,
Apache-2.0, already a dependency) without a toolbar; Y-axis labels on both sides;
horizontal grid lines; a legend at the bottom with one entry per value, "label
(unit)" in the value's colour; the overflow menu holds only Help, whose text promises
plotting several values at once, zoom and pan, freezing the view with a long press,
saving a snapshot and sharing it. Two defects were seen: the screen crashes on start
when one of the selected values is "n/a" (a number-format exception on that text), and
no lines were drawn within 15 s in demo mode. Neither is to be reproduced.

**Required behaviour.**

- one line per selected value, in its colour; the X axis is time (seconds since the
  chart opened, or clock time);
- the chart keeps a rolling window (for example the last 5 minutes or 1,000 points
  per line; pick one and document it) and scrolls as new points arrive;
- values with very different ranges stay readable: either one Y axis per value group
  (left and right) or each line normalised to its own scale with its real range in
  the legend. Choose one and document it;
- pinch to zoom and drag to pan; while the user has zoomed or panned, or after a long
  press, the chart stops following new data ("frozen") and shows that it is frozen;
  a tap on the indicator resumes;
- a "snapshot" action saves the visible chart as an image and offers to share it
  through the system share sheet (3.9 file sharing);
- "n/a" values leave gaps (2.6). The chart never parses display text: it reads
  `DecodedValue.value()` when `hasNumber()` is true;
- Help explains the gestures and actions in the new screen's own words.

**Tests.**

- UI-CHART-01: the series model has one series per `ValueKey`, in order, with label,
  unit and colour.
- UI-CHART-02: an unavailable or non-numeric value adds no point and does not throw
  (regression test for the crash).
- UI-CHART-03: the rolling window drops the oldest points beyond its limit.
- UI-CHART-04: frozen state: new points are recorded but the visible window does not
  move; resuming jumps to the newest data.
- UI-CHART-05: the snapshot writes a PNG into the app's share directory and builds a
  share intent with a content URI (fake file system).

### 3.6 Value display editor and colour picker (R6e; replaces `CustomPidActivity`; R6a for the palette)

**Purpose.** Let the user change how one value is shown: its colour, its label and the
scale used by the gauges and the head-up display (the display preferences of 2.4). The
old screen's title is "Customize data display". It cannot be reached from the current
app: no own code starts it, and the service 01 list inside the main screen that
probably led to it is unreachable (3.1). It is not the custom PID manager
(`CustomPidManagerActivity`, own), which defines new PIDs.

**Reached from.** A long press on a value in Live Data (own `ObdRecyclerAdapter`), or
an "edit display" action in Live Data's selection mode with exactly one value
selected. Wiring that entry point is the integrator's job in obd-7ba.9; the screen
takes one `ValueKey` as its extra.

**Behaviour.**

- shows the value's name, its current value with unit, and its standard range;
- fields: label (empty = default), scale minimum, scale maximum, colour;
- the colour field opens the colour picker: a grid of the palette colours (2.5), the
  current one marked, plus "default". The picker is a reusable dialog (R6a);
- Save validates (minimum below maximum; numbers parse in the device locale) and
  stores the display preferences; Reset restores all defaults; Cancel leaves nothing
  changed;
- every screen that shows the value uses the new preferences at once (list colour,
  gauge scale, chart line, head-up row).

**Tests.**

- UI-DISP-01: loading a key with no stored preferences shows the defaults of 2.4.
- UI-DISP-02: Save stores label, range and colour; Reset removes them; Cancel stores
  nothing.
- UI-DISP-03: minimum ≥ maximum and unparsable numbers are refused with a field error.
- UI-DISP-04: the palette has at least 12 distinct colours, and `colourFor` returns
  the same colour for the same key across runs.
- UI-DISP-05: a stored colour overrides the palette colour everywhere `colourFor` is
  used.

### 3.7 Device pickers (R6f; folds `BtDeviceListActivity` and `UsbDeviceListActivity` into `UnifiedAdapterSelectionActivity`)

**Purpose.** Choosing the adapter. The current app already does this in
`UnifiedAdapterSelectionActivity` (own): tabs for Bluetooth, USB and Wi-Fi, a demo
mode button, an adapter settings button, and per-tab settings dialogs. The two old
device-list activities are declared in the manifest but no own code starts them.

**What the unified picker must cover** so the old lists can go:

- Bluetooth: the paired devices, with name, address and the user's nickname
  (`device_nickname_…`); an empty state with a button to the system Bluetooth settings
  (as today). Scanning for unpaired adapters and pairing from inside the app: add a
  "scan" action that lists discovered devices and pairs the chosen one, or keep
  pairing in system settings (open question 6);
- USB: the attached serial devices that `usb-serial-for-android` recognises, with a
  refresh action; asking the system for USB permission before returning a device
  (check whether `LinkService` already does this; if it does, the picker does not
  ask twice);
- Wi-Fi: address and port, saved under `DEVICE_ADDRESS` and `DEVICE_PORT`;
- the result extras of 3.1, unchanged;
- runtime permissions (Bluetooth connect and scan, location where the platform needs
  it) through `PermissionManager`, with a clear message when refused.

**Start request.** The screen that opens the picker can say what it starts with
(`PickerRequest`, as string extras of the starting intent). Without a request the
picker starts on the Bluetooth tab and waits for the user. For a USB adapter that was
just plugged in (3.1) the request names the USB tab and the system's name of the
device: the picker starts on the USB tab and, at its first USB listing, chooses that
device as if its row had been tapped. It asks for the USB permission when the app does
not hold it and returns the device once it does. A device that is gone by then, or is
not a serial adapter, gets the usual message and the USB tab stays open. The device is
chosen once: later listings choose nothing, and a picker that the system creates again
from saved state keeps the USB tab but chooses nothing. An attach that names no device
opens the USB tab only.

**Stored medium.** The preference `comm_medium` holds how the phone reaches the
adapter, as a number: 0 Bluetooth, 1 USB, 2 network (the Wi-Fi tab). The number is the
position of the value in `ConnectionMedium` (own), which has these three values in
this order; demo mode is not a medium and has no number. Installed apps hold the
number, so the order never changes and a new medium goes at the end. What a missing
value or a number outside 0 to 2 means is **open** (open question 8): OBD-Droid's own
code outside `derived-paths.txt` fixes the order, in `ConnectionMedium` and in a unit
test (`ProtocolEngineTest`), and names the preference only in a comment in each of
those two files, so nothing there says how a stored number is read.

**Connection states.** The screens see the connection to the adapter (the transport)
in one of four states (`ConnectionState`, own): none, nothing open and nothing tried
yet; connecting, opening the transport; connected, the transport is open; offline, the
transport closed, failed to open, or was lost. The state of the vehicle bus behind the
adapter is not part of this; it is reported separately (`ObdLink.Listener.onStatus`).

The picker also reads the immersive setting from its new key (2.8). PLAN.md R6f also
asks to rewrite the picker's 15 lines that came from the old device lists; they are
named in PLAN.md section 1.2 as "partly derived (trivial)", and the bead finds
them by the overlap gate, not by reading the old lists.

**Tests.**

- UI-PICK-01: each tab builds its rows from a fake adapter source (paired devices,
  USB drivers, saved network address).
- UI-PICK-02: choosing a row returns the extras for its type; demo returns
  `adapter_type=DEMO`.
- UI-PICK-03: a refused permission shows the message and returns no device.
- UI-PICK-04: USB returns a device only after permission is granted (fake USB
  manager).

### 3.8 List items (R6f; replaces `ObdItemAdapter`, `TestResultAdapter`, `FaultCodeAdapter`)

These three are list-row adapters. Write them as `RecyclerView` adapters with a
small row model each, so the row logic is testable without views.

**Value row** (replaces `ObdItemAdapter`). The Live Data screen already uses its own
`ObdRecyclerAdapter`; it creates an `ObdItemAdapter` only to hand values to the chart
and dashboard, which 2.3 replaces. What is left for a value row is:

- label (display preferences), value text in the value's colour, unit;
- "n/a" for unavailable values;
- a selected state (highlighted background) for selection mode.

If `ObdRecyclerAdapter` already covers this after obd-7ba.5, no new value row is
needed; the bead then only removes the hand-off use (2.3).

**Test row** (replaces `TestResultAdapter`; used by the Test Control view, 3.1):

- the test's description (from the TID / test definition in `com.obddroid.link`);
- when a result is known: measured value, limits and pass/fail, pass in the app's
  "good" colour and fail in its "bad" colour;
- a run icon at the end of the row, shown only when running tests is supported
  (3.1);
- rows seen in demo mode: the description on the left, a small play icon at the top
  right.

**Fault code row** (replaces `FaultCodeAdapter`). Fault codes are shown today by
`FaultCodesActivity` with its own `FaultCodeListAdapter`; the old adapter served the
fault code list inside the main screen, which is not rebuilt (3.1). The row the app
needs, if any screen still needs one after obd-7ba.6:

- the code (for example P0420), its description from the DTC description interface
  (protocol-spec 7.2), and its kind: confirmed, pending or permanent, each with its
  own icon and colour (the options dialog in `FaultCodeUiHelper` uses orange for
  pending, red for permanent, dark orange for confirmed);
- a tap opens the fault code options (`FaultCodeUiHelper.showFaultCodeOptionsModal`
  for `FaultCodesActivity`, own).

**Tests.**

- UI-ROW-01: a value row model gives label, formatted value, unit and colour; "n/a"
  for unavailable values; the selected flag.
- UI-ROW-02: a test row model gives description, result text, pass/fail colour, and
  hides the run icon when tests cannot run.
- UI-ROW-03: a fault code row model gives code, description and kind for each of the
  three kinds.

### 3.9 Data export and recording files (R6a; replaces `ExportTask`, `FileHelper`, `xml/provider_paths.xml`)

**What the app needs.**

- **CSV export** of recorded values, honouring the four CSV settings (3.2): field
  separator, line separator, quoting of text fields, and the share prompt after
  export. One header line (time, then one column per value as "label [unit]"), then
  one line per sample. Numbers are written with a dot as decimal separator, whatever
  the locale, so that a semicolon or tab separator never clashes with them. Runs off
  the main thread with progress and can be cancelled. The CSV logging service
  (`CsvLoggingService`, own) keeps its own format; this export is for a recording
  made in the app.
- **Recording files.** Save the values of a session to a file and load it back. A
  loaded file replays into the value store, and the app shows the FILE mode (2.1)
  until the user disconnects. The file format is OBD-Droid's own and new: for
  example a JSON or CSV file with a format version, the value definitions used (key,
  label, units) and the samples. There is no requirement to read files written by the
  old screens (open question 4).
- **Where files go.** The app's own storage, shared through a `FileProvider` with an
  authority and paths that OBD-Droid defines (replacing `xml/provider_paths.xml`).
  Opening or sharing uses content URIs only. No broad storage permission.
- **Opening a file from outside.** If the owner keeps the main screen's `VIEW` filter
  (open question 4), it gets a MIME type or file extension so it no longer matches
  every `VIEW` intent.

These features have no entry point in the current app's menus (the main screen's
menus show only Help and Settings). The integrator wires entry points the owner
wants; until then they ship as helpers with tests.

**Tests.**

- UI-EXP-01: CSV output for each separator and line-separator choice, with and
  without quoting; a text containing the separator is quoted even when quoting is off.
- UI-EXP-02: numbers use a dot in a locale with a decimal comma.
- UI-EXP-03: cancelling stops the export and removes the partial file.
- UI-EXP-04: save then load round-trips definitions and samples; loading a file with
  an unknown version or a broken body gives an error, not a crash. A channel's
  decimals count outside 0 to 15 is read as the nearer end of that range, so a file
  cannot make the export format a number with millions of decimals; an export that
  fails for any reason, running out of memory included, is reported as failed.
- UI-EXP-05: replaying a file puts its samples into a fake value store in time order.

### 3.10 Small helpers (R6a; replaces `AutoHider`, `MirrorRelativeLayout`, `ColorAdapter`)

- **Auto-hide.** Hides a set of on-screen controls (a toolbar, buttons) after a
  delay without touch (for example 3 s) and shows them again on any touch, then
  starts the delay again. Used by the dashboard and the head-up display. The delay and
  the clock are injectable, so the logic is a plain class with a fake clock.
- **Mirrored container.** A layout container that draws its children flipped
  left-to-right (scale X of -1 around its centre) when mirroring is on, and normally
  when it is off. Touches still land on the visible position. Used by the head-up
  display.
- **Colour palette and picker.** The palette and `colourFor` of 2.5, and the picker
  dialog of 3.6.

**Tests.**

- UI-HLP-01: auto-hide hides after the delay, shows on touch, and restarts the delay;
  no callback after the owner is stopped.
- UI-HLP-02: the mirrored container's transform is identity when off and a horizontal
  flip about the centre when on.
- UI-HLP-03: the palette tests are UI-DISP-04 and UI-DISP-05.

## 4. Resource ids that OBD-Droid's own code expects

OBD-Droid's own code refers to ids that are defined today in derived resources. The
new resources must define them (same names), or the bead lists the renames and
obd-7ba.9 changes the own code in the same commit as the switch.

| Id or resource | Defined today in | Used by (own code) |
|---|---|---|
| `card_live_data`, `card_test_control`, `card_fault_codes`, `card_fuel_economy`, `card_emissions`, `card_vehicle_history`, `card_vehicle_recalls`, `card_ecu_list`, `card_vehicle_info`, `card_copilot`, `card_full_scan`, `card_track_mode` | the main screen layout | `DashboardCards`, `DashboardUiHelper` |
| `connection_loading_overlay`, `connection_loading_text`, `connection_loading_subtext` | the main screen layout | `ConnectionOverlayController` |
| `vehicle_footer`, `footer_overlay` | the main screen layout | `VehicleInfoFooter` hosts |
| `secure_connect_scan`, `disconnect`, `settings`, `action_info`, `service_home`, `service_none`, `service_data`, `service_testcontrol`, `service_codes` | the main menu | `MainMenuController` and its test (the service ids may go with open question 1) |
| `R.menu.context_graph` with `chart_selected`, `dashboard_selected`, `hud_selected`, `filter_selected` | the selection-mode menu | `LiveDataActivity`, `MainMenuController` and its test |
| `R.layout.obd_item` | the value row layout | `LiveDataActivity` (only for the hand-off that 2.3 removes) |
| `R.layout.dashboard` | the dashboard layout | named in a `LiveDataActivity` comment only |

## 5. Implementation order and groups

| Bead | Contents | Needs |
|---|---|---|
| R6a | 2.4 display preferences store, 2.5 palette, 3.6 colour picker dialog, 3.9 export and recording files, 3.10 helpers | this spec |
| R6b | 2.1–2.2 shared types, 3.1 main screen and Test Control view | this spec, obd-7ba.5, obd-7ba.6 |
| R6c | 3.2 settings | this spec, obd-7ba.5, obd-7ba.6 |
| R6d | 2.3 hand-off, 3.3 dashboard, 3.4 head-up display, 3.5 chart | this spec, R6a's helpers when they exist, obd-7ba.5, obd-7ba.6 |
| R6e | 3.6 value display editor | this spec, obd-7ba.5, obd-7ba.6 |
| R6f | 3.7 device pickers, 3.8 list items | this spec, obd-7ba.5, obd-7ba.6 |

R6a needs only this spec (PLAN.md 4.1). The others need the value store and link
interface in place for the screens they replace: obd-7ba.5 (live-data screens on the
value store; it needs obd-7ba.4 and obd-7ba.3) and obd-7ba.6 (DTC, freeze frame,
vehicle information and scan callers on the link interface). R6d and R6e use R6a's
palette and display preferences; if R6a has not landed, they depend on it as well.

Every R6 bead is a clean bead (PLAN.md 5.2): never open `derived-paths.txt` paths;
attest on the bead before `gt done`.

## 6. Test identifiers

| Screen | Tests |
|---|---|
| Main screen | UI-MAIN-01 to 10 |
| Settings | UI-SET-01 to 08 |
| Dashboard | UI-DASH-01 to 06 |
| Head-up display | UI-HUD-01 to 03 |
| Chart | UI-CHART-01 to 05 |
| Value display editor and palette | UI-DISP-01 to 05 |
| Device pickers | UI-PICK-01 to 04 |
| List items | UI-ROW-01 to 03 |
| Export and recording files | UI-EXP-01 to 05 |
| Helpers | UI-HLP-01 to 03 |

## 7. Open questions for the owner

1. **Service views inside the main screen.** The old main screen can show the
   service 01 value list and the fault code list itself, but the current app offers
   no way there (Live Data and Fault Codes are their own screens). This spec drops
   them. Keep that?
2. **Head-up display.** No way to reach it today. Rebuild it as a Live Data selection
   action (this spec), or drop it?
3. **Saved settings.** Some setting keys are used only by the old screens and the old
   engine (immersive mode, the CSV options, the logging level). Should obd-7ba.9
   migrate users' saved values to the new keys once, or may they reset to defaults?
4. **Recording files and the `VIEW` filter.** No menu reaches export or the saved-file
   mode today. Keep these features (with new entry points and a new file format, not
   reading old files), or drop them and the main screen's `VIEW` filter?
5. **"Reset the adapter after errors".** The settings screen shows a switch; the
   protocol spec (section 11) describes `elm_reset_on_nrc` as an error count. The
   mayor should settle which one the new engine reads, through a protocol-spec bead.
6. **Bluetooth pairing.** Scan and pair inside the picker, or keep pairing in the
   system Bluetooth settings (today's empty state links there)?
7. **Running on-board tests.** Test Control lists the tests but cannot run them in
   demo mode. Its future depends on protocol-spec question 6 (Service 08).
8. **Missing or unknown `comm_medium`.** When the preference is absent, or holds a
   number that is no medium (3.7), which medium should the app use: Bluetooth (the
   first value), or none, so that the picker opens?

## 8. What this spec does not cover

- OBD-Droid's own screens (Live Data, Fault Codes, Fuel Economy, Emissions, Track
  Mode, CoPilot, scan, recalls, VIN decoder, ECU list) beyond the hand-offs named
  here.
- Protocol behaviour: see `protocol-spec.md`.
- Localisation beyond writing every visible text as a string resource.

## 9. Resources

### 9.1 Rules

- New layouts, menus, strings, colours and icons are written fresh. Do not copy from
  the resources in `derived-paths.txt`, and do not copy the derived entries of
  `strings.xml`, `colors.xml`, `dimens.xml` or `styles.xml`. Add new entries with new
  names where a name would otherwise clash; section 4 lists the ids that must keep
  their names.
- Icons: Material Symbols (Apache-2.0) or OBD-Droid's own drawings.

### 9.2 USB device filter

`xml/device_filter.xml` lists the USB serial chips the app reacts to when an adapter
is plugged in. Its replacement is built from the chip vendors' published vendor and
product IDs (FTDI, Silicon Labs CP210x, WCH CH34x, Prolific PL2303, CDC-ACM), as
PLAN.md R1a says. If a clean filter already exists from the transport work, use it;
otherwise R6f writes it. Do not open the current file.
