---
name: gnss-speed-navigation
description: >-
  Use this skill when implementing local-only GPS/GNSS speed, course-over-ground
  bearing, altitude, dual-band L1/L5 satellite skyplot diagnostics, magnetic
  declination via GeomagneticField, or runtime location permissions on Google
  Pixel 7 without Google Play Services.
---

# GNSS Speed & Local Navigation (Google Pixel 7)

Runbook for harnessing the Pixel 7's **Broadcom BCM47765 Dual-Frequency (L1 + L5) GNSS** receiver using **pure on-device AOSP APIs** with zero cloud or Google Play Services dependencies.

## Privacy & Architecture Mandate

- **USE:** `android.location.LocationManager` (`LocationManager.GPS_PROVIDER`), `android.location.GnssStatus.Callback`, `android.hardware.GeomagneticField`.
- **DO NOT USE:** `com.google.android.gms:play-services-location` (`FusedLocationProviderClient`), `NETWORK_PROVIDER`, or `ACCESS_BACKGROUND_LOCATION`.
- **Never** log raw latitude/longitude/altitude to Logcat in release builds or auto-save GPS trails to disk.

## Step-by-Step Implementation

### 1. Runtime Permission Flow (Foreground Only)
- Declare ONLY `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION` in `AndroidManifest.xml`.
- Request both permissions together via `ActivityResultContracts.RequestMultiplePermissions()` when the user opens the GNSS / Cockpit screen or taps "Enable GNSS".
- Handle all 3 outcomes cleanly:
  1. **Precise (`FINE`) granted:** Full `GPS_PROVIDER` 1 Hz speed, bearing, altitude, `GnssStatus` L1/L5 skyplot, and `GeomagneticField` True North declination.
  2. **Approximate (`COARSE`) only:** Show clear banner explaining that GPS speedometer and satellite skyplot require Precise Location; continue displaying all IMU/magnetometer/barometer instruments normally.
  3. **Denied:** All non-GNSS sensors (compass in Magnetic North mode, accelerometer, gyroscope, barometer, light, proximity) remain 100% functional without nagging loops.

### 2. Location Stream (`data/location/LocalGnssSource.kt`)
- Check `locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)` and emit provider status to UI.
- Use `callbackFlow` with `LocationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, sensorLooper)` (or `LocationRequest.Builder(1000L).setMinUpdateDistanceMeters(0f).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).build()` on API 33+!).
  - *Note:* Pixel 7 runs Android 13+ (API 33+), so `LocationRequest.Builder` + `Executor` (`locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, request, executor, listener)`) is non-deprecated and clean.
- Always call `locationManager.removeUpdates(listener)` inside `awaitClose { ... }`.

### 3. Speed, Accuracy & Stationary Drift Filtering (`domain/math/GnssMath.kt`)
Extract every available accuracy field from `Location`:
- **Raw Speed:** `if (location.hasSpeed()) location.speed else 0f` (`m/s`).
- **Speed Accuracy:** `if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null`.
- **Stationary Drift Gate:** GPS cold-start and urban multipath can produce phantom `0.2–0.8 m/s` drift when stationary. Clamp displayed speed to `0.0 m/s` when:
  - `!location.hasSpeed()`, OR
  - `speedMps < 0.35f`, OR
  - `speedAccuracyMps != null && speedMps < speedAccuracyMps * 0.8f && speedMps < 1.0f`.
  Keep raw speed + `±accuracy` visible in a subtle sub-caption so technical users can inspect real Doppler noise.
- **Unit Conversions (pure Kotlin, unit-tested):**
  - `km/h = mps * 3.6`
  - `mph = mps * 2.23693629`
  - `knots = mps * 1.94384449`
- **Bearing (Course Over Ground):** Only display `location.bearing` (True North, `[0°, 360°)`) when `location.hasBearing()` AND filtered speed `>= 1.0 m/s`; otherwise display `---`.
- **Altitude:** Label `location.altitude` explicitly as **WGS84 Ellipsoid (`m`)** alongside `±verticalAccuracyMeters` (`hasVerticalAccuracy()`).

### 4. Dual-Band L1/L5 Satellite Diagnostics (`GnssStatus.Callback`)
Register `locationManager.registerGnssStatusCallback(executor, callback)` (and unregister in `awaitClose`) to inspect Pixel 7's Broadcom BCM47765 receiver:
- For each satellite index `0 until status.satelliteCount`:
  - `constellationType`: map `CONSTELLATION_GPS` (US), `GLONASS` (RU), `GALILEO` (EU), `BEIDOU` (CN), `QZSS` (JP), `IRNSS` (NavIC / IN), `SBAS`.
  - `svid`, `azimuthDegrees` (`0–360°`), `elevationDegrees` (`0–90°`), `cn0DbHz` (signal strength), `usedInFix(i)`.
  - **Dual-Frequency Band Detection:** Check `status.hasCarrierFrequencyHz(i)` -> classify `L1/E1/B1` (`~1559–1610 MHz`) vs **`L5/E5a/B2a`** (`~1164–1215 MHz`)! Display an active **`L1+L5 DUAL-BAND`** badge whenever any tracked/used satellite locks onto the L5 band.

### 5. Local True-North Magnetic Declination (`GeomagneticField`)
- Whenever a valid GNSS fix arrives (and either first fix or moved > 5 km since last calculation), compute:
  ```kotlin
  val field = GeomagneticField(
      location.latitude.toFloat(),
      location.longitude.toFloat(),
      location.altitude.toFloat(),
      System.currentTimeMillis()
  )
  val declinationDeg = field.declination // Positive = East of True North
  ```
- Feed `declinationDeg` to the Compass domain use case so True North heading updates completely offline using Android's bundled World Magnetic Model (WMM).

## Verification Steps

1. Unit test speed conversions (`m/s -> km/h, mph, knots`), stationary drift clamping, L1 vs L5 carrier frequency classification (`1575.42 MHz` -> L1, `1176.45 MHz` -> L5), and declination math in `GnssMathTest.kt`.
2. Run `python .agents/skills/security-privacy-audit/scripts/audit_repo.py` to confirm zero Play Services or network dependencies were introduced.
3. On physical Pixel 7 outdoors with clear sky view, confirm satellite count, multi-constellation labels, active L5 locks, non-zero walking/driving speed, and stationary zero-clamp.
