#!/usr/bin/env python3
"""
Static Security, Privacy, and Guardrail Auditor for Pixel 7 Sensor Cockpit (Dual-Flavor).
Zero external dependencies (Python 3.9+ stdlib only).

Enforces:
  - Strict 100% zero-network air-gap on app/src/main, app/src/airgapped, and merged airgapped manifests.
  - Strict LAN-only & opt-in Foreground Service scope on app/src/robotics and merged robotics manifests.
  - Pure-Kotlin domain/math/ and domain/ros/ boundaries (zero android.* imports).
  - Mandatory LanAddressPolicy enforcement in robotics WebSocket transport.

Exit codes:
  0 = Pass (zero errors; warnings may be printed)
  1 = Fail (one or more hard security/guardrail violations detected)
"""

from __future__ import annotations

import argparse
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

FORBIDDEN_PERMISSIONS = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_ADMIN",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_ADVERTISE",
    "android.permission.NFC",
    "android.permission.CAMERA",
    "android.permission.RECORD_AUDIO",
    "android.permission.READ_CONTACTS",
    "android.permission.WRITE_CONTACTS",
    "android.permission.READ_PHONE_STATE",
    "android.permission.READ_CALL_LOG",
    "android.permission.READ_SMS",
    "android.permission.SEND_SMS",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
}

# Permitted ONLY in robotics flavor manifests (never in main or airgapped!)
ROBOTICS_ALLOWED_PERMISSIONS = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.POST_NOTIFICATIONS",
}

# User-approved opt-in local-only CSV Recording Foreground Service permissions (zero network)
APPROVED_LOCAL_LOGGING_FGS_PERMISSIONS = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
}

GATED_PERMISSIONS = {
    "android.permission.HIGH_SAMPLING_RATE_SENSORS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
}

FORBIDDEN_GRADLE_PATTERNS: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"play-services-location", re.I), "Google Play Services Location is banned; use AOSP LocationManager"),
    (re.compile(r"play-services-(maps|analytics|ads|measurement)", re.I), "Google Play Services cloud/ads SDK is banned"),
    (re.compile(r"com\.google\.firebase|firebase-(analytics|crashlytics|perf|messaging)", re.I), "Firebase SDK is banned"),
    (re.compile(r"com\.squareup\.okhttp|okhttp3", re.I), "OkHttp networking library is banned"),
    (re.compile(r"com\.squareup\.retrofit|retrofit2", re.I), "Retrofit networking library is banned"),
    (re.compile(r"io\.ktor[:.]ktor-client", re.I), "Ktor HTTP client is banned"),
    (re.compile(r"com\.android\.volley", re.I), "Volley HTTP library is banned"),
    (re.compile(r"io\.sentry|com\.mixpanel|com\.amplitude|com\.bugsnag|com\.appsflyer|com\.datadoghq", re.I), "Third-party telemetry/analytics SDK is banned"),
]

ALWAYS_FORBIDDEN_CODE_PATTERNS: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"\bFusedLocationProviderClient\b|\bLocationServices\.getFusedLocationProviderClient\b"), "Use AOSP LocationManager instead of FusedLocationProviderClient"),
    (re.compile(r"\bHttpURLConnection\b|\bHttpsURLConnection\b|\bjava\.net\.ServerSocket\b|\bjava\.net\.DatagramSocket\b"), "HTTP clients and raw server/UDP sockets are forbidden"),
    (re.compile(r"\bimport\s+(okhttp3|retrofit2|io\.ktor\.client|com\.android\.volley|com\.google\.firebase)\b"), "Network/cloud SDK imports are forbidden"),
    (re.compile(r"\bandroid\.webkit\.WebView\b"), "WebView is forbidden"),
    (re.compile(r"\bSensor\.TYPE_ORIENTATION\b"), "Deprecated Sensor.TYPE_ORIENTATION is forbidden; use TYPE_ROTATION_VECTOR or getRotationMatrix"),
    (re.compile(r"\bdefaultDisplay\b|\bgetDefaultDisplay\s*\("), "Deprecated Display API is forbidden; use context.display?.rotation"),
    (re.compile(r"\bSensorManager\.SENSOR_DELAY_FASTEST\b"), "SENSOR_DELAY_FASTEST violates Android 12+ 200 Hz rate cap; use explicit microsecond samplingPeriodUs >= 5000"),
]

SOCKET_CODE_PATTERN = re.compile(r"\bjava\.net\.Socket\b")

SENSITIVE_LOG_PATTERN = re.compile(
    r"\b(?:Log\.[dview]|println)\s*\([^)]*(?:\blatitude\b|\blongitude\b|\blat\s*=|\blon\s*=|\blng\s*=)",
    re.I,
)

EXCLUDED_DIRS = {".git", ".gradle", ".idea", ".agents", "__pycache__"}
REQUIRED_EXTRACTION_DOMAINS = {"root", "file", "database", "sharedpref", "external"}


@dataclass
class Finding:
    severity: str  # "ERROR" | "WARN"
    file: str
    rule: str
    message: str


