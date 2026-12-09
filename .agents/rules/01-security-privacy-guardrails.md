# Rule 01 — Data Security & Local-Only Privacy Guardrails

This app is a **personal, strictly local-only sensor cockpit** for a Google Pixel 7. Every line of code, manifest entry, Gradle dependency, and build artifact MUST comply with these binding rules (aligned with OWASP MASVS and Android Security Best Practices).

---

## 1. Dual-Flavor Network Policy (`airgapped` vs `robotics`)

- **`airgapped` Flavor & `app/src/main/` (100% Zero-Network Air-Gap):**
  - `app/src/main/AndroidManifest.xml`, `app/src/airgapped/`, and `merged_manifests/airgapped*` MUST NOT contain:
    - `android.permission.INTERNET`
    - `android.permission.ACCESS_NETWORK_STATE`
    - `android.permission.ACCESS_WIFI_STATE`
    - `android.permission.CHANGE_WIFI_STATE`
    - `android.permission.CHANGE_NETWORK_STATE`
    - `android.permission.FOREGROUND_SERVICE*`
    - `android.permission.BLUETOOTH*`, `android.permission.NFC`
- **`robotics` Flavor (`app/src/robotics/` ONLY — Local-LAN & USB-Loopback Only):**
  - Permitted ONLY in `app/src/robotics/AndroidManifest.xml`: `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`.
  - Raw `java.net.Socket` / `SSLSocket` is permitted ONLY inside `app/src/robotics/java/com/pixel7/sensors/data/ros/` and MUST enforce `LanAddressPolicy` (loopback `127.0.0.0/8`, RFC 1918 private LAN, link-local, IPv6 ULA, `*.local` mDNS, plus post-DNS IP byte validation) to hard-block all public internet IPs.
  - `RosPublisherService` MUST set `android:exported="false"` and run ONLY on explicit user start.
- **No Third-Party HTTP or Web Libraries (BOTH Flavors):** Do NOT add `OkHttp`, `Retrofit`, `Ktor` client, `Volley`, `Cronet`, `WebView`, `HttpURLConnection`, `ServerSocket`, or `DatagramSocket`.
- **No Cleartext Manifest Weakening (BOTH Flavors):** Always keep `android:usesCleartextTraffic="false"` on `<application>` as defense-in-depth.

---

## 2. Manifest Permission Allowlist & Denylist

### Permitted Permissions (Only declare what is actively implemented)
| Permission | Justification | Runtime Request Required? |
| :--- | :--- | :--- |
| `android.permission.ACCESS_FINE_LOCATION` | High-precision AOSP `LocationManager.GPS_PROVIDER` speed, altitude, bearing, `GnssStatus` skyplot, and `GeomagneticField` declination. | Yes (foreground only) |
| `android.permission.ACCESS_COARSE_LOCATION` | Mandatory companion declaration with `ACCESS_FINE_LOCATION` on Android 12+; enables graceful approximate mode if user declines precise location. | Yes (foreground only) |
| `android.permission.ACTIVITY_RECOGNITION` | Optional: only if displaying hardware `TYPE_STEP_COUNTER` / `TYPE_STEP_DETECTOR`. | Yes (opt-in) |

### Conditionally Gated Permissions (Require explicit user approval)
- `android.permission.HIGH_SAMPLING_RATE_SENSORS`: Only needed if sampling IMU/magnetometer **above 200 Hz** (`samplingPeriodUs < 5000`). **Default to `<= 100 Hz` (`10_000 µs`)** so this permission is NOT needed.
- `android.permission.FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_LOCATION`, and `POST_NOTIFICATIONS`: **User-approved** for the opt-in local-only **XLSX/CSV Sensor Data Logger** (`SensorLoggingService`, `android:exported="false"`) across both `airgapped` and `robotics` flavors so screen-off recording completes cleanly, plus local-LAN ROS publishing in `robotics`. Never starts silently; always shows a persistent notification with a `STOP REC` button.

### Permanently Forbidden Permissions
- `ACCESS_BACKGROUND_LOCATION`
- `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`
- `CAMERA`, `RECORD_AUDIO`, `READ_CONTACTS`, `READ_PHONE_STATE`, `READ_CALL_LOG`, `READ_SMS`
- `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`
- `QUERY_ALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS` (unless an approved foreground recording service is later added)

---

## 3. Zero Cloud Telemetry & Dependency Allowlist

