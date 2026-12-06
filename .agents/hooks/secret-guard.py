#!/usr/bin/env python3
"""Antigravity PreToolUse guard blocking secret writes, secret leaks into git/gh, and hook bypasses."""

from __future__ import annotations

import importlib.util
import json
import os
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SCANNER_PATH = REPO_ROOT / "scripts" / "check-secrets.py"


def load_scanner():
    spec = importlib.util.spec_from_file_location("check_secrets", SCANNER_PATH)
    module = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    spec.loader.exec_module(module)
    return module


def respond(decision: str, reason: str | None = None) -> int:
    payload: dict[str, str] = {"decision": decision}
    if reason:
        payload["reason"] = reason
    sys.stdout.write(json.dumps(payload) + "\n")
    return 0


def rel_if_in_repo(path_str: str) -> str | None:
    try:
        resolved = Path(path_str).expanduser().resolve()
        rel = resolved.relative_to(REPO_ROOT.resolve())
        return rel.as_posix()
    except Exception:
        return None


def main() -> int:
    try:
        payload = json.load(sys.stdin)
    except Exception:
        return respond("allow")

    tool = payload.get("toolCall") or {}
    name = tool.get("name", "")
    args = tool.get("args") or {}

    try:
        scanner = load_scanner()
    except Exception:
        return respond("allow")

    if name in ("write_file", "edit_file"):
        path_str = args.get("Path") or ""
        rel = rel_if_in_repo(path_str)
        if rel is None:
            return respond("allow")

        # Require explicit user confirmation for local .env edits; deny other forbidden secret artifacts.
        base = Path(rel).name
        forbidden = scanner.is_forbidden_path(rel)
        if forbidden:
            if base == ".env" or base.startswith(".env."):
                return respond("ask", f"Writing local environment file '{rel}' requires explicit confirmation.")
            return respond("deny", f"Blocked by secret guard: {forbidden}. See SECURITY.md.")

        if rel not in scanner.CONTENT_SCAN_ALLOWLIST:
            texts: list[str] = []
            if isinstance(args.get("Content"), str):
                texts.append(args["Content"])
            if isinstance(args.get("Replacement"), str):
                texts.append(args["Replacement"])
            for edit in args.get("Edits") or []:
                if isinstance(edit, dict) and isinstance(edit.get("Replacement"), str):
                    texts.append(edit["Replacement"])
            hits = scanner.scan_text("\n".join(texts), source_label=rel)
            if hits:
                return respond(
                    "deny",
                    "Blocked by secret guard — potential secret literal detected:\n" + "\n".join(hits),
                )
        return respond("allow")

    if name == "run_command":
        cmd = args.get("CommandLine") or ""
        if not isinstance(cmd, str):
            return respond("allow")

        # Ask before bypassing git hooks or force-pushing.
        if re.search(r"\bgit\b.*\s--no-verify\b", cmd):
            return respond("ask", "Bypassing git hooks (--no-verify) requires explicit user confirmation.")
        if re.search(r"\bgit\s+push\b.*(?:\s--force(?:-with-lease)?\b|\s-f\b)", cmd):
            return respond("ask", "Force-pushing requires explicit user confirmation.")

        # Block accidental secret literals passed into git or GitHub CLI commands.
        if re.search(r"\b(?:git|gh)\b", cmd):
            hits = scanner.scan_text(cmd, source_label="run_command")
            if hits:
                return respond(
                    "deny",
                    "Blocked by secret guard — potential secret detected in git/gh command:\n" + "\n".join(hits),
                )

    return respond("allow")


if __name__ == "__main__":
    raise SystemExit(main())
