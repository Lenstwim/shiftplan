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
import sys
import urllib.error
import urllib.request

UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", re.IGNORECASE)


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
        headers={"Authorization": f"Bearer {token}"},
        method=method,
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        sys.exit(f"HTTP {e.code}: {body}")


def main():
    parser = argparse.ArgumentParser(description="ShiftPlan device manager")
    sub = parser.add_subparsers(dest="cmd", required=True)
    sub.add_parser("list", help="List registered devices")
    d = sub.add_parser("delete", help="Delete a device record by UUID")
    d.add_argument("uuid")
    d.add_argument("--yes", action="store_true")
    args = parser.parse_args()

    base, token = get_config()
    if args.cmd == "list":
        res = api_call(base, token, "GET", "/admin/api/devices")
        for dev in res.get("devices", []):
            print(
                f"{dev['uuid']}  {dev.get('manufacturer','')} {dev.get('model','')}  "
                f"Android {dev.get('android_version','')}  app={dev.get('app_version','')}  "
                f"name={dev.get('device_name','')}"
            )
    elif args.cmd == "delete":
        if not UUID_RE.match(args.uuid):
            sys.exit("Error: uuid must be a valid UUID.")
        if not args.yes:
            ans = input(f"Delete device {args.uuid}? [y/N]: ").strip().lower()
            if ans != "y":
                print("Cancelled.")
                return
        res = api_call(base, token, "DELETE", f"/admin/api/devices/{args.uuid}")
        print(json.dumps(res, indent=2))


if __name__ == "__main__":
    main()
