#!/usr/bin/env python3
"""Helper CLI for ShiftPlan Cloudflare Worker development, testing, D1 backup, and confirmed deploy."""
import argparse
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORKER_DIR = ROOT / "worker"


def run(cmd, cwd=ROOT):
    print(">", " ".join(cmd))
    subprocess.check_call(cmd, cwd=str(cwd))


def main():
    parser = argparse.ArgumentParser(description="ShiftPlan Worker CLI helper")
    sub = parser.add_subparsers(dest="cmd", required=True)
    sub.add_parser("test", help="Run Worker API tests, Python syntax checks, and offline verifier")
    sub.add_parser("dev", help="Start local Worker + D1 via npx wrangler dev --local")
    b = sub.add_parser("backup-d1", help="Export D1 database SQL backup")
    b.add_argument("--db-name", default="shiftplan-db")
    b.add_argument("--out", default="shiftplan_d1_backup.sql")
    d = sub.add_parser("deploy", help="Deploy Worker (requires explicit confirmation)")
    d.add_argument("--confirm", action="store_true", help="Confirm deploying to live Cloudflare Worker")
    args = parser.parse_args()

    if args.cmd == "test":
        run(["node", "--test", "worker/tests/worker.test.mjs"])
        run([sys.executable, "-m", "py_compile", "tools/manage_messages.py", "tools/manage_devices.py", "tools/worker_tool.py"])
        run([sys.executable, "tools/verify_update_system.py", "--offline"])
    elif args.cmd == "dev":
        if not (WORKER_DIR / "wrangler.toml").exists():
            sys.exit("Error: copy worker/wrangler.toml.example to worker/wrangler.toml first.")
        run(["npx", "wrangler", "dev", "--local"], cwd=WORKER_DIR)
    elif args.cmd == "backup-d1":
        run(["npx", "wrangler", "d1", "export", args.db_name, "--remote", "--output", str(ROOT / args.out)], cwd=WORKER_DIR)
    elif args.cmd == "deploy":
        if not args.confirm:
            ans = input("Deploy Worker to LIVE Cloudflare account? Type DEPLOY to confirm: ").strip()
            if ans != "DEPLOY":
                print("Aborted.")
                return
        run(["npx", "wrangler", "deploy"], cwd=WORKER_DIR)


if __name__ == "__main__":
    main()
