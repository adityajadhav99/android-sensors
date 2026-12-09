# AGENTS.md — Pixel 7 Local Sensor Cockpit

Master instructions, architecture constraints, coordinate-frame invariants, and security guardrails for developing the **Pixel 7 Sensor Cockpit** Android application in this repository.

All agents operating in this workspace MUST follow this document and every rule under [`.agents/rules/`](.agents/rules/).

---

## 1. Mission & Product Scope

Build a **100% local, offline, zero-network Android telemetry and sensor visualization app** tailored specifically to the **Google Pixel 7** (`panther`). The app turns the Pixel 7 into a precision real-time instrument panel displaying:

- **Magnetic & True-North Compass:** 3D tilt-compensated azimuth heading, cardinal/intercardinal rose, magnetic declination offset (`GeomagneticField`), magnetic field vector `(Bx, By, Bz)` in `µT`, total field magnitude `|B|`, and live ferromagnetic interference / calibration status.
- **GNSS Speedometer & Skyplot:** Real-time ground speed (`m/s`, `km/h`, `mph`, `knots`) with speed accuracy bounds, course-over-ground (bearing), WGS84 altitude, dual-band L1/L5 carrier diagnostics, and multi-constellation polar satellite skyplot (`GnssStatus`).
- **3-Axis Accelerometer & G-Force Meter:** Real-time `(Ax, Ay, Az)` raw proper acceleration (`TYPE_ACCELEROMETER`), gravity-removed linear acceleration (`TYPE_LINEAR_ACCELERATION`), gravity vector (`TYPE_GRAVITY`), total G-load, horizontal G-force ball, and scrolling multi-axis oscilloscope waveforms.
- **3-Axis Gyroscope & Attitude Indicator:** Real-time angular velocity `(ωx, ωy, ωz)` in `rad/s` and `°/s`, plus a tilt-accurate **Artificial Horizon / Inclinometer** (Pitch & Roll) with Pixel 7 display-rotation remapping and upright/flat posture handling.
- **Barometric Altimeter & Variometer:** Live ambient atmospheric pressure (`hPa`), ISA barometric altitude with user-adjustable local QNH sea-level reference (`SensorManager.getAltitude`), and vertical climb/sink rate (`m/s`).
- **Auxiliary Onboard Sensors:** Ambient light (`lux`), proximity (`cm`/near-far), hardware step counter/detector, and a live Hardware Sensor Inventory diagnostic screen showing vendor, power (`mA`), resolution, range, and max sampling rate for every sensor on the device.
- **Offline Log Analyzer (`Analyze` Tab):** Zero-dependency local loader and interactive inspector for both `.xlsx` and `.csv` telemetry logs (`MediaStore.Downloads` recent logs + SAF `OpenDocument`), providing zoomable signal-vs-time Canvas plots with touch crosshair scrubbing, windowed Min/Mean/Max/RMS statistics, equal-aspect 2D ENU GPS trajectory mapping, G-force friction scatter plots, and automatic peak/anomaly detection.

---

## 2. Target Hardware Profile — Google Pixel 7 (`panther`)

