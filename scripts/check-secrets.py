#!/usr/bin/env python3
"""Zero-dependency secret & forbidden-file scanner for Git hooks, CI, and agent guards.

Modes:
  --staged          Scan staged files & staged diff (default for pre-commit)
  --all             Scan all tracked files in the repository (for CI / audits)
  --dir PATH        Scan all files recursively under an arbitrary directory (e.g. staged SDK tree)
  --text-stdin      Scan plain text passed on stdin (for commit messages / CLI args)
  --check-path PATH Check whether a file path is a forbidden secret artifact
  --self-test       Run built-in true-positive and false-positive verification tests
"""

from __future__ import annotations

import argparse
import fnmatch
import io
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path

FORBIDDEN_FILENAME_PATTERNS = [
    ".env",
    ".env.*",
    "*.pem",
    "*.p12",
    "*.p8",
    "*.key",
    "*.keystore",
    "*.jks",
    "*.mobileprovision",
    "AuthKey_*.p8",
    "GoogleService-Info.plist",
    "google-services.json",
    "*service-account*.json",
    "*service_account*.json",
    "*credentials*.json",
    "id_rsa",
    "id_rsa.*",
    "id_ed25519",
    "id_ed25519.*",
    "*.secret",
    "*.secrets",
]

ALLOWED_FILENAME_EXCEPTIONS = {
    ".env.example",
    ".env.sample",
    ".env.template",
}

FORBIDDEN_DIR_SEGMENTS = {
    ".secrets",
}

MAX_STAGED_FILE_BYTES = 5 * 1024 * 1024  # 5 MiB guard against accidental binaries
MAX_ZIP_ENTRIES = 256
MAX_ZIP_ENTRY_BYTES = 10 * 1024 * 1024  # 10 MiB per member
MAX_ZIP_TOTAL_BYTES = 32 * 1024 * 1024  # 32 MiB total decompressed per archive
MAX_ZIP_DEPTH = 3

# Paths that may legitimately discuss secret patterns (e.g., this scanner itself).
CONTENT_SCAN_ALLOWLIST = {
    "scripts/check-secrets.py",
    ".agents/hooks/secret-guard.py",
    ".gitleaks.toml",
}

GENERIC_PLACEHOLDER_RE = re.compile(
    r"(?i)(your[_-]?|example|placeholder|changeme|dummy|fake|test[_-]?key|redacted|replace[_-]?me|xxx+|\*\*\*|<[^>]+>|\$\{?[A-Z0-9_]+\}?)"
)
STRICT_TEMPLATE_RE = re.compile(
    r"(?i)(your[_-]|placeholder|replace[_-]?me|x{6,}|0{8,}|<[^>]+>|\$\{?[A-Z0-9_]+\}?)"
)

