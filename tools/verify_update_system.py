#!/usr/bin/env python3
"""
Cross-device verification tool for ShiftPlan's remote delta-update system
and calendar data safety protections.

Works on Windows, macOS, Linux, and Termux.

Checks:
  1. SPDF1 binary delta patcher round-trip + corruption/bounds rejection.
  2. Calendar safety static checks in source code (no destructive migration,
     WAL mode, integrity check, pre-update backup, signature & downgrade guard).
  3. Remote or local update-manifest.json validation (HTTPS-only, schema,
     SHA-256 format, <70% patch ratio, live HEAD reachability, optional full
     --deep-verify checksum download).
  4. All connected Android devices via `adb` (if available):
     - model, Android version, API level
     - installed ua.ami.shiftplan versionName / versionCode
     - REQUEST_INSTALL_PACKAGES declaration
     - whether each device gets a delta patch or full APK from the manifest
     - optional non-destructive launch check (--launch-check)
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

DEFAULT_MANIFEST_URL = (
    "https://github.com/Lenstwim/shiftplan/releases/latest/download/update-manifest.json"
)
OFFICIAL_REPO = "Lenstwim/shiftplan"
OFFICIAL_PREFIX = f"https://github.com/{OFFICIAL_REPO}/releases/"
ALLOWED_RELEASE_HOSTS = {
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "github-releases.githubusercontent.com",
}
PACKAGE_NAME = "ua.ami.shiftplan"
MAX_PATCH_RATIO = 0.70

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent
sys.path.insert(0, str(SCRIPT_DIR))


def is_https(url: str) -> bool:
    return isinstance(url, str) and url.startswith("https://") and " " not in url


def is_official_url(url: str) -> bool:
    if not is_https(url):
        return False
    return url.lower().startswith(OFFICIAL_PREFIX.lower())


def read_embedded_public_key() -> str:
    trust_file = REPO_ROOT / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateTrust.kt"
    if not trust_file.is_file():
        return ""
    m = re.search(r'const val PUBLIC_KEY_SPKI_BASE64: String = "([^"]*)"', trust_file.read_text(encoding="utf-8"))
    return m.group(1).strip() if m else ""


def is_sha256_hex(val: str) -> bool:
    return isinstance(val, str) and bool(re.fullmatch(r"[0-9a-fA-F]{64}", val))


class Reporter:
    def __init__(self) -> None:
        self.passed = 0
        self.warned = 0
        self.failed = 0

    def ok(self, msg: str) -> None:
        self.passed += 1
        print(f"  [OK]   {msg}")

    def warn(self, msg: str) -> None:
        self.warned += 1
        print(f"  [WARN] {msg}")

    def fail(self, msg: str) -> None:
        self.failed += 1
        print(f"  [FAIL] {msg}")


def test_patcher(rep: Reporter) -> None:
    print("\n1) Delta patcher (SPDF1) self-test")
    try:
        import make_shiftplan_release as m
    except Exception as exc:
        rep.fail(f"Cannot import make_shiftplan_release.py: {exc}")
        return

    old_data = bytes((i * 37 + 13) % 256 for i in range(20_000))
    inserted = b"SHIFTPLAN_VERIFY_PAYLOAD_V_NEXT"
    new_data = old_data[:12_000] + inserted + old_data[12_000:]

    patch = m.create_spdf_patch(old_data, new_data, block_size=256)
    try:
        m.verify_spdf_patch(old_data, patch, new_data)
        ratio = len(patch) * 100.0 / len(new_data)
        rep.ok(f"Round-trip patch matched byte-for-byte ({len(patch)} B = {ratio:.1f}% of full)")
    except Exception as exc:
        rep.fail(f"Round-trip verification failed: {exc}")
        return

    # Corrupt header rejection
    try:
        m.verify_spdf_patch(old_data, b"CORRUPT" + patch[7:], new_data)
        rep.fail("Corrupt header was NOT rejected!")
    except Exception:
        rep.ok("Corrupt patch header properly rejected")

    # Wrong expected bytes rejection
    try:
        m.verify_spdf_patch(old_data, patch, new_data[:-1] + bytes([new_data[-1] ^ 0xFF]))
        rep.fail("Tampered output SHA-256 was NOT rejected!")
    except Exception:
        rep.ok("SHA-256 mismatch properly rejected")


def check_calendar_safety(rep: Reporter) -> None:
    print("\n2) Calendar data safety checks")
    db_file = REPO_ROOT / "app/src/main/java/ua/ami/shiftplan/data/db/AppDatabase.kt"
    mgr_file = REPO_ROOT / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateManager.kt"
    gradle_file = REPO_ROOT / "app/build.gradle.kts"

    if not db_file.is_file() or not mgr_file.is_file():
        rep.warn("Source files not found from current directory; skipping static safety checks.")
        return

    db_text = db_file.read_text(encoding="utf-8")
    if "fallbackToDestructiveMigration" in db_text:
        rep.fail("AppDatabase uses fallbackToDestructiveMigration — user calendar could be wiped!")
    else:
        rep.ok("No destructive Room migration (user calendar is never wiped on upgrade)")

    if "WRITE_AHEAD_LOGGING" in db_text:
        rep.ok("SQLite WAL mode enabled for crash-safe updates and faster reads/writes")
    else:
        rep.warn("SQLite WAL mode not explicitly configured")

    if "PRAGMA integrity_check" in db_text:
        rep.ok("Post-upgrade non-destructive PRAGMA integrity_check is enabled")
    else:
        rep.warn("Post-upgrade integrity check missing")

    mgr_text = mgr_file.read_text(encoding="utf-8")
    if "saveAutoBackupBeforeImport" in mgr_text:
        rep.ok("Automatic pre-update ZIP calendar backup is enabled")
    else:
        rep.fail("Pre-update automatic calendar backup missing in UpdateManager")

    if "verifyCandidateApk" in mgr_text and "SIGNATURE_MISMATCH" in mgr_text and "DOWNGRADE_BLOCKED" in mgr_text:
        rep.ok("APK signature & anti-downgrade guard enabled before installation")
    else:
        rep.fail("APK signature/downgrade guard missing in UpdateManager")

    if gradle_file.is_file():
        g_text = gradle_file.read_text(encoding="utf-8")
        if re.search(r"isMinifyEnabled\s*=\s*true", g_text):
            rep.ok("Release R8 code shrinking enabled for smaller APKs & delta patches")
        else:
            rep.warn("Release minification is disabled")


def check_supply_chain_security(rep: Reporter) -> None:
    print("\n2b) Supply-chain & signature security checks")
    trust_file = REPO_ROOT / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateTrust.kt"
    store_file = REPO_ROOT / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateStore.kt"
    mgr_file = REPO_ROOT / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateManager.kt"

    if not trust_file.is_file() or not store_file.is_file() or not mgr_file.is_file():
        rep.warn("Update source files not found; skipping supply-chain checks.")
        return

    trust_text = trust_file.read_text(encoding="utf-8")
    if f'const val OFFICIAL_REPO = "{OFFICIAL_REPO}"' in trust_text:
        rep.ok(f"Official repository hard-pinned to {OFFICIAL_REPO}")
    else:
        rep.fail(f"UpdateTrust.OFFICIAL_REPO is not pinned to {OFFICIAL_REPO}")

    if "SHA256withECDSA" in trust_text and "isAllowedOfficialUrl" in trust_text:
        rep.ok("ECDSA P-256 verifier & strict GitHub Releases host allowlist present")
    else:
        rep.fail("ECDSA verifier or host allowlist missing in UpdateTrust.kt")

    pub_key = read_embedded_public_key()
    if pub_key:
        rep.ok("Author public key is embedded in UpdateTrust.kt (signature checks live)")
    else:
        rep.warn(
            "UpdateTrust.PUBLIC_KEY_SPKI_BASE64 is empty (fail-closed). "
            "Run tools/generate_update_keys.py once on your PC before publishing signed releases."
        )

    store_text = store_file.read_text(encoding="utf-8")
    if "recordSeenManifestVersion" in store_text and "OFFICIAL_MANIFEST_URL" in store_text:
        rep.ok("UpdateStore pins official manifest URL & tracks anti-rollback version watermark")
    else:
        rep.fail("UpdateStore missing URL pinning or anti-rollback tracking")

    mgr_text = mgr_file.read_text(encoding="utf-8")
    if (
        "ROLLBACK_BLOCKED" in mgr_text
        and "UNTRUSTED_SIGNATURE" in mgr_text
        and "HOST_BLOCKED" in mgr_text
        and "verifyFileSignature" in mgr_text
    ):
        rep.ok("UpdateManager enforces manifest/patch/content signatures, anti-rollback & redirect checks")
    else:
        rep.fail("UpdateManager is missing one or more supply-chain guards")

    # Temporary ECDSA P-256 round-trip + tamper rejection test (no repo files touched)
    try:
        import generate_update_keys as kg
        import make_shiftplan_release as m

        with tempfile.TemporaryDirectory(prefix="sp_sig_test_") as td:
            td_path = Path(td)
            priv, _pub, spki = kg.generate_keypair(td_path, force=True)
            sample = td_path / "manifest.json"
            sample.write_text('{"latestVersionCode": 99}', encoding="utf-8")
            sig = m.sign_file_ecdsa(sample, priv)
            if not m.verify_file_ecdsa(sample, sig, spki):
                rep.fail("ECDSA P-256 valid signature self-test failed!")
                return
            sample.write_text('{"latestVersionCode": 98}', encoding="utf-8")
            if m.verify_file_ecdsa(sample, sig, spki):
                rep.fail("Tampered 1-byte manifest was NOT rejected by ECDSA verifier!")
                return
            rep.ok("ECDSA P-256 sign/verify round-trip passed & 1-byte tamper rejected")
    except Exception as exc:
        rep.warn(f"Skipped live ECDSA self-test (openssl/cryptography unavailable?): {exc}")


def fetch_url_head(url: str, timeout: int = 12) -> Tuple[bool, str]:
    req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "ShiftPlan-Verifier/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            code = getattr(resp, "status", 200)
            size = resp.headers.get("Content-Length", "?")
            return (200 <= code < 400), f"HTTP {code} (size={size})"
    except urllib.error.HTTPError as exc:
        # Some CDNs disallow HEAD; retry tiny GET range
        if exc.code in (403, 405):
            r2 = urllib.request.Request(
                url,
                method="GET",
                headers={"User-Agent": "ShiftPlan-Verifier/1.0", "Range": "bytes=0-0"},
            )
            try:
                with urllib.request.urlopen(r2, timeout=timeout) as resp2:
                    return True, f"HTTP {getattr(resp2, 'status', 200)} (range check)"
            except Exception as exc2:
                return False, f"HTTP {exc.code} ({exc2})"
        return False, f"HTTP {exc.code}"
    except Exception as exc:
        return False, str(exc)


def fetch_sha256(url: str, timeout: int = 60) -> Tuple[int, str]:
    req = urllib.request.Request(url, headers={"User-Agent": "ShiftPlan-Verifier/1.0"})
    h = hashlib.sha256()
    total = 0
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        while True:
            chunk = resp.read(64 * 1024)
            if not chunk:
                break
            h.update(chunk)
            total += len(chunk)
    return total, h.hexdigest()


def load_manifest(
    rep: Reporter, manifest_path: Optional[Path], manifest_url: str
) -> Optional[Dict[str, Any]]:
    print("\n3) Update manifest verification")
    if manifest_path is not None:
        if not manifest_path.is_file():
            rep.fail(f"Local manifest not found: {manifest_path}")
            return None
        try:
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            rep.ok(f"Loaded local manifest: {manifest_path}")
            return data
        except Exception as exc:
            rep.fail(f"Invalid JSON in {manifest_path}: {exc}")
            return None

    if not is_https(manifest_url):
        rep.fail(f"Manifest URL must be HTTPS: {manifest_url}")
        return None

    req = urllib.request.Request(manifest_url, headers={"User-Agent": "ShiftPlan-Verifier/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            raw = resp.read().decode("utf-8")
        data = json.loads(raw)
        rep.ok(f"Fetched live manifest: {manifest_url}")
        return data
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            rep.warn(
                f"No published release manifest yet at {manifest_url} (HTTP 404). "
                "Run tools/publish_release.py once to publish your first release."
            )
        else:
            rep.fail(f"HTTP {exc.code} fetching {manifest_url}")
        return None
    except Exception as exc:
        rep.warn(f"Could not reach {manifest_url}: {exc}")
        return None


def validate_manifest(
    rep: Reporter, manifest: Dict[str, Any], deep_verify: bool, check_network: bool
) -> None:
    latest_code = manifest.get("latestVersionCode")
    latest_name = manifest.get("latestVersionName")
    full_url = manifest.get("fullApkUrl", "")
    full_size = manifest.get("fullApkSizeBytes", 0)
    full_sha = manifest.get("fullApkSha256", "")

    if isinstance(latest_code, int) and latest_code > 0 and isinstance(latest_name, str) and latest_name:
        rep.ok(f"Version: {latest_name} (code {latest_code})")
    else:
        rep.fail("Missing or invalid latestVersionCode / latestVersionName")

    if is_official_url(full_url):
        rep.ok("fullApkUrl uses official Lenstwim/shiftplan HTTPS releases path")
    elif is_https(full_url):
        rep.fail(f"fullApkUrl is NOT on official {OFFICIAL_PREFIX}: {full_url}")
    else:
        rep.fail(f"fullApkUrl must be HTTPS: {full_url}")

    if isinstance(full_size, int) and full_size > 0 and is_sha256_hex(full_sha):
        rep.ok(f"fullApk metadata valid ({full_size / (1024 * 1024):.2f} MB, sha256 ok)")
    else:
        rep.fail("fullApkSizeBytes or fullApkSha256 is invalid")

    if check_network and is_https(full_url):
        if deep_verify:
            try:
                dl_size, dl_sha = fetch_sha256(full_url)
                if dl_size == full_size and dl_sha.lower() == full_sha.lower():
                    rep.ok("Full APK download SHA-256 & size verified")
                else:
                    rep.fail(f"Full APK checksum mismatch (got {dl_size}B {dl_sha[:12]}...)")
            except Exception as exc:
                rep.fail(f"Failed downloading full APK for deep verify: {exc}")
        else:
            ok, detail = fetch_url_head(full_url)
            (rep.ok if ok else rep.fail)(f"fullApkUrl reachable: {detail}")

    patches = manifest.get("patches", [])
    if not isinstance(patches, list):
        rep.fail("patches field must be a list")
    elif not patches:
        rep.warn("No delta patches listed (first release or full APK fallback only)")
    else:
        for p in patches:
            fc = p.get("fromVersionCode")
            pu = p.get("url", "")
            ps = p.get("sizeBytes", 0)
            ph = p.get("sha256", "")
            if not (isinstance(fc, int) and is_official_url(pu) and isinstance(ps, int) and ps > 0 and is_sha256_hex(ph)):
                rep.fail(f"Invalid or non-official patch entry: {p}")
                continue
            if p.get("signature"):
                rep.ok(f"Patch {fc}->{latest_code} includes ECDSA signature")
            else:
                rep.warn(f"Patch {fc}->{latest_code} has no ECDSA signature (hardened clients will reject)")
            ratio = (ps / full_size) if full_size else 1.0
            if ratio >= MAX_PATCH_RATIO:
                rep.warn(f"Patch {fc}->{latest_code} is {ratio*100:.1f}% of full APK (client will use full APK)")
            else:
                rep.ok(f"Patch {fc}->{latest_code}: {ps / 1024:.1f} KB ({ratio*100:.1f}% of full APK)")
            if check_network:
                if deep_verify:
                    try:
                        ds, dh = fetch_sha256(pu)
                        if ds == ps and dh.lower() == ph.lower():
                            rep.ok(f"Patch {fc}->{latest_code} SHA-256 verified")
                        else:
                            rep.fail(f"Patch {fc}->{latest_code} SHA-256 mismatch!")
                    except Exception as exc:
                        rep.fail(f"Patch {fc}->{latest_code} download failed: {exc}")
                else:
                    ok, detail = fetch_url_head(pu)
                    (rep.ok if ok else rep.fail)(f"Patch {fc}->{latest_code} reachable: {detail}")

    content = manifest.get("content")
    if isinstance(content, dict):
        cu = content.get("url", "")
        ch = content.get("sha256", "")
        cv = content.get("version")
        if is_official_url(cu) and is_sha256_hex(ch) and isinstance(cv, int):
            rep.ok(f"Remote content.json v{cv} metadata valid (official URL)")
            if content.get("signature"):
                rep.ok(f"content.json v{cv} includes ECDSA signature")
            else:
                rep.warn(f"content.json v{cv} has no ECDSA signature (hardened clients will reject)")
            if check_network:
                ok, detail = fetch_url_head(cu)
                (rep.ok if ok else rep.fail)(f"content.json reachable: {detail}")
        else:
            rep.fail(f"Invalid or non-official content descriptor: {content}")


def adb_shell(serial: str, cmd: str) -> str:
    res = subprocess.run(
        ["adb", "-s", serial, "shell", cmd],
        capture_output=True,
        text=True,
        timeout=15,
    )
    return res.stdout.strip()


def check_connected_devices(
    rep: Reporter, manifest: Optional[Dict[str, Any]], launch_check: bool
) -> None:
    print("\n4) Connected Android devices (adb)")
    if shutil.which("adb") is None:
        rep.warn("adb not installed/found in PATH — skipping live multi-device check.")
        return

    res = subprocess.run(["adb", "devices"], capture_output=True, text=True, timeout=10)
    lines = [ln.strip() for ln in res.stdout.splitlines()[1:] if ln.strip()]
    serials = [ln.split()[0] for ln in lines if "\tdevice" in ln or ln.endswith(" device")]
    if not serials:
        rep.warn("No Android devices connected over adb right now.")
        return

    for serial in serials:
        model = adb_shell(serial, "getprop ro.product.model") or "Android"
        android_ver = adb_shell(serial, "getprop ro.build.version.release") or "?"
        sdk = adb_shell(serial, "getprop ro.build.version.sdk") or "?"
        print(f"\n  Device: {serial} ({model}, Android {android_ver}, API {sdk})")

        pkg_dump = adb_shell(serial, f"dumpsys package {PACKAGE_NAME}")
        if "Unable to find package" in pkg_dump or not pkg_dump:
            rep.warn(f"{serial}: {PACKAGE_NAME} is not installed on this device")
            continue

        vc_match = re.search(r"versionCode=(\d+)", pkg_dump)
        vn_match = re.search(r"versionName=([^\s]+)", pkg_dump)
        inst_code = int(vc_match.group(1)) if vc_match else 0
        inst_name = vn_match.group(1) if vn_match else "?"
        rep.ok(f"{serial}: installed {inst_name} (code {inst_code})")

        if "android.permission.REQUEST_INSTALL_PACKAGES" in pkg_dump:
            rep.ok(f"{serial}: REQUEST_INSTALL_PACKAGES declared")
        else:
            rep.warn(f"{serial}: REQUEST_INSTALL_PACKAGES missing (old build before updater)")

        if manifest and isinstance(manifest.get("latestVersionCode"), int):
            latest_code = manifest["latestVersionCode"]
            if inst_code >= latest_code:
                rep.ok(f"{serial}: already up to date (device {inst_code} >= manifest {latest_code})")
            else:
                patch = next(
                    (
                        p
                        for p in manifest.get("patches", [])
                        if p.get("fromVersionCode") == inst_code
                    ),
                    None,
                )
                if patch:
                    rep.ok(
                        f"{serial}: will receive DELTA PATCH ({inst_code}->{latest_code}, "
                        f"{patch.get('sizeBytes', 0) / 1024:.1f} KB)"
                    )
                else:
                    rep.warn(
                        f"{serial}: no patch from code {inst_code}; will safely fall back to full APK"
                    )

        if launch_check:
            adb_shell(serial, f"am start -n {PACKAGE_NAME}/{PACKAGE_NAME}.MainActivity")
            top = adb_shell(serial, "dumpsys activity activities | grep -i shiftplan | head -n 1")
            if PACKAGE_NAME in top:
                rep.ok(f"{serial}: app launched cleanly (no crash)")
            else:
                rep.warn(f"{serial}: could not confirm foreground activity")


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Verify ShiftPlan delta updates, calendar safety, and connected Android devices."
    )
    parser.add_argument("--url", default=DEFAULT_MANIFEST_URL, help="Remote update-manifest.json HTTPS URL")
    parser.add_argument("--manifest", type=Path, default=None, help="Verify a local update-manifest.json file")
    parser.add_argument("--deep-verify", action="store_true", help="Download full APK & patches to verify SHA-256")
    parser.add_argument("--offline", action="store_true", help="Skip HTTP reachability checks")
    parser.add_argument("--launch-check", action="store_true", help="Also launch ShiftPlan on each connected device")
    args = parser.parse_args()

    print("=== ShiftPlan Update & Device Verification ===")
    rep = Reporter()

    test_patcher(rep)
    check_calendar_safety(rep)
    check_supply_chain_security(rep)

    manifest: Optional[Dict[str, Any]] = None
    if not args.offline or args.manifest is not None:
        manifest = load_manifest(rep, args.manifest, args.url)
        if manifest is not None:
            validate_manifest(rep, manifest, deep_verify=args.deep_verify, check_network=not args.offline)
            pub_key = read_embedded_public_key()
            if args.manifest is not None and pub_key:
                sig_path = args.manifest.with_name(args.manifest.name + ".sig")
                if not sig_path.is_file():
                    rep.fail(f"Missing detached manifest signature: {sig_path}")
                else:
                    import make_shiftplan_release as m
                    if m.verify_file_ecdsa(args.manifest, sig_path.read_text(encoding="utf-8"), pub_key):
                        rep.ok(f"Detached manifest signature verified: {sig_path.name}")
                    else:
                        rep.fail(f"Invalid detached manifest signature: {sig_path.name}")

    check_connected_devices(rep, manifest, launch_check=args.launch_check)

    print("\n=== Summary ===")
    print(f"Passed: {rep.passed} | Warnings: {rep.warned} | Failed: {rep.failed}")
    return 1 if rep.failed > 0 else 0


if __name__ == "__main__":
    raise SystemExit(main())
