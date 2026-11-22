# Coordinate Math Verification & JUnit Test Vectors (Google Pixel 7)

This reference proves every coordinate-frame equation used by the Pixel 7 Sensor Cockpit and supplies exact numerical test vectors for `app/src/test/`.

---

## 1. Reference Frames

### Pixel 7 Device Frame `(X_d, Y_d, Z_d)` (Right-Handed, Fixed to Chassis)
- `+X_d`: Right edge (toward Power & Volume buttons).
- `+Y_d`: Top edge (toward selfie camera & earpiece).
- `+Z_d`: Out of front OLED glass toward viewer (`-Z_d` points out the rear camera bar).

### Android World Frame ENU `(X_w, Y_w, Z_w)` (Right-Handed)
- `+X_w`: **East** (`Y_w × Z_w`).
- `+Y_w`: **Magnetic North** (tangential to Earth surface).
- `+Z_w`: **Up** (anti-parallel to local gravity).

### Rotation Matrix Convention (`R`)
A 3×3 row-major rotation matrix `R` (indices `0..8`) transforms a column vector from Device Frame to World ENU Frame:
`v_world = R * v_device`

Therefore:
- Column 0 `[R[0], R[3], R[6]]^T` = World ENU coordinates of Device **`+X_d`** (right edge).
- Column 1 `[R[1], R[4], R[7]]^T` = World ENU coordinates of Device **`+Y_d`** (top edge).
- Column 2 `[R[2], R[5], R[8]]^T` = World ENU coordinates of Device **`+Z_d`** (screen normal).

---

## 2. Quaternion (`TYPE_ROTATION_VECTOR`) to 3×3 Rotation Matrix

Given `TYPE_ROTATION_VECTOR` components `(qx, qy, qz, qw)` (if only 3 values are provided, compute `qw = sqrt(max(0, 1 - qx² - qy² - qz²))`):

```text
R[0] = 1 - 2*(qy² + qz²)    R[1] = 2*(qx*qy - qz*qw)    R[2] = 2*(qx*qz + qy*qw)
R[3] = 2*(qx*qy + qz*qw)    R[4] = 1 - 2*(qx² + qz²)    R[5] = 2*(qy*qz - qx*qw)
R[6] = 2*(qx*qz - qy*qw)    R[7] = 2*(qy*qz + qx*qw)    R[8] = 1 - 2*(qx² + qy²)
```
*(Matches AOSP `SensorManager.getRotationMatrixFromVector` for a unit quaternion.)*

---

## 3. AOSP `SensorManager.getOrientation(R, values)` Exact Equations

```kotlin
val azimuthRad = atan2(R[1].toDouble(), R[4].toDouble())
val pitchRad   = asin((-R[7]).coerceIn(-1.0f, 1.0f).toDouble())
val rollRad    = atan2((-R[6]).toDouble(), R[8].toDouble())
```

### Worked Sign Verification (Mandatory JUnit Cases)