- **No Google Play Services Location:** NEVER add `com.google.android.gms:play-services-location`. It introduces closed-source Play Services IPC and network-assisted location behavior unnecessary for a local Pixel 7 instrument app. Use pure AOSP `android.location.LocationManager` (`GPS_PROVIDER`) and `GnssStatus.Callback`.
- **No Analytics, Ads, or Crash Reporters:** NEVER include Firebase, Crashlytics, Google Analytics, Sentry, Bugsnag, Datadog, Mixpanel, Amplitude, Segment, or ad SDKs.
- **Approved Dependency Scope:** Restrict dependencies strictly to:
  - Kotlin stdlib & `kotlinx-coroutines-android`
  - Official `androidx.*` libraries (Compose BOM, Material 3, Lifecycle, Activity, Core KTX, Navigation, DataStore Preferences for local UI settings only)
  - Test-only libraries (`junit`, `kotlinx-coroutines-test`, Compose UI test)

---

## 4. Backup, Data Extraction & Storage Minimization

Android automatically backs up app files to Google Drive unless explicitly disabled.

1. **`AndroidManifest.xml` `<application>` attributes (MANDATORY):**
   ```xml
   <application
       android:allowBackup="false"
       android:dataExtractionRules="@xml/data_extraction_rules"
       android:fullBackupContent="@xml/backup_rules"
       android:usesCleartextTraffic="false"
       ...>
   ```
2. **`res/xml/data_extraction_rules.xml` (Android 12+ / Pixel 7):**
   ```xml
   <?xml version="1.0" encoding="utf-8"?>
   <data-extraction-rules>
       <cloud-backup>
           <exclude domain="root" />
           <exclude domain="file" />
           <exclude domain="database" />
           <exclude domain="sharedpref" />
           <exclude domain="external" />
       </cloud-backup>
       <device-transfer>
           <exclude domain="root" />
           <exclude domain="file" />
           <exclude domain="database" />
           <exclude domain="sharedpref" />
           <exclude domain="external" />
       </device-transfer>
   </data-extraction-rules>
   ```
3. **Ephemeral Telemetry & Opt-In Local Logging Rule:**
   - Keep live sensor waveforms, compass history, and GNSS readings in **bounded in-memory ring buffers** (e.g., last 5–30 seconds).
   - **Never** silently write GPS coordinates, timestamps, or motion logs to disk, databases, or `SharedPreferences`.
   - Only non-sensitive UI/logger preferences (e.g., preferred speed unit `km/h` vs `mph`, True vs Magnetic North toggle, local QNH reference pressure, logger format `.xlsx`/`.csv`, sampling rate & sensor group toggles) may be saved locally in Jetpack DataStore Preferences.
   - **Opt-In User-Initiated XLSX/CSV Recording & Offline Analysis:** When the user explicitly taps `REC` / `Start Logging`, write the 47-column synchronized workbook/CSV strictly locally to `Downloads/Pixel7Cockpit/` via `MediaStore.Downloads` (`IS_PENDING`, zero storage permissions on API 33+), with optional **Share** (`ACTION_SEND`), **Save As** (`ActivityResultContracts.CreateDocument`), and 100% offline inspection in the **Analyze** tab (also supporting `ActivityResultContracts.OpenDocument` for user-picked `.xlsx`/`.csv` files).

---

## 5. Logging, IPC, and Release Hardening

- **No Sensitive Data in Logcat:** NEVER log raw latitude, longitude, altitude, bearing, or `Location` objects in release builds. Even in debug builds (`BuildConfig.DEBUG`), redact coordinates or log only aggregate counts (e.g., satellite count, fix boolean).
- **No Sensitive Data in Git:** `.gitignore` blocks `*.csv`, `*.gpx`, `*.kml`, `*.nmea`, `sensor_dumps/`, and `gnss_logs/`. Never commit captured personal GPS coordinates or device serial numbers.
- **Component Export Isolation:** Only the single `MAIN`/`LAUNCHER` activity may have `android:exported="true"`. Any other activity, service, receiver, or provider MUST declare `android:exported="false"`.
- **Release Build Hygiene:** Enable `isMinifyEnabled = true`, `isShrinkResources = true`, and strip debug logs via ProGuard/R8 rules (`-assumenosideeffects class android.util.Log { ... }`). Keep `android:debuggable="false"` on release builds.
- **Merged Manifest Verification:** After every dependency addition or build, verify the merged manifest (`app/build/intermediates/merged_manifests/.../AndroidManifest.xml`) contains **zero** unapproved permissions injected transitively by libraries.
