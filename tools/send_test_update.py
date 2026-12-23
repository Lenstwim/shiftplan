#!/usr/bin/env python3
"""
Sends a safe test update notification and/or opens the update popup dialog on
ALL connected Android devices so you can preview the exact ShiftPlan update UX
without publishing anything to GitHub or modifying calendar data.

Uses adb to send a broadcast to UpdatePreviewReceiver (protected by
android.permission.DUMP, so only adb shell / system can trigger it).

Examples:
  # Send notification to ALL connected devices, then press Enter to open popup too
  python3 tools/send_test_update.py

  # Only send notification (tap it on each phone to verify opening the popup!)
  python3 tools/send_test_update.py --mode notification

  # Open the pretty update popup immediately on ALL connected devices
  python3 tools/send_test_update.py --mode popup

  # Send custom preview version & sizes
  python3 tools/send_test_update.py --version-name 1.1.0 --version-code 10 --patch-kb 350 --full-mb 10.5
"""

from __future__ import annotations

import argparse
import shlex
import shutil
import subprocess
import sys
from typing import List

PACKAGE = "ua.ami.shiftplan"
RECEIVER = f"{PACKAGE}/{PACKAGE}.platform.UpdatePreviewReceiver"
ACTION_NOTIF = f"{PACKAGE}.ACTION_PREVIEW_UPDATE_NOTIFICATION"
ACTION_POPUP = f"{PACKAGE}.ACTION_PREVIEW_UPDATE_POPUP"


def list_devices() -> List[str]:
    res = subprocess.run(["adb", "devices"], capture_output=True, text=True, timeout=10)
    serials: List[str] = []
    for line in res.stdout.splitlines()[1:]:
        line = line.strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            serials.append(parts[0])
    return serials


def adb_shell(serial: str, shell_cmd: str) -> subprocess.CompletedProcess:
    return subprocess.run(
        ["adb", "-s", serial, "shell", shell_cmd],
        capture_output=True,
        text=True,
        timeout=15,
    )


def ensure_notification_permission(serial: str) -> None:
    # Grants POST_NOTIFICATIONS on Android 13+ test devices (no-op on older Android).
    adb_shell(serial, f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS 2>/dev/null || true")


def send_preview_broadcast(
    serial: str,
    action: str,
    version_name: str,
    version_code: int,
    patch_bytes: int,
    full_bytes: int,
    notes: str,
) -> bool:
    parts = [
        "am",
        "broadcast",
        "-n",
        RECEIVER,
        "-a",
        action,
        "--es",
        "extra_preview_version_name",
        shlex.quote(version_name),
        "--ei",
        "extra_preview_version_code",
        str(version_code),
        "--el",
        "extra_preview_patch_bytes",
        str(patch_bytes),
        "--el",
        "extra_preview_full_bytes",
        str(full_bytes),
    ]
    if notes:
        parts.extend(["--es", "extra_preview_notes", shlex.quote(notes)])
    res = adb_shell(serial, " ".join(parts))
    return res.returncode == 0 and "Broadcast completed" in res.stdout


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Send a test update notification & popup to all connected Android devices."
    )
    parser.add_argument(
        "--mode",
        choices=["both", "notification", "popup"],
        default="both",
        help="What to send: notification, popup, or both (default: both)",
    )
    parser.add_argument("--device", action="append", default=[], help="Target specific adb serial(s)")
    parser.add_argument("--version-name", default="1.0.99", help="Preview version name (default: 1.0.99)")
    parser.add_argument("--version-code", type=int, default=99, help="Preview version code (default: 99)")
    parser.add_argument("--patch-kb", type=int, default=420, help="Preview patch size in KB (default: 420)")
    parser.add_argument("--full-mb", type=float, default=9.8, help="Preview full APK size in MB (default: 9.8)")
    parser.add_argument("--notes", default="", help="Optional changelog text")
    parser.add_argument("--no-prompt", action="store_true", help="Do not wait for Enter between notification & popup")
    args = parser.parse_args()

    if shutil.which("adb") is None:
        print("Error: adb not found in PATH. Install Android platform-tools first.", file=sys.stderr)
        return 1

    devices = args.device or list_devices()
    if not devices:
        print("No connected Android devices found (check USB debugging / `adb devices`).", file=sys.stderr)
        return 1

    patch_bytes = max(1024, args.patch_kb * 1024)
    full_bytes = max(patch_bytes + 1024, int(args.full_mb * 1024 * 1024))

    print(f"Found {len(devices)} device(s): {', '.join(devices)}")
    failures = 0

    if args.mode in ("notification", "both"):
        print("\nSending test update NOTIFICATION to all devices...")
        for serial in devices:
            ensure_notification_permission(serial)
            ok = send_preview_broadcast(
                serial=serial,
                action=ACTION_NOTIF,
                version_name=args.version_name,
                version_code=args.version_code,
                patch_bytes=patch_bytes,
                full_bytes=full_bytes,
                notes=args.notes,
            )
            if ok:
                print(f"  [OK]   {serial}: notification sent (tap it to open the update popup!)")
            else:
                failures += 1
                print(f"  [FAIL] {serial}: could not send notification (is latest ShiftPlan installed?)")

    if args.mode == "both" and not args.no_prompt and sys.stdin.isatty():
        input("\nTap the notification on your phone(s) to test it, or press Enter to open the popup directly...")

    if args.mode in ("popup", "both"):
        print("\nOpening test update POPUP on all devices...")
        for serial in devices:
            ok = send_preview_broadcast(
                serial=serial,
                action=ACTION_POPUP,
                version_name=args.version_name,
                version_code=args.version_code,
                patch_bytes=patch_bytes,
                full_bytes=full_bytes,
                notes=args.notes,
            )
            if ok:
                print(f"  [OK]   {serial}: popup opened")
            else:
                failures += 1
                print(f"  [FAIL] {serial}: could not open popup (is latest ShiftPlan installed?)")

    return 1 if failures > 0 else 0


if __name__ == "__main__":
    raise SystemExit(main())
