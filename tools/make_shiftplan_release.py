#!/usr/bin/env python3
"""
ShiftPlan zero-server delta release generator (SPDF1\0 format).

Creates compact binary delta patches between already-signed old APK(s) and a
newly-signed release APK (signed with the SAME release keystore), generates
update-manifest.json for GitHub Releases, optionally references content.json,
and performs a full round-trip verification of every generated patch.

Usage example:
  python3 tools/make_shiftplan_release.py \
      --repo user/shiftplan \
      --tag v1.0.3 \
      --version-code 4 \
      --version-name 1.0.3 \
      --new-apk app/build/outputs/apk/release/app-release.apk \
      --old-apk 3:prev_apks/ShiftPlan-1.0.2.apk \
      --out-dir release_assets \
      --changelog-ru "Исправлен расчёт ночных" \
      --changelog-uk "Виправлено розрахунок нічних" \
      --changelog-en "Fixed night shift calculation" \
      --content-json content.json
"""

from __future__ import annotations

import argparse
import base64
import gzip
import hashlib
import io
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple

UUID_RE = re.compile(
    r"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
)


def parse_target_devices(raw_values: List[str]) -> List[str]:
    result: List[str] = []
    seen = set()
    for raw in raw_values:
        for part in raw.split(","):
            candidate = part.strip().lower()
            if not candidate:
                continue
            if not UUID_RE.match(candidate):
                raise ValueError(f"Invalid device UUID for --target-device: {candidate}")
            if candidate not in seen:
                seen.add(candidate)
                result.append(candidate)
    return result

MAGIC = b"SPDF1\x00"
FORMAT_VERSION = 1
CMD_END = 0x00
CMD_COPY = 0x01
CMD_DATA = 0x02

MAX_USEFUL_PATCH_RATIO = 0.70
MAX_DATA_CHUNK_BYTES = 1 * 1024 * 1024  # 1 MB per DATA opcode (client cap is 16 MB)


def sha256_bytes(data: bytes) -> bytes:
    return hashlib.sha256(data).digest()


