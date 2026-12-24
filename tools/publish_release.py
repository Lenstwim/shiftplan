#!/usr/bin/env python3
"""
One-click local release & delta-patch publisher for ShiftPlan -> GitHub Releases.

Default repository: Lenstwim/shiftplan
Works on Windows, macOS, Linux, and Termux (requires Python 3, JDK, and GitHub CLI `gh`).

What it does automatically:
  1. Checks `gh` CLI login & Gradle wrapper.
  2. Reads versionCode / versionName from app/build.gradle.kts (and can bump them).
  3. Builds the signed release APK locally using your keystore (passwords come from
     environment variables or an interactive hidden prompt — never stored in code).
  4. Downloads the previous release APK from GitHub (plus any --old-apk you pass)
     to build compact SPDF1 binary delta patches automatically.
  5. Verifies every patch round-trip and generates update-manifest.json
     (plus content.json if present in the project root).
  6. Creates/updates GitHub Release v<versionName> on Lenstwim/shiftplan and uploads
     the APK, delta patch(es), update-manifest.json, and optional content.json.
"""

from __future__ import annotations

import argparse
import getpass
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

DEFAULT_REPO = "Lenstwim/shiftplan"


def repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def gradle_file(root: Path) -> Path:
    return root / "app" / "build.gradle.kts"


def read_versions(build_gradle: Path) -> Tuple[int, str]:
    text = build_gradle.read_text(encoding="utf-8")
    code_match = re.search(r"versionCode\s*=\s*(\d+)", text)
    name_match = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if not code_match or not name_match:
        raise RuntimeError(f"Could not find versionCode/versionName in {build_gradle}")
    return int(code_match.group(1)), name_match.group(1)


def update_versions(build_gradle: Path, new_code: int, new_name: str) -> None:
    text = build_gradle.read_text(encoding="utf-8")
    updated = re.sub(r"(versionCode\s*=\s*)\d+", rf"\g<1>{new_code}", text, count=1)
    updated = re.sub(r'(versionName\s*=\s*")[^"]+(")', rf'\g<1>{new_name}\g<2>', updated, count=1)
    build_gradle.write_text(updated, encoding="utf-8")


def bump_patch_name(version_name: str) -> str:
    parts = version_name.split(".")
    if len(parts) >= 3 and parts[-1].isdigit():
        parts[-1] = str(int(parts[-1]) + 1)
        return ".".join(parts)
    if len(parts) == 2 and parts[-1].isdigit():
        return f"{parts[0]}.{int(parts[1]) + 1}.0"
    return f"{version_name}.1"


def run_cmd(cmd: List[str], cwd: Path, env: Optional[Dict[str, str]] = None, check: bool = True) -> subprocess.CompletedProcess:
    print(f"> {' '.join(cmd)}")
    return subprocess.run(cmd, cwd=str(cwd), env=env, check=check)


