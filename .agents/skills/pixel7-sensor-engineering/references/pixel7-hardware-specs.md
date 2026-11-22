# Google Pixel 7 (`panther`) Hardware & Sensor Reference

Verified hardware and Android framework specifications for the **Google Pixel 7** (codename `panther`, launched Oct 2022 with Android 13 / API 33, receiving OS updates through Android 16+ / Oct 2027).

---

## 1. Platform & Physical Dimensions

| Attribute | Value |
| :--- | :--- |
| **Model / Codename** | Google Pixel 7 / `panther` |
| **SoC** | Google Tensor G2 (5 nm, ARM64 `arm64-v8a`) + Titan M2 security chip + Context Hub (CHRE) |
| **Dimensions** | `155.6 × 73.2 × 8.7 mm` |
| **Display** | 6.3-inch FHD+ OLED (`1080 × 2400`, ~416 ppi), Smooth Display **60 / 90 Hz**, HDR10+ |
| **Natural Orientation** | Portrait (selfie camera punch-hole at top, USB-C at bottom) |
| **Physical Buttons** | Power (upper) + Volume Rocker (lower) on the **right edge (`+X_d` side)** |
| **Camera Bar** | Rear horizontal visor on `-Z_d` face (creates slight raised ridge when resting flat face-up on a desk — expect ~`1–2°` static pitch bias on flat surfaces!) |

> **Practical Pixel 7 Calibration Tip:** Because the Pixel 7 has a raised horizontal rear camera visor, laying the phone face-up on a level table tilts the top edge slightly upward (~`1.5°–2.5°`), producing a small negative `getOrientation` pitch and slight `-Y` accelerometer gravity projection (~`-0.3 m/s²`). Include an optional **"Zero / Tare Inclinometer"** button in the UI for relative level measurements without altering true gravity reference.

---

## 2. Discrete Sensor ICs on Pixel 7 (`panther`)

| Subsystem | Hardware Component | Key Characteristics |
| :--- | :--- | :--- |
| **6-Axis IMU (Accel + Gyro)** | STMicroelectronics **LSM6DSV / LSM6DSR** (live `panther` verified as `LSM6DSV`) | 3-axis accelerometer (selectable up to ±16 g) + 3-axis gyroscope (up to ±2000 dps); hardware FIFO; embedded step counter/detector, significant motion, and tilt state machines. |
| **3-Axis Magnetometer** | MEMSIC **MMC56X3X / MMC5633** | Anisotropic Magnetoresistive (AMR), ±30 Gauss (±3000 µT) dynamic range, low noise (~2 mG RMS), integrated degauss/set-reset capability. |
| **Barometer** | TDK InvenSense **ICP20100 / ICP10101** (live `panther` verified as `ICP20100`) | `300–1100 hPa` (`30–110 kPa`), ultra-low pressure noise allowing centimeter-scale relative elevation change (`Δh`) detection. |
| **GNSS Receiver** | Broadcom **BCM47765** | **Dual-Frequency L1 + L5** multi-constellation receiver: GPS, GLONASS, Galileo, BeiDou, QZSS, NavIC (regional models), SBAS. Supports raw GNSS measurements and carrier-phase Doppler velocity. |
| **Ambient Light & Proximity** | AMS / Osram **TMD3719** | Under-display ambient light (lux) and proximity sensor. |
| **Biometric** | Optical under-display fingerprint | Not exposed via `SensorManager` (handled by `BiometricPrompt`, unused by this app). |

---

## 3. Android `Sensor.TYPE_*` Availability Matrix on Pixel 7

Always verify dynamically via `sensorManager.getDefaultSensor(type)` at runtime.

