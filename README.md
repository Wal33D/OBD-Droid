# OBD-Droid

Android app for working with ELM327-compatible adapters, reading OBD-II data, and surfacing vehicle information directly on-device. The project pairs a classic Java Android UI with protocol/data definitions that live in CSV files so new PIDs and descriptions can be added without recompiling.

---

## Overview

OBD-Droid is built around a single activity (`MainActivity`) that orchestrates the connection workflow, streaming of process variables, and the UI dashboards. The application currently focuses on “core” OBD-II scenarios (live data, fault codes, freeze frames, Mode 9 vehicle data) while keeping hooks in place for future UDS and service routines. All vehicle metadata and descriptions shown in the app are sourced from the CSV files under `app/src/resources/protocol`.

Screenshots that ship in the repo (`screenshot*.png`) reflect the current UI flow.

---

## Highlights

- **Adapter flexibility** – Works with Bluetooth Classic, USB serial, and TCP-based ELM327 adapters via `CommService` implementations.
- **Mode coverage** – Supports standard J1979 modes (01–0A) with helpers for decoding Mode 09 VIN/calibration data shown in the Vehicle Info footer.
- **Rich metadata** – PID labels, mnemonics, and descriptions are injected from `messages.csv`, `pids.csv`, and conversion tables at runtime.
- **VIN insight** – Integrates the NHTSA VIN decoder (via `modules/nhtsa-vin-decoder`) to expand Mode 09 data with manufacturer details and imagery.
- **Trouble code database** – Bundles an extensive DTC catalog (`modules/dtc-database`) for readable fault descriptions.
- **Custom UI components** – Dashboard cards, training overlays, and the expandable Vehicle Info footer are implemented in pure Java for easy customization.

---

## Project Structure

```
app/
├── src/java/com/obddroid/
│   ├── core/obd/        # Protocol definitions, message catalog, PID tables
│   ├── core/ecu/        # Process-variable models and conversion helpers
│   ├── services/        # CommService + Bluetooth/USB/TCP transport stacks
│   ├── ui/activities/   # MainActivity and supporting UI controllers
│   ├── ui/components/   # Reusable views (VehicleInfoFooter, status cards)
│   ├── utils/           # Export, file helpers, snackbar helpers, etc.
│   └── vehicle/         # VIN decode integration, vehicle manager
├── src/main/res/        # Layouts, drawables, styles, strings
└── src/resources/       # CSV assets that describe PIDs, messages, conversions

modules/
├── automotive-logo-library      # Local copy of the logo sprite library
├── dtc-database                 # Shared DTC dataset (Android + other targets)
└── nhtsa-vin-decoder            # VIN decoder with Android/Java targets
```

Notable resource files:

- `app/src/resources/protocol/messages.csv` – human-readable labels/descriptions for PID mnemonics.
- `app/src/resources/protocol/pids.csv` – PID catalogue used for live data and dashboards.
- `app/src/resources/protocol/conversions.csv` – math/units applied by `EcuDataItem`.
- `app/src/resources/protocol/tids_mode8.csv` – Mode 08/06 test ID definitions.

---

## Build Requirements

- Android Studio Giraffe (or newer) **or** the Android command-line tools.
- Android SDK Platform 34 with build tools 34.x installed.
- JDK 17 (Gradle toolchain already targets Java 17 bytecode).
- An Android 5.0 (API 21) or newer device for on-vehicle testing.
- An ELM327-compatible adapter (Bluetooth, USB, or Wi-Fi) for live data.

The Gradle wrapper (`./gradlew`) is committed; there is no need to install Gradle manually.

---

## Getting Started

### Android Studio
1. Clone the repository and open the root folder in Android Studio.
2. Let Gradle sync; the `settings.gradle` file already includes all local modules.
3. Create or adjust `local.properties` to point at your SDK installation if Studio does not detect it automatically.
4. Choose the `app` run configuration and deploy to a physical device (emulators do not emulate OBD hardware).

### Command Line
```bash
# Assemble a debug build
./gradlew assembleDebug

# Install on a connected device
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Optional: trigger lint / static analysis
./gradlew lintDebug
```

### Connecting to a Vehicle
1. Pair or connect to your adapter using Android system settings (Bluetooth) or gather IP/port (Wi-Fi TCP).
2. Launch the app and select the matching adapter type in the connection wizard.
3. Once connected, the Vehicle Info footer and Mode 09 tables will populate using data from the CSV definitions and the NHTSA decoder module.

> Tip: The Vehicle Info footer caches Mode 09 data; reconnecting after a vehicle change triggers a refresh through `VehicleManager`.

---

## Key Packages

- `com.obddroid.core.obd` – Message catalog (`Messages`), protocol helpers (`ObdProt`, `ElmProt`), and PID enumerations.
- `com.obddroid.core.ecu` – `EcuDataPv` and related classes that represent a single PID/test value and expose helper methods (units, formatting, etc.).
- `com.obddroid.services` – Transport implementations (`BluetoothCommService`, `UsbCommService`, `NetworkCommService`) as well as the `ObdDataService` responsible for polling.
- `com.obddroid.ui.components` – Stand-alone views including dashboards, status chips, and the expandable Vehicle Info footer that renders Mode 09 data.
- `com.obddroid.vehicle` – Interfaces with the NHTSA VIN decoder module to enrich vehicle metadata.


---

## Useful Gradle Tasks

- `./gradlew assembleDebug` – Build the debug APK.
- `./gradlew assembleRelease` – Build a release APK (signing configuration required).
- `./gradlew lintDebug` – Run Android lint with the project configuration (`abortOnError` disabled by default).
- `./gradlew clean` – Remove build artefacts.

The project currently does not ship with automated unit tests. When contributing, include manual test notes (adapter type, vehicle, steps) in your pull request.

---

## Troubleshooting & Tips

- If Gradle cannot find the Android SDK, ensure `ANDROID_HOME`/`ANDROID_SDK_ROOT` is set or update `local.properties`.
- Physical hardware is required for meaningful testing; emulators do not expose Bluetooth Classic or vehicle buses.
- The protocol CSVs are loaded from the APK assets at runtime. When editing them, trigger a rebuild (`Build ▸ Clean Project`) so Gradle packages the updates.
- `messages.csv` drives the labels and descriptions shown in the Vehicle Info modal; add new rows there to surface additional PID documentation.
- Logcat output under the `AndrOBD`/`VehicleInfoFooter` tags is useful for diagnosing Mode 09 parsing issues and adapter connectivity problems.

---

## Contributing

1. Fork the repository and create a feature branch: `git checkout -b feature/<topic>`.
2. Make your change and run `./gradlew assembleDebug lintDebug` to ensure the project still builds.
3. Document manual testing (vehicle, adapter, scenarios exercised) in the PR description.
4. When touching the protocol CSVs, describe the source of the data and double-check formatting (tab-delimited).
5. Submit a pull request and tag maintainers if review is time-sensitive.

---

## License & Contact

See `LICENSE` for distribution terms.\
Maintainer: **Waleed Judah (Wal33D)** · aquataze@yahoo.com

Let’s build professional-grade diagnostics together—pull requests, protocol traces, and real-world testing feedback are always welcome.
