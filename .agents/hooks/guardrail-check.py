#!/usr/bin/env python3
"""
Antigravity PreToolUse Guardrail Hook for Pixel 7 Sensor Cockpit (Dual-Flavor).

Reads hook event JSON from stdin and prints a PreToolUse decision JSON to stdout:
  {"decision": "allow"}
  {"decision": "deny", "reason": "..."}
  {"decision": "ask", "reason": "..."}

Enforces:
  1. Zero network / telemetry permissions in main & airgapped AndroidManifest.xml
  2. Strict LAN-only & FGS allowlist for robotics flavor AndroidManifest.xml
  3. Zero cloud / analytics / Play Services Location / HTTP dependencies in Gradle
  4. Zero banned network APIs (java.net.Socket allowed ONLY in src/robotics/.../data/ros/)
  5. Pure Kotlin domain/math/ and domain/ros/ boundaries (zero android.* imports)
  6. User confirmation gate for gated permissions or edits to guardrail hooks themselves
  7. Blocking destructive adb/fastboot or external data-exfiltration shell commands
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

FORBIDDEN_MANIFEST_PERMS = [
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
]

# Allowed ONLY in app/src/robotics/AndroidManifest.xml (local LAN ROS 2 + opt-in FGS)
ROBOTICS_FLAVOR_ALLOWED_PERMS = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.POST_NOTIFICATIONS",
}

GATED_MANIFEST_PERMS = [
    "android.permission.HIGH_SAMPLING_RATE_SENSORS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
]

FORBIDDEN_GRADLE_REGEXES = [
    (re.compile(r"play-services-location", re.I), "Google Play Services Location is forbidden; use AOSP LocationManager."),
    (re.compile(r"play-services-(maps|analytics|ads|measurement)", re.I), "Google Play Services cloud/ads SDK is forbidden."),
    (re.compile(r"com\.google\.firebase|firebase-(analytics|crashlytics|perf|messaging)", re.I), "Firebase SDK is forbidden in a local-only app."),
    (re.compile(r"com\.squareup\.okhttp|okhttp3", re.I), "OkHttp networking library is forbidden."),
    (re.compile(r"com\.squareup\.retrofit|retrofit2", re.I), "Retrofit networking library is forbidden."),
    (re.compile(r"io\.ktor[:.]ktor-client", re.I), "Ktor HTTP client is forbidden."),
    (re.compile(r"com\.android\.volley", re.I), "Volley HTTP client is forbidden."),
    (re.compile(r"io\.sentry|com\.mixpanel|com\.amplitude|com\.bugsnag|com\.appsflyer|com\.datadoghq", re.I), "Analytics/telemetry SDK is forbidden."),
]

ALWAYS_FORBIDDEN_SOURCE_REGEXES = [
    (re.compile(r"\bFusedLocationProviderClient\b|\bLocationServices\.getFusedLocationProviderClient\b"), "Use pure AOSP LocationManager instead of FusedLocationProviderClient."),
    (re.compile(r"\bHttpURLConnection\b|\bHttpsURLConnection\b|\bjava\.net\.ServerSocket\b|\bjava\.net\.DatagramSocket\b"), "HTTP clients and raw server/UDP sockets are forbidden."),
    (re.compile(r"\bandroid\.webkit\.WebView\b"), "WebView is forbidden in this app."),
    (re.compile(r"\bSensor\.TYPE_ORIENTATION\b"), "Deprecated Sensor.TYPE_ORIENTATION is forbidden; use TYPE_ROTATION_VECTOR or SensorManager.getRotationMatrix."),
    (re.compile(r"\bdefaultDisplay\b|\bgetDefaultDisplay\s*\("), "Deprecated Display API is forbidden; use context.display?.rotation."),
    (re.compile(r"\bSensorManager\.SENSOR_DELAY_FASTEST\b"), "SENSOR_DELAY_FASTEST exceeds Android 12+ 200 Hz cap; pass explicit samplingPeriodUs >= 5000."),
]

SOCKET_SOURCE_REGEX = re.compile(r"\bjava\.net\.Socket\b")

DANGEROUS_COMMAND_REGEXES = [
    (re.compile(r"\b(curl|wget)\b[^\n]*(-X\s*POST|-d\b|--data|--upload-file|-F\b|-T\b)", re.I), "Blocked potential outbound data upload via curl/wget."),
    (re.compile(r"\bInvoke-(WebRequest|RestMethod)\b[^\n]*-Method\s+(Post|Put|Patch)\b", re.I), "Blocked potential outbound data upload via PowerShell."),
    (re.compile(r"\badb\s+reboot\s+(bootloader|recovery)\b|\bfastboot\s+(flash|oem|flashing)\b", re.I), "Blocked dangerous bootloader/fastboot device command."),
    (re.compile(r"\badb\s+shell\s+rm\s+-rf\s+/\s*$|\badb\s+shell\s+rm\s+-rf\s+/sdcard\b", re.I), "Blocked destructive adb shell deletion command."),
]


def strip_xml_comments(text: str) -> str:
    return re.sub(r"<!--.*?-->", "", text, flags=re.S)


def strip_code_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"//[^\n]*", "", text)
    return text


def respond(decision: str, reason: str | None = None) -> None:
    payload: dict[str, str] = {"decision": decision}
    if reason:
        payload["reason"] = reason
    sys.stdout.write(json.dumps(payload))
    sys.stdout.flush()


def check_file_mutation(args: dict) -> tuple[str, str | None]:
    raw_path = args.get("Path") or args.get("path") or ""
    content = args.get("Content") or args.get("Replacement") or args.get("content") or args.get("replacement") or ""
    if not raw_path:
        return "allow", None

    norm_path = raw_path.replace("\\", "/")
    path_obj = Path(norm_path)
    filename = path_obj.name
    is_robotics_flavor = "/src/robotics/" in norm_path
    is_robotics_ros_data = is_robotics_flavor and "/data/ros/" in norm_path

    # Protect the guardrail mechanism itself from silent tampering.
    if norm_path.endswith((".agents/hooks.json", ".agents/hooks/guardrail-check.py")):
        return "ask", "Modifying workspace security guardrails requires explicit user approval."

    # Never false-positive on documentation or agent instructions/skills.
    if "/.agents/" in norm_path or filename.lower().endswith(".md"):
        return "allow", None

    # 1. AndroidManifest.xml enforcement
    if filename == "AndroidManifest.xml":
        clean_xml = strip_xml_comments(content)
        for perm in FORBIDDEN_MANIFEST_PERMS:
            if perm in clean_xml:
                if is_robotics_flavor and perm in ROBOTICS_FLAVOR_ALLOWED_PERMS:
                    continue
                return "deny", f"GUARDRAIL BLOCKED: Forbidden permission '{perm}' violates security policy (Rule 01)."
        if re.search(r'android:allowBackup\s*=\s*"true"', clean_xml):
            return "deny", 'GUARDRAIL BLOCKED: android:allowBackup="true" violates local-only backup policy (Rule 01).'
        if re.search(r'android:usesCleartextTraffic\s*=\s*"true"', clean_xml):
            return "deny", 'GUARDRAIL BLOCKED: android:usesCleartextTraffic="true" violates network hardening policy (Rule 01).'
        for perm in GATED_MANIFEST_PERMS:
            if perm in clean_xml:
                if is_robotics_flavor and perm in ROBOTICS_FLAVOR_ALLOWED_PERMS:
                    continue
                return "ask", f"Gated permission '{perm}' requires explicit user confirmation (Rule 01)."

    # 2. Gradle / Version Catalog enforcement
    elif filename.endswith((".gradle", ".gradle.kts")) or filename == "libs.versions.toml":
        clean_gradle = strip_code_comments(content)
        for pattern, msg in FORBIDDEN_GRADLE_REGEXES:
            if pattern.search(clean_gradle):
                return "deny", f"GUARDRAIL BLOCKED: {msg}"

    # 3. Kotlin / Java source enforcement
    elif filename.endswith((".kt", ".java")):
        clean_code = strip_code_comments(content)
        for pattern, msg in ALWAYS_FORBIDDEN_SOURCE_REGEXES:
            if pattern.search(clean_code):
                return "deny", f"GUARDRAIL BLOCKED: {msg}"
        if SOCKET_SOURCE_REGEX.search(clean_code) and not is_robotics_ros_data:
            return "deny", "GUARDRAIL BLOCKED: java.net.Socket is only permitted inside app/src/robotics/.../data/ros/."
        if ("/domain/math/" in norm_path or "/domain/ros/" in norm_path) and re.search(
            r"^\s*import\s+android\.", clean_code, re.M
        ):
            return "deny", "GUARDRAIL BLOCKED: domain/math/ and domain/ros/ must remain pure Kotlin with zero android.* imports (Rule 03)."

    return "allow", None


def check_command(args: dict) -> tuple[str, str | None]:
    cmd = args.get("CommandLine") or args.get("commandLine") or ""
    for pattern, msg in DANGEROUS_COMMAND_REGEXES:
        if pattern.search(cmd):
            return "deny", f"GUARDRAIL BLOCKED: {msg}"
    return "allow", None


def main() -> int:
    try:
        raw_input = sys.stdin.read()
        data = json.loads(raw_input) if raw_input.strip() else {}
    except Exception:
        respond("allow")
        return 0

    tool_call = data.get("toolCall") or {}
    tool_name = (tool_call.get("name") or "").lower()
    args = tool_call.get("args") or {}

    if tool_name in ("write_file", "edit_file"):
        decision, reason = check_file_mutation(args)
    elif tool_name == "run_command":
        decision, reason = check_command(args)
    else:
        decision, reason = "allow", None

    respond(decision, reason)
    return 0


if __name__ == "__main__":
    sys.exit(main())