| Android Constant | Source | Units | Typical Recommended Rate (`samplingPeriodUs`) | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `TYPE_ACCELEROMETER` | Hardware (LSM6DSR) | `m/s²` | `10_000` (100 Hz) | Proper acceleration (includes gravity `+9.81 m/s²` on `+Z` when flat face-up) |
| `TYPE_ACCELEROMETER_UNCALIBRATED` | Hardware (LSM6DSR) | `m/s²` | `10_000` (100 Hz) | 6 floats: `[ax, ay, az, bias_x, bias_y, bias_z]` |
| `TYPE_GYROSCOPE` | Hardware (LSM6DSR) | `rad/s` | `10_000` (100 Hz) | Drift-compensated angular rate (right-hand rule) |
| `TYPE_GYROSCOPE_UNCALIBRATED` | Hardware (LSM6DSR) | `rad/s` | `10_000` (100 Hz) | 6 floats: `[ωx, ωy, ωz, drift_x, drift_y, drift_z]` |
| `TYPE_MAGNETIC_FIELD` | Hardware (MMC56X3X) | `µT` | `20_000` (50 Hz) | Hard-iron calibrated ambient magnetic field |
| `TYPE_MAGNETIC_FIELD_UNCALIBRATED` | Hardware (MMC56X3X) | `µT` | `20_000` (50 Hz) | 6 floats: `[Bx, By, Bz, iron_bias_x, iron_bias_y, iron_bias_z]` |
| `TYPE_GRAVITY` | Fused (CHRE / Sensor Hub) | `m/s²` | `10_000` (100 Hz) | Isolated gravity vector in device frame |
| `TYPE_LINEAR_ACCELERATION` | Fused (CHRE / Sensor Hub) | `m/s²` | `10_000` (100 Hz) | Gravity-removed dynamic acceleration (`accel - gravity`) |
| `TYPE_ROTATION_VECTOR` | Fused (IMU + Mag) | Unitless quaternion | `10_000` (100 Hz) | **Primary orientation & compass source** (`values[0..3]` + optional `values[4]` heading accuracy rad) |
| `TYPE_GAME_ROTATION_VECTOR` | Fused (IMU only) | Unitless quaternion | `10_000` (100 Hz) | Relative 3D orientation free from magnetic interference (arbitrary yaw origin) |
| `TYPE_GEOMAGNETIC_ROTATION_VECTOR` | Fused (Accel + Mag) | Unitless quaternion | `20_000` (50 Hz) | Lower-power north-referenced orientation without gyroscope |
| `TYPE_PRESSURE` | Hardware (ICP10101) | `hPa` (`mbar`) | `100_000` (10 Hz) | Ambient air pressure for altimeter & variometer |
| `TYPE_LIGHT` | Hardware (TMD3719) | `lx` | `200_000` (5 Hz) | Ambient illuminance |
| `TYPE_PROXIMITY` | Hardware (TMD3719) | `cm` | `200_000` (5 Hz) | Near (`0 cm`) vs Far (`sensor.maximumRange`) |
| `TYPE_STEP_COUNTER` | Hardware/CHRE | Steps since reboot | `SENSOR_DELAY_NORMAL` | Requires runtime `ACTIVITY_RECOGNITION` permission |
| `TYPE_STEP_DETECTOR` | Hardware/CHRE | Event (`1.0f`) | `SENSOR_DELAY_NORMAL` | Fires per step; requires `ACTIVITY_RECOGNITION` |
| `TYPE_AMBIENT_TEMPERATURE` | **NOT PRESENT** | — | — | Not on Pixel 7; do not fake using battery temp! |
| `TYPE_RELATIVE_HUMIDITY` | **NOT PRESENT** | — | — | Not on Pixel 7; show unavailable if listed |
| `TYPE_ORIENTATION` | **DEPRECATED** | — | — | **FORBIDDEN** by project guardrails |

---

## 4. Android 12–16 Sensor Rate Limit (`200 Hz` Cap)

On Android 12+ (including Pixel 7 running Android 13–16):
- Requesting a sampling period shorter than `5,000 µs` (`> 200 Hz`, including `SENSOR_DELAY_FASTEST` on high-rate IMUs!) throws a `SecurityException` unless `android.permission.HIGH_SAMPLING_RATE_SENSORS` is declared.
- **Policy:** Never pass `SensorManager.SENSOR_DELAY_FASTEST`. Always pass an explicit integer microsecond period `>= 10_000` (100 Hz max) unless the user explicitly approves adding `HIGH_SAMPLING_RATE_SENSORS`.
