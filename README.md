# Pixel 7 Local Sensor Cockpit

A **100% local, air-gapped, zero-network Android telemetry and sensor visualization app** built in **Kotlin & Jetpack Compose** for the **Google Pixel 7 (`panther`)** (Android 13–17+, API 33+).

This repository also includes the full **agentic engineering workflow** (`AGENTS.md`, `SKILLS.md`, modular rules, hardware references, and automated security guardrail hooks) used to design, verify, and audit the application.

---

## Key Features (Dual Flavor: `airgapped` & `robotics`)

- **Cockpit HUD:** Real-time summary of heading (Magnetic / True North), Artificial Horizon attitude, GNSS ground speed & peak speed, 3-axis acceleration (`Ax, Ay, Az` & G-load), barometric altitude/variometer, and ambient magnetic field magnitude `|B|`.
- **Compass & Magnetometer:** Heading-up rotating compass rose (`0°–359°`) with `TRUE N` / `MAG N` toggle (using offline `GeomagneticField` WMM declination), `AUTO` / `FLAT` / `UPRIGHT` sighting posture remapping to prevent gimbal lock, `(Bx, By, Bz)` in `µT`, magnetic dip angle, and ferromagnetic interference / Figure-8 calibration alerts when `|B|` leaves `20–75 µT`.
- **IMU & Attitude Indicator:** Pixel 7 axis legend, Artificial Horizon / Inclinometer with one-tap **Tare** (compensates for the Pixel 7 rear camera visor tilt), 2D horizontal **G-Force friction circle** with peak-hold trail, and 5-second multi-channel oscilloscopes for both **Accelerometer** (`TOTAL` vs `LINEAR`) and **Gyroscope** (`°/s` vs `rad/s`).
- **GNSS Speedometer & L1/L5 Skyplot:** Pure AOSP `LocationManager.GPS_PROVIDER` + `GnssStatus.Callback` speedometer (`km/h`, `mph`, `m/s`, `kn`) with Doppler accuracy bounds, stationary multipath drift clamping, course-over-ground gating, WGS84 altitude, optional masked coordinates, and a North-up polar multi-constellation satellite skyplot highlighting active **L1 + L5 dual-band** locks.
- **Barometer, Environment & Diagnostics:** ISA barometric altimeter with local **QNH** slider and *"Sync to GNSS Altitude"* calibration, vertical speed variometer (`m/s`), ambient light (`lux`), proximity (`NEAR`/`FAR`), live power-profile status, security verification summary, and full on-device hardware sensor inventory (`SensorManager.getSensorList`).
- **Synchronized XLSX & CSV Data Logger (Both Flavors):** One-tap persistent top-bar `● REC` / `■ MM:SS` toggle and Cockpit Data Logger card streaming a **47-column synchronized wide workbook/table** in either native **`.xlsx`** (default, frozen bold header, zero dependencies) or **`.csv`** at configurable `1 / 10 / 25 / 50 / 100 Hz` in SI units. Writes directly to `Downloads/Pixel7Cockpit/` via zero-permission `MediaStore.Downloads`, continues cleanly with screen off via an opt-in local Foreground Service (`STOP REC` notification action), and provides quick **Analyze**, **Share**, and **Save As** actions on completion.
- **Offline Log Analyzer (`Analyze` Tab):** Load any `.xlsx` or `.csv` log via 1-tap recent logs or Android's file picker for 100% offline preliminary analysis — session KPIs (duration, effective rate/gaps, Haversine distance, max/avg speed, peak G/gyro, elevation gain/loss, magnetic anomaly %, GNSS L5 lock %), zoomable multi-channel signal-vs-time plots with touch crosshair scrubbing & windowed Min/Mean/Max/RMS stats, equal-aspect 2D ENU GPS track (color-coded by speed, altitude, or L1/L5 lock), 2D G-force friction envelope, and clickable Peak/Anomaly event jumps.
- **ROS 2 / ROS 1 Publisher (`robotics` flavor only, side-by-side installable):** Opt-in local-LAN & USB (`adb reverse`) `rosbridge_suite` WebSocket publisher (`ws://` / `wss://`) streaming up to 8 standard ROS topics (`/imu/data`, `/imu/mag`, `/gps/fix`, `/gps/vel`, `/baro/pressure`, `/env/illuminance`, `/env/proximity`, `/tf`) with REP-103 mounting presets, monotonic-anchored timestamps, strict RFC 1918/loopback `LanAddressPolicy` enforcement (public IPs hard-blocked), zero-duplication `TelemetryHub` stream sharing, and an opt-in Foreground Service for screen-off robot mounting.

---

## Privacy & Air-Gapped Security Posture

Data never leaves the phone:

