---
name: pixel7-sensor-engineering
description: >-
  Use this skill when implementing or debugging Google Pixel 7 IMU sensors
  (accelerometer, linear acceleration, gravity, gyroscope), magnetometer,
  rotation vector, barometer, ambient light, proximity, step counters,
  coordinate-frame remapping, tilt-compensated compass headings, or unit tests
  for sensor math.
---

# Pixel 7 Sensor Engineering

Authoritative procedure for implementing hardware-accurate motion, position, and environmental sensor streams for the **Google Pixel 7 (`panther`)**.

## Required Reading Before Editing

- Hardware datasheet summary & Android `Sensor.TYPE_*` availability matrix:
  [pixel7-hardware-specs.md](./references/pixel7-hardware-specs.md)
- Exact rotation-matrix algebra, Euler sign proofs, display remapping, upright mode, circular smoothing, and JUnit test vectors:
  [coordinate-math-verification.md](./references/coordinate-math-verification.md)

## Implementation Procedure

### 1. Define Pure-Kotlin Domain Models & Math First (`domain/math/`)
Keep `domain/math/` **100% free of `android.*` imports** so all coordinate transforms run as fast JVM unit tests:
- Implement `OrientationMath.computeOrientation(rotationMatrix3x3)` matching AOSP `SensorManager.getOrientation` exactly:
  - `azimuth = atan2(R[1], R[4])`
  - `pitch = asin(-R[7])`
  - `roll = atan2(-R[6], R[8])`
- Implement `OrientationMath.remapForDisplay(inR, displayRotation, uprightMode)` supporting `ROTATION_0`, `ROTATION_90`, `ROTATION_180`, `ROTATION_270`, and vertical/sighting mode (`AXIS_X, AXIS_Z`) to eliminate gimbal lock near `|pitch| -> 90°`.
- Implement `AngleFilter.smoothHeadingDeg(currentDeg, targetDeg, alpha)` using circular shortest-arc delta (NEVER linear interpolation across `359° <-> 1°`).
- Implement `MagneticMath.toTrueNorth(magneticHeadingDeg, declinationDeg)` (`(mag + decl + 360) % 360`) and `MagneticMath.evaluateFieldQuality(bx, by, bz, accuracyStatus)` flagging anomalies when `|B| < 20 µT` or `|B| > 75 µT` or accuracy `<= SENSOR_STATUS_ACCURACY_LOW`.
- Implement `BarometerMath.isaAltitudeMeters(pressureHpa, seaLevelQnhHpa = 1013.25f)` using `44330 * (1 - (p / p0)^(1 / 5.255))` and a smoothed vertical velocity (variometer) derivative `dh/dt`.

### 2. Implement Android Sensor Adapters (`data/sensors/`)
- Create a dedicated `HandlerThread("Pixel7SensorThread")` so sensor callbacks never execute on the Main thread.
- Register listeners via `callbackFlow` with explicit sampling periods **>= `5_000 µs` (<= 200 Hz)** so `HIGH_SAMPLING_RATE_SENSORS` is never triggered unexpectedly:
  - `TYPE_ROTATION_VECTOR` (primary orientation) -> `10_000 µs` (100 Hz)
  - `TYPE_ACCELEROMETER`, `TYPE_LINEAR_ACCELERATION`, `TYPE_GRAVITY`, `TYPE_GYROSCOPE` -> `10_000 µs` (100 Hz)
  - `TYPE_MAGNETIC_FIELD` -> `20_000 µs` (50 Hz)
  - `TYPE_PRESSURE` -> `100_000 µs` (10 Hz)
  - `TYPE_LIGHT`, `TYPE_PROXIMITY` -> `200_000 µs` (5 Hz)
  - `TYPE_STEP_COUNTER` / `TYPE_STEP_DETECTOR` -> only if `ACTIVITY_RECOGNITION` is granted.
- **Fallback Chain for Orientation:**
  1. Primary: `TYPE_ROTATION_VECTOR` -> `SensorManager.getRotationMatrixFromVector(R, event.values)`.
  2. Fallback: `TYPE_ACCELEROMETER` + `TYPE_MAGNETIC_FIELD` -> `SensorManager.getRotationMatrix(R, I, accel, mag)`.
  3. **NEVER** use deprecated `Sensor.TYPE_ORIENTATION`.
- Read display rotation via `context.display?.rotation` (NEVER deprecated `windowManager.defaultDisplay`).
- Check `sensorManager.getDefaultSensor(type) != null` before registering; expose `SensorAvailability` state to the UI (e.g., Pixel 7 has no ambient temperature or humidity sensor).
- Always call `sensorManager.unregisterListener(listener)` inside `awaitClose { ... }`.

### 3. Implement Live Hardware Inventory
Expose `sensorManager.getSensorList(Sensor.TYPE_ALL)` in a Diagnostics screen showing each sensor's `name`, `vendor`, `type`, `power` (mA), `resolution`, `maximumRange`, `minDelay` (µs -> max Hz), and wake-up flag so the user can inspect the real Pixel 7 hardware (LSM6DSR, MMC56X3X, ICP10101, TMD3719, Context Hub fused sensors).

## Verification Steps

1. Write and run JVM unit tests covering every test vector in [coordinate-math-verification.md](./references/coordinate-math-verification.md):
   `./gradlew testDebugUnitTest`
2. Verify zero deprecated sensor APIs and zero forbidden permissions:
   `python .agents/skills/security-privacy-audit/scripts/audit_repo.py`
3. When connected to the Pixel 7, verify all 6 physical postures and figure-8 magnetometer calibration behavior per `.agents/skills/pixel7-build-deploy-verify/SKILL.md`.
