# Rule 02 — Google Pixel 7 Coordinate Frames & Sensor Invariants

All sensor math, orientation fusion, and UI gauge directions MUST adhere strictly to Android's official sensor coordinate specifications verified for the **Google Pixel 7 (`panther`)**. Never invert signs by trial-and-error in the UI — fix coordinate math in `domain/math/` and prove it with JUnit tests.

---

## 1. Pixel 7 Physical Device Coordinate Frame

The Pixel 7's **natural orientation is Portrait** (`155.6 × 73.2 × 8.7 mm`, front punch-hole camera at top, USB-C port at bottom, Power & Volume buttons on the **right edge**).

The hardware sensor frame `(X_d, Y_d, Z_d)` is **fixed to the physical chassis** and **NEVER rotates or swaps axes** when the screen rotates to landscape:

- **`+X_d` (Right):** Horizontal along the short edge, pointing **right** toward the Power/Volume buttons.
- **`+Y_d` (Up):** Vertical along the long edge, pointing **up** toward the top earpiece / selfie camera.
- **`+Z_d` (Out of Screen):** Perpendicular to the OLED display, pointing **out of the front glass toward the user**. (`-Z_d` points straight out the rear camera bar.)

This is a **right-handed** Cartesian coordinate system: `X_d × Y_d = Z_d`.

---

## 2. Android World Coordinate Frame (ENU)

Rotation matrices returned by `SensorManager.getRotationMatrix()` and `SensorManager.getRotationMatrixFromVector()` map a 3D vector **from Device Frame to World (East-North-Up) Frame**:

`v_world = R * v_device`

Where the World ENU axes are:
- **`+X_w` (East):** Tangential to the ground, pointing East (`Y_w × Z_w`).
- **`+Y_w` (Magnetic North):** Tangential to the ground, pointing toward the horizontal component of the Earth's geomagnetic north pole.
- **`+Z_w` (Up):** Perpendicular to the ground, pointing toward the sky (directly opposite the gravity vector).

When the Pixel 7 lies flat face-up on a level table with its top edge (`+Y_d`) pointing straight at **Magnetic North**, `R = Identity`.

---

## 3. Sensor-by-Sensor Physical Sign & Unit Invariants

| Sensor Type (`Sensor.TYPE_*`) | Array & SI Units | Exact Physical Convention on Pixel 7 |
| :--- | :--- | :--- |
| `TYPE_ACCELEROMETER` | `[ax, ay, az]` in `m/s²` | **Proper acceleration** (`a_kinematic - g_vec`, includes upward normal reaction force). Stationary flat face-up: `(0, 0, +9.80665)`. Upright portrait (USB-C down): `(0, +9.80665, 0)`. Landscape `ROTATION_90` (buttons up): `(+9.80665, 0, 0)`. Free-fall: `(0, 0, 0)`. |
| `TYPE_GRAVITY` | `[gx, gy, gz]` in `m/s²` | Isolated gravity component in the same sign convention as `TYPE_ACCELEROMETER`. Flat face-up: `(0, 0, +9.80665)`. |
| `TYPE_LINEAR_ACCELERATION` | `[lx, ly, lz]` in `m/s²` | `TYPE_ACCELEROMETER - TYPE_GRAVITY`. Stationary in any posture: `(0, 0, 0)`. Accelerating forward along top edge `+Y_d`: `ly > 0`. |
| `TYPE_GYROSCOPE` | `[ωx, ωy, ωz]` in `rad/s` | Right-hand rule angular rate around `+X_d, +Y_d, +Z_d` (counter-clockwise positive looking from `+axis` toward origin). Flat on table turning left (CCW): `ωz > 0`. Tilting top edge UP toward user: `ωx > 0`. Tilting right (button) edge DOWN: `ωy > 0`. Display `°/s` as `ω * (180 / π)`. |
| `TYPE_MAGNETIC_FIELD` | `[Bx, By, Bz]` in `µT` | Ambient geomagnetic field along `+X_d, +Y_d, +Z_d`. Earth's field magnitude `\|B\| = √(Bx²+By²+Bz²)` is normally **`25–65 µT`**. In the Northern Hemisphere, field lines dip downward (`Bz < 0` when flat face-up). Flag magnetic interference if `\|B\| < 20 µT`, `\|B\| > 75 µT`, or accuracy is `UNRELIABLE` / `ACCURACY_LOW`. |
| `TYPE_ROTATION_VECTOR` | `[qx, qy, qz, qw, acc?]` unitless | Fused unit quaternion `[x·sin(θ/2), y·sin(θ/2), z·sin(θ/2), cos(θ/2)]` (plus optional `values[4]` estimated heading accuracy in radians). Preferred primary source for compass & attitude. |
| `TYPE_PRESSURE` | `[p]` in `hPa` (`mbar`) | Scalar atmospheric pressure from ICP10101. Altitude via `SensorManager.getAltitude(p0, p) = 44330 * (1 - (p / p0)^(1 / 5.255))` where default `p0 = 1013.25f` hPa (allow local QNH calibration). |
| `TYPE_LIGHT` | `[lux]` in `lx` | Scalar ambient illuminance from under-display TMD3719. |
| `TYPE_PROXIMITY` | `[cm]` in `cm` | Distance to object in front of display; compare against `sensor.maximumRange` (often binary near/far on Pixel). |