def sha256_hex(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(64 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def build_block_index(old_data: bytes, block_size: int) -> Dict[bytes, List[int]]:
    """Indexes aligned blocks of old_data by SHA-1 prefix for fast match lookup."""
    index: Dict[bytes, List[int]] = {}
    limit = len(old_data) - block_size + 1
    for off in range(0, max(0, limit), block_size):
        key = hashlib.blake2b(old_data[off : off + block_size], digest_size=8).digest()
        bucket = index.get(key)
        if bucket is None:
            index[key] = [off]
        elif len(bucket) < 8:
            bucket.append(off)
    return index


def emit_data_chunks(out: io.BytesIO, data: bytes) -> None:
    pos = 0
    total = len(data)
    while pos < total:
        end = min(total, pos + MAX_DATA_CHUNK_BYTES)
        chunk = data[pos:end]
        out.write(bytes([CMD_DATA]))
        out.write(struct.pack(">I", len(chunk)))
        out.write(chunk)
        pos = end


def emit_copy(out: io.BytesIO, offset: int, length: int) -> None:
    while length > 0:
        part = min(length, 0xFFFF_FFFF)
        out.write(bytes([CMD_COPY]))
        out.write(struct.pack(">QI", offset, part))
        offset += part
        length -= part


def create_spdf_patch(old_data: bytes, new_data: bytes, block_size: int = 256) -> bytes:
    """Builds a compact SPDF1 binary delta patch from old_data -> new_data."""
    index = build_block_index(old_data, block_size)
    cmd_buf = io.BytesIO()
    literal = bytearray()

    old_len = len(old_data)
    new_len = len(new_data)
    pos = 0

    def flush_literal() -> None:
        if literal:
            emit_data_chunks(cmd_buf, bytes(literal))
            literal.clear()

    while pos < new_len:
        if pos + block_size <= new_len:
            window = new_data[pos : pos + block_size]
            key = hashlib.blake2b(window, digest_size=8).digest()
            candidates = index.get(key)
            if candidates:
                best_off = -1
                best_len = 0
                for cand in candidates:
                    if old_data[cand : cand + block_size] != window:
                        continue
                    match_len = block_size
                    # Extend match forward in chunks
                    while pos + match_len < new_len and cand + match_len < old_len:
                        step = min(4096, new_len - (pos + match_len), old_len - (cand + match_len))
                        if old_data[cand + match_len : cand + match_len + step] == new_data[pos + match_len : pos + match_len + step]:
                            match_len += step
                        else:
                            # Fine-grained byte extension inside differing chunk
                            base = match_len
                            for i in range(step):
                                if old_data[cand + base + i] == new_data[pos + base + i]:
                                    match_len += 1
                                else:
                                    break
                            break
                    if match_len > best_len:
                        best_len = match_len
                        best_off = cand
                if best_len >= block_size:
                    flush_literal()
                    emit_copy(cmd_buf, best_off, best_len)
                    pos += best_len
                    continue
        # Step forward by a small stride when no block match found
        step = min(16, new_len - pos)
        literal.extend(new_data[pos : pos + step])
        pos += step

    flush_literal()
    cmd_buf.write(bytes([CMD_END]))

    header = bytearray()
    header.extend(MAGIC)
    header.extend(struct.pack(">H", FORMAT_VERSION))
    header.extend(struct.pack(">Q", new_len))
    header.extend(sha256_bytes(new_data))

    compressed = gzip.compress(cmd_buf.getvalue(), compresslevel=9)
    return bytes(header) + compressed


def verify_spdf_patch(old_data: bytes, patch_bytes: bytes, expected_new_data: bytes) -> None:
    """Pure-Python verifier matching DeltaPatcher.kt byte-for-byte."""
    if patch_bytes[:6] != MAGIC:
        raise ValueError("Invalid SPDF1 magic")
    version = struct.unpack(">H", patch_bytes[6:8])[0]
    if version != FORMAT_VERSION:
        raise ValueError(f"Unsupported format version: {version}")
    expected_size = struct.unpack(">Q", patch_bytes[8:16])[0]
    expected_hash = patch_bytes[16:48]

    commands = io.BytesIO(gzip.decompress(patch_bytes[48:]))
    reconstructed = bytearray()
    while True:
        b = commands.read(1)
        if not b or b[0] == CMD_END:
            break
        op = b[0]
        if op == CMD_COPY:
            off, length = struct.unpack(">QI", commands.read(12))
            if off < 0 or length <= 0 or off + length > len(old_data):
                raise ValueError("Out-of-bounds COPY")
            reconstructed.extend(old_data[off : off + length])
        elif op == CMD_DATA:
            length = struct.unpack(">I", commands.read(4))[0]
            if length <= 0 or length > 16 * 1024 * 1024:
                raise ValueError(f"Invalid DATA length: {length}")
            reconstructed.extend(commands.read(length))
        else:
            raise ValueError(f"Unknown opcode: {op}")

    if len(reconstructed) != expected_size:
        raise ValueError(f"Size mismatch: {len(reconstructed)} != {expected_size}")
    if sha256_bytes(reconstructed) != expected_hash:
        raise ValueError("SHA-256 mismatch against header")
    if reconstructed != expected_new_data:
        raise ValueError("Reconstructed bytes differ from new APK")


def parse_old_apk_spec(spec: str) -> Tuple[int, Path]:
    if ":" not in spec:
        raise argparse.ArgumentTypeError("Expected format <fromVersionCode>:<path/to/old.apk>")
    code_str, path_str = spec.split(":", 1)
    try:
        code = int(code_str.strip())
    except ValueError as exc:
        raise argparse.ArgumentTypeError(f"Invalid versionCode: {code_str}") from exc
    path = Path(path_str.strip())
    if not path.is_file():
        raise argparse.ArgumentTypeError(f"Old APK not found: {path}")
    return code, path


def _extract_pub_der_from_private(private_key: Path) -> bytes:
    if shutil.which("openssl"):
        return subprocess.run(
            ["openssl", "ec", "-in", str(private_key), "-pubout", "-outform", "DER"],
            check=True,
            capture_output=True,
        ).stdout
    from cryptography.hazmat.primitives import serialization

    key = serialization.load_pem_private_key(private_key.read_bytes(), password=None)
    return key.public_key().public_bytes(
        encoding=serialization.Encoding.DER,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    )


def sign_file_ecdsa(file_path: Path, private_key: Path) -> str:
    """Signs file_path with SHA256withECDSA (ASN.1 DER) and returns Base64 signature."""
    if shutil.which("openssl"):
        sig_der = subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", str(private_key), "-binary", str(file_path)],
            check=True,
            capture_output=True,
        ).stdout
        return base64.b64encode(sig_der).decode("ascii")
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec

    key = serialization.load_pem_private_key(private_key.read_bytes(), password=None)
    sig_der = key.sign(file_path.read_bytes(), ec.ECDSA(hashes.SHA256()))
    return base64.b64encode(sig_der).decode("ascii")


def verify_file_ecdsa(file_path: Path, signature_b64: str, public_key_spki_b64: str) -> bool:
    """Verifies a Base64 ASN.1 DER SHA256withECDSA signature against a Base64 SPKI DER public key."""
    if not file_path.is_file() or not signature_b64.strip() or not public_key_spki_b64.strip():
        return False
    try:
        pub_der = base64.b64decode(public_key_spki_b64.strip())
        sig_der = base64.b64decode("".join(signature_b64.split()))
    except Exception:
        return False

    if shutil.which("openssl"):
        with tempfile.TemporaryDirectory(prefix="sp_verify_") as td:
            pub_path = Path(td) / "pub.der"
            sig_path = Path(td) / "sig.bin"
            pub_path.write_bytes(pub_der)
            sig_path.write_bytes(sig_der)
            res = subprocess.run(
                [
                    "openssl",
                    "dgst",
                    "-sha256",
                    "-verify",
                    str(pub_path),
                    "-keyform",
                    "DER",
                    "-signature",
                    str(sig_path),
                    str(file_path),
                ],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            return res.returncode == 0
    try:
        from cryptography.exceptions import InvalidSignature
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec

        pub_key = serialization.load_der_public_key(pub_der)
        pub_key.verify(sig_der, file_path.read_bytes(), ec.ECDSA(hashes.SHA256()))
        return True
    except (InvalidSignature, Exception):
        return False


def verify_bytes_ecdsa(data: bytes, signature_b64: str, public_key_spki_b64: str) -> bool:
    with tempfile.NamedTemporaryFile(delete=False) as tf:
        tmp = Path(tf.name)
        tf.write(data)
    try:
        return verify_file_ecdsa(tmp, signature_b64, public_key_spki_b64)
    finally:
        tmp.unlink(missing_ok=True)


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate ShiftPlan SPDF1 delta patches & manifest")
    parser.add_argument("--repo", required=True, help="GitHub repository slug, e.g. user/shiftplan")
    parser.add_argument("--tag", required=True, help="Release tag, e.g. v1.0.3")
    parser.add_argument("--version-code", type=int, required=True, help="New APK versionCode")
    parser.add_argument("--version-name", required=True, help="New APK versionName, e.g. 1.0.3")
    parser.add_argument("--min-supported", type=int, default=1, help="Minimum supported versionCode")
    parser.add_argument("--new-apk", type=Path, required=True, help="Path to signed new APK")
    parser.add_argument("--old-apk", action="append", default=[], help="Repeatable: <versionCode>:<path/to/old.apk>")
    parser.add_argument("--out-dir", type=Path, default=Path("release_assets"), help="Output directory")
    parser.add_argument("--block-size", type=int, default=256, help="Block size for delta indexing (default: 256)")
    parser.add_argument("--changelog-ru", action="append", default=[], help="Russian changelog line (repeatable)")
    parser.add_argument("--changelog-uk", action="append", default=[], help="Ukrainian changelog line (repeatable)")
    parser.add_argument("--changelog-en", action="append", default=[], help="English changelog line (repeatable)")
    parser.add_argument("--content-json", type=Path, default=None, help="Optional remote content.json to include")
    parser.add_argument(
        "--private-key",
        type=Path,
        default=None,
        help="Path to ECDSA P-256 private key PEM (default: env UPDATE_SIGNING_KEY_PATH or release-signing/update_private_key.pem)",
    )
    parser.add_argument(
        "--require-signature",
        action="store_true",
        help="Fail if no private signing key is available",
    )
    parser.add_argument(
        "--target-device",
        action="append",
        default=[],
        help="Restrict this release strictly to specific device UUID(s) (repeatable or comma-separated)",
    )
    args = parser.parse_args()

    try:
        target_device_uuids = parse_target_devices(args.target_device)
    except ValueError as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1

    if not args.new_apk.is_file():
        print(f"Error: new APK not found: {args.new_apk}", file=sys.stderr)
        return 1

    repo_root = Path(__file__).resolve().parent.parent
    env_key = os.environ.get("UPDATE_SIGNING_KEY_PATH", "").strip()
    private_key: Optional[Path] = args.private_key or (Path(env_key) if env_key else None)
    if private_key is None:
        candidate = repo_root / "release-signing" / "update_private_key.pem"
        if candidate.is_file():
            private_key = candidate
    if private_key is not None and not private_key.is_file():
        print(f"Error: private signing key not found: {private_key}", file=sys.stderr)
        return 1
    if private_key is None and args.require_signature:
        print(
            "Error: signing key is required. Run `python3 tools/generate_update_keys.py` once first.",
            file=sys.stderr,
        )
        return 1

    pub_spki_b64: Optional[str] = None
    if private_key is not None:
        pub_spki_b64 = base64.b64encode(_extract_pub_der_from_private(private_key)).decode("ascii")
        print(f"Signing enabled with key: {private_key}")
    else:
        print("Warning: no private signing key found — artifacts will be UNSIGNED (rejected by hardened clients).")

    repo = args.repo.strip().strip("/")
    base_url = f"https://github.com/{repo}/releases/download/{args.tag}"

    args.out_dir.mkdir(parents=True, exist_ok=True)
    full_apk_name = f"ShiftPlan-{args.version_name}.apk"
    full_apk_dest = args.out_dir / full_apk_name
    shutil.copy2(args.new_apk, full_apk_dest)

    new_bytes = args.new_apk.read_bytes()
    full_size = len(new_bytes)
    full_sha256 = sha256_bytes(new_bytes).hex()

    print(f"Full APK: {full_apk_name} ({full_size / (1024*1024):.2f} MB) sha256={full_sha256[:12]}...")

    patches_manifest = []
    for raw_spec in args.old_apk:
        from_code, old_path = parse_old_apk_spec(raw_spec)
        if from_code >= args.version_code:
            print(f"Skipping old APK v{from_code} (>= {args.version_code})")
            continue
        old_bytes = old_path.read_bytes()
        print(f"Generating patch {from_code} -> {args.version_code} from {old_path.name}...")
        patch_bytes = create_spdf_patch(old_bytes, new_bytes, block_size=args.block_size)
        verify_spdf_patch(old_bytes, patch_bytes, new_bytes)

        ratio = len(patch_bytes) / full_size if full_size else 1.0
        if ratio >= MAX_USEFUL_PATCH_RATIO:
            print(
                f"  Skipping patch {from_code}->{args.version_code}: "
                f"{len(patch_bytes)} B is {ratio*100:.1f}% of full APK (>= {MAX_USEFUL_PATCH_RATIO*100:.0f}%)"
            )
            continue

        patch_name = f"patch-{from_code}-to-{args.version_code}.spdf"
        patch_dest = args.out_dir / patch_name
        patch_dest.write_bytes(patch_bytes)
        patch_sha = sha256_bytes(patch_bytes).hex()
        patch_sig = ""
        if private_key is not None and pub_spki_b64 is not None:
            patch_sig = sign_file_ecdsa(patch_dest, private_key)
            if not verify_file_ecdsa(patch_dest, patch_sig, pub_spki_b64):
                print(f"Error: signature self-check failed for {patch_name}", file=sys.stderr)
                return 1
            (args.out_dir / f"{patch_name}.sig").write_text(patch_sig + "\n", encoding="utf-8")
        print(
            f"  Verified {patch_name}: {len(patch_bytes) / 1024:.1f} KB "
            f"({ratio*100:.1f}% of full APK)"
            + (" [signed]" if patch_sig else "")
        )
        entry = {
            "fromVersionCode": from_code,
            "url": f"{base_url}/{patch_name}",
            "sizeBytes": len(patch_bytes),
            "sha256": patch_sha,
        }
        if patch_sig:
            entry["signature"] = patch_sig
        patches_manifest.append(entry)

    changelog: Dict[str, List[str]] = {}
    if args.changelog_ru:
        changelog["ru"] = args.changelog_ru
    if args.changelog_uk:
        changelog["uk"] = args.changelog_uk
    if args.changelog_en:
        changelog["en"] = args.changelog_en

    content_desc: Optional[dict] = None
    if args.content_json is not None:
        if not args.content_json.is_file():
            print(f"Error: content JSON not found: {args.content_json}", file=sys.stderr)
            return 1
        content_data = json.loads(args.content_json.read_text(encoding="utf-8"))
        content_dest = args.out_dir / "content.json"
        shutil.copy2(args.content_json, content_dest)
        content_desc = {
            "version": int(content_data.get("version", 1)),
            "url": f"{base_url}/content.json",
            "sha256": sha256_hex(content_dest),
        }
        if private_key is not None and pub_spki_b64 is not None:
            content_sig = sign_file_ecdsa(content_dest, private_key)
            if not verify_file_ecdsa(content_dest, content_sig, pub_spki_b64):
                print("Error: signature self-check failed for content.json", file=sys.stderr)
                return 1
            (args.out_dir / "content.json.sig").write_text(content_sig + "\n", encoding="utf-8")
            content_desc["signature"] = content_sig

    manifest = {
        "latestVersionCode": args.version_code,
        "latestVersionName": args.version_name,
        "minSupportedVersionCode": args.min_supported,
        "changelog": changelog,
        "fullApkUrl": f"{base_url}/{full_apk_name}",
        "fullApkSizeBytes": full_size,
        "fullApkSha256": full_sha256,
        "patches": patches_manifest,
    }
    if content_desc is not None:
        manifest["content"] = content_desc
    if target_device_uuids:
        manifest["targetDeviceUuids"] = target_device_uuids
        print(f"Targeted release ONLY for device UUID(s): {', '.join(target_device_uuids)}")

    manifest_path = args.out_dir / "update-manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if private_key is not None and pub_spki_b64 is not None:
        manifest_sig = sign_file_ecdsa(manifest_path, private_key)
        if not verify_file_ecdsa(manifest_path, manifest_sig, pub_spki_b64):
            print("Error: signature self-check failed for update-manifest.json", file=sys.stderr)
            return 1
        manifest_sig_path = args.out_dir / "update-manifest.json.sig"
        manifest_sig_path.write_text(manifest_sig + "\n", encoding="utf-8")
        print(f"Signed and wrote {manifest_sig_path}")
    print(f"Wrote {manifest_path}")
    print("Upload all files in release_assets/ to your GitHub Release tag:", args.tag)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
