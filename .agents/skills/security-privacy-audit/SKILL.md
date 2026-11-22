---
name: security-privacy-audit
description: >-
  Use this skill to verify that the Android Sensor Cockpit app remains 100%
  local-only, air-gapped from network access, free of cloud/telemetry SDKs,
  protected against Android cloud backup/device-transfer leakage, and compliant
  with Pixel 7 coordinate-API and layer-boundary guardrails.
---

# Security & Local-Only Privacy Audit

Runbook and automated scanner to guarantee zero data exfiltration and full compliance with [Rule 01](../../rules/01-security-privacy-guardrails.md).

## When to Run

- Before every commit or release build.
- Immediately after adding or updating any Gradle dependency, manifest permission, sensor adapter, or location module.
- Before installing a new APK onto the Google Pixel 7.

## Automated Repository Audit

Execute the zero-dependency Python static auditor from the repository root:

```powershell
python .agents/skills/security-privacy-audit/scripts/audit_repo.py
```

### What `audit_repo.py` Verifies
1. **Manifest Permissions (Source + Merged Manifests):**
   - Zero network/connectivity permissions (`INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `BLUETOOTH*`, `NFC`).
   - Zero background location (`ACCESS_BACKGROUND_LOCATION`) or unrelated dangerous permissions (`CAMERA`, `RECORD_AUDIO`, `READ_CONTACTS`, `READ_PHONE_STATE`, external storage).
   - Warns on gated permissions (`HIGH_SAMPLING_RATE_SENSORS`, `FOREGROUND_SERVICE*`) unless explicitly justified.
2. **Backup & Cleartext Hardening:**
   - `android:allowBackup="false"` and `android:usesCleartextTraffic="false"` present in `AndroidManifest.xml`.
   - `android:dataExtractionRules` configured and corresponding XML excludes `root`, `file`, `database`, `sharedpref`, `external` in both `<cloud-backup>` and `<device-transfer>` with zero `<include>` entries.
   - Only the `MAIN`/`LAUNCHER` activity has `android:exported="true"`.
3. **Supply-Chain & Dependency Hygiene:**
   - Scans `*.gradle`, `*.gradle.kts`, and `libs.versions.toml` for banned networking, Play Services location, analytics, crash reporting, or ad libraries.
4. **Source Code Security & API Invariants:**
   - Zero `HttpURLConnection`, `Socket`, `OkHttp`, `Retrofit`, `WebView`, or `FusedLocationProviderClient` usage.
   - Zero deprecated `Sensor.TYPE_ORIENTATION`, `defaultDisplay`, or `SENSOR_DELAY_FASTEST`.
   - Zero `import android.*` leaks inside pure-JVM `domain/math/` packages.
   - Flags unguarded `Log.*` / `println` calls printing raw GPS `latitude` / `longitude` coordinates.

## Post-Build APK Verification (Final Defense-in-Depth)

After building an APK (`./gradlew assembleDebug` or `assembleRelease`), inspect the **compiled APK's actual permission table** with `aapt2` (located in `%LOCALAPPDATA%\Android\Sdk\build-tools\35.0.0\aapt2.exe`):

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\aapt2.exe" dump permissions app\build\outputs\apk\debug\app-debug.apk
```

Confirm the output lists **ONLY** permitted permissions (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, and optionally `ACTIVITY_RECOGNITION`) — and **ZERO** `INTERNET` or `ACCESS_NETWORK_STATE` entries injected transitively by any library!

## Pass Criteria

- `audit_repo.py` exits with code **`0`** (0 critical errors).
- `aapt2 dump permissions` (when APK exists) matches the permission allowlist in [Rule 01](../../rules/01-security-privacy-guardrails.md).
