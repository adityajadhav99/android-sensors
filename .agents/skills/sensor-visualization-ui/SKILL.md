---
name: sensor-visualization-ui
description: >-
  Use this skill when building or refining Jetpack Compose Canvas visual
  instruments for the Google Pixel 7 Sensor Cockpit: magnetic/true compass rose,
  artificial horizon/inclinometer, GNSS speedometer & satellite skyplot, 3-axis
  accelerometer/gyroscope oscilloscope waveforms, G-force ball, and barometric
  altimeter.
---

# Sensor Visualization UI (Jetpack Compose Canvas · 90 Hz OLED)

Runbook for building crisp, aviation/telemetry-grade, zero-jank visual instruments tailored to the **Google Pixel 7** (`6.3" 1080 × 2400` 90 Hz AMOLED display).

## Design Principles

1. **OLED Telemetry Aesthetic:** True-black / deep-slate surfaces (`#000000` / `#0D1117` / `#161B22`) minimize Pixel 7 OLED power draw during outdoor use while maximizing contrast in bright sunlight.
2. **Consistent Axis Color Semantics Everywhere:**
   - **X-Axis:** Coral Red (`#FF5252`)
   - **Y-Axis:** Emerald Green (`#00E676`)
   - **Z-Axis:** Cyan Blue (`#40C4FF`)
   - **Heading / Primary Reticle:** Aviation Amber (`#FFB300`)
   - **North Pointer / Warning:** Signal Red (`#FF3D00`)
3. **Zero Horizontal Digit Jitter:** Apply `fontFeatureSettings = "tnum"` (tabular numerals) and fixed-width formatting (`"%+06.2f"`, `"%03.0f°"`) on every live numeric readout.
4. **Zero Hot-Path Allocations:** Keep `Canvas { ... }` blocks lean. Store waveform samples in pre-allocated circular float buffers (`FloatArray`) and `remember` `Path`, `Brush`, and `TextMeasurer` objects outside per-frame draw calls.

## Instrument Specifications

### 1. Magnetic & True-North Compass Rose (`CompassRose.kt`)
- **Rotating Bezel vs Fixed Lubber Line:** Rotate the degree dial (`0°–359°`, 5° minor ticks, 30° major labels, `N/E/S/W` & `NE/SE/SW/NW` cardinal markers) counter-clockwise by `-smoothedHeadingDeg` beneath a fixed top lubber triangle (standard aviation/marine heading-up convention).
- **Magnetic vs True Indicator:** Clearly display a pill toggle (`TRUE N` vs `MAG N`) plus live declination readout (`DECL +4.2° E` or `NO GPS FIX — MAG ONLY`).
- **Posture Toggle:** Allow switching between `FLAT` (table/handheld horizontal) and `UPRIGHT` (camera-sighting vertical) or `AUTO` with hysteresis at `65°/75°` pitch.
- **Calibration / Interference Ring:** Color the outer status ring by magnetometer health (`GREEN` high accuracy & `20–75 µT`, `AMBER` medium, `RED` low/unreliable or `|B| > 75 µT` with an inline "Wave phone in figure-8 to calibrate" chip).
- **Sub-Readouts:** `Bx`, `By`, `Bz` (`µT`), total `|B|` (`µT`), and magnetic dip/inclination angle.

### 2. Speedometer & GNSS Skyplot (`SpeedometerDial.kt`, `GnssSkyplot.kt`)
- **Speedometer:** Radial 270° arc gauge with auto-scaling or selectable scale (`Walking 0–20 km/h`, `City 0–120 km/h`, `Highway 0–200 km/h`), large center tabular digital readout, selectable units (`km/h`, `mph`, `m/s`, `kn`), `±accuracy` badge, course-over-ground (COG) arrow when moving, and max/session-peak speed reset button.
- **Polar Satellite Skyplot:** Concentric elevation circles (`0°` horizon outer ring, `30°`, `60°`, `90°` zenith center), North-up azimuth bearings, constellation-coded markers (`GPS` circle, `Galileo` diamond, `GLONASS` square, `BeiDou` triangle, `NavIC/QZSS` star), filled = used in fix, hollow = tracked only, colored by `C/N0` dB-Hz strength, plus a live **`L1+L5`** frequency badge.

