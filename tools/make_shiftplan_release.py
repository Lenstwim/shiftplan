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
import gzip
import hashlib
import io
import json
import os
import shutil
import struct
import sys
from pathlib import Path
from typing import Dict, List, Optional, Tuple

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
                            for i in range(step):
                                if old_data[cand + match_len + i] == new_data[pos + match_len + i]:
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
    if sha256_bytes(bytes(reconstructed)) != expected_hash:
        raise ValueError("SHA-256 mismatch against header")
    if bytes(reconstructed) != expected_new_data:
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
    args = parser.parse_args()

    if not args.new_apk.is_file():
        print(f"Error: new APK not found: {args.new_apk}", file=sys.stderr)
        return 1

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
        print(f"  Verified {patch_name}: {len(patch_bytes) / 1024:.1f} KB ({ratio*100:.1f}% of full APK)")
        patches_manifest.append(
            {
                "fromVersionCode": from_code,
                "url": f"{base_url}/{patch_name}",
                "sizeBytes": len(patch_bytes),
                "sha256": patch_sha,
            }
        )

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

    manifest_path = args.out_dir / "update-manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {manifest_path}")
    print("Upload all files in release_assets/ to your GitHub Release tag:", args.tag)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