| Parameter | Pixel 7 Specification | Engineering Implication |
| :--- | :--- | :--- |
| **Codename / SoC** | `panther` / Google Tensor G2 (5 nm) | ARM64 (`arm64-v8a`); Context Hub / CHRE sensor fusion |
| **Display** | 6.3" FHD+ AMOLED, `1080 × 2400`, up to **90 Hz**, HDR10+ | Design for OLED true-black dark UI; target 60–90 fps Canvas rendering |
| **Natural Orientation** | Portrait (`155.6 × 73.2 × 8.7 mm`); Power + Volume buttons on **right edge** | Device `+X` points toward power/volume buttons; `+Y` toward top camera; `+Z` out of glass |
| **Android OS Support** | Shipped Android 13 (API 33); updates to Android 16+ | Set `minSdk = 33`, `compileSdk = 35` (or latest installed >= 35), `targetSdk = 35` |
| **6-Axis IMU** | STMicroelectronics **LSM6DSV / LSM6DSR** (Accel + Gyro + Step/Tilt) | Hardware calibrated & uncalibrated streams; batch via CHRE FIFO & cap rate <= 200 Hz |
| **Magnetometer** | MEMSIC **MMC56X3X / MMC5633** (3-axis AMR, ±3000 µT) | Susceptible to phone cases/magnets; monitor `|B|` vs `25–65 µT` & `SENSOR_STATUS_*` |
| **Barometer** | TDK InvenSense **ICP20100 / ICP10101** (`300–1100 hPa`, cm-level Δh) | Excellent relative altitude / variometer; absolute altitude needs QNH or GNSS calibration |
| **GNSS Receiver** | Broadcom **BCM47765** Dual-Frequency (**L1 + L5**) | Supports GPS, GLONASS, Galileo, BeiDou, QZSS, NavIC; query via AOSP `LocationManager` |
| **Light & Proximity** | AMS **TMD3719** (under-display ALS + Proximity) | Single-value events; proximity is near/far or cm depending on driver max range |
| **Absent Sensors** | **No** `TYPE_AMBIENT_TEMPERATURE`, **No** `TYPE_RELATIVE_HUMIDITY` | Never hardcode or assume these exist; check `getDefaultSensor(...) != null` gracefully |

---

## 3. Non-Negotiable Data Security & Dual-Flavor Guardrails

> **CRITICAL:** This app ships in two Gradle product flavors (`flavorDimensions += "mode"`), strictly enforced by [`.agents/hooks.json`](.agents/hooks.json) and audited by [`.agents/skills/security-privacy-audit/scripts/audit_repo.py`](.agents/skills/security-privacy-audit/scripts/audit_repo.py):
> - **`airgapped` flavor (`com.pixel7.sensors`, `ROS_ENABLED = false`):** 100% air-gapped, zero-network APK. ZERO `INTERNET`, ZERO `ACCESS_NETWORK_STATE`, ZERO sockets. Includes only local foreground-service permissions for the opt-in screen-off CSV Data Logger (`SensorLoggingService`, `android:exported="false"`).
> - **`robotics` flavor (`com.pixel7.sensors.robotics`, `ROS_ENABLED = true`):** Adds local-LAN / USB-loopback ROS 2 / ROS 1 publishing (`rosbridge_suite` WebSocket) + opt-in Foreground Service (`android:exported="false"`). Every socket connection MUST pass `LanAddressPolicy` (RFC 1918, loopback `127.0.0.0/8`, link-local, IPv6 ULA, `*.local` mDNS, post-DNS IP re-check) — public internet IPs and external domains are hard-blocked.