### 3. 3-Axis IMU Oscilloscope & G-Force Ball (`AxisOscilloscope.kt`, `GForceMeter.kt`)
- **Accelerometer Card:** Toggle between `TOTAL (w/ Gravity)` and `LINEAR (Dynamic)`. Show live numeric `Ax`, `Ay`, `Az` (`m/s²` and `g`), resultant vector magnitude `|A|`, a 2D horizontal **G-Force Friction Circle** (`±1.5g` / `±2.0g` concentric rings with peak-hold trail), and a 3-channel scrolling oscilloscope (`5 s` window).
- **Gyroscope Card:** Live numeric `ωx`, `ωy`, `ωz` toggleable between `rad/s` and `°/s`, resultant rotation rate `|ω|`, and a 3-channel scrolling oscilloscope (`5 s` window).
- **Clear Pixel 7 Axis Mini-Diagram:** Include a compact visual legend icon on the IMU screen showing `+X` (right/buttons), `+Y` (top/camera), and `+Z` (out of screen) so the user can immediately relate waveforms to physical phone movement.

### 4. Artificial Horizon / 3D Attitude Indicator (`ArtificialHorizon.kt`)
- Circular clipped attitude indicator showing sky (`#1565C0`) vs ground (`#5D4037`) divided by a crisp horizon line, pitch ladder (`±10°, ±20°, ±30°`), bank/roll arc ticks, and fixed center aircraft/reticle symbol.
- **Critical Sign Alignment:** Use `elevationDeg = -pitchDeg` (positive = top edge tilted UP -> horizon line drops DOWN, showing more sky!) and rotate horizon by `-rollDeg` (right edge tilts DOWN -> horizon tilts up on the right / counter-clockwise). Always verify with the Pixel 7 physical tilt check!
- Provide a **"Tare / Zero"** button to compensate for Pixel 7's ~2° rear camera visor tilt when placed on a table.

### 5. Barometric Altimeter, Variometer & Environment (`BarometerCard.kt`)
- Large `hPa` pressure readout (`%.2f hPa`), computed barometric altitude (`m` / `ft`), vertical speed bar (`±m/s` variometer), editable local QNH sea-level reference slider/dialog (default `1013.25 hPa`, plus "Sync from GNSS Altitude" helper), and compact cards for Ambient Light (`lux`), Proximity (`NEAR` / `FAR`), and Hardware Steps (if permitted).

## Navigation Layout (Pixel 7 Ergonomics)

Use a clean 5-tab Material 3 `NavigationBar` reachable one-handed on the 6.3" Pixel 7 screen:
1. **Cockpit:** Summary dashboard (Compass + Speed + Attitude mini-horizon + Total G + Baro).
2. **Compass:** Full-screen precision Compass Rose + Magnetometer `(Bx, By, Bz)` vector & calibration guide.
3. **IMU:** Accelerometer `(Ax, Ay, Az)` + G-Force Ball + Gyroscope `(ωx, ωy, ωz)` waveforms + Artificial Horizon.
4. **GNSS:** Speedometer + Polar Satellite Skyplot + L1/L5 signal bars + WGS84 altitude & accuracy.
5. **Sensors:** Barometer/Variometer + Light/Proximity + Live Hardware Sensor Inventory + Privacy/Local-Only Audit Badge.

## Verification Steps

1. Add `@Preview(showBackground = true, backgroundColor = 0xFF000000)` functions for every instrument composable with realistic non-zero telemetry fixtures.
2. Render and inspect previews via the `compose-preview` skill (`android studio render-compose-preview` or Android Studio preview inspection) to verify zero clipped labels, balanced margins on `1080 × 2400` (`411dp × 914dp`), and crisp readability.
3. Check GPU overdraw / frame timing on the Pixel 7 (`adb shell dumpsys gfxinfo <package>`) to confirm stable 60–90 fps under simultaneous IMU + Compass + GNSS rendering.
