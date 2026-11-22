# Rule 03 — Android Architecture, Performance & Instrument UI Standards

These engineering rules govern code structure, concurrency, battery/thermal behavior, and visual instrumentation on the **Google Pixel 7** (6.3" `1080 × 2400` 90 Hz AMOLED, Tensor G2, Android 13+ / API 33+).

---

## 1. Clean Module & Package Architecture

Enforce strict unidirectional dependency flow: `ui` -> `domain` <- `data`.

```text
app/src/main/java/com/pixel7/sensors/
├── data/
│   ├── sensors/      # SensorManager callbackFlow adapters, HandlerThread dispatch, hardware inventory
│   ├── location/     # AOSP LocationManager (GPS_PROVIDER), GnssStatus.Callback, GeomagneticField
│   └── preferences/  # Jetpack DataStore for non-sensitive UI settings (units, QNH, True/Mag North)
├── domain/
│   ├── model/        # Pure immutable Kotlin data classes (ImuSample, OrientationState, GnssState, etc.)
│   ├── math/         # Pure Kotlin (ZERO android.* imports): coordinate transforms, filters, ISA altitude, conversions
│   └── usecase/      # Sensor fusion, calibration quality evaluation, stationary speed gating
└── ui/
    ├── theme/        # OLED dark cockpit palette, tabular numerals (fontFeatureSettings = "tnum")
    ├── navigation/   # Bottom bar / paged instrument tabs (Cockpit, Compass, IMU, GNSS, Baro/Env, Diagnostics)
    ├── components/   # Reusable Compose Canvas instruments (CompassRose, Horizon, SpeedDial, Oscilloscope, Skyplot)
    └── screens/      # Screen composables + ViewModels exposing StateFlow
```

**Hard Boundary Rule:** `domain/math/` MUST NOT import `android.hardware.*`, `android.location.*`, or `android.content.*`. Implement pure Kotlin matrix/quaternion/Euler/ISA/angle utilities (mirroring AOSP formulas exactly) so every mathematical invariant runs in milliseconds via local JVM JUnit tests without Robolectric or an emulator.

---

## 2. Sensor Threading, Sampling Rates & Lifecycle Safety

1. **Offload Sensor Callbacks from Main Thread:** Always pass a dedicated `HandlerThread` (`Handler`) to `SensorManager.registerListener(listener, sensor, samplingPeriodUs, maxReportLatencyUs, handler)`. Never process high-rate IMU callbacks directly on the Main/UI thread.
2. **Respect Android 12+ 200 Hz Rate Cap:** Default sampling rates MUST stay at or below 200 Hz (`samplingPeriodUs >= 5_000 µs`) to avoid requiring `HIGH_SAMPLING_RATE_SENSORS`:
   - `TYPE_ROTATION_VECTOR`, `TYPE_ACCELEROMETER`, `TYPE_LINEAR_ACCELERATION`, `TYPE_GRAVITY`, `TYPE_GYROSCOPE`: `10_000 µs` (100 Hz) or `20_000 µs` (50 Hz).
   - `TYPE_MAGNETIC_FIELD`: `20_000 µs` (50 Hz).
   - `TYPE_PRESSURE`: `100_000 µs` (10 Hz).
   - `TYPE_LIGHT`, `TYPE_PROXIMITY`: `200_000 µs` (5 Hz) or `SENSOR_DELAY_UI`.
   - `LocationManager.GPS_PROVIDER`: `minTimeMs = 1000L`, `minDistanceM = 0f` (1 Hz updates for smooth speedometer & Doppler speed tracking).
3. **Strict Lifecycle Unregistration:** Use `callbackFlow` paired with `collectAsStateWithLifecycle()` (or `repeatOnLifecycle(Lifecycle.State.STARTED)`) so **100% of sensor listeners and GNSS callbacks unregister immediately** when the app goes into the background or screen turns off. Zero background battery drain.
4. **Decouple Physics Rate from UI Frame Rate:** Run filtering and ring-buffer updates at the hardware sensor rate on the background dispatcher, and emit immutable UI snapshots to `StateFlow` at a steady UI cadence (e.g., 30–60 Hz for numeric readouts/waveforms, 60–90 Hz for compass needle / artificial horizon animations).
5. **Graceful Hardware Fallbacks:** Always check `sensorManager.getDefaultSensor(type)` for `null`. Display an explicit `"Unavailable on device"` state rather than crashing if a sensor is absent or permission is denied.

---

## 3. Pixel 7 OLED Instrument UI & Compose Standards

- **OLED Cockpit Theme:** Default to a high-contrast dark theme (`#000000` / `#0B0F14` OLED background) with distinct, colorblind-conscious axis colors consistent across every gauge and chart:
  - **X-axis:** Coral Red (`#FF5252`)
  - **Y-axis:** Emerald Green (`#00E676`)
  - **Z-axis:** Cyan Blue (`#40C4FF`)
  - **North / Heading Accent:** Amber / Aviation Gold (`#FFB300`) or Signal Red for North tip
  - **Warning / Calibration Alert:** Vivid Orange (`#FF6D00`)
- **Tabular Monospace Numerals:** Every live numeric readout (heading, speed, Ax/Ay/Az, ωx/ωy/ωz, pressure, altitude) MUST use `fontFeatureSettings = "tnum"` (tabular figures) and fixed decimal formatting (e.g., `%+06.2f`) so digits never jitter horizontally at 60 Hz.
- **Zero Per-Frame Allocations in `Canvas`:** Never instantiate `Paint`, `Path`, `Brush`, or `List` allocations unnecessarily inside hot `Canvas { ... }` draw lambdas. Pre-allocate or `remember` reusable paths/brushes and read pre-computed primitive arrays from immutable state.
- **Explicit Units & Reference Frames on Screen:** Every instrument MUST display:
  - Current units (`°`, `m/s²`, `g`, `rad/s`, `°/s`, `µT`, `hPa`, `m`, `km/h`, `mph`, `kn`).
  - Active reference mode (`MAG` vs `TRUE` North, `TOTAL` vs `LINEAR` accel, `FLAT` vs `UPRIGHT` compass, `WGS84` vs `BARO (QNH)` altitude).
  - Live sensor accuracy / fix quality badge (e.g., Magnetometer Accuracy `HIGH / MED / LOW / CALIBRATE`, GNSS `3D FIX · 18 SAT · L1+L5`).
- **Keep-Screen-On Option:** Provide a user-toggleable "Keep Screen Awake" switch (`FLAG_KEEP_SCREEN_ON`) for active driving/field telemetry sessions, OFF or clearly indicated so the user controls battery use.
- **Compose Previews Required:** Every standalone instrument composable (`CompassRose`, `ArtificialHorizon`, `SpeedometerDial`, `AxisOscilloscope`, `GnssSkyplot`, `GForceMeter`) MUST include `@Preview` functions with realistic static fixture data for verification via `compose-preview`.

---

## 4. Testing Requirements

- **Pure Math Unit Tests (`app/src/test/`):** Mandatory coverage for:
  - Pixel 7 all 6 principal static postures (flat face-up, face-down, portrait upright, reverse portrait, landscape `ROTATION_90`, landscape `ROTATION_270`).
  - `getOrientation` azimuth, pitch, roll sign verification (`±30°`, `±45°`).
  - `remapCoordinateSystem` for all 4 `Surface.ROTATION_*` values + upright sighting (`AXIS_X, AXIS_Z`).
  - Circular heading wraparound smoothing across `355° <-> 5°`.
  - True North declination addition (both East `+` and West `-` declinations).
  - ISA barometric altitude calculation (`1013.25 hPa -> 0 m`, custom QNH offset).
  - GNSS low-speed drift clamping and unit conversions (`m/s -> km/h, mph, knots`).
- **Security Audit Gate:** `python .agents/skills/security-privacy-audit/scripts/audit_repo.py` MUST exit `0` before any PR/commit or APK deployment.