---

## 4. `SensorManager.getOrientation` Exact Formulas & Sign Traps

In AOSP `SensorManager.getOrientation(R, out)` (for 3×3 row-major matrix `R[0..8]`):

```kotlin
azimuthRad = atan2(R[1], R[4])   // Rotation around -Z_w, range [-π, +π]
pitchRad   = asin(-R[7])         // Rotation around -X,   range [-π/2, +π/2]
rollRad    = atan2(-R[6], R[8])  // Rotation around +Y,   range [-π, +π]
```

**Mandatory Sign Conventions (DO NOT GET THESE BACKWARDS):**
1. **Azimuth (`values[0]`):** `0` = Magnetic North, `+π/2` (`+90°`) = East, `±π` (`180°`) = South, `-π/2` (`270°`) = West.
   - Normalize to compass bearing `[0°, 360°)`:
     `magneticHeadingDeg = ((Math.toDegrees(azimuthRad.toDouble()) + 360.0) % 360.0).toFloat()`
   - Convert Magnetic North to **True North** using `android.hardware.GeomagneticField(lat, lon, alt, timeMillis)`:
     `trueHeadingDeg = ((magneticHeadingDeg + geomagneticField.declination) + 360f) % 360f`
     *(Positive declination means Magnetic North is East of True North.)*
2. **Pitch (`values[1]`):** Rotation around **`-X`**!
   - Tilting the Pixel 7's **top edge UP** toward the sky gives **NEGATIVE pitch** (`-30°`).
   - Tilting the **top edge DOWN** toward the ground gives **POSITIVE pitch** (`+30°`).
   - *UI Mapping Note:* Aviation-style nose-up-positive attitude displays must define `elevationDeg = -pitchDeg` explicitly in `domain/math/` and document the convention!
3. **Roll (`values[2]`):** Rotation around **`+Y`**!
   - Tilting the **right edge (power/volume buttons) DOWN** gives **POSITIVE roll** (`+30°`).
   - Tilting the **left edge DOWN** gives **NEGATIVE roll** (`-30°`).

---

## 5. Display Rotation & Upright Posture Remapping

NEVER assume `Surface.ROTATION_0`. Read rotation via `context.display?.rotation` (Android 11+ / API 30+, never deprecated `windowManager.defaultDisplay`).

### A. Flat / Standard Compass Mode (`remapCoordinateSystem(inR, axisX, axisY, outR)`)
| `Display.getRotation()` | Physical Posture of Pixel 7 | `axisX` | `axisY` |
| :--- | :--- | :--- | :--- |
| `Surface.ROTATION_0` | Portrait (top camera up, buttons right) | `AXIS_X` | `AXIS_Y` |
| `Surface.ROTATION_90` | Landscape 90° CCW (top camera left, buttons top) | `AXIS_Y` | `AXIS_MINUS_X` |
| `Surface.ROTATION_180` | Reverse Portrait (USB-C up, buttons left) | `AXIS_MINUS_X` | `AXIS_MINUS_Y` |
| `Surface.ROTATION_270` | Reverse Landscape 90° CW (top camera right, buttons bottom) | `AXIS_MINUS_Y` | `AXIS_X` |

### B. Upright / Camera-Sighting Mode & Gimbal-Lock Avoidance
When holding the Pixel 7 nearly vertical (`|pitch| > 70°`), standard `getOrientation()` approaches Euler gimbal lock (`cos(pitch) -> 0`), causing azimuth to jitter wildly.
- Provide an explicit **Sighting / Upright mode** (or hysteresis-switched projection) using `remapCoordinateSystem(inR, AXIS_X, AXIS_Z, outR)` in `ROTATION_0` (so the rear camera `-Z_d` points along the heading axis) — or compute heading directly from the horizontal projection of the chosen forward unit vector in World ENU (`atan2(forwardWorld.x, forwardWorld.y)`), switching smoothly with hysteresis between `+Y_d` (flat) and `-Z_d` (upright)!
- **Circular Angle Smoothing:** NEVER average degrees linearly across `359°` and `1°` (gives `180°`!). Smooth headings using `sin`/`cos` vector EMA or shortest-angular-difference delta (`((target - current + 540) % 360) - 180`).

---

## 6. GNSS Speed, Bearing & Altitude Conventions

- **`Location.getSpeed()`:** Ground speed in `m/s` (derived from Doppler shift on BCM47765). Always check `location.hasSpeed()` and `location.hasSpeedAccuracy()` (`speedAccuracyMetersPerSecond`). Clamp low-speed stationary multipath drift when `speed < 0.35 m/s` AND `speed < speedAccuracyMetersPerSecond` (show `0.0` with a "Stationary / Low Confidence" indicator rather than jumping randomly).
- **`Location.getBearing()`:** Horizontal direction of travel relative to **True North** (`[0°, 360°)`), NOT the phone's physical pointing direction. Only meaningful while moving (`hasBearing()` and `speed >= 1.0 m/s`); display `---` when stationary.
- **`Location.getAltitude()`:** Height above the **WGS84 ellipsoid** (meters), which differs from Mean Sea Level (MSL / geoid) by ±100 m depending on location. Label clearly as `WGS84` unless converted via Android 14+ `AltitudeConverter` / EGM geoid offset.
