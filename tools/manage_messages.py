#!/usr/bin/env python3
"""Manage ShiftPlan news & update messages via the Cloudflare Worker Admin API.

Secrets are read strictly from environment variables:
  SHIFTPLAN_WORKER_URL   (e.g. https://shiftplan.az19602012.workers.dev)
  SHIFTPLAN_ADMIN_TOKEN  (matches Worker secret ADMIN_TOKEN)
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


def api_call(base, token, method, path, payload=None):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {"Authorization": f"Bearer {token}"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(f"{base}{path}", data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", errors="replace")
        sys.exit(f"HTTP {e.code}: {body}")


def main():
    parser = argparse.ArgumentParser(description="ShiftPlan message manager")
    sub = parser.add_subparsers(dest="cmd", required=True)

    sub.add_parser("list", help="List recent messages and delivery/read stats")

    rev = sub.add_parser("revoke", help="Revoke a message by UUID")
    rev.add_argument("message_id")

    snd = sub.add_parser("send", help="Preview and send a news or update message")
    snd.add_argument("--type", choices=["news", "update"], default="news")
    snd.add_argument("--title-en", required=True)
    snd.add_argument("--body-en", required=True)
    snd.add_argument("--title-uk", default="")
    snd.add_argument("--body-uk", default="")
    snd.add_argument("--title-ru", default="")
    snd.add_argument("--body-ru", default="")
    snd.add_argument("--url", default="")
    snd.add_argument("--target-type", choices=["all", "version", "one", "selected"], default="all")
    snd.add_argument("--target-value", default="")
    snd.add_argument("--important", action="store_true")
    snd.add_argument("--draft", action="store_true")
    snd.add_argument("--yes", action="store_true", help="Skip confirmation prompt")

    args = parser.parse_args()
    base, token = get_config()

    if args.cmd == "list":
        res = api_call(base, token, "GET", "/admin/api/messages")
        for m in res.get("messages", []):
            title = (m.get("titles") or {}).get("en") or (m.get("titles") or {}).get("uk") or ""
            print(
                f"{m['id']}  [{m['status']}]  {m['type']}  "
                f"target={m['target_type']}:{m['target_value']}  "
                f"deliv={m['delivered_count']} read={m['read_count']}  {title}"
            )
    elif args.cmd == "revoke":
        if not UUID_RE.match(args.message_id):
            sys.exit("Error: message_id must be a valid UUID.")
        res = api_call(base, token, "POST", f"/admin/api/messages/{args.message_id}/revoke")
        print(json.dumps(res, indent=2))
    elif args.cmd == "send":
        titles = {"en": args.title_en}
        bodies = {"en": args.body_en}
        if args.title_uk:
            titles["uk"] = args.title_uk
        if args.body_uk:
            bodies["uk"] = args.body_uk
        if args.title_ru:
            titles["ru"] = args.title_ru
        if args.body_ru:
            bodies["ru"] = args.body_ru
        payload = {
            "type": args.type,
            "titles": titles,
            "bodies": bodies,
            "url": args.url,
            "target_type": args.target_type,
            "target_value": args.target_value,
            "important": args.important,
            "status": "draft" if args.draft else "sent",
        }
        preview = api_call(base, token, "POST", "/admin/api/messages/preview", payload)
        count = preview.get("recipient_count", 0)
        if not args.draft and not args.yes:
            ans = input(f"Send message to {count} device(s)? [y/N]: ").strip().lower()
            if ans != "y":
                print("Cancelled.")
                return
        res = api_call(base, token, "POST", "/admin/api/messages", payload)
        print(json.dumps(res, indent=2))


if __name__ == "__main__":
    main()