def strip_c_style_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"//[^\n]*", "", text)
    return text


def is_robotics_manifest(rel_posix: str) -> bool:
    norm = f"/{rel_posix}"
    return (
        "/src/robotics/" in norm
        or "/merged_manifests/robotics" in norm
        or "/merged_manifest/robotics" in norm
    )


def iter_project_files(root: Path) -> Iterable[Path]:
    for path in root.rglob("*"):
        if not path.is_file():
            continue
        rel_parts = set(path.relative_to(root).parts)
        if rel_parts & EXCLUDED_DIRS:
            continue
        # Skip build outputs EXCEPT merged manifests (which we explicitly audit!)
        if "build" in rel_parts and not (
            path.name == "AndroidManifest.xml"
            and ("merged_manifests" in rel_parts or "merged_manifest" in rel_parts)
        ):
            continue
        yield path


def audit_manifest(path: Path, root: Path, findings: list[Finding]) -> None:
    rel = str(path.relative_to(root))
    rel_posix = path.relative_to(root).as_posix()
    is_merged = "merged_manifests" in path.parts or "merged_manifest" in path.parts
    is_robotics = is_robotics_manifest(rel_posix)
    is_flavor_overlay = ("/src/robotics/" in f"/{rel_posix}") or ("/src/airgapped/" in f"/{rel_posix}")

    try:
        tree = ET.parse(path)
        manifest = tree.getroot()
    except ET.ParseError as exc:
        findings.append(Finding("ERROR", rel, "MANIFEST_PARSE", f"Invalid XML: {exc}"))
        return

    for perm in manifest.findall("uses-permission") + manifest.findall("uses-permission-sdk-23"):
        name = perm.attrib.get(f"{ANDROID_NS}name", "")
        if name in FORBIDDEN_PERMISSIONS:
            if is_robotics and name in ROBOTICS_ALLOWED_PERMISSIONS:
                continue
            findings.append(Finding("ERROR", rel, "FORBIDDEN_PERMISSION", f"Forbidden permission declared: {name}"))
        elif name in GATED_PERMISSIONS:
            if is_robotics and name in ROBOTICS_ALLOWED_PERMISSIONS:
                continue
            if name in APPROVED_LOCAL_LOGGING_FGS_PERMISSIONS:
                continue
            findings.append(Finding("WARN", rel, "GATED_PERMISSION", f"Gated permission requires explicit approval: {name}"))

    app = manifest.find("application")
    if app is not None:
        allow_backup = app.attrib.get(f"{ANDROID_NS}allowBackup")
        cleartext = app.attrib.get(f"{ANDROID_NS}usesCleartextTraffic")

        if is_flavor_overlay:
            # Overlay manifests inherit hardened attributes from main; forbid weakening them.
            if allow_backup == "true":
                findings.append(Finding("ERROR", rel, "BACKUP_ENABLED", 'Flavor manifest must not set android:allowBackup="true"'))
            if cleartext == "true":
                findings.append(Finding("ERROR", rel, "CLEARTEXT_ENABLED", 'Flavor manifest must not set android:usesCleartextTraffic="true"'))
        else:
            # Main and merged manifests MUST explicitly carry all backup/cleartext/extraction hardening.
            if allow_backup != "false":
                findings.append(Finding("ERROR", rel, "BACKUP_ENABLED", f'android:allowBackup must be "false" (found: {allow_backup!r})'))
            if cleartext != "false":
                findings.append(Finding("ERROR", rel, "CLEARTEXT_UNSET", f'android:usesCleartextTraffic must be "false" (found: {cleartext!r})'))
            if f"{ANDROID_NS}dataExtractionRules" not in app.attrib:
                findings.append(Finding("ERROR", rel, "MISSING_EXTRACTION_RULES", "android:dataExtractionRules must be configured on <application>"))

        for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
            for comp in app.findall(tag):
                exported = comp.attrib.get(f"{ANDROID_NS}exported")
                comp_name = comp.attrib.get(f"{ANDROID_NS}name", tag)
                if is_merged and not comp_name.startswith((".", "com.pixel7.sensors")):
                    # Merged manifests include AndroidX tooling/profileinstaller receivers in debug builds
                    continue
                has_launcher = False
                for intent_filter in comp.findall("intent-filter"):
                    actions = {a.attrib.get(f"{ANDROID_NS}name") for a in intent_filter.findall("action")}
                    cats = {c.attrib.get(f"{ANDROID_NS}name") for c in intent_filter.findall("category")}
                    if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in cats:
                        has_launcher = True
                if exported == "true" and not has_launcher:
                    findings.append(Finding("ERROR", rel, "EXPORTED_COMPONENT", f'Non-launcher component {comp_name} has android:exported="true"'))