- **Zero Network Permissions:** No `INTERNET`, `ACCESS_NETWORK_STATE`, Wi-Fi, Bluetooth, or NFC permissions anywhere in the app or merged APK manifest.
- **Zero Cloud or Telemetry SDKs:** No Firebase, Crashlytics, analytics, ads, or Google Play Services (`play-services-location` is banned in favor of pure on-device AOSP `LocationManager`).
- **Zero Cloud Backup or Device Transfer:** `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and [data_extraction_rules.xml](app/src/main/res/xml/data_extraction_rules.xml) excludes `root`, `file`, `database`, `sharedpref`, and `external`.
- **Foreground-Only Least Privilege:** Only declares foreground `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION` (no `ACCESS_BACKGROUND_LOCATION`), plus zero-network local Foreground Service permissions solely for opt-in screen-off CSV logging. All non-GNSS sensors work without location permission.
- **Ephemeral Telemetry & Opt-In Local XLSX/CSV:** Live waveforms and GPS readings stay in bounded RAM ring buffers unless the user explicitly starts a logging session (saved locally to `Downloads/Pixel7Cockpit/` via `MediaStore.Downloads` without broad storage permissions). Only UI/logger preferences (units, QNH, format, rate, channel toggles) are stored locally via Jetpack DataStore.
- **Automated Enforcement:** Verified by [audit_repo.py](.agents/skills/security-privacy-audit/scripts/audit_repo.py) and live `PreToolUse` guardrails in [.agents/hooks.json](.agents/hooks.json).

---

## Google Pixel 7 Hardware & Battery Optimization

Tailored to verified Pixel 7 (`panther`) hardware and Android ENU / device coordinate frames (`+X` right toward power/volume buttons, `+Y` top toward front camera, `+Z` out of OLED glass):

| Subsystem | Pixel 7 Silicon | Optimization |
| :--- | :--- | :--- |
| **6-Axis IMU** | STMicroelectronics `LSM6DSV` / `LSM6DSR` | CHRE hardware FIFO batching (`maxReportLatencyUs`), `50–60 Hz` polling (`<= 200 Hz` cap) |
| **Magnetometer** | MEMSIC `MMC56X3X` | `25 Hz` batched; `20–75 µT` interference detection |
| **Barometer** | TDK InvenSense `ICP20100` / `ICP10101` | `5 Hz` batched; ISA altitude & smoothed variometer |
| **GNSS Receiver** | Broadcom `BCM47765` (Dual-Band L1+L5) | Pure AOSP `GPS_PROVIDER`; powered OFF on IMU, Sensors, and cached-declination Compass tabs |
| **Light & Proximity** | AMS `TMD3719` | Wake-up Proximity registered **only** while viewing the Sensors tab |
| **Display / Power** | 6.3" 90 Hz AMOLED + Tensor G2 | True-black OLED palette, pre-cached Compose `TextLayoutResult`s, dirty-gated UI snapshots, automatic Battery Saver `ECO` scaling, immediate background teardown (`WhileSubscribed(0)`) |

---

## Repository Structure

```text
.
├── AGENTS.md                       # Master agent instructions, hardware profile & guardrails
├── SKILLS.md                       # Project skills catalog & workflow matrix
├── .agents/
│   ├── rules/                      # Security, Pixel 7 coordinate frames, and architecture rules
│   ├── skills/                     # Domain skills, hardware/math references & audit_repo.py
│   └── hooks.json                  # Active PreToolUse security guardrail hook
└── app/src/
    ├── main/java/com/pixel7/sensors/
    │   ├── domain/                 # Pure Kotlin models, AOSP-verified math & power policy (zero android.*)
    │   ├── data/                   # Pixel7SensorSource, LocalGnssSource, UserPreferencesStore
    │   └── ui/                     # OLED theme, zero-alloc Canvas instruments, ViewModel & 5 screens
    └── test/java/com/pixel7/sensors/
        └── domain/                 # 34 pure-JVM unit tests (postures, signs, filters, GNSS, power policy)
```

---

## Build, Test & Deploy

### Prerequisites
- **JDK 17+** (`JAVA_HOME` configured)
- **Android SDK 35** (`platforms;android-35`, `build-tools;35.0.0`, `platform-tools`)
- **Python 3.9+** (for the zero-dependency security auditor)

Create a local `local.properties` file at the repository root (git-ignored):

```properties
sdk.dir=/path/to/your/Android/Sdk
```

### Verify, Build & Install

```bash
# 1. Run flavor-aware static security & layer-boundary audit
python .agents/skills/security-privacy-audit/scripts/audit_repo.py

# 2. Run ALL JVM unit tests, Android Lint, and build BOTH flavor APKs
./gradlew testAirgappedDebugUnitTest testRoboticsDebugUnitTest lintAirgappedDebug lintRoboticsDebug assembleAirgappedDebug assembleRoboticsDebug

# 3. Inspect compiled APK permissions for BOTH flavors
aapt2 dump permissions app/build/outputs/apk/airgapped/debug/app-airgapped-debug.apk
aapt2 dump permissions app/build/outputs/apk/robotics/debug/app-robotics-debug.apk

# 4. Install either flavor (or both side-by-side!) onto a USB-debugging Google Pixel 7
./gradlew installAirgappedDebug
./gradlew installRoboticsDebug
```

### ROS 2 Quick Start (`robotics` flavor)

```bash
# On your ROS 2 robot / workstation (Humble / Jazzy / Kilted):
ros2 launch rosbridge_server rosbridge_websocket_launch.xml

# Optional ultra-low-latency USB tunnel (set app host to 127.0.0.1:9090):
adb reverse tcp:9090 tcp:9090

# Inspect published Pixel 7 topics on ROS 2:
ros2 topic list
ros2 topic hz /pixel7/imu/data
ros2 topic echo /pixel7/imu/data --once
```

*(On Windows PowerShell, use `.\gradlew.bat` in place of `./gradlew`.)*
