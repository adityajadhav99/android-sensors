---
name: pixel7-build-deploy-verify
description: >-
  Use this skill when setting up the build environment, compiling the Android
  project, running JVM unit tests and Android Lint, deploying to a physical
  Google Pixel 7 via USB or Wireless Debugging, inspecting APK permissions, or
  executing the 6-posture physical sensor verification checklist.
---

# Pixel 7 Build, Deploy & Physical Verification

Runbook for building, testing, installing, and calibrating the **Pixel 7 Sensor Cockpit** locally on the user's Google Pixel 7 (`panther`).

## 1. Local Environment Prerequisites (Windows)

Verify tools before building:
- **Android SDK:** Expected at `%LOCALAPPDATA%\Android\Sdk` (with `platform-tools\adb.exe`, `build-tools\35.0.0`, `platforms\android-35`).
- **JDK 17+:** Required by Android Gradle Plugin 8.x (`java -version`). If `JAVA_HOME` is unset, install Temurin JDK 17/21 or point `JAVA_HOME` to Android Studio's embedded JBR.
- **Android CLI (optional, recommended):** See built-in `android-cli` skill for installing `android` CLI and using `android run` / `android studio`.
- Ensure `local.properties` (git-ignored) contains:
  `sdk.dir=C\:\\Users\\<username>\\AppData\\Local\\Android\\Sdk`

## 2. Build, Unit Test & Security Gate

Run the full local verification pipeline in one chained command:

```powershell
python .agents/skills/security-privacy-audit/scripts/audit_repo.py && .\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

Then inspect the compiled APK's merged permissions to guarantee air-gapped security:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\aapt2.exe" dump permissions app\build\outputs\apk\debug\app-debug.apk
```
Confirm **ZERO** `INTERNET`, `ACCESS_NETWORK_STATE`, or `ACCESS_BACKGROUND_LOCATION` permissions appear.

## 3. Connect & Deploy to Google Pixel 7

1. On the Pixel 7: **Settings -> About phone -> tap Build number 7 times** -> **Settings -> System -> Developer options -> enable USB debugging** (or Wireless debugging).
2. Connect via USB-C and verify device identity (`panther`):
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices -l
   ```
   Confirm `model:Pixel_7` / `device:panther` appears as `device` (not `unauthorized`).
3. Install and launch:
   ```powershell
   .\gradlew.bat installDebug
   ```
   *(Or use `android run` if `android` CLI is installed.)*

## 4. Physical 6-Posture & Sensor Sanity Checklist (On Pixel 7 Hardware)

Perform every check directly on the Google Pixel 7 after deploying sensor or coordinate changes:

| Check | Physical Action on Pixel 7 | Expected On-Screen Result |
| :--- | :--- | :--- |
| **1. Flat Face-Up** | Lay phone flat on a non-metallic wooden desk, screen up | `Ax ≈ 0`, `Ay ≈ -0.3..0`, `Az ≈ +9.81 m/s²` (`~1.00 g`); `Linear ≈ (0,0,0)`; `Pitch ≈ -1°..-2°` (camera visor) or `0°` after Tare; `Roll ≈ 0°` |
| **2. Upright Portrait** | Hold phone vertically, USB-C port down, screen facing you | `Ax ≈ 0`, `Ay ≈ +9.81 m/s²`, `Az ≈ 0`; Gyro `ω ≈ (0,0,0)` when still |
| **3. Landscape (`ROTATION_90`)** | Rotate 90° CCW (Power/Volume buttons on TOP edge) | `Ax ≈ +9.81 m/s²`, `Ay ≈ 0`, `Az ≈ 0`; Compass heading rotates cleanly with screen top |
| **4. Pitch & Roll Signs** | Tilt top edge UP 30°, then tilt right (button) edge DOWN 30° | Top UP -> raw pitch `-30°`, Artificial Horizon moves DOWN (more sky); Right edge DOWN -> roll `+30°`, Horizon tilts CCW |
| **5. Compass & Magnetometer** | Rotate flat 360° away from laptop/desk magnets | Smooth `0° -> 90° (E) -> 180° (S) -> 270° (W) -> 0°` with NO jump across `359° <-> 0°`; `|B|` between `25–65 µT`; bringing a magnet near triggers Calibration Alert |
| **6. Gyroscope Direction** | Lay flat and spin CCW (left), then CW (right) | CCW -> `ωz > 0`; CW -> `ωz < 0` |
| **7. Barometer** | Lift phone from floor to overhead (~2 m) | Pressure drops by ~`0.24 hPa`; Barometric Altitude rises by ~`+2.0 m`; Variometer spikes positive |
| **8. GNSS Speed & L1+L5** | Take outdoors with clear sky; stand still, then walk | Stationary speed clamps to `0.0`; walking reads ~`4–6 km/h` (`1.2–1.6 m/s`); Skyplot shows multi-constellation satellites + `L1+L5` lock; True North declination updates |
| **9. Lifecycle Unregistration** | Lock screen or press Home, then run `adb shell dumpsys sensorservice` | Confirm app package holds **ZERO** active sensor connections in background! |

## 5. Runtime Diagnostics Commands

- Verify active sensor listeners (confirm cleanup on background):
  `adb shell dumpsys sensorservice | Select-String -Pattern "com.pixel7.sensors|Active sensors"`
- Verify 60–90 fps Compose frame pacing (check `Janky frames < 5%`):
  `adb shell dumpsys gfxinfo com.pixel7.sensors`
