#!/usr/bin/env python3
"""List or delete registered devices via the ShiftPlan Cloudflare Worker Admin API.

Secrets are read strictly from environment variables:
  SHIFTPLAN_WORKER_URL
  SHIFTPLAN_ADMIN_TOKEN
"""
import argparse
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", re.IGNORECASE)
DB_NAME_RE = re.compile(r"^[a-zA-Z0-9_-]{1,64}$")
ROOT = Path(__file__).resolve().parent.parent
WORKER_DIR = ROOT / "worker"


def get_config():
    base = os.environ.get("SHIFTPLAN_WORKER_URL", "").rstrip("/")
    token = os.environ.get("SHIFTPLAN_ADMIN_TOKEN", "")
    if not base or not token:
        sys.exit("Error: set SHIFTPLAN_WORKER_URL and SHIFTPLAN_ADMIN_TOKEN in environment.")
    if not base.startswith("https://") and not base.startswith("http://127.0.0.1"):
        sys.exit("Error: worker URL must use https:// (or http://127.0.0.1 for local dev).")
    return base, token


def api_call(base, token, method, path):
    req = urllib.request.Request(
        f"{base}{path}",
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/json",
            "User-Agent": "ShiftPlan-CLI/1.0",
        },
        method=method,
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        sys.exit(f"HTTP {e.code}: {body}")


def wrangler_d1_exec(db_name, sql):
    if not DB_NAME_RE.match(db_name):
        sys.exit("Error: invalid D1 database name.")
    cmd = ["npx", "wrangler", "d1", "execute", db_name, "--remote", "--json", f"--command={sql}"]
    res = subprocess.run(cmd, cwd=str(WORKER_DIR), capture_output=True, text=True, shell=False)
    if res.returncode != 0:
        detail = (res.stderr or res.stdout or "").strip()
        sys.exit(f"Wrangler error ({res.returncode}): {detail}")
    raw = res.stdout.strip()
    start = raw.find("[")
    if start < 0:
        return []
    data = json.loads(raw[start:])
    if isinstance(data, list) and data and isinstance(data[0], dict):
        return data[0].get("results", []) or []
    return []


def print_devices(devices):
    if not devices:
        print("(no registered devices)")
        return
    for dev in devices:
        print(
            f"{dev['uuid']}  {dev.get('manufacturer','')} {dev.get('model','')}  "
            f"Android {dev.get('android_version','')}  app={dev.get('app_version','')}  "
            f"name={dev.get('device_name','')}"
        )


def main():
    parser = argparse.ArgumentParser(description="ShiftPlan device manager")
    parser.add_argument(
        "--via",
        choices=["api", "wrangler"],
        default="api",
        help="Transport: Admin API (needs ADMIN_TOKEN) or direct Wrangler D1 (no token needed)",
    )
    parser.add_argument("--db-name", default="shiftplan-db", help="D1 database name for --via wrangler")
    sub = parser.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list", help="List registered devices")
    d = sub.add_parser("delete", help="Delete a device record by UUID")
    d.add_argument("uuid")
    d.add_argument("--yes", action="store_true")
    args = parser.parse_args()

    if args.cmd == "list":
        if args.via == "wrangler":
            rows = wrangler_d1_exec(
                args.db_name,
                "SELECT uuid, manufacturer, model, android_version, app_version, device_name, last_seen, revoked "
                "FROM devices ORDER BY last_seen DESC LIMIT 500;",
            )
            print_devices(rows)
        else:
            base, token = get_config()
            res = api_call(base, token, "GET", "/admin/api/devices")
            print_devices(res.get("devices", []))
    elif args.cmd == "delete":
        if not UUID_RE.match(args.uuid):
            sys.exit("Error: uuid must be a valid UUID.")
        safe_uuid = args.uuid.lower()
        if not args.yes:
            ans = input(f"Delete device {safe_uuid}? [y/N]: ").strip().lower()
            if ans != "y":
                print("Cancelled.")
                return
        if args.via == "wrangler":
            wrangler_d1_exec(
                args.db_name,
                f"DELETE FROM message_deliveries WHERE device_uuid = '{safe_uuid}'; "
                f"DELETE FROM devices WHERE uuid = '{safe_uuid}';",
            )
            print(json.dumps({"ok": True, "deleted": safe_uuid, "via": "wrangler"}, indent=2))
        else:
            base, token = get_config()
            res = api_call(base, token, "DELETE", f"/admin/api/devices/{safe_uuid}")
            print(json.dumps(res, indent=2))


if __name__ == "__main__":
    main()