# High-confidence secret patterns (name, compiled regex).
SECRET_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    ("Private Key Header", re.compile(r"-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP |ENCRYPTED )?PRIVATE KEY-----")),
    ("AWS Access Key ID", re.compile(r"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b")),
    ("GitHub Token", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{30,}\b")),
    ("GitHub Fine-Grained PAT", re.compile(r"\bgithub_pat_[A-Za-z0-9_]{30,}\b")),
    ("Anthropic API Key", re.compile(r"\bsk-ant-[A-Za-z0-9_-]{20,}\b")),
    ("OpenAI / Secret API Key", re.compile(r"\bsk-(?:proj-|live-|svcacct-)?[A-Za-z0-9_-]{32,}\b")),
    ("Google API Key", re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("Slack Token", re.compile(r"\bxox[baprs]-[0-9A-Za-z-]{10,}\b")),
    ("Stripe Secret Key", re.compile(r"\b(?:sk|rk)_live_[0-9A-Za-z]{20,}\b")),
    ("Mapbox Secret Token", re.compile(r"\bsk\.eyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}\b")),
    ("Firecrawl API Key", re.compile(r"\bfc-[a-f0-9]{32}\b")),
    ("Supabase Service/Anon JWT", re.compile(r"\beyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9\.[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}\b")),
    ("Generic Secret Assignment", re.compile(
        r"""(?i)(?:\b|_)(?:api[_-]?key|api[_-]?secret|client[_-]?secret|access[_-]?token|refresh[_-]?token|private[_-]?key|secret[_-]?key|service[_-]?role[_-]?key|database[_-]?url|db[_-]?password|password)\b\s*[:=]\s*["']([^"'\s]{16,})["']"""
    )),
    ("Unquoted Env Secret Assignment", re.compile(
        r"""^\s*(?:export\s+)?[A-Z0-9_]*(?:API_KEY|API_SECRET|CLIENT_SECRET|ACCESS_TOKEN|REFRESH_TOKEN|PRIVATE_KEY|SECRET_KEY|SERVICE_ROLE_KEY|DB_PASSWORD)\s*=\s*([A-Za-z0-9/+_.:=-]{20,})\s*$"""
    )),
]


def normalize_rel_path(rel_path: str) -> str:
    norm = rel_path.replace("\\", "/")
    while norm.startswith("./"):
        norm = norm[2:]
    return norm.lstrip("/")


def is_forbidden_path(rel_path: str) -> str | None:
    norm = normalize_rel_path(rel_path)
    parts = [p for p in norm.split("/") if p]
    if not parts:
        return None
    name = parts[-1]
    if name in ALLOWED_FILENAME_EXCEPTIONS:
        return None
    for seg in parts[:-1]:
        if seg in FORBIDDEN_DIR_SEGMENTS:
            return f"Forbidden secret directory '{seg}' in path: {norm}"
    for pattern in FORBIDDEN_FILENAME_PATTERNS:
        if fnmatch.fnmatch(name, pattern):
            return f"Forbidden secret filename matching '{pattern}': {norm}"
    return None


def scan_text(text: str, source_label: str = "<stdin>") -> list[str]:
    findings: list[str] = []
    for lineno, line in enumerate(text.splitlines(), start=1):
        if "secret-scan:ignore" in line or "gitleaks:allow" in line:
            continue
        for rule_name, regex in SECRET_PATTERNS:
            for match in regex.finditer(line):
                candidate = match.group(1) if match.lastindex else match.group(0)
                if rule_name in ("Generic Secret Assignment", "Unquoted Env Secret Assignment"):
                    if GENERIC_PLACEHOLDER_RE.search(candidate):
                        continue
                elif rule_name != "Private Key Header" and STRICT_TEMPLATE_RE.search(candidate):
                    continue
                redacted = candidate[:6] + "…" + candidate[-4:] if len(candidate) > 14 else "***"
                findings.append(f"{source_label}:{lineno}: [{rule_name}] matched '{redacted}'")
    return findings


def scan_zip_bytes(raw: bytes, source_label: str, depth: int = 0) -> list[str]:
    findings: list[str] = []
    if depth > MAX_ZIP_DEPTH:
        return [f"{source_label}: ZIP nesting exceeds maximum depth {MAX_ZIP_DEPTH}"]
    try:
        zf = zipfile.ZipFile(io.BytesIO(raw), "r")
    except zipfile.BadZipFile as exc:
        return [f"{source_label}: Invalid ZIP archive ({exc})"]

    with zf:
        infos = zf.infolist()
        if len(infos) > MAX_ZIP_ENTRIES:
            return [f"{source_label}: ZIP contains {len(infos)} entries (limit {MAX_ZIP_ENTRIES})"]

        total_read = 0
        for info in infos:
            if info.is_dir():
                continue
            member_label = f"{source_label}!{info.filename}"
            path_err = is_forbidden_path(info.filename)
            if path_err:
                findings.append(f"{member_label}: {path_err}")
                continue
            if info.flag_bits & 0x1:
                findings.append(f"{member_label}: Encrypted ZIP entry cannot be secret-scanned")
                continue
            if info.file_size > MAX_ZIP_ENTRY_BYTES:
                findings.append(f"{member_label}: ZIP entry exceeds size limit ({info.file_size} B)")
                continue

            try:
                with zf.open(info, "r") as member:
                    member_bytes = member.read(MAX_ZIP_ENTRY_BYTES + 1)
            except (RuntimeError, zipfile.BadZipFile, OSError) as exc:
                findings.append(f"{member_label}: Failed reading ZIP entry ({exc})")
                continue

            if len(member_bytes) > MAX_ZIP_ENTRY_BYTES:
                findings.append(f"{member_label}: Decompressed ZIP entry exceeds {MAX_ZIP_ENTRY_BYTES} B limit")
                continue

            total_read += len(member_bytes)
            if total_read > MAX_ZIP_TOTAL_BYTES:
                findings.append(f"{source_label}: Total decompressed ZIP size exceeds {MAX_ZIP_TOTAL_BYTES} B limit")
                break

            if info.filename.lower().endswith(".zip") or member_bytes.startswith(b"PK\x03\x04"):
                findings.extend(scan_zip_bytes(member_bytes, member_label, depth=depth + 1))
                continue

            if b"\x00" in member_bytes[:8192]:
                continue
            findings.extend(scan_text(member_bytes.decode("utf-8", errors="ignore"), source_label=member_label))

    return findings


def scan_file_bytes(raw: bytes, source_label: str) -> list[str]:
    if source_label.lower().endswith(".zip") or raw.startswith(b"PK\x03\x04"):
        return scan_zip_bytes(raw, source_label)
    if b"\x00" in raw[:8192]:
        return []
    return scan_text(raw.decode("utf-8", errors="ignore"), source_label=source_label)


def git_cmd(args: list[str]) -> str:
    res = subprocess.run(["git", *args], capture_output=True, text=True, check=False)
    if res.returncode != 0:
        raise RuntimeError(res.stderr.strip() or f"git {' '.join(args)} failed")
    return res.stdout


def scan_staged() -> list[str]:
    findings: list[str] = []
    staged_raw = git_cmd(["diff", "--cached", "--name-only", "--diff-filter=ACMR"])
    staged_files = [f for f in staged_raw.splitlines() if f.strip()]

    for rel in staged_files:
        path_err = is_forbidden_path(rel)
        if path_err:
            findings.append(path_err)
            continue
        if Path(rel).is_file():
            size = Path(rel).stat().st_size
            if size > MAX_STAGED_FILE_BYTES:
                findings.append(
                    f"{rel}: staged file is {size / (1024 * 1024):.1f} MiB (limit {MAX_STAGED_FILE_BYTES // (1024 * 1024)} MiB; avoid committing binaries to main)"
                )

    for rel in staged_files:
        norm = normalize_rel_path(rel)
        if norm in CONTENT_SCAN_ALLOWLIST:
            continue
        p = Path(rel)
        if p.is_file() and not p.is_symlink() and norm.lower().endswith(".zip"):
            try:
                findings.extend(scan_file_bytes(p.read_bytes(), norm))
            except OSError:
                pass
            continue
        diff = git_cmd(["diff", "--cached", "-U0", "--", rel])
        added_lines: list[str] = []
        for line in diff.splitlines():
            if line.startswith("+++") or not line.startswith("+"):
                continue
            added_lines.append(line[1:])
        if added_lines:
            findings.extend(scan_text("\n".join(added_lines), source_label=norm))

    return findings


def scan_all_tracked() -> list[str]:
    findings: list[str] = []
    tracked = [f for f in git_cmd(["ls-files"]).splitlines() if f.strip()]
    for rel in tracked:
        norm = normalize_rel_path(rel)
        path_err = is_forbidden_path(norm)
        if path_err:
            findings.append(path_err)
            continue
        if norm in CONTENT_SCAN_ALLOWLIST:
            continue
        p = Path(rel)
        if not p.is_file() or p.is_symlink():
            continue
        try:
            raw = p.read_bytes()
        except OSError:
            continue
        findings.extend(scan_file_bytes(raw, norm))
    return findings


def scan_directory(root_dir: Path) -> list[str]:
    findings: list[str] = []
    if not root_dir.exists():
        return [f"Directory does not exist: {root_dir}"]
    for path in sorted(root_dir.rglob("*")):
        if not path.is_file() or path.is_symlink():
            continue
        rel = normalize_rel_path(path.relative_to(root_dir).as_posix())
        if rel.startswith(".git/"):
            continue
        path_err = is_forbidden_path(rel)
        if path_err:
            findings.append(path_err)
            continue
        try:
            raw = path.read_bytes()
        except OSError:
            continue
        findings.extend(scan_file_bytes(raw, rel))
    return findings


def run_self_test() -> int:
    # Construct synthetic test tokens via concatenation so static scanners don't flag literals.
    fake_aws = "AKIA" + "9X7M2K4P8Q3R5T6W"
    fake_gh = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8"
    fake_pem = "-----BEGIN " + "OPENSSH PRIVATE KEY-----"
    fake_assign = 'STRAVA_CLIENT_SECRET = "' + "9f8e7d6c5b4a3210fedcba9876543210" + '"'
    fake_unquoted = "STRAVA_CLIENT_SECRET=" + "9f8e7d6c5b4a3210fedcba9876543210"

    for label, sample in [
        ("aws", fake_aws),
        ("github", fake_gh),
        ("pem", fake_pem),
        ("assignment", fake_assign),
        ("unquoted_env", fake_unquoted),
    ]:
        hits = scan_text(sample, f"test:{label}")
        assert hits, f"Expected secret hit for {label}"

    # Verify forbidden paths and allowed exceptions.
    assert is_forbidden_path(".env") is not None
    assert is_forbidden_path("./.env.local") is not None
    assert is_forbidden_path(".secrets/token.txt") is not None
    assert is_forbidden_path("ios/AuthKey_ABC123.p8") is not None
    assert is_forbidden_path("android/app/google-services.json") is not None
    assert is_forbidden_path(".env.example") is None
    assert is_forbidden_path("README.md") is None

    # Verify placeholders do not false-positive.
    safe_samples = [
        'FIRECRAWL_API_KEY="YOUR_API_KEY_HERE"',
        'CLIENT_SECRET="${STRAVA_CLIENT_SECRET}"',
        'API_KEY="<replace-with-key>"',
        "ghp_" + "x" * 36,
        "Normal prose mentioning Strava API_KEY and client_secret.",
    ]
    for sample in safe_samples:
        hits = scan_text(sample, "test:safe")
        assert not hits, f"Unexpected false positive on {sample!r}: {hits}"

    print("check-secrets self-test: PASS")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="TraVerse secret & forbidden-file scanner")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--staged", action="store_true", help="Scan staged git files and diff")
    group.add_argument("--all", action="store_true", help="Scan all git-tracked files")
    group.add_argument("--dir", metavar="PATH", help="Scan all files recursively under PATH")
    group.add_argument("--text-stdin", action="store_true", help="Scan text from stdin")
    group.add_argument("--check-path", metavar="PATH", help="Check if PATH is a forbidden secret path")
    group.add_argument("--self-test", action="store_true", help="Run internal scanner self-tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()
    if args.check_path:
        err = is_forbidden_path(args.check_path)
        if err:
            print(err, file=sys.stderr)
            return 1
        return 0
    if args.text_stdin:
        hits = scan_text(sys.stdin.read(), "<input>")
    elif args.dir:
        hits = scan_directory(Path(args.dir))
    elif args.all:
        hits = scan_all_tracked()
    else:
        hits = scan_staged()

    if hits:
        print("SECRET SCAN FAILED — refusing to proceed:", file=sys.stderr)
        for item in hits:
            print(f"  - {item}", file=sys.stderr)
        print(
            "\nRemediation: remove the secret/file, store secrets only in local .env or a secret manager (see SECURITY.md), "
            "and revoke any exposed credential immediately.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