def audit_data_extraction_rules(path: Path, root: Path, findings: list[Finding]) -> None:
    rel = str(path.relative_to(root))
    try:
        tree = ET.parse(path)
        xml_root = tree.getroot()
    except ET.ParseError as exc:
        findings.append(Finding("ERROR", rel, "XML_PARSE", f"Invalid XML: {exc}"))
        return

    for section_name in ("cloud-backup", "device-transfer"):
        section = xml_root.find(section_name)
        if section is None:
            findings.append(Finding("ERROR", rel, "EXTRACTION_RULES", f"Missing <{section_name}> section"))
            continue
        if section.findall("include"):
            findings.append(Finding("ERROR", rel, "EXTRACTION_INCLUDE", f"<{section_name}> must not contain <include> rules"))
        excluded = {el.attrib.get("domain", "") for el in section.findall("exclude")}
        missing = REQUIRED_EXTRACTION_DOMAINS - excluded
        if missing:
            findings.append(Finding("ERROR", rel, "EXTRACTION_MISSING_DOMAIN", f"<{section_name}> missing excluded domains: {sorted(missing)}"))


def audit_gradle_file(path: Path, root: Path, findings: list[Finding]) -> None:
    rel = str(path.relative_to(root))
    content = strip_c_style_comments(path.read_text(encoding="utf-8", errors="replace"))
    for pattern, msg in FORBIDDEN_GRADLE_PATTERNS:
        if pattern.search(content):
            findings.append(Finding("ERROR", rel, "FORBIDDEN_DEPENDENCY", msg))


def audit_source_file(path: Path, root: Path, findings: list[Finding]) -> None:
    rel = str(path.relative_to(root))
    rel_posix = path.relative_to(root).as_posix()
    norm = f"/{rel_posix}"
    raw = path.read_text(encoding="utf-8", errors="replace")
    cleaned = strip_c_style_comments(raw)

    is_test = "/src/test/" in norm or "/src/androidTest/" in norm
    is_robotics_ros_data = "/src/robotics/" in norm and "/data/ros/" in norm

    for pattern, msg in ALWAYS_FORBIDDEN_CODE_PATTERNS:
        if pattern.search(cleaned):
            findings.append(Finding("ERROR", rel, "FORBIDDEN_API", msg))

    if SOCKET_CODE_PATTERN.search(cleaned) and not is_robotics_ros_data:
        findings.append(
            Finding(
                "ERROR",
                rel,
                "FORBIDDEN_SOCKET_SCOPE",
                "java.net.Socket is forbidden outside app/src/robotics/.../data/ros/",
            )
        )

    if is_robotics_ros_data and SOCKET_CODE_PATTERN.search(cleaned):
        if "LanAddressPolicy" not in cleaned:
            findings.append(
                Finding(
                    "ERROR",
                    rel,
                    "MISSING_LAN_POLICY",
                    "Robotics socket client must enforce LanAddressPolicy before connecting",
                )
            )

    if (
        "/domain/math/" in norm
        or "/domain/ros/" in norm
        or "/domain/logging/" in norm
        or "/domain/analysis/" in norm
    ) and re.search(r"^\s*import\s+android\.", cleaned, re.M):
        findings.append(
            Finding(
                "ERROR",
                rel,
                "DOMAIN_BOUNDARY",
                "domain/math/, domain/ros/, domain/logging/, and domain/analysis/ must be pure Kotlin with zero android.* imports",
            )
        )

    if not is_test and SENSITIVE_LOG_PATTERN.search(cleaned):
        findings.append(Finding("WARN", rel, "SENSITIVE_LOG", "Possible raw GPS coordinate logging detected; ensure BuildConfig.DEBUG gating and redaction"))


def run_audit(root: Path) -> tuple[list[Finding], int]:
    findings: list[Finding] = []
    scanned = 0

    for path in iter_project_files(root):
        name = path.name
        if name == "AndroidManifest.xml":
            scanned += 1
            audit_manifest(path, root, findings)
        elif name == "data_extraction_rules.xml":
            scanned += 1
            audit_data_extraction_rules(path, root, findings)
        elif name.endswith((".gradle", ".gradle.kts")) or name == "libs.versions.toml":
            scanned += 1
            audit_gradle_file(path, root, findings)
        elif name.endswith((".kt", ".java")):
            scanned += 1
            audit_source_file(path, root, findings)

    return findings, scanned


def main() -> int:
    parser = argparse.ArgumentParser(description="Audit Pixel 7 Sensor Cockpit (airgapped & robotics flavors) for security compliance.")
    parser.add_argument("--root", type=Path, default=Path.cwd(), help="Repository root directory")
    args = parser.parse_args()

    root = args.root.resolve()
    findings, scanned = run_audit(root)
    errors = [f for f in findings if f.severity == "ERROR"]
    warnings = [f for f in findings if f.severity == "WARN"]

    print(f"[Security Audit] Root: {root}")
    print(f"[Security Audit] Files scanned: {scanned}")

    for finding in findings:
        print(f"  [{finding.severity}] {finding.rule} :: {finding.file} -> {finding.message}")

    if errors:
        print(f"[Security Audit] FAILED with {len(errors)} error(s), {len(warnings)} warning(s).")
        return 1

    if scanned == 0:
        print("[Security Audit] PASSED (no Android app source files scaffolded yet).")
    else:
        print(f"[Security Audit] PASSED with 0 errors, {len(warnings)} warning(s).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