def ensure_gh_ready(repo: str) -> None:
    if shutil.which("gh") is None:
        raise RuntimeError(
            "GitHub CLI (gh) not found. Install it from https://cli.github.com/ and run `gh auth login`."
        )
    res = subprocess.run(["gh", "auth", "status"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    if res.returncode != 0:
        raise RuntimeError("You are not logged in to GitHub CLI. Run `gh auth login` once and re-run this script.")
    # Verify repo is reachable
    check = subprocess.run(["gh", "repo", "view", repo], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    if check.returncode != 0:
        raise RuntimeError(f"Cannot access GitHub repository `{repo}`. Check the name and your `gh auth login` permissions.")


def resolve_signing_env(root: Path, explicit_keystore: Optional[Path]) -> Dict[str, str]:
    env = os.environ.copy()
    default_ks = explicit_keystore or Path(env.get("KEYSTORE_PATH") or (root / "my-upload-key.jks"))
    if not default_ks.is_file():
        print(f"\nRelease keystore not found at: {default_ks}")
        entered = input("Enter path to your .jks/.keystore file (leave blank to abort): ").strip()
        if not entered:
            raise RuntimeError("Release keystore is required so phones can update without reinstalling.")
        default_ks = Path(entered).expanduser().resolve()
        if not default_ks.is_file():
            raise RuntimeError(f"Keystore file not found: {default_ks}")

    env["KEYSTORE_PATH"] = str(default_ks)
    if not env.get("STORE_PASSWORD"):
        env["STORE_PASSWORD"] = getpass.getpass("Keystore password (STORE_PASSWORD): ")
    if not env.get("KEY_PASSWORD"):
        key_pw = getpass.getpass("Key password (KEY_PASSWORD, Enter = same as keystore password): ")
        env["KEY_PASSWORD"] = key_pw if key_pw else env["STORE_PASSWORD"]
    return env


def build_apk(root: Path, build_type: str, env: Dict[str, str]) -> Path:
    is_windows = os.name == "nt"
    gradlew = root / ("gradlew.bat" if is_windows else "gradlew")
    if not gradlew.is_file():
        raise RuntimeError(f"Gradle wrapper not found: {gradlew}")
    if not is_windows:
        try:
            gradlew.chmod(gradlew.stat().st_mode | 0o111)
        except OSError:
            pass

    task = ":app:assembleRelease" if build_type == "release" else ":app:assembleDebug"
    run_cmd([str(gradlew), task], cwd=root, env=env)

    apk_dir = root / "app" / "build" / "outputs" / "apk" / build_type
    apks = sorted(apk_dir.glob("*.apk"), key=lambda p: p.stat().st_mtime, reverse=True)
    if not apks:
        raise RuntimeError(f"Build finished, but no APK found in {apk_dir}")
    return apks[0]


def fetch_previous_release_apks(repo: str, current_code: int, temp_dir: Path, max_prev: int = 2) -> List[str]:
    """Downloads up to `max_prev` previous GitHub Releases to generate delta patches automatically."""
    specs: List[str] = []
    res = subprocess.run(
        ["gh", "release", "list", "--repo", repo, "--limit", str(max_prev + 2), "--json", "tagName"],
        capture_output=True,
        text=True,
    )
    if res.returncode != 0 or not res.stdout.strip():
        return specs

    try:
        releases = json.loads(res.stdout)
    except json.JSONDecodeError:
        return specs

    for rel in releases:
        tag = rel.get("tagName")
        if not tag:
            continue
        dest = temp_dir / f"prev_{tag}"
        dest.mkdir(parents=True, exist_ok=True)
        dl = subprocess.run(
            [
                "gh",
                "release",
                "download",
                tag,
                "--repo",
                repo,
                "--pattern",
                "*.apk",
                "--pattern",
                "update-manifest.json",
                "--dir",
                str(dest),
            ],
            capture_output=True,
            text=True,
        )
        if dl.returncode != 0:
            continue
        manifest_file = dest / "update-manifest.json"
        apks = list(dest.glob("*.apk"))
        if not manifest_file.is_file() or not apks:
            continue
        try:
            prev_code = int(json.loads(manifest_file.read_text(encoding="utf-8"))["latestVersionCode"])
        except Exception:
            continue
        if prev_code < current_code:
            specs.append(f"{prev_code}:{apks[0]}")
            if len(specs) >= max_prev:
                break
    return specs


def release_exists(repo: str, tag: str) -> bool:
    res = subprocess.run(
        ["gh", "release", "view", tag, "--repo", repo],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    return res.returncode == 0


def promote_release(repo: str, tag: str, sig_key_path: Path, root: Path) -> int:
    """Removes targetDeviceUuids from an existing GitHub Release manifest, re-signs, and re-uploads."""
    if not release_exists(repo, tag):
        print(f"Error: release {tag} not found on {repo}", file=sys.stderr)
        return 1
    if not sig_key_path.is_file():
        print(f"Error: signing key not found: {sig_key_path}", file=sys.stderr)
        return 1

    import base64
    sys.path.insert(0, str(root / "tools"))
    import make_shiftplan_release as msr

    with tempfile.TemporaryDirectory(prefix="shiftplan_promote_") as tmp_str:
        tmp_dir = Path(tmp_str)
        run_cmd(
            [
                "gh", "release", "download", tag,
                "--repo", repo,
                "--pattern", "update-manifest.json",
                "--dir", str(tmp_dir),
            ],
            cwd=root,
        )
        manifest_path = tmp_dir / "update-manifest.json"
        if not manifest_path.is_file():
            print(f"Error: update-manifest.json missing in release {tag}", file=sys.stderr)
            return 1

        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        prev_targets = manifest.pop("targetDeviceUuids", None)
        if not prev_targets:
            print(f"Release {tag} is already public (no targetDeviceUuids restriction).")
            return 0

        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        sig = msr.sign_file_ecdsa(manifest_path, sig_key_path)
        pub_b64 = base64.b64encode(msr._extract_pub_der_from_private(sig_key_path)).decode("ascii")
        if not msr.verify_file_ecdsa(manifest_path, sig, pub_b64):
            print("Error: signature self-check failed while promoting manifest", file=sys.stderr)
            return 1
        sig_path = tmp_dir / "update-manifest.json.sig"
        sig_path.write_text(sig + "\n", encoding="utf-8")

        run_cmd(
            [
                "gh", "release", "upload", tag,
                "--repo", repo,
                "--clobber",
                str(manifest_path),
                str(sig_path),
            ],
            cwd=root,
        )
    print(f"\nPromoted {tag} to ALL devices (removed targetDeviceUuids: {', '.join(prev_targets)}).")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Build ShiftPlan locally, generate delta patches, and publish to GitHub Releases.")
    parser.add_argument("--repo", default=DEFAULT_REPO, help=f"GitHub repo slug (default: {DEFAULT_REPO})")
    parser.add_argument("--build-type", choices=["release", "debug"], default="release", help="APK build type (default: release)")
    parser.add_argument("--keystore", type=Path, default=None, help="Path to release keystore (.jks)")
    parser.add_argument("--version-code", type=int, default=None, help="Override/set versionCode in app/build.gradle.kts")
    parser.add_argument("--version-name", default=None, help="Override/set versionName in app/build.gradle.kts")
    parser.add_argument("--bump", action="store_true", help="Automatically bump versionCode (+1) and patch versionName")
    parser.add_argument("--old-apk", action="append", default=[], help="Extra old APK spec: <versionCode>:<path/to/old.apk>")
    parser.add_argument("--changelog-ru", action="append", default=[], help="Russian changelog line (repeatable)")
    parser.add_argument("--changelog-uk", action="append", default=[], help="Ukrainian changelog line (repeatable)")
    parser.add_argument("--changelog-en", action="append", default=[], help="English changelog line (repeatable)")
    parser.add_argument("--content-json", type=Path, default=None, help="Path to remote content.json (defaults to ./content.json if present)")
    parser.add_argument("--max-prev", type=int, default=2, help="How many previous GitHub Releases to build patches from (default: 2)")
    parser.add_argument("--skip-build", type=Path, default=None, help="Skip Gradle build and publish an existing signed APK path")
    parser.add_argument("--dry-run", action="store_true", help="Build and create patch/manifest locally, do NOT upload to GitHub")
    parser.add_argument("--yes", action="store_true", help="Non-interactive mode (skip confirmation prompts)")
    parser.add_argument(
        "--private-key",
        type=Path,
        default=None,
        help="Path to ECDSA P-256 private signing key PEM (default: env UPDATE_SIGNING_KEY_PATH or release-signing/update_private_key.pem)",
    )
    parser.add_argument(
        "--allow-unsigned",
        action="store_true",
        help="Allow building an unsigned manifest for local experiments only (hardened apps will reject it)",
    )
    parser.add_argument(
        "--target-device",
        action="append",
        default=[],
        help="Restrict this release strictly to specific device UUID(s) (repeatable or comma-separated)",
    )
    parser.add_argument(
        "--promote",
        default=None,
        metavar="TAG",
        help="Remove targetDeviceUuids from an existing GitHub Release (e.g. v1.0.8), re-sign, and open it to ALL devices",
    )
    args = parser.parse_args()

    root = repo_root()
    build_gradle = gradle_file(root)
    if not build_gradle.is_file():
        print(f"Error: {build_gradle} not found.", file=sys.stderr)
        return 1

    if args.promote:
        try:
            ensure_gh_ready(args.repo)
        except RuntimeError as exc:
            print(f"Error: {exc}", file=sys.stderr)
            return 1
        env_sig_key = os.environ.get("UPDATE_SIGNING_KEY_PATH", "").strip()
        sig_key_path = args.private_key or (
            Path(env_sig_key).expanduser().resolve()
            if env_sig_key
            else (root / "release-signing" / "update_private_key.pem")
        )
        return promote_release(args.repo, args.promote.strip(), sig_key_path, root)

    if not args.dry_run:
        try:
            ensure_gh_ready(args.repo)
        except RuntimeError as exc:
            print(f"Error: {exc}", file=sys.stderr)
            return 1

    cur_code, cur_name = read_versions(build_gradle)
    new_code = args.version_code if args.version_code is not None else cur_code
    new_name = args.version_name if args.version_name is not None else cur_name

    if args.bump:
        new_code = cur_code + 1
        new_name = bump_patch_name(cur_name)
    elif not args.yes and args.version_code is None and args.version_name is None and not args.skip_build:
        print(f"\nCurrent version in app/build.gradle.kts: {cur_name} (code {cur_code})")
        answer = input(
            f"Bump to {bump_patch_name(cur_name)} (code {cur_code + 1})? [Y/n]: "
        ).strip().lower()
        if answer in ("", "y", "yes", "д", "да"):
            new_code = cur_code + 1
            new_name = bump_patch_name(cur_name)

    if (new_code, new_name) != (cur_code, cur_name):
        update_versions(build_gradle, new_code, new_name)
        print(f"Updated app/build.gradle.kts -> versionName=\"{new_name}\", versionCode={new_code}")

    tag = f"v{new_name}"

    changelog_ru = list(args.changelog_ru)
    changelog_uk = list(args.changelog_uk)
    changelog_en = list(args.changelog_en)
    if not changelog_ru and not changelog_uk and not changelog_en:
        if not args.yes:
            note = input(f"\nShort changelog for {tag} (Enter for default): ").strip()
        else:
            note = ""
        if note:
            changelog_ru = [note]
            changelog_uk = [note]
            changelog_en = [note]
        else:
            changelog_ru = [f"Обновление {new_name}"]
            changelog_uk = [f"Оновлення {new_name}"]
            changelog_en = [f"Update {new_name}"]

    # Locate (or offer to create) local ECDSA P-256 update signing key
    env_sig_key = os.environ.get("UPDATE_SIGNING_KEY_PATH", "").strip()
    sig_key_path: Optional[Path] = args.private_key or (
        Path(env_sig_key).expanduser().resolve()
        if env_sig_key
        else (root / "release-signing" / "update_private_key.pem")
    )
    if not sig_key_path.is_file():
        if args.allow_unsigned:
            print(f"Warning: {sig_key_path} not found; proceeding unsigned (--allow-unsigned).")
            sig_key_path = None
        elif not args.yes:
            print(f"\nUpdate signing key not found at: {sig_key_path}")
            ans = input("Generate a new ECDSA P-256 signing keypair right now? [Y/n]: ").strip().lower()
            if ans in ("", "y", "yes", "д", "да"):
                keygen_py = root / "tools" / "generate_update_keys.py"
                run_cmd([sys.executable, str(keygen_py)], cwd=root)
            else:
                print(
                    "Aborted. Run `python3 tools/generate_update_keys.py` once before publishing.",
                    file=sys.stderr,
                )
                return 1
        else:
            print(
                f"Error: update signing key not found at {sig_key_path}.\n"
                "Run `python3 tools/generate_update_keys.py` once on your PC first (or pass --private-key).",
                file=sys.stderr,
            )
            return 1

    # Warn if UpdateTrust.kt still has an empty public key placeholder
    trust_file = root / "app" / "src" / "main" / "java" / "ua" / "ami" / "shiftplan" / "data" / "update" / "UpdateTrust.kt"
    if sig_key_path is not None and trust_file.is_file():
        trust_text = trust_file.read_text(encoding="utf-8")
        if re.search(r'const val PUBLIC_KEY_SPKI_BASE64: String = ""', trust_text):
            print(
                "\nWarning: UpdateTrust.kt PUBLIC_KEY_SPKI_BASE64 is still empty!\n"
                "Run `python3 tools/generate_update_keys.py` or paste release-signing/update_public_key.spki.b64 "
                "before building the APK so phones trust this key."
            )

    # Build APK (or reuse pre-built APK)
    if args.skip_build is not None:
        built_apk = args.skip_build.expanduser().resolve()
        if not built_apk.is_file():
            print(f"Error: APK not found: {built_apk}", file=sys.stderr)
            return 1
    else:
        try:
            build_env = os.environ.copy()
            if args.build_type == "release":
                build_env = resolve_signing_env(root, args.keystore)
            built_apk = build_apk(root, args.build_type, build_env)
            # Release the Gradle daemon immediately so it doesn't keep gigabytes of RAM occupied
            gradlew = root / ("gradlew.bat" if os.name == "nt" else "gradlew")
            if gradlew.is_file():
                subprocess.run([str(gradlew), "--stop"], cwd=str(root), stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except (RuntimeError, subprocess.CalledProcessError) as exc:
            print(f"Build error: {exc}", file=sys.stderr)
            return 1

    print(f"\nBuilt APK: {built_apk}")

    out_dir = root / "release_assets"
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="shiftplan_prev_") as tmp_str:
        tmp_dir = Path(tmp_str)
        old_specs = list(args.old_apk)
        if not args.dry_run:
            auto_prev = fetch_previous_release_apks(args.repo, new_code, tmp_dir, max_prev=args.max_prev)
            if auto_prev:
                print(f"Found {len(auto_prev)} previous release(s) on GitHub for delta patching.")
            old_specs.extend(auto_prev)

        # Deduplicate by versionCode
        seen_codes = set()
        deduped_old_specs = []
        for spec in old_specs:
            code = spec.split(":", 1)[0].strip()
            if code not in seen_codes:
                seen_codes.add(code)
                deduped_old_specs.append(spec)

        make_release_py = root / "tools" / "make_shiftplan_release.py"
        cmd = [
            sys.executable,
            str(make_release_py),
            "--repo",
            args.repo,
            "--tag",
            tag,
            "--version-code",
            str(new_code),
            "--version-name",
            new_name,
            "--new-apk",
            str(built_apk),
            "--out-dir",
            str(out_dir),
        ]
        for spec in deduped_old_specs:
            cmd.extend(["--old-apk", spec])
        for line in changelog_ru:
            cmd.extend(["--changelog-ru", line])
        for line in changelog_uk:
            cmd.extend(["--changelog-uk", line])
        for line in changelog_en:
            cmd.extend(["--changelog-en", line])

        content_file = args.content_json or (root / "content.json")
        if content_file.is_file():
            cmd.extend(["--content-json", str(content_file)])

        if sig_key_path is not None:
            cmd.extend(["--private-key", str(sig_key_path), "--require-signature"])
        for td in args.target_device:
            cmd.extend(["--target-device", td])

        run_cmd(cmd, cwd=root)

        if sig_key_path is not None and not (out_dir / "update-manifest.json.sig").is_file():
            print("Error: expected update-manifest.json.sig was not generated.", file=sys.stderr)
            return 1

    assets = sorted(p for p in out_dir.iterdir() if p.is_file())
    print("\nPrepared release assets:")
    for asset in assets:
        print(f"  - {asset.name} ({asset.stat().st_size / 1024:.1f} KB)")

    if args.dry_run:
        print(f"\nDry run complete. Files saved in {out_dir}")
        return 0

    notes = "\n".join(f"- {line}" for line in changelog_ru)
    if release_exists(args.repo, tag):
        print(f"\nRelease {tag} already exists on {args.repo}; updating assets...")
        run_cmd(
            ["gh", "release", "upload", tag, "--repo", args.repo, "--clobber"] + [str(a) for a in assets],
            cwd=root,
        )
    else:
        print(f"\nCreating GitHub Release {tag} on {args.repo}...")
        run_cmd(
            [
                "gh",
                "release",
                "create",
                tag,
                "--repo",
                args.repo,
                "--title",
                f"ShiftPlan {new_name}",
                "--notes",
                notes,
            ]
            + [str(a) for a in assets],
            cwd=root,
        )

    print(f"\nDone! Published: https://github.com/{args.repo}/releases/tag/{tag}")
    if args.target_device:
        print(f"Targeted release ONLY for device UUID(s): {', '.join(args.target_device)}")
        print(f"When verified, open it to everyone with: python tools/publish_release.py --promote {tag}")
    else:
        print("Phones will automatically detect this update from:")
        print(f"  https://github.com/{args.repo}/releases/latest/download/update-manifest.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
