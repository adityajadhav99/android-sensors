# SKILLS.md — Agentic Skills Catalog

This index documents every project-specific skill under [`.agents/skills/`](.agents/skills/) and how it pairs with built-in Antigravity skills for developing the **Google Pixel 7 Sensor Cockpit** app.

Antigravity automatically discovers skills inside `.agents/skills/<skill-name>/SKILL.md` via progressive disclosure. Agents MUST read the corresponding `SKILL.md` (and its linked `references/`) before performing work in that domain.

---

## Project Skills

| Skill Name | Path | Activate When | Primary Outputs / Verification |
| :--- | :--- | :--- | :--- |
| **`pixel7-sensor-engineering`** | [`.agents/skills/pixel7-sensor-engineering/SKILL.md`](.agents/skills/pixel7-sensor-engineering/SKILL.md) | Implementing IMU (accelerometer, linear acceleration, gravity, gyroscope), magnetometer, rotation vector, barometer, ambient light, proximity, step counters, coordinate-frame remapping, or orientation math for Pixel 7. | Verified coordinate transforms, `domain/math/` Kotlin implementations, and JUnit posture test vectors. |
| **`gnss-speed-navigation`** | [`.agents/skills/gnss-speed-navigation/SKILL.md`](.agents/skills/gnss-speed-navigation/SKILL.md) | Implementing local-only GPS/GNSS speed, course/bearing, altitude, dual-band L1/L5 satellite skyplot (`GnssStatus`), `GeomagneticField` magnetic declination, or runtime location permissions without Google Play Services. | Pure AOSP `LocationManager` flow, `GnssStatus` constellation & L1/L5 diagnostics, low-speed drift filtering. |
| **`sensor-visualization-ui`** | [`.agents/skills/sensor-visualization-ui/SKILL.md`](.agents/skills/sensor-visualization-ui/SKILL.md) | Designing or coding Jetpack Compose Canvas instruments: magnetic/true compass rose, artificial horizon/inclinometer, speedometer, GNSS skyplot, 3-axis IMU oscilloscope waveforms, G-force ball, barometric altimeter/variometer. | 60–90 fps zero-allocation OLED Compose instruments with `@Preview` snapshots and unit toggles. |
| **`security-privacy-audit`** | [`.agents/skills/security-privacy-audit/SKILL.md`](.agents/skills/security-privacy-audit/SKILL.md) | Auditing manifests, Gradle dependencies, backup/extraction XML, source code, or merged APKs to guarantee zero network capability, zero telemetry, and strict local-only data security. | Passing run of [`audit_repo.py`](.agents/skills/security-privacy-audit/scripts/audit_repo.py) + merged manifest inspection. |
| **`pixel7-build-deploy-verify`** | [`.agents/skills/pixel7-build-deploy-verify/SKILL.md`](.agents/skills/pixel7-build-deploy-verify/SKILL.md) | Bootstrapping the Android project, configuring JDK/SDK/Gradle, running JVM unit tests & Android Lint, deploying to a physical Google Pixel 7 via USB/wireless debugging, or verifying real sensor readings on hardware. | Passing Gradle tests, verified APK permissions, and physical 6-posture Pixel 7 calibration sign-off. |

---

## Companion Built-in Antigravity Skills

When working in this repository, pair project skills with these installed Antigravity skills as needed:

- **`android-cli`**: Creating Android projects, managing SDK packages, querying the official Android Knowledge Base (`android docs search`), and installing/running APKs.
- **`compose-preview`**: Rendering Jetpack Compose `@Preview` screens in the sidecar pane to visually verify gauges, compass roses, and typography before deploying to the Pixel 7.
- **`android-device-hub`**: Mirroring and inspecting a connected Google Pixel 7 (or AVD) in the Device Hub pane during interactive testing.

---

## Recommended Skill Execution Chain

```mermaid
flowchart LR
    A["1. pixel7-sensor-engineering\n(Coordinate frames & sensor math)"] --> B["2. gnss-speed-navigation\n(AOSP GNSS speed, L1/L5, declination)"]
    B --> C["3. sensor-visualization-ui\n(Compose Canvas 90Hz instruments)"]
    C --> D["4. security-privacy-audit\n(Zero-network & local-only gate)"]
    D --> E["5. pixel7-build-deploy-verify\n(Tests, APK check, Pixel 7 postures)"]
```

## Automated Guardrail Hook

In addition to on-demand skills, [`.agents/hooks.json`](.agents/hooks.json) executes [`.agents/hooks/guardrail-check.py`](.agents/hooks/guardrail-check.py) on every `PreToolUse` write, edit, or shell command to hard-block forbidden permissions (`INTERNET`, `ACCESS_BACKGROUND_LOCATION`), cloud/analytics SDKs, insecure backup flags, and deprecated orientation APIs before they ever enter the codebase.