| Test Case | Physical Pixel 7 Posture | Matrix `R` Columns (`+X_d`, `+Y_d`, `+Z_d` in ENU) | Expected `azimuth` | Expected `pitch` | Expected `roll` |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **T1: Flat North** | Flat face-up, top edge pointing Magnetic North | `X=(1,0,0)`, `Y=(0,1,0)`, `Z=(0,0,1)` | `0.0°` | `0.0°` | `0.0°` |
| **T2: Flat East** | Flat face-up, rotated 90° CW (top edge pointing East) | `X=(0,-1,0)`, `Y=(1,0,0)`, `Z=(0,0,1)` | `+90.0°` (`090°`) | `0.0°` | `0.0°` |
| **T3: Flat South** | Flat face-up, rotated 180° (top edge pointing South) | `X=(-1,0,0)`, `Y=(0,-1,0)`, `Z=(0,0,1)` | `±180.0°` (`180°`) | `0.0°` | `0.0°` |
| **T4: Flat West** | Flat face-up, rotated 90° CCW (top edge pointing West) | `X=(0,1,0)`, `Y=(-1,0,0)`, `Z=(0,0,1)` | `-90.0°` (`270°`) | `0.0°` | `0.0°` |
| **T5: Top Tilted UP 30°** | Facing North, top edge lifted +30° toward sky | `X=(1,0,0)`, `Y=(0,cos30,sin30)`, `Z=(0,-sin30,cos30)` | `0.0°` | **`-30.0°`** | `0.0°` |
| **T6: Top Tilted DOWN 30°** | Facing North, top edge dipped -30° toward ground | `X=(1,0,0)`, `Y=(0,cos30,-sin30)`, `Z=(0,sin30,cos30)` | `0.0°` | **`+30.0°`** | `0.0°` |
| **T7: Right Edge DOWN 30°** | Facing North, right (button) edge tilted down 30° | `X=(cos30,0,-sin30)`, `Y=(0,1,0)`, `Z=(sin30,0,cos30)` | `0.0°` | `0.0°` | **`+30.0°`** |
| **T8: Left Edge DOWN 30°** | Facing North, left edge tilted down 30° | `X=(cos30,0,sin30)`, `Y=(0,1,0)`, `Z=(-sin30,0,cos30)` | `0.0°` | `0.0°` | **`-30.0°`** |

---

## 4. Display Rotation Remapping (`remapCoordinateSystem`)

In AOSP `remapCoordinateSystem(inR, axisX, axisY, outR)`, **`axisX`** specifies which axis of the **new** coordinate system coincides with the **old** `+X_d`, and **`axisY`** specifies which axis of the **new** coordinate system coincides with the **old** `+Y_d`.

### Verification for `Surface.ROTATION_90` (Landscape, 90° CCW)
- User rotates Pixel 7 90° CCW so the **top edge (selfie cam)** is on the LEFT (`-X_screen`), USB-C is on the RIGHT (`+X_screen`), and **Power/Volume buttons** are on TOP (`+Y_screen`).
- Suppose the phone lies flat with the landscape UI's TOP (Power/Volume buttons, i.e., `+X_d`) pointing **Magnetic North** `(0, 1, 0)` and the selfie cam (`+Y_d`) pointing **West** `(-1, 0, 0)`.
- Then `inR` has columns `X_d=(0,1,0)`, `Y_d=(-1,0,0)`, `Z_d=(0,0,1)`:
  ```text
  inR = [ 0  -1   0 ]
        [ 1   0   0 ]
        [ 0   0   1 ]
  ```
- Applying `remapCoordinateSystem(inR, AXIS_Y, AXIS_MINUS_X, outR)` multiplies `inR * M` where row 0 of `M` = `+Y` `[0,1,0]`, row 1 of `M` = `-X` `[-1,0,0]`, row 2 of `M` = `+Z` `[0,0,1]`:
  ```text
  outR = inR * M = Identity -> azimuth = 0°, pitch = 0°, roll = 0°
  ```
- Verified! Landscape UI top points North -> compass reads `0°`!

### Verification for Upright / Camera-Sighting Mode (`ROTATION_0`, Portrait Vertical)
- User holds Pixel 7 vertically like a camera, aiming the **rear camera bar (`-Z_d`)** straight at **Magnetic North** `(0, 1, 0)` (screen `+Z_d` faces South `(0, -1, 0)`, top edge `+Y_d` points straight Up `(0, 0, 1)`, right edge `+X_d` points East `(1, 0, 0)`).
- Then `inR` has columns `X_d=(1,0,0)`, `Y_d=(0,0,1)`, `Z_d=(0,-1,0)`:
  ```text
  inR = [ 1   0   0 ]
        [ 0   0  -1 ]
        [ 0   1   0 ]
  ```