1. **Zero Public-Internet or Third-Party Network SDKs:** `app/src/main/` and `app/src/airgapped/` MUST NOT declare `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `BLUETOOTH*`, or `NFC`. No HTTP clients (`OkHttp`, `Retrofit`, `Ktor`, `Volley`, `HttpURLConnection`, `WebView`) may exist in ANY flavor or Gradle dependency. `java.net.Socket` is permitted ONLY inside `app/src/robotics/.../data/ros/` guarded by `LanAddressPolicy`.
2. **Zero Cloud Telemetry / Play Services Location:** MUST NOT include Firebase, Crashlytics, Google Analytics, Sentry, or Google Play Services (`play-services-location` / `FusedLocationProviderClient`). Use pure on-device AOSP `android.location.LocationManager` (`GPS_PROVIDER`) + `GnssStatus.Callback`.
3. **Zero Silent Cloud Backup or Device Transfer:** Set `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and configure `res/xml/data_extraction_rules.xml` to exclude all domains (`root`, `file`, `database`, `sharedpref`, `external`) from both `<cloud-backup>` and `<device-transfer>`.
4. **Least-Privilege Permissions:** Core app requests foreground `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION`, plus user-approved local-only FGS permissions (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`) solely for opt-in screen-off CSV sensor recording. `robotics` flavor additionally permits `INTERNET` and `ACCESS_NETWORK_STATE` strictly for local-LAN ROS publishing. NEVER declare `ACCESS_BACKGROUND_LOCATION`, `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `CAMERA`, `RECORD_AUDIO`, `READ_CONTACTS`, or `READ_PHONE_STATE`.
5. **Ephemeral Telemetry & Opt-In XLSX/CSV Logging:** Live waveforms and GNSS readings live in bounded in-memory ring buffers. NEVER persist raw GPS coordinates or motion logs silently in the background. User-initiated logging sessions (via explicit `REC` / `Start Logging` tap) stream a 47-column SI-unit synchronized `.xlsx` or `.csv` file locally to `Downloads/Pixel7Cockpit/` via `MediaStore.Downloads` (zero storage permissions on API 33+), with optional SAF `ACTION_CREATE_DOCUMENT` Save-As copy, share sheet, and offline inspection in the **Analyze** tab.
6. **Zero PII in Release Logs:** NEVER log latitude, longitude, altitude, or location objects via `android.util.Log` in release code. Gate diagnostic logging strictly behind `BuildConfig.DEBUG` with coordinate redaction.
7. **Component Isolation:** Every Android component except the single `MAIN`/`LAUNCHER` activity MUST set `android:exported="false"`. Release builds must enable R8 minification (`isMinifyEnabled = true`, `isShrinkResources = true`).

Full security specification: [`.agents/rules/01-security-privacy-guardrails.md`](.agents/rules/01-security-privacy-guardrails.md).

---

## 4. Coordinate Frame Invariants (Quick Reference)

Never guess signs or axis mappings. Full derivations & test vectors are in [`.agents/rules/02-pixel7-coordinate-frames.md`](.agents/rules/02-pixel7-coordinate-frames.md) and [`.agents/skills/pixel7-sensor-engineering/references/coordinate-math-verification.md`](.agents/skills/pixel7-sensor-engineering/references/coordinate-math-verification.md).

- **Pixel 7 Device Frame (fixed to chassis, NEVER auto-rotates with UI):**
  - `+X`: Right edge (toward power/volume buttons).
  - `+Y`: Top edge (toward front camera / earpiece).
  - `+Z`: Out of OLED display glass toward the viewer (`-Z` out the rear camera bar).
- **Android World Frame (ENU — East-North-Up):** `+X_w` East, `+Y_w` Magnetic North, `+Z_w` Up (opposite gravity).
- **Mandatory Orientation Pipeline:**
  - Prefer `TYPE_ROTATION_VECTOR` -> `SensorManager.getRotationMatrixFromVector(...)` (fused IMU + magnetometer, low jitter). Fall back to `TYPE_ACCELEROMETER` + `TYPE_MAGNETIC_FIELD` -> `SensorManager.getRotationMatrix(...)` only if unavailable. **NEVER** use deprecated `Sensor.TYPE_ORIENTATION`.
  - Remap for current display rotation via `context.display?.rotation` (NEVER deprecated `windowManager.defaultDisplay`) before calling `SensorManager.getOrientation(...)`.
  - Handle **upright/vertical sighting mode** (`AXIS_X, AXIS_Z`) vs **flat compass mode** to avoid gimbal lock when `|pitch| > 70°`.
  - **Sign Alert (`getOrientation`):** Tilting the Pixel 7's top edge **UP** produces **NEGATIVE** pitch (`values[1] < 0`); tilting the right (button) edge **DOWN** produces **POSITIVE** roll (`values[2] > 0`).
  - **True North Conversion:** `trueHeadingDeg = (magneticHeadingDeg + geomagneticField.declination + 360f) % 360f` (East declination is positive).
  - **Proper Acceleration (`TYPE_ACCELEROMETER`):** Flat face-up stationary reads `(0, 0, +9.80665) m/s²`, NOT `-9.81`.

---

## 5. Architecture & Engineering Standards

- **Language & UI:** Kotlin (strict null safety), Jetpack Compose + Material 3, AndroidX Lifecycle + Coroutines (`StateFlow`, `callbackFlow`). No XML Views for app screens.
- **Clean Layer Separation:**
  - `data/sensors/` & `data/location/`: Android framework adapters (`SensorManager`, `LocationManager`, `GnssStatus`) running callbacks on a dedicated `HandlerThread` (off the Main thread).
  - `domain/math/`, `domain/logging/`, `domain/analysis/`, & `domain/model/`: **Pure Kotlin** coordinate transforms, quaternion/matrix math, circular-angle low-pass filtering, ISA barometric altitude, GNSS speed smoothing, 47-column XLSX/CSV writers & parsers, offline log analytics, and unit conversion. Zero `android.*` dependencies so 100% runs as fast JVM JUnit tests.
  - `ui/`: Unidirectional data flow (`ViewModel` exposing immutable `StateFlow` UI models, decimated to 30–60 Hz for UI smoothness without main-thread churn), OLED-optimized Compose Canvas instruments.
- **Lifecycle & Thermal Safety:** Unregister all sensor listeners and GNSS callbacks immediately when the screen leaves foreground (`Lifecycle.State.STARTED` / `repeatOnLifecycle`). Keep default sampling periods `>= 10_000 µs` (100 Hz) or `20_000 µs` (50 Hz) unless `HIGH_SAMPLING_RATE_SENSORS` (>200 Hz) is explicitly approved.

Full architecture specification: [`.agents/rules/03-android-architecture-ui.md`](.agents/rules/03-android-architecture-ui.md).

---

## 6. Mandatory Agentic Workflow

Every feature, sensor addition, or UI instrument MUST execute this 5-phase gated loop:

1. **Plan & Skill Selection:** Read the relevant skill(s) from [`SKILLS.md`](SKILLS.md) before modifying code. Verify hardware sensor availability on Pixel 7.
2. **Coordinate & Math Specification:** Define exact physical units, coordinate frames, display-rotation remapping, and edge cases (wraparound at `0°/360°`, gimbal lock, zero-speed GNSS jitter, magnetometer interference) BEFORE writing UI or sensor code.
3. **Implement with Clean Separation:** Implement pure Kotlin math in `domain/math/` first with exhaustive JVM unit tests, then wire `data/` hardware streams, then build Compose Canvas instruments in `ui/`.
4. **Automated Security & Test Gate:** Run:
   - `python .agents/skills/security-privacy-audit/scripts/audit_repo.py` (must report **0 violations**).
   - `./gradlew testDebugUnitTest lintDebug` (all coordinate math tests and Android lint checks pass).
   - Inspect merged `AndroidManifest.xml` to verify zero forbidden permissions.
5. **Visual & Pixel 7 Device Verification:** Render Compose previews (`compose-preview`) and, when the Pixel 7 is connected via `adb`, execute the physical posture verification checklist in [`.agents/skills/pixel7-build-deploy-verify/SKILL.md`](.agents/skills/pixel7-build-deploy-verify/SKILL.md).

---

## 7. Workspace Customization Map

| Path | Purpose |
| :--- | :--- |
| [`AGENTS.md`](AGENTS.md) | Always-on master agent instructions & project contract |
| [`SKILLS.md`](SKILLS.md) | Catalog of all project skills and workflow activation triggers |
| [`.agents/rules/01-security-privacy-guardrails.md`](.agents/rules/01-security-privacy-guardrails.md) | Binding local-only data security, permission, backup, and privacy rules |
| [`.agents/rules/02-pixel7-coordinate-frames.md`](.agents/rules/02-pixel7-coordinate-frames.md) | Authoritative Pixel 7 axis definitions, Euler signs, remapping, and sensor units |
| [`.agents/rules/03-android-architecture-ui.md`](.agents/rules/03-android-architecture-ui.md) | Kotlin/Compose architecture, threading, lifecycle, and instrument UI standards |
| [`.agents/skills/`](.agents/skills/) | On-demand progressive-disclosure skills, hardware references, and audit scripts |
| [`.agents/hooks.json`](.agents/hooks.json) | Active `PreToolUse` automated guardrail enforcement hook |
