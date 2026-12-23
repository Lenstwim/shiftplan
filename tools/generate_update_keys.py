#!/usr/bin/env python3
"""
Generate an ECDSA P-256 (prime256v1) signing keypair for ShiftPlan updates.

What it creates:
  - release-signing/update_private_key.pem     (KEEP SECRET! Never commit to Git.)
  - release-signing/update_public_key.spki.b64 (Base64 SPKI DER public key)

And automatically embeds the public key into:
  app/src/main/java/ua/ami/shiftplan/data/update/UpdateTrust.kt

Uses the system `openssl` CLI (zero Python dependencies) with a fallback to the
Python `cryptography` package if `openssl` is not installed.
"""

from __future__ import annotations

import argparse
import base64
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Tuple


def repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def generate_with_openssl(private_path: Path) -> str:
    subprocess.run(
        [
            "openssl",
            "ecparam",
            "-name",
            "prime256v1",
            "-genkey",
            "-noout",
            "-out",
            str(private_path),
        ],
        check=True,
    )
    pub_der = subprocess.run(
        [
            "openssl",
            "ec",
            "-in",
            str(private_path),
            "-pubout",
            "-outform",
            "DER",
        ],
        check=True,
        capture_output=True,
    ).stdout
    return base64.b64encode(pub_der).decode("ascii")


def generate_with_cryptography(private_path: Path) -> str:
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import ec

    key = ec.generate_private_key(ec.SECP256R1())
    priv_pem = key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.TraditionalOpenSSL,
        encryption_algorithm=serialization.NoEncryption(),
    )
    private_path.write_bytes(priv_pem)
    pub_der = key.public_key().public_bytes(
        encoding=serialization.Encoding.DER,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    )
    return base64.b64encode(pub_der).decode("ascii")


def extract_public_key_spki(private_path: Path) -> str:
    if shutil.which("openssl"):
        pub_der = subprocess.run(
            ["openssl", "ec", "-in", str(private_path), "-pubout", "-outform", "DER"],
            check=True,
            capture_output=True,
        ).stdout
        return base64.b64encode(pub_der).decode("ascii")
    from cryptography.hazmat.primitives import serialization

    key = serialization.load_pem_private_key(private_path.read_bytes(), password=None)
    pub_der = key.public_key().public_bytes(
        encoding=serialization.Encoding.DER,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    )
    return base64.b64encode(pub_der).decode("ascii")


def generate_keypair(out_dir: Path, force: bool = False) -> Tuple[Path, Path, str]:
    out_dir.mkdir(parents=True, exist_ok=True)
    private_path = out_dir / "update_private_key.pem"
    public_path = out_dir / "update_public_key.spki.b64"

    if private_path.exists() and not force:
        raise FileExistsError(
            f"Private key already exists at {private_path}.\n"
            "Refusing to overwrite it (existing phones trust this key!). "
            "Pass --force only if you intentionally want a brand-new key."
        )

    if shutil.which("openssl"):
        spki_b64 = generate_with_openssl(private_path)
    else:
        try:
            spki_b64 = generate_with_cryptography(private_path)
        except ImportError as exc:
            raise RuntimeError(
                "Neither `openssl` CLI nor Python `cryptography` package is available."
            ) from exc

    if os.name != "nt":
        try:
            os.chmod(private_path, 0o600)
        except OSError:
            pass

    public_path.write_text(spki_b64 + "\n", encoding="utf-8")
    return private_path, public_path, spki_b64


def patch_update_trust(trust_file: Path, spki_b64: str) -> None:
    if not trust_file.is_file():
        raise FileNotFoundError(f"UpdateTrust.kt not found: {trust_file}")
    content = trust_file.read_text(encoding="utf-8")
    pattern = r'(const val PUBLIC_KEY_SPKI_BASE64: String = ")[^"]*(")'
    if not re.search(pattern, content):
        raise RuntimeError(f"Could not find PUBLIC_KEY_SPKI_BASE64 constant in {trust_file}")
    updated = re.sub(pattern, rf"\g<1>{spki_b64}\g<2>", content, count=1)
    trust_file.write_text(updated, encoding="utf-8")


def main() -> int:
    root = repo_root()
    parser = argparse.ArgumentParser(
        description="Generate ECDSA P-256 update signing keys for ShiftPlan."
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=root / "release-signing",
        help="Directory to store update_private_key.pem (default: ./release-signing)",
    )
    parser.add_argument(
        "--trust-file",
        type=Path,
        default=root / "app/src/main/java/ua/ami/shiftplan/data/update/UpdateTrust.kt",
        help="Path to UpdateTrust.kt to embed the public key into",
    )
    parser.add_argument(
        "--no-patch",
        action="store_true",
        help="Do not modify UpdateTrust.kt automatically",
    )
    parser.add_argument(
        "--force",
        action="store_true",
        help="Overwrite an existing private key (CAUTION: breaks trust for existing installs)",
    )
    args = parser.parse_args()

    try:
        private_path, public_path, spki_b64 = generate_keypair(args.out_dir, force=args.force)
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1

    print(f"Created PRIVATE key (KEEP SECRET, gitignored): {private_path}")
    print(f"Created PUBLIC key (SPKI DER Base64):          {public_path}")

    if not args.no_patch:
        try:
            patch_update_trust(args.trust_file, spki_b64)
            print(f"Embedded public key into: {args.trust_file}")
        except Exception as exc:
            print(f"Warning: could not update UpdateTrust.kt automatically: {exc}", file=sys.stderr)
            print(f"Paste this value into PUBLIC_KEY_SPKI_BASE64:\n{spki_b64}")

    print("\nNext steps:")
    print("  1. Back up release-signing/update_private_key.pem in a safe place (NOT GitHub!).")
    print("  2. Commit the updated UpdateTrust.kt (public key only) and rebuild your next APK.")
    print("  3. Run tools/publish_release.py — it will sign every manifest, patch, and content.json automatically.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