- Applying `remapCoordinateSystem(inR, AXIS_X, AXIS_Z, outR)`:
  - Old `+X_d` -> New `+X` (`[1,0,0]`)
  - Old `+Y_d` -> New `+Z` (`[0,0,1]`)
  - Old `+Z_d` -> New `-Y` (`[0,-1,0]`, by right-hand rule `X × Z = -Y`)
  - `outR = inR * M = Identity -> azimuth = 0°, pitch = 0°, roll = 0°`!
- Verified! Aiming the rear camera at North reads `0°` with ZERO gimbal lock!

### Complete Remap Lookup Table
| Mode | `Surface.ROTATION_0` | `Surface.ROTATION_90` | `Surface.ROTATION_180` | `Surface.ROTATION_270` |
| :--- | :--- | :--- | :--- | :--- |
| **Flat Compass** | `(AXIS_X, AXIS_Y)` | `(AXIS_Y, AXIS_MINUS_X)` | `(AXIS_MINUS_X, AXIS_MINUS_Y)` | `(AXIS_MINUS_Y, AXIS_X)` |
| **Upright Sighting** | `(AXIS_X, AXIS_Z)` | `(AXIS_Z, AXIS_MINUS_X)` | `(AXIS_MINUS_X, AXIS_MINUS_Z)` | `(AXIS_MINUS_Z, AXIS_X)` |

---

## 5. Circular Angle Smoothing (Wraparound-Safe)

Never linearly interpolate headings in `[0°, 360°)`. Use shortest-arc exponential moving average:

```kotlin
fun smoothHeadingDeg(previousDeg: Float, targetDeg: Float, alpha: Float): Float {
    val delta = ((targetDeg - previousDeg + 540f) % 360f) - 180f
    return ((previousDeg + alpha * delta) % 360f + 360f) % 360f
}
```
- **Test Vector T9:** `smoothHeadingDeg(358f, 2f, 0.5f)` MUST equal **`0.0f`** (NOT `180.0f`!).
- **Test Vector T10:** `smoothHeadingDeg(2f, 358f, 0.5f)` MUST equal **`0.0f`** (NOT `180.0f`!).

---

## 6. True North Declination & Barometric Altitude Vectors

- **Declination (`GeomagneticField.getDeclination()`):**
  - Positive = Magnetic North is **East** of True North.
  - `trueHeadingDeg = ((magneticHeadingDeg + declinationDeg) % 360f + 360f) % 360f`
  - **Test Vector T11:** `mag = 355°`, `declination = +10°` (East) -> `true = 5.0°`.
  - **Test Vector T12:** `mag = 5°`, `declination = -10°` (West) -> `true = 355.0°`.
- **ISA Barometric Altitude (`SensorManager.getAltitude`):**
  - `altitudeMeters = 44330.0 * (1.0 - (p / p0).pow(1.0 / 5.255))`
  - **Test Vector T13:** `p = 1013.25 hPa`, `p0 = 1013.25 hPa` -> `0.0 m`.
  - **Test Vector T14:** `p = 898.75 hPa`, `p0 = 1013.25 hPa` -> `~1000.0 m` (tolerance `±2 m`).

---

## 7. Proper Acceleration & Gyroscope Sign Vectors

- **Accelerometer (`TYPE_ACCELEROMETER`):**
  - Flat face-up stationary: `(0, 0, +9.80665) m/s²`, total magnitude `|a| / 9.80665 = 1.00 g`.
  - Flat face-down stationary: `(0, 0, -9.80665) m/s²`.
  - Upright portrait stationary (USB-C down): `(0, +9.80665, 0) m/s²`.
  - Landscape `ROTATION_90` stationary (buttons on top): `(+9.80665, 0, 0) m/s²`.
- **Gyroscope (`TYPE_GYROSCOPE`):**
  - `radPerSecToDegPerSec(ω) = ω * (180.0 / PI)`.
  - Flat on table rotating **counter-clockwise (turning left)**: `ωz > 0` (azimuth decreases).
  - Flat on table rotating **clockwise (turning right)**: `ωz < 0` (azimuth increases).
