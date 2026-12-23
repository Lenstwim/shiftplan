#!/usr/bin/env python3
"""
Publish signed reference-data updates (holidays, exchange rates, announcements)
for ShiftPlan WITHOUT building or uploading a new APK!

What it does:
  1. Fetches the latest live update-manifest.json (and existing content.json, if any)
     from GitHub Releases on Lenstwim/shiftplan.
  2. Lets you add/update:
       - announcement message (shown as a banner inside ShiftPlan)
       - extra holiday entry (ISO YYYY-MM-DD, CZECH/UKRAINIAN/CHURCH, localized title)
       - default currency exchange rates (UAH, USD, EUR, PLN)
     either interactively or via CLI flags.
  3. Automatically increments `content.version` so every device picks it up.
  4. Signs content.json (content.json.sig + content.signature) and re-signs
     update-manifest.json (update-manifest.json.sig) with your local ECDSA P-256 key.
  5. Uploads ONLY the tiny JSON + .sig files to the latest GitHub Release tag.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent
sys.path.insert(0, str(SCRIPT_DIR))

import make_shiftplan_release as rel  # noqa: E402

DEFAULT_REPO = "Lenstwim/shiftplan"


def sha256_hex_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def ensure_gh(repo: str) -> str:
    """Checks gh CLI login and returns the latest release tag name."""
    if shutil.which("gh") is None:
        raise RuntimeError("GitHub CLI (gh) not found. Install it and run `gh auth login`.")
    res = subprocess.run(
        ["gh", "release", "view", "--repo", repo, "--json", "tagName", "-q", ".tagName"],
        capture_output=True,
        text=True,
    )
    if res.returncode != 0 or not res.stdout.strip():
        raise RuntimeError(
            f"No GitHub Release found on {repo}. Publish your first APK release with tools/publish_release.py first."
        )
    return res.stdout.strip()


def fetch_latest_assets(repo: str, tag: str, dest: Path) -> Dict[str, Any]:
    subprocess.run(
        [
            "gh",
            "release",
            "download",
            tag,
            "--repo",
            repo,
            "--pattern",
            "update-manifest.json",
            "--pattern",
            "content.json",
            "--dir",
            str(dest),
            "--clobber",
        ],
        check=True,
    )
    manifest_file = dest / "update-manifest.json"
    if not manifest_file.is_file():
        raise RuntimeError(f"Release {tag} is missing update-manifest.json")
    return json.loads(manifest_file.read_text(encoding="utf-8"))


def parse_holiday_spec(spec: str) -> Dict[str, Any]:
    # Format: YYYY-MM-DD:CATEGORY:Title
    parts = spec.split(":", 2)
    if len(parts) != 3:
        raise ValueError("Holiday format must be YYYY-MM-DD:CATEGORY:Title (e.g. 2026-12-31:CZECH:New Year Eve)")
    date_str, cat, title = parts[0].strip(), parts[1].strip().upper(), parts[2].strip()
    if cat not in ("CZECH", "UKRAINIAN", "CHURCH"):
        raise ValueError(f"Invalid holiday category `{cat}` (use CZECH, UKRAINIAN, or CHURCH)")
    return {
        "date": date_str,
        "category": cat,
        "title": {"ru": title, "uk": title, "en": title},
    }


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Update ShiftPlan holidays, exchange rates, or announcement without a new APK."
    )
    parser.add_argument("--repo", default=DEFAULT_REPO, help=f"GitHub repo (default: {DEFAULT_REPO})")
    parser.add_argument("--tag", default=None, help="Release tag to update (defaults to latest release)")
    parser.add_argument("--announcement", default=None, help="Announcement banner text for all users")
    parser.add_argument("--clear-announcement", action="store_true", help="Clear existing announcement banner")
    parser.add_argument("--add-holiday", action="append", default=[], help="YYYY-MM-DD:CATEGORY:Title (repeatable)")
    parser.add_argument("--uah", type=float, default=None, help="Default UAH per 1 CZK")
    parser.add_argument("--usd", type=float, default=None, help="Default USD per 1 CZK")
    parser.add_argument("--eur", type=float, default=None, help="Default EUR per 1 CZK")
    parser.add_argument("--pln", type=float, default=None, help="Default PLN per 1 CZK")
    parser.add_argument("--private-key", type=Path, default=None, help="ECDSA P-256 private key PEM path")
    parser.add_argument("--dry-run", action="store_true", help="Generate and sign locally without uploading")
    parser.add_argument("--local-manifest", type=Path, default=None, help="Use a local update-manifest.json (for dry-run)")
    args = parser.parse_args()

    env_key = os.environ.get("UPDATE_SIGNING_KEY_PATH", "").strip()
    private_key = args.private_key or (
        Path(env_key).expanduser().resolve()
        if env_key
        else (REPO_ROOT / "release-signing" / "update_private_key.pem")
    )
    if not private_key.is_file():
        print(
            f"Error: signing key not found at {private_key}.\n"
            "Run `python3 tools/generate_update_keys.py` once first.",
            file=sys.stderr,
        )
        return 1
    pub_spki = base64.b64encode(rel._extract_pub_der_from_private(private_key)).decode("ascii")

    with tempfile.TemporaryDirectory(prefix="shiftplan_content_") as td:
        tmp = Path(td)
        if args.local_manifest is not None:
            tag = args.tag or "v-local"
            manifest = json.loads(args.local_manifest.read_text(encoding="utf-8"))
            existing_content_path = args.local_manifest.with_name("content.json")
        else:
            tag = args.tag or ensure_gh(args.repo)
            print(f"Fetching latest release metadata from {args.repo} ({tag})...")
            manifest = fetch_latest_assets(args.repo, tag, tmp)
            existing_content_path = tmp / "content.json"

        if existing_content_path.is_file():
            content: Dict[str, Any] = json.loads(existing_content_path.read_text(encoding="utf-8"))
        else:
            content = {"version": 0, "extraHolidays": [], "announcement": {}}

        next_version = max(
            int(content.get("version", 0)),
            int((manifest.get("content") or {}).get("version", 0)),
        ) + 1
        content["version"] = next_version

        has_cli_changes = (
            args.announcement is not None
            or args.clear_announcement
            or bool(args.add_holiday)
            or any(v is not None for v in (args.uah, args.usd, args.eur, args.pln))
        )

        # Interactive mode when no CLI change flags were passed
        if not has_cli_changes:
            print(f"\nPreparing content.json v{next_version} for release {tag}")
            note = input("Announcement banner text (Enter to keep current): ").strip()
            if note:
                content["announcement"] = {"ru": note, "uk": note, "en": note}
            hol_date = input("Add extra holiday date YYYY-MM-DD (Enter to skip): ").strip()
            if hol_date:
                hol_cat = (input("Category [CZECH/UKRAINIAN/CHURCH] (default CZECH): ").strip() or "CZECH").upper()
                hol_title = input("Holiday title: ").strip()
                if hol_title:
                    content.setdefault("extraHolidays", []).append(
                        parse_holiday_spec(f"{hol_date}:{hol_cat}:{hol_title}")
                    )
            uah_in = input("Default UAH rate per 1 CZK (Enter to skip): ").strip()
            eur_in = input("Default EUR rate per 1 CZK (Enter to skip): ").strip()
            if uah_in or eur_in:
                rates = content.setdefault("defaultRates", {})
                if uah_in:
                    rates["uah"] = float(uah_in.replace(",", "."))
                if eur_in:
                    rates["eur"] = float(eur_in.replace(",", "."))
                rates["updatedAt"] = datetime.now(timezone.utc).strftime("%Y-%m-%d")
        else:
            if args.clear_announcement:
                content["announcement"] = {}
            elif args.announcement is not None:
                content["announcement"] = {
                    "ru": args.announcement,
                    "uk": args.announcement,
                    "en": args.announcement,
                }
            for spec in args.add_holiday:
                content.setdefault("extraHolidays", []).append(parse_holiday_spec(spec))
            if any(v is not None for v in (args.uah, args.usd, args.eur, args.pln)):
                rates = content.setdefault("defaultRates", {})
                if args.uah is not None:
                    rates["uah"] = args.uah
                if args.usd is not None:
                    rates["usd"] = args.usd
                if args.eur is not None:
                    rates["eur"] = args.eur
                if args.pln is not None:
                    rates["pln"] = args.pln
                rates["updatedAt"] = datetime.now(timezone.utc).strftime("%Y-%m-%d")

        out_dir = REPO_ROOT / "release_assets" if not args.dry_run else (tmp / "out")
        out_dir.mkdir(parents=True, exist_ok=True)
        content_out = out_dir / "content.json"
        content_out.write_text(json.dumps(content, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        content_sha = sha256_hex_file(content_out)
        content_sig = rel.sign_file_ecdsa(content_out, private_key)
        if not rel.verify_file_ecdsa(content_out, content_sig, pub_spki):
            print("Error: content.json signature self-check failed.", file=sys.stderr)
            return 1
        content_sig_out = out_dir / "content.json.sig"
        content_sig_out.write_text(content_sig + "\n", encoding="utf-8")

        base_url = f"https://github.com/{args.repo.strip().strip('/')}/releases/download/{tag}"
        manifest["content"] = {
            "version": next_version,
            "url": f"{base_url}/content.json",
            "sha256": content_sha,
            "signature": content_sig,
        }

        manifest_out = out_dir / "update-manifest.json"
        manifest_out.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        manifest_sig = rel.sign_file_ecdsa(manifest_out, private_key)
        if not rel.verify_file_ecdsa(manifest_out, manifest_sig, pub_spki):
            print("Error: update-manifest.json signature self-check failed.", file=sys.stderr)
            return 1
        manifest_sig_out = out_dir / "update-manifest.json.sig"
        manifest_sig_out.write_text(manifest_sig + "\n", encoding="utf-8")

        # Save local copy in project root content.json for future APK releases too
        if not args.dry_run:
            shutil.copy2(content_out, REPO_ROOT / "content.json")

        print(f"Signed content.json v{next_version} and update-manifest.json for tag {tag}.")
        if args.dry_run:
            print("Dry run complete — nothing uploaded.")
            return 0

        upload_files = [
            str(content_out),
            str(content_sig_out),
            str(manifest_out),
            str(manifest_sig_out),
        ]
        subprocess.run(
            ["gh", "release", "upload", tag, "--repo", args.repo, "--clobber"] + upload_files,
            check=True,
        )
        print(f"\nDone! Remote reference data v{next_version} published to {tag} (no APK rebuild needed!).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
