#!/usr/bin/env python3
"""Universal cross-agent PreToolUse / BeforeTool security & git-safety guard.

Single source of truth invoked by:
  - Antigravity (.agents/hooks.json)        --protocol antigravity
  - Claude Code (.claude/settings.json)     --protocol claude
  - OpenAI Codex (.codex/hooks.json)        --protocol codex
  - Gemini CLI (.gemini/settings.json)      --protocol gemini
  - Cursor (.cursor/hooks.json)             --protocol cursor

Always exits 0 with the exact structured JSON contract expected by the calling
agent. Pass-through decisions abstain cleanly (never force-approving unrelated
commands that an agent's own permission system should prompt for).
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import os
import re
import shlex
import subprocess
import sys
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
SCANNER_PATH = REPO_ROOT / "scripts" / "check-secrets.py"
MERGE_GATE_PATH = REPO_ROOT / "scripts" / "check-pr-merge-gate.py"
README_SYNC_PATH = REPO_ROOT / "scripts" / "check-readme-sync.py"
STORE_COMPLIANCE_PATH = REPO_ROOT / "scripts" / "check-store-compliance.sh"

SHELL_TOOLS = {
    "run_command",
    "bash",
    "shell",
    "exec_command",
    "run_shell_command",
}

PATCH_TOOLS = {
    "apply_patch",
}

WRITE_TOOLS = {
    "write_file",
    "edit_file",
    "write",
    "edit",
    "multiedit",
    "notebookedit",
    "replace",
    "strreplace",
}


def load_scanner():
    spec = importlib.util.spec_from_file_location("check_secrets", SCANNER_PATH)
    module = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    spec.loader.exec_module(module)
    return module


def detect_protocol(payload: dict[str, Any], explicit: str | None) -> str:
    if explicit and explicit != "auto":
        return explicit
    if "toolCall" in payload:
        return "antigravity"
    event = str(payload.get("hook_event_name") or payload.get("hookEventName") or "")
    if event == "BeforeTool":
        return "gemini"
    if "command" in payload and "tool_name" not in payload and "tool_input" not in payload:
        return "cursor"
    if "tool_name" in payload:
        return "claude"
    return "antigravity"


def emit_decision(protocol: str, decision: str, reason: str | None = None) -> int:
    """Serialize decision ('pass' | 'deny' | 'ask') for the target agent protocol."""
    if protocol == "antigravity":
        if decision == "pass":
            out: dict[str, Any] = {"decision": "allow"}
        else:
            out = {"decision": decision}
            if reason:
                out["reason"] = reason
    elif protocol in ("claude", "codex"):
        if decision == "pass":
            out = {}
        else:
            out = {
                "hookSpecificOutput": {
                    "hookEventName": "PreToolUse",
                    "permissionDecision": decision,
                    "permissionDecisionReason": reason or f"Blocked by TraVerse secret guard ({decision}).",
                }
            }
    elif protocol == "gemini":
        if decision == "pass":
            out = {"decision": "allow"}
        else:
            out = {"decision": decision}
            if reason:
                out["reason"] = reason
    elif protocol == "cursor":
        if decision == "pass":
            out = {"permission": "allow"}
        else:
            out = {"permission": decision}
            if reason:
                out["user_message"] = reason
                out["agent_message"] = reason
    else:
        out = {} if decision == "pass" else {"decision": decision, "reason": reason or ""}

    sys.stdout.write(json.dumps(out) + "\n")
    return 0


def rel_if_in_repo(path_str: str, base_cwd: Path) -> str | None:
    if not path_str:
        return None
    try:
        raw = Path(path_str).expanduser()
        resolved = raw.resolve() if raw.is_absolute() else (base_cwd / raw).resolve()
        rel = resolved.relative_to(REPO_ROOT.resolve())
        return rel.as_posix()
    except Exception:
        return None


def extract_tool_call(payload: dict[str, Any]) -> tuple[str, dict[str, Any], Path]:
    cwd_raw = payload.get("cwd")
    base_cwd = Path(cwd_raw).expanduser().resolve() if isinstance(cwd_raw, str) and cwd_raw else REPO_ROOT

    # Antigravity camelCase format
    if isinstance(payload.get("toolCall"), dict):
        tc = payload["toolCall"]
        name = str(tc.get("name") or "")
        args = tc.get("args") if isinstance(tc.get("args"), dict) else {}
        return name, args, base_cwd

    # Claude Code / Codex / Gemini CLI / Cursor preToolUse snake_case format
    if "tool_name" in payload or "tool_input" in payload:
        name = str(payload.get("tool_name") or "")
        raw_input = payload.get("tool_input")
        if isinstance(raw_input, dict):
            args = raw_input
        elif isinstance(raw_input, str):
            args = {"raw_input": raw_input}
        else:
            args = {}
        return name, args, base_cwd

    # Cursor beforeShellExecution flat format: {"command": "...", "cwd": "..."}
    if isinstance(payload.get("command"), str):
        return "bash", {"command": payload["command"]}, base_cwd

    return "", {}, base_cwd


def inspect_file_write(
    scanner: Any, path_str: str, texts: list[str], base_cwd: Path
) -> tuple[str, str | None]:
    rel = rel_if_in_repo(path_str, base_cwd)
    if rel is None:
        return "pass", None

    base = Path(rel).name
    forbidden = scanner.is_forbidden_path(rel)
    if forbidden:
        if base == ".env" or base.startswith(".env."):
            return "ask", f"Writing local environment file '{rel}' requires explicit confirmation."
        return "deny", f"Blocked by secret guard: {forbidden}. See SECURITY.md."

    if rel not in scanner.CONTENT_SCAN_ALLOWLIST:
        combined = "\n".join(t for t in texts if t)
        if combined:
            hits = scanner.scan_text(combined, source_label=rel)
            if hits:
                return (
                    "deny",
                    "Blocked by secret guard — potential secret literal detected:\n" + "\n".join(hits),
                )
    return "pass", None


def inspect_apply_patch(scanner: Any, patch_text: str, base_cwd: Path) -> tuple[str, str | None]:
    current_rel: str | None = None
    added_by_file: dict[str, list[str]] = {}
    ask_reason: str | None = None

    for line in patch_text.splitlines():
        m = re.match(r"^\*\*\*\s+(?:Add File|Update File|Move to):\s*(.+?)\s*$", line)
        if m:
            target = m.group(1).strip()
            rel = rel_if_in_repo(target, base_cwd)
            current_rel = rel
            if rel is not None:
                base = Path(rel).name
                forbidden = scanner.is_forbidden_path(rel)
                if forbidden:
                    if base == ".env" or base.startswith(".env."):
                        ask_reason = f"Writing local environment file '{rel}' requires explicit confirmation."
                    else:
                        return "deny", f"Blocked by secret guard: {forbidden}. See SECURITY.md."
                added_by_file.setdefault(rel, [])
            continue

        if current_rel and line.startswith("+") and not line.startswith("+++"):
            added_by_file.setdefault(current_rel, []).append(line[1:])

    for rel, lines in added_by_file.items():
        if rel in scanner.CONTENT_SCAN_ALLOWLIST or not lines:
            continue
        hits = scanner.scan_text("\n".join(lines), source_label=rel)
        if hits:
            return (
                "deny",
                "Blocked by secret guard — potential secret literal detected in patch:\n" + "\n".join(hits),
            )

    if ask_reason:
        return "ask", ask_reason
    return "pass", None


def extract_pr_number_from_merge_cmd(cmd: str) -> int | None:
    try:
        tokens = shlex.split(cmd)
    except ValueError:
        tokens = cmd.split()

    # Locate "gh pr merge" sequence
    merge_idx = -1
    for i in range(len(tokens) - 2):
        if Path(tokens[i]).name == "gh" and tokens[i + 1] == "pr" and tokens[i + 2] == "merge":
            merge_idx = i + 3
            break
    if merge_idx == -1:
        return None

    skip_next = False
    value_flags = {"-b", "--body", "-F", "--body-file", "-t", "--subject", "--match-head-commit", "-R", "--repo"}
    for tok in tokens[merge_idx:]:
        if tok in ("&&", "||", ";", "|"):
            break
        if skip_next:
            skip_next = False
            continue
        if tok in ("-h", "--help"):
            return -1  # signal help invocation (allow)
        if tok in value_flags:
            skip_next = True
            continue
        if tok.startswith("-"):
            continue
        m_num = re.fullmatch(r"#?(\d+)", tok)
        if m_num:
            return int(m_num.group(1))
        m_url = re.search(r"/pull/(\d+)", tok)
        if m_url:
            return int(m_url.group(1))
    return None


def inspect_pr_merge_gate(cmd: str, base_cwd: Path) -> tuple[str, str | None]:
    if not MERGE_GATE_PATH.is_file():
        return "pass", None

    pr_num = extract_pr_number_from_merge_cmd(cmd)
    if pr_num == -1:
        return "pass", None  # `gh pr merge --help`

    if pr_num is None:
        # Resolve current branch's PR number via gh CLI
        try:
            probe = subprocess.run(
                ["gh", "pr", "view", "--json", "number", "-q", ".number"],
                cwd=str(base_cwd),
                capture_output=True,
                text=True,
                timeout=6,
                check=False,
            )
            if probe.returncode == 0 and probe.stdout.strip().isdigit():
                pr_num = int(probe.stdout.strip())
        except Exception:
            pr_num = None

    if pr_num is None:
        return "ask", "Could not resolve PR number for 'gh pr merge' to verify AI Code Review Gate (Antigravity) & CI merge gate."

    try:
        gate = subprocess.run(
            ["python3", str(MERGE_GATE_PATH), str(pr_num)],
            cwd=str(base_cwd),
            capture_output=True,
            text=True,
            timeout=7,
            check=False,
        )
    except Exception as exc:
        return "ask", f"AI Code Review Gate (Antigravity) check could not complete ({exc}); explicit confirmation required."

    if gate.returncode == 0:
        return "pass", None
    if gate.returncode == 1:
        details = (gate.stderr or gate.stdout).strip()
        return (
            "deny",
            f"Blocked by AI Code Review Gate (Antigravity) & CI merge gate — wait for Antigravity AI Code Review and resolve all issues before merging PR #{pr_num}:\n{details}",
        )
    details = (gate.stderr or gate.stdout).strip()
    return "ask", f"AI Code Review Gate (Antigravity) returned an error for PR #{pr_num} (verify manually):\n{details}"


def should_check_readme_sync(cmd: str) -> tuple[bool, str | None]:
    """Detect non-draft `gh pr create` or `gh pr ready` invocations and extract diff base."""
    try:
        tokens = shlex.split(cmd)
    except ValueError:
        tokens = cmd.split()

    for i in range(len(tokens) - 2):
        if Path(tokens[i]).name != "gh" or tokens[i + 1] != "pr":
            continue
        sub = tokens[i + 2]
        if sub not in ("create", "ready"):
            continue
        # Collect tokens belonging to this subcommand until next shell operator
        sub_tokens: list[str] = []
        for tok in tokens[i + 3 :]:
            if tok in ("&&", "||", ";", "|"):
                break
            sub_tokens.append(tok)
        if any(t in ("-h", "--help") for t in sub_tokens):
            return False, None
        if sub == "create" and any(t in ("-d", "--draft") for t in sub_tokens):
            return False, None
        if sub == "ready" and "--undo" in sub_tokens:
            return False, None

        base_branch = "main"
        for idx, tok in enumerate(sub_tokens):
            if tok in ("-B", "--base") and idx + 1 < len(sub_tokens):
                base_branch = sub_tokens[idx + 1]
            elif tok.startswith("--base="):
                base_branch = tok.split("=", 1)[1]
        diff_base = base_branch if base_branch.startswith("origin/") else f"origin/{base_branch}"
        return True, diff_base
    return False, None


def _current_git_branch(repo_dir: Path) -> str | None:
    try:
        proc = subprocess.run(
            ["git", "-C", str(repo_dir), "rev-parse", "--abbrev-ref", "HEAD"],
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        if proc.returncode == 0:
            return proc.stdout.strip() or None
    except Exception:
        pass
    return None


def _refspec_targets_main(refspec: str, current_branch: str | None) -> bool:
    clean = refspec.lstrip("+")
    if clean == ":":
        return True  # matching push updates all matching branches including main
    if ":" in clean:
        _, dst = clean.split(":", 1)
        return dst in ("main", "refs/heads/main") or "*" in dst
    if clean in ("main", "refs/heads/main") or "*" in clean:
        return True
    if clean == "HEAD":
        return current_branch == "main"
    return False


def _split_shell_segments(cmd: str) -> list[list[str]]:
    """Split a shell command string into quote-aware command token lists.

    Handles single quotes, double quotes, backslash escapes, and splits segments
    on unquoted newlines (`\\n`), `;`, `&&`, `||`, `|`, and `&` even when adjacent
    to tokens without spaces (e.g. `git status;git push origin main`).
    """
    segments: list[list[str]] = []
    cur_seg: list[str] = []
    cur_tok: list[str] = []
    in_single = False
    in_double = False
    has_tok = False
    i = 0
    n = len(cmd)

    def flush_tok() -> None:
        nonlocal has_tok
        if has_tok:
            cur_seg.append("".join(cur_tok))
            cur_tok.clear()
            has_tok = False

    def flush_seg() -> None:
        flush_tok()
        if cur_seg:
            segments.append(list(cur_seg))
            cur_seg.clear()

    while i < n:
        ch = cmd[i]
        if in_single:
            if ch == "'":
                in_single = False
            else:
                cur_tok.append(ch)
            i += 1
            continue

        if in_double:
            if ch == "\\":
                if i + 1 < n and cmd[i + 1] in ('"', "\\", "$", "`", "\n"):
                    if cmd[i + 1] != "\n":
                        cur_tok.append(cmd[i + 1])
                    i += 2
                else:
                    cur_tok.append(ch)
                    i += 1
                continue
            if ch == '"':
                in_double = False
            else:
                cur_tok.append(ch)
            i += 1
            continue

        # Outside quotes
        if ch == "\\":
            if i + 1 < n:
                if cmd[i + 1] != "\n":
                    cur_tok.append(cmd[i + 1])
                    has_tok = True
                i += 2
            else:
                i += 1
            continue
        if ch == "'":
            in_single = True
            has_tok = True
            i += 1
            continue
        if ch == '"':
            in_double = True
            has_tok = True
            i += 1
            continue
        if ch in ("\n", ";"):
            flush_seg()
            i += 1
            continue
        if ch in ("&", "|"):
            flush_seg()
            if i + 1 < n and cmd[i + 1] == ch:
                i += 2
            else:
                i += 1
            continue
        if ch in (" ", "\t", "\r"):
            flush_tok()
            i += 1
            continue

        cur_tok.append(ch)
        has_tok = True
        i += 1

    flush_seg()
    return segments


def _configured_push_targets_main(repo_dir: Path, remote: str, cur_branch: str | None) -> bool:
    """Check git config (`remote.<remote>.push`, `push.default`, `branch.<cur>.merge`) for implicit pushes to `main`."""
    try:
        # 1. Explicit `remote.<remote>.push` refspecs override default branch push
        res = subprocess.run(
            ["git", "-C", str(repo_dir), "config", "--get-all", f"remote.{remote}.push"],
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        if res.returncode == 0 and res.stdout.strip():
            for line in res.stdout.splitlines():
                spec = line.strip()
                if spec and _refspec_targets_main(spec, cur_branch):
                    return True
            return False

        # 2. Check `push.default` (e.g. `matching` pushes all matching branches including main;
        #    `upstream`/`tracking` pushes to `branch.<cur>.merge`)
        pd = subprocess.run(
            ["git", "-C", str(repo_dir), "config", "--get", "push.default"],
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        push_default = pd.stdout.strip().lower() if pd.returncode == 0 else "simple"
        if push_default == "matching":
            return True
        if cur_branch and push_default in ("upstream", "tracking", "simple"):
            merge_ref = subprocess.run(
                ["git", "-C", str(repo_dir), "config", "--get", f"branch.{cur_branch}.merge"],
                capture_output=True,
                text=True,
                timeout=3,
                check=False,
            )
            if merge_ref.returncode == 0 and merge_ref.stdout.strip() in ("main", "refs/heads/main"):
                return True
    except Exception:
        pass
    return False


def is_direct_push_to_main(cmd: str, base_cwd: Path, *, branch_override: str | None = None) -> bool:
    """Return True if any shell command segment attempts to push directly to remote `main`."""
    segments = _split_shell_segments(cmd)

    git_global_value_flags = {"-C", "-c", "--git-dir", "--work-tree", "--namespace"}
    push_value_flags = {"-o", "--push-option", "--receive-pack", "--exec", "--repo"}

    for seg in segments:
        # Check if this segment invokes `git` (skipping leading VAR=val assignments and `env ...`)
        git_idx = -1
        idx = 0
        while idx < len(seg):
            tok = seg[idx]
            if "=" in tok and not tok.startswith("-"):
                idx += 1
                continue
            if Path(tok).name == "env":
                idx += 1
                while idx < len(seg):
                    et = seg[idx]
                    if et in ("-u", "--unset", "-C", "--chdir") and idx + 1 < len(seg):
                        idx += 2
                    elif et.startswith("-") or ("=" in et and not et.startswith("-")):
                        idx += 1
                    else:
                        break
                continue
            if Path(tok).name == "git":
                git_idx = idx
            break
        if git_idx == -1:
            continue

        repo_dir = base_cwd
        i = git_idx + 1
        push_idx = -1
        while i < len(seg):
            tok = seg[i]
            if tok == "push":
                push_idx = i
                break
            if tok in git_global_value_flags:
                if tok == "-C" and i + 1 < len(seg):
                    p = Path(seg[i + 1]).expanduser()
                    repo_dir = p.resolve() if p.is_absolute() else (base_cwd / p).resolve()
                i += 2
                continue
            if tok.startswith("-"):
                i += 1
                continue
            break  # another git subcommand (commit, status, etc.)
        if push_idx == -1:
            continue

        push_args = seg[push_idx + 1 :]
        if any(t in ("-h", "--help", "-n", "--dry-run") for t in push_args):
            continue

        has_tags_only = "--tags" in push_args
        positionals: list[str] = []
        j = 0
        while j < len(push_args):
            tok = push_args[j]
            if tok == "--":
                positionals.extend(push_args[j + 1 :])
                break
            if tok in ("--all", "--branches", "--mirror"):
                return True
            if tok in push_value_flags:
                j += 2
                continue
            if tok.startswith("-"):
                j += 1
                continue
            positionals.append(tok)
            j += 1

        cur_branch = branch_override if branch_override is not None else _current_git_branch(repo_dir)

        if len(positionals) >= 2:
            for refspec in positionals[1:]:
                if _refspec_targets_main(refspec, cur_branch):
                    return True
        else:
            if len(positionals) == 1 and _refspec_targets_main(positionals[0], cur_branch):
                return True
            if not has_tags_only:
                if cur_branch == "main":
                    return True
                if len(positionals) == 1:
                    remote_name = positionals[0]
                else:
                    remote_name = "origin"
                    if cur_branch:
                        r_proc = subprocess.run(
                            ["git", "-C", str(repo_dir), "config", "--get", f"branch.{cur_branch}.remote"],
                            capture_output=True,
                            text=True,
                            timeout=3,
                            check=False,
                        )
                        if r_proc.returncode == 0 and r_proc.stdout.strip():
                            remote_name = r_proc.stdout.strip()
                if branch_override is None and _configured_push_targets_main(repo_dir, remote_name, cur_branch):
                    return True

    return False


def inspect_pr_readme_sync(cmd: str, base_cwd: Path) -> tuple[str, str | None]:
    should_run, diff_base = should_check_readme_sync(cmd)
    if not should_run or not diff_base:
        return "pass", None

    # Resolve worktree root from base_cwd so Orca child worktrees check their own README.md & diff
    wt_root = base_cwd
    try:
        top = subprocess.run(
            ["git", "-C", str(base_cwd), "rev-parse", "--show-toplevel"],
            capture_output=True,
            text=True,
            timeout=4,
            check=False,
        )
        if top.returncode == 0 and top.stdout.strip():
            wt_root = Path(top.stdout.strip()).resolve()
    except Exception:
        pass

    script = wt_root / "scripts" / "check-readme-sync.py"
    if not script.is_file():
        script = README_SYNC_PATH
    if not script.is_file():
        return "pass", None

    try:
        proc = subprocess.run(
            [
                "python3",
                str(script),
                "--repo-root",
                str(wt_root),
                "--check-structure",
                "--diff-base",
                diff_base,
            ],
            cwd=str(wt_root),
            capture_output=True,
            text=True,
            timeout=7,
            check=False,
        )
    except Exception:
        return "pass", None

    if proc.returncode == 0:
        return "pass", None
    details = (proc.stderr or proc.stdout).strip()
    return (
        "deny",
        "Blocked by README sync guard — update root README.md to reflect repository/PR changes before "
        f"opening or readying this PR (run `python3 scripts/check-readme-sync.py --diff-base {diff_base}`):\n{details}",
    )


_STORE_VALUE_FLAGS = {
    "--id",
    "--output",
    "-o",
    "--file",
    "-f",
    "--ipa",
    "--pkg",
    "--aab",
    "--apk",
    "--notes",
    "--profile",
    "--app",
    "--version",
    "--version-id",
    "--build",
    "--track",
    "--config",
    "-c",
    "--dir",
    "--path",
    "--env",
    "--key",
    "--issuer",
    "--bundle-id",
    "--name",
    "--title",
    "--body",
    "--message",
    "-m",
}

_ASC_SUBMIT_VERB_RE = re.compile(r"(?:^|-)(?:upload|submit|publish|release)(?:$|-)")
_GPLAY_SUBMIT_VERB_RE = re.compile(r"(?:^|-)(?:upload|submit|publish|release|promote)(?:$|-)")


def _extract_store_subcommands(args: list[str]) -> list[str]:
    """Extract positional subcommand tokens, skipping flags and known option values."""
    subcmds: list[str] = []
    i = 0
    while i < len(args):
        tok = args[i]
        if tok == "--":
            break
        if tok.startswith("-"):
            if tok.lower() in _STORE_VALUE_FLAGS and i + 1 < len(args):
                i += 2
            else:
                i += 1
            continue
        subcmds.append(tok.lower())
        i += 1
    return subcmds


def detect_store_submit_platform(cmd: str) -> str | None:
    """Detect iOS/Android store submission commands across quote-aware shell segments."""
    if os.environ.get("APP_STORE_GUARD_OK") == "1":
        return None

    platforms: set[str] = set()
    for seg in _split_shell_segments(cmd):
        # Parse leading env assignments / `env ...` and detect explicit override
        override = False
        idx = 0
        while idx < len(seg):
            tok = seg[idx]
            if "=" in tok and not tok.startswith("-"):
                if tok == "APP_STORE_GUARD_OK=1":
                    override = True
                idx += 1
                continue
            if Path(tok).name == "env":
                idx += 1
                while idx < len(seg):
                    et = seg[idx]
                    if et == "APP_STORE_GUARD_OK=1":
                        override = True
                        idx += 1
                    elif et in ("-u", "--unset", "-C", "--chdir") and idx + 1 < len(seg):
                        idx += 2
                    elif et.startswith("-") or ("=" in et and not et.startswith("-")):
                        idx += 1
                    else:
                        break
                continue
            break
        if override or idx >= len(seg):
            continue

        rest = seg[idx:]
        if any(t in ("-h", "--help", "--dry-run", "-dry-run") for t in rest):
            continue

        # Unwrap `bundle exec <tool>`
        if len(rest) >= 3 and Path(rest[0]).name == "bundle" and rest[1] == "exec":
            rest = rest[2:]

        tool = Path(rest[0]).name
        args = rest[1:]
        lower_args = [a.lower() for a in args]

        if tool == "asc":
            subcmds = _extract_store_subcommands(args)
            if "--submit" in lower_args or any(_ASC_SUBMIT_VERB_RE.search(s) for s in subcmds):
                platforms.add("ios")
        elif tool == "xcrun":
            if (
                ("altool" in lower_args and any(f in lower_args for f in ("--upload-app", "--upload-package")))
                or ("notarytool" in lower_args and "submit" in lower_args)
                or ("itmstransporter" in lower_args and any(f in lower_args for f in ("-m", "upload")))
            ):
                platforms.add("ios")
        elif tool.lower() in ("transporter", "itmstransporter"):
            platforms.add("ios")
        elif tool == "xcodebuild":
            if "-exportarchive" in lower_args:
                platforms.add("ios")
        elif tool == "fastlane":
            non_flags = [a.lower() for a in args if not a.startswith("-")]
            if any(
                lane in non_flags
                for lane in ("deliver", "pilot", "testflight", "appstore", "upload_to_testflight", "upload_to_app_store")
            ):
                platforms.add("ios")
            elif any(lane in non_flags for lane in ("supply", "play", "google_play", "upload_to_play_store")):
                platforms.add("android")
            elif any(lane in non_flags for lane in ("beta", "release", "submit")):
                if "android" in non_flags:
                    platforms.add("android")
                elif "ios" in non_flags:
                    platforms.add("ios")
                else:
                    platforms.update(("ios", "android"))
        elif tool == "gplay":
            subcmds = _extract_store_subcommands(args)
            if "--submit" in lower_args or any(_GPLAY_SUBMIT_VERB_RE.search(s) for s in subcmds):
                platforms.add("android")
        elif tool in ("gradle", "gradlew"):
            if any(
                re.search(r"(?:^|:)(?:publish[a-z0-9_]*(?:bundle|apk|apps)|promote[a-z0-9_]*artifact)$", a)
                for a in lower_args
            ):
                platforms.add("android")
        elif tool == "eas" and "submit" in lower_args:
            has_ios = any(a == "ios" or a.endswith("=ios") for a in lower_args)
            has_android = any(a == "android" or a.endswith("=android") for a in lower_args)
            if has_ios and not has_android:
                platforms.add("ios")
            elif has_android and not has_ios:
                platforms.add("android")
            else:
                platforms.update(("ios", "android"))

    if not platforms:
        return None
    if len(platforms) == 2:
        return "both"
    return next(iter(platforms))


def inspect_store_compliance(cmd: str, base_cwd: Path) -> tuple[str, str | None]:
    platform = detect_store_submit_platform(cmd)
    if not platform:
        return "pass", None

    wt_root = base_cwd
    try:
        top = subprocess.run(
            ["git", "-C", str(base_cwd), "rev-parse", "--show-toplevel"],
            capture_output=True,
            text=True,
            timeout=4,
            check=False,
        )
        if top.returncode == 0 and top.stdout.strip():
            wt_root = Path(top.stdout.strip()).resolve()
    except Exception:
        pass

    script = wt_root / "scripts" / "check-store-compliance.sh"
    if not script.is_file():
        script = STORE_COMPLIANCE_PATH
    if not script.is_file():
        return "pass", None

    try:
        proc = subprocess.run(
            ["bash", str(script), "--platform", platform],
            cwd=str(wt_root),
            capture_output=True,
            text=True,
            timeout=7,
            check=False,
        )
    except subprocess.TimeoutExpired:
        return (
            "ask",
            f"Store compliance scan for '{platform}' exceeded hook timeout; run "
            f"`./scripts/check-store-compliance.sh --platform {platform}` directly before submitting.",
        )
    except Exception as exc:
        return "ask", f"Store compliance check could not run ({exc}); verify before submitting."

    if proc.returncode == 0:
        return "pass", None
    details = "\n".join(part for part in (proc.stdout.strip(), proc.stderr.strip()) if part)
    snippet = details[-1200:] if len(details) > 1200 else details
    if proc.returncode == 2:
        return (
            "deny",
            f"Blocked by App Store / Google Play compliance guard (`{platform}`) — resolve all [CRITICAL] "
            f"rejection risks before submitting (or set APP_STORE_GUARD_OK=1 to override):\n{snippet}",
        )
    return (
        "ask",
        f"Store compliance scan for `{platform}` returned NOT CHECKED (exit {proc.returncode}). "
        f"Bootstrap/run `./scripts/check-store-compliance.sh --bootstrap --platform {platform}` or confirm:\n{snippet}",
    )


_GH_ISSUE_CREATE_VALUE_FLAGS = {
    "-a",
    "--assignee",
    "-b",
    "--body",
    "-F",
    "--body-file",
    "-l",
    "--label",
    "-p",
    "--project",
    "--recover",
    "-R",
    "--repo",
    "-T",
    "--template",
    "-t",
    "--title",
}


def detect_missing_issue_milestone(cmd: str) -> bool:
    """Return True if any shell segment runs `gh issue create` without a non-empty `-m`/`--milestone`."""
    if os.environ.get("ALLOW_NO_MILESTONE") == "1":
        return False

    for seg in _split_shell_segments(cmd):
        override = False
        idx = 0
        while idx < len(seg):
            tok = seg[idx]
            if "=" in tok and not tok.startswith("-"):
                if tok == "ALLOW_NO_MILESTONE=1":
                    override = True
                idx += 1
                continue
            if Path(tok).name == "env":
                idx += 1
                while idx < len(seg):
                    et = seg[idx]
                    if et == "ALLOW_NO_MILESTONE=1":
                        override = True
                        idx += 1
                    elif et in ("-u", "--unset", "-C", "--chdir") and idx + 1 < len(seg):
                        idx += 2
                    elif et.startswith("-") or ("=" in et and not et.startswith("-")):
                        idx += 1
                    else:
                        break
                continue
            break

        if override or idx >= len(seg) or Path(seg[idx]).name != "gh":
            continue

        # Locate `issue` then `create`, skipping inherited global flags (e.g. `-R` / `--repo`).
        gh_global_value_flags = {"-R", "--repo"}
        cur = idx + 1
        found_issue = False
        found_create = False
        early_help = False
        while cur < len(seg):
            tok = seg[cur]
            if tok == "--":
                break
            if tok in ("-h", "--help"):
                early_help = True
                break
            if tok in gh_global_value_flags:
                cur += 2
                continue
            if tok.startswith("-"):
                cur += 1
                continue
            if not found_issue:
                if tok != "issue":
                    break
                found_issue = True
                cur += 1
                continue
            if tok not in ("create", "new"):
                break
            found_create = True
            cur += 1
            break

        if early_help or not found_create:
            continue

        args = seg[cur:]
        is_help_or_dry_run = False
        has_milestone = False
        i = 0
        while i < len(args):
            tok = args[i]
            if tok == "--":
                break
            if tok in ("-h", "--help", "--dry-run"):
                is_help_or_dry_run = True
                break
            if tok in ("-m", "--milestone"):
                if i + 1 < len(args) and args[i + 1].strip():
                    has_milestone = True
                i += 2
                continue
            if tok.startswith("--milestone="):
                if tok.split("=", 1)[1].strip():
                    has_milestone = True
                i += 1
                continue
            if tok.startswith("-m") and len(tok) > 2:
                if tok[2:].lstrip("=").strip():
                    has_milestone = True
                i += 1
                continue
            if tok in _GH_ISSUE_CREATE_VALUE_FLAGS:
                i += 2
                continue
            i += 1

        if not is_help_or_dry_run and not has_milestone:
            return True

    return False


def inspect_shell_command(scanner: Any, cmd: str, base_cwd: Path) -> tuple[str, str | None]:
    if not cmd.strip():
        return "pass", None

    ask_reasons: list[str] = []

    # 1. Hard-block obvious secret literals anywhere in shell commands (git/gh/echo/curl/etc.)
    hits = scanner.scan_text(cmd, source_label="shell_command")
    if hits:
        return (
            "deny",
            "Blocked by secret guard — potential secret literal detected in shell command:\n" + "\n".join(hits),
        )

    # 2. Block shell redirection / tee directly into hard-forbidden secret files inside the repo
    for m in re.finditer(r"(?:>>?|\btee\s+(?:-a\s+)?)\s*[\"']?([^\s\"'|;&]+)[\"']?", cmd):
        target = m.group(1)
        rel = rel_if_in_repo(target, base_cwd)
        if rel is None:
            continue
        forbidden = scanner.is_forbidden_path(rel)
        if forbidden:
            base = Path(rel).name
            if base == ".env" or base.startswith(".env."):
                ask_reasons.append(f"Writing local environment file '{rel}' via shell requires explicit confirmation.")
            else:
                return "deny", f"Blocked by secret guard: {forbidden}. See SECURITY.md."

    # 3a. Block direct `git push` to remote `main` — runs before PR helpers so compound commands
    # like `git push origin main && gh pr create --draft` can never bypass it.
    if re.search(r"\bgit\b", cmd) and re.search(r"\bpush\b", cmd) and is_direct_push_to_main(cmd, base_cwd):
        return (
            "deny",
            "Blocked by PR-only main guard: direct `git push` to GitHub `main` is not allowed. "
            "Push to a short-lived branch (e.g. `feat/issue-<N>-<slug>` or `chore/<slug>`), "
            "open a Pull Request, wait for CI + AI Code Review Gate (Antigravity), and merge via "
            "`gh pr merge <PR> --squash --delete-branch`.",
        )

    # 3b. Enforce Code Review + CI merge gate before any `gh pr merge` (deny > ask > pass)
    if re.search(r"\bgh\s+pr\s+merge\b", cmd):
        dec, rsn = inspect_pr_merge_gate(cmd, base_cwd)
        if dec == "deny":
            return dec, rsn
        if dec == "ask" and rsn:
            ask_reasons.append(rsn)

    # 3c. Enforce root README.md freshness before non-draft `gh pr create` or `gh pr ready`
    if re.search(r"\bgh\s+pr\s+(?:create|ready)\b", cmd):
        dec, rsn = inspect_pr_readme_sync(cmd, base_cwd)
        if dec == "deny":
            return dec, rsn
        if dec == "ask" and rsn:
            ask_reasons.append(rsn)

    # 3d. Enforce App Store / Google Play pre-submission compliance before store upload/submit commands
    if re.search(r"\b(?:asc|fastlane|xcrun|xcodebuild|transporter|itmstransporter|gplay|gradle|gradlew|eas)\b", cmd, re.IGNORECASE):
        dec, rsn = inspect_store_compliance(cmd, base_cwd)
        if dec == "deny":
            return dec, rsn
        if dec == "ask" and rsn:
            ask_reasons.append(rsn)

    # 3e. Enforce mandatory --milestone on `gh issue create` / `gh issue new`
    if (
        re.search(r"\bgh\b", cmd)
        and re.search(r"\bissue\b", cmd)
        and re.search(r"\b(?:create|new)\b", cmd)
        and detect_missing_issue_milestone(cmd)
    ):
        return (
            "deny",
            "Blocked by GitHub milestone guard: `gh issue create` requires `-m` / `--milestone \"<title>\"`.\n"
            "List open milestones first:\n"
            "  gh api repos/:owner/:repo/milestones --jq '.[] | \"\\(.number): \\(.title) (open=\\(.open_issues), closed=\\(.closed_issues))\"'\n"
            "Then re-run with `--milestone \"<exact milestone title>\"` "
            "(or set `ALLOW_NO_MILESTONE=1` only for deliberate non-milestone inbox items).",
        )

    # 4. Ask confirmation before bypassing git hooks or force-pushing
    if re.search(r"\bgit\b.*\s--no-verify\b", cmd):
        ask_reasons.append("Bypassing git hooks (--no-verify) requires explicit user confirmation.")
    if re.search(r"\bgit\s+push\b.*(?:\s--force(?:-with-lease)?\b|\s-f\b)", cmd):
        ask_reasons.append("Force-pushing requires explicit user confirmation.")

    if ask_reasons:
        return "ask", "\n".join(ask_reasons)
    return "pass", None


def evaluate(scanner: Any, payload: dict[str, Any]) -> tuple[str, str | None]:
    tool_name, args, base_cwd = extract_tool_call(payload)
    norm_name = tool_name.strip().lower()

    if norm_name in WRITE_TOOLS:
        path_str = str(
            args.get("Path")
            or args.get("file_path")
            or args.get("path")
            or args.get("notebook_path")
            or ""
        )
        texts: list[str] = []
        for key in ("Content", "content", "contents", "Replacement", "new_string", "new_source"):
            val = args.get(key)
            if isinstance(val, str):
                texts.append(val)
        for edit_key in ("Edits", "edits"):
            edits = args.get(edit_key)
            if isinstance(edits, list):
                for item in edits:
                    if isinstance(item, dict):
                        for k in ("Replacement", "new_string", "content"):
                            if isinstance(item.get(k), str):
                                texts.append(item[k])
        return inspect_file_write(scanner, path_str, texts, base_cwd)

    if norm_name in PATCH_TOOLS:
        patch_text = ""
        for key in ("command", "input", "patch", "raw_input"):
            val = args.get(key)
            if isinstance(val, str) and val.strip():
                patch_text = val
                break
        if patch_text:
            return inspect_apply_patch(scanner, patch_text, base_cwd)
        return "pass", None

    if norm_name in SHELL_TOOLS:
        raw_cmd = args.get("CommandLine") or args.get("command") or args.get("cmd") or ""
        if isinstance(raw_cmd, list):
            cmd = " ".join(str(x) for x in raw_cmd)
        elif isinstance(raw_cmd, str):
            cmd = raw_cmd
        else:
            cmd = ""
        return inspect_shell_command(scanner, cmd, base_cwd)

    return "pass", None


def run_self_test() -> int:
    scanner = load_scanner()
    repo = str(REPO_ROOT)
    gh_tok = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8"

    cases = [
        # Antigravity
        ("antigravity: deny .p8", {"toolCall": {"name": "write_file", "args": {"Path": f"{repo}/ios/AuthKey_ABC123.p8", "Content": "x"}}}, "deny"),
        ("antigravity: ask .env", {"toolCall": {"name": "write_file", "args": {"Path": f"{repo}/.env", "Content": "FOO=bar"}}}, "ask"),
        ("antigravity: deny token in code", {"toolCall": {"name": "write_file", "args": {"Path": f"{repo}/src/app.ts", "Content": f"const k='{gh_tok}'"}}}, "deny"),
        ("antigravity: ask --no-verify", {"toolCall": {"name": "run_command", "args": {"CommandLine": "git commit --no-verify -m 'docs: x'"}}}, "ask"),
        ("antigravity: allow normal", {"toolCall": {"name": "run_command", "args": {"CommandLine": "git status"}}}, "pass"),
        # Claude Code
        ("claude: deny Write .p8", {"hook_event_name": "PreToolUse", "tool_name": "Write", "tool_input": {"file_path": f"{repo}/ios/AuthKey_123.p8", "content": "x"}, "cwd": repo}, "deny"),
        ("claude: ask Edit .env", {"hook_event_name": "PreToolUse", "tool_name": "Edit", "tool_input": {"file_path": f"{repo}/.env", "new_string": "A=1"}, "cwd": repo}, "ask"),
        ("claude: deny Edit secret", {"hook_event_name": "PreToolUse", "tool_name": "Edit", "tool_input": {"file_path": f"{repo}/src/cfg.ts", "new_string": f"key='{gh_tok}'"}, "cwd": repo}, "deny"),
        ("claude: deny Bash gh token", {"hook_event_name": "PreToolUse", "tool_name": "Bash", "tool_input": {"command": f"gh pr comment 1 --body '{gh_tok}'"}, "cwd": repo}, "deny"),
        ("claude: ask Bash force push", {"hook_event_name": "PreToolUse", "tool_name": "Bash", "tool_input": {"command": "git push --force origin feat"}, "cwd": repo}, "ask"),
        ("claude: allow .env.example", {"hook_event_name": "PreToolUse", "tool_name": "Write", "tool_input": {"file_path": f"{repo}/.env.example", "content": "API_KEY=YOUR_API_KEY"}, "cwd": repo}, "pass"),
        # Codex
        ("codex: deny apply_patch .p8", {"hook_event_name": "PreToolUse", "tool_name": "apply_patch", "tool_input": {"command": "*** Begin Patch\n*** Add File: ios/AuthKey_99.p8\n+secret\n*** End Patch"}, "cwd": repo}, "deny"),
        ("codex: deny apply_patch token", {"hook_event_name": "PreToolUse", "tool_name": "apply_patch", "tool_input": {"command": f"*** Begin Patch\n*** Update File: src/a.ts\n+const t = '{gh_tok}';\n*** End Patch"}, "cwd": repo}, "deny"),
        ("codex: ask apply_patch .env", {"hook_event_name": "PreToolUse", "tool_name": "apply_patch", "tool_input": {"command": "*** Begin Patch\n*** Add File: .env\n+FOO=bar\n*** End Patch"}, "cwd": repo}, "ask"),
        ("codex: deny Bash redirect .p8", {"hook_event_name": "PreToolUse", "tool_name": "Bash", "tool_input": {"command": "echo hi > ios/AuthKey_1.p8"}, "cwd": repo}, "deny"),
        ("codex: allow normal patch", {"hook_event_name": "PreToolUse", "tool_name": "apply_patch", "tool_input": {"command": "*** Begin Patch\n*** Update File: README.md\n+# Hello\n*** End Patch"}, "cwd": repo}, "pass"),
        # Gemini CLI
        ("gemini: deny write_file token", {"hook_event_name": "BeforeTool", "tool_name": "write_file", "tool_input": {"file_path": "src/x.dart", "content": f"final t = '{gh_tok}';"}, "cwd": repo}, "deny"),
        ("gemini: ask run_shell_command --no-verify", {"hook_event_name": "BeforeTool", "tool_name": "run_shell_command", "tool_input": {"command": "git commit --no-verify -m 'chore: x'"}, "cwd": repo}, "ask"),
        # Cursor
        ("cursor: deny beforeShellExecution token", {"command": f"curl -H 'Authorization: Bearer {gh_tok}' https://api.example.com", "cwd": repo}, "deny"),
        ("cursor: allow beforeShellExecution safe", {"command": "git diff --stat", "cwd": repo}, "pass"),
    ]

    for label, payload, expected in cases:
        decision, reason = evaluate(scanner, payload)
        assert decision == expected, f"{label}: expected {expected!r}, got {decision!r} ({reason})"

    # Verify PR number parser for gh pr merge enforcement (offline unit check)
    assert extract_pr_number_from_merge_cmd("gh pr merge 42 --squash --delete-branch") == 42
    assert extract_pr_number_from_merge_cmd("gh pr merge https://github.com/iiiivaska/TraVerse/pull/99 --squash") == 99
    assert extract_pr_number_from_merge_cmd("gh pr merge --help") == -1
    assert extract_pr_number_from_merge_cmd("gh pr merge --squash") is None

    # Verify pre-PR README sync command detector
    assert should_check_readme_sync("gh pr create --title 'feat: x' --body 'y'") == (True, "origin/main")
    assert should_check_readme_sync("gh pr create --draft --title 'feat: x'") == (False, None)
    assert should_check_readme_sync("gh pr create -d --title 'feat: x'") == (False, None)
    assert should_check_readme_sync("gh pr create --help") == (False, None)
    assert should_check_readme_sync("gh pr ready 56") == (True, "origin/main")
    assert should_check_readme_sync("gh pr ready 56 --undo") == (False, None)
    assert should_check_readme_sync("gh pr create --base release/v1.0 --title 'fix: x'") == (True, "origin/release/v1.0")

    # Verify direct git push to main blocker (including --all/--mirror/--branches/wildcards & compound cmds)
    assert is_direct_push_to_main("git push origin main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push origin +HEAD:main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push origin HEAD:refs/heads/main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push --all origin", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push --mirror origin", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push --branches origin", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push origin 'refs/heads/*:refs/heads/*'", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push origin :", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git push", REPO_ROOT, branch_override="main") is True
    assert is_direct_push_to_main("git push origin HEAD", REPO_ROOT, branch_override="main") is True
    assert is_direct_push_to_main("git push -u origin feat/issue-50-wal", REPO_ROOT, branch_override="feat/issue-50-wal") is False
    assert is_direct_push_to_main("git push origin HEAD:chore/fix-ci", REPO_ROOT, branch_override="main") is False
    assert is_direct_push_to_main("git push", REPO_ROOT, branch_override="chore/fix-ci") is False
    assert is_direct_push_to_main("git push origin v0.1.0", REPO_ROOT, branch_override="main") is False
    assert is_direct_push_to_main("git push --dry-run origin main", REPO_ROOT, branch_override="main") is False
    assert is_direct_push_to_main("git status\ngit push origin main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git status;git push origin main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("git status&&git push origin main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("FOO=1 BAR=2 env -u X git push origin main", REPO_ROOT, branch_override="feat/x") is True
    assert is_direct_push_to_main("echo 'git push origin main'", REPO_ROOT, branch_override="main") is False
    assert (
        is_direct_push_to_main("git commit -m 'explain git push origin main'\ngit push -u origin feat/x", REPO_ROOT, branch_override="feat/x")
        is False
    )

    # Verify compound shell commands respect deny > ask > pass precedence (never bypassed by draft pass)
    dec_compound, _ = inspect_shell_command(scanner, "git push origin main && gh pr create --draft", REPO_ROOT)
    assert dec_compound == "deny", f"Expected deny on compound push-to-main + draft PR, got {dec_compound!r}"
    dec_multiline, _ = inspect_shell_command(scanner, "git status\ngit push origin main", REPO_ROOT)
    assert dec_multiline == "deny", f"Expected deny on multiline push-to-main, got {dec_multiline!r}"
    dec_semi, _ = inspect_shell_command(scanner, "git status;git push origin main", REPO_ROOT)
    assert dec_semi == "deny", f"Expected deny on semicolon push-to-main, got {dec_semi!r}"
    dec_nv, _ = inspect_shell_command(scanner, "git commit --no-verify -m 'x' && gh pr create --draft", REPO_ROOT)
    assert dec_nv == "ask", f"Expected ask on compound --no-verify + draft PR, got {dec_nv!r}"

    # Verify configured `remote.<name>.push` targeting `main` is caught even from a feature branch
    import tempfile
    with tempfile.TemporaryDirectory(prefix="secret-guard-push-cfg-") as tmp:
        tmp_repo = Path(tmp)
        subprocess.run(["git", "-C", str(tmp_repo), "init", "-b", "feat/demo"], check=True, capture_output=True)
        subprocess.run(
            ["git", "-C", str(tmp_repo), "config", "remote.origin.push", "HEAD:refs/heads/main"],
            check=True,
            capture_output=True,
        )
        assert is_direct_push_to_main("git push origin", tmp_repo) is True
        assert is_direct_push_to_main("git push", tmp_repo) is True

    # Verify App Store / Google Play pre-submission command detector
    assert detect_store_submit_platform("asc builds upload --ipa TraVerse.ipa") == "ios"
    assert detect_store_submit_platform("asc --verbose builds upload --ipa TraVerse.ipa") == "ios"
    assert detect_store_submit_platform("asc builds upload --ipa TraVerse.ipa --notes -n") == "ios"
    assert detect_store_submit_platform('asc review submissions-submit --id "SUBMISSION_ID" --confirm') == "ios"
    assert detect_store_submit_platform("asc --profile prod review submissions-submit --id 123 --confirm") == "ios"
    assert detect_store_submit_platform("asc review submissions-list --app 123") is None
    assert detect_store_submit_platform("asc builds list --output release") is None
    assert detect_store_submit_platform("bundle exec fastlane ios release") == "ios"
    assert detect_store_submit_platform("fastlane run upload_to_testflight") == "ios"
    assert detect_store_submit_platform("fastlane run upload_to_play_store") == "android"
    assert detect_store_submit_platform("xcrun altool --upload-app -f TraVerse.ipa") == "ios"
    assert detect_store_submit_platform("iTMSTransporter -m upload -assetFile TraVerse.ipa") == "ios"
    assert detect_store_submit_platform("xcodebuild -exportArchive -archivePath build.xcarchive") == "ios"
    assert detect_store_submit_platform("gplay release --track production") == "android"
    assert detect_store_submit_platform("gplay tracks-release --track production") == "android"
    assert detect_store_submit_platform("gplay promote --from internal --to production") == "android"
    assert detect_store_submit_platform("./gradlew :apps:android:publishReleaseBundle") == "android"
    assert detect_store_submit_platform("./gradlew :apps:android:publishProdReleaseBundle") == "android"
    assert detect_store_submit_platform("./gradlew publishToMavenLocal") is None
    assert detect_store_submit_platform("fastlane release") == "both"
    assert detect_store_submit_platform("echo ok\nfastlane deliver") == "ios"
    assert detect_store_submit_platform("APP_STORE_GUARD_OK=1 asc builds upload --ipa x.ipa") is None
    assert detect_store_submit_platform('APP_STORE_GUARD_OK=1 asc review submissions-submit --id "SUB" --confirm') is None
    assert detect_store_submit_platform("xcodebuild test -scheme TraVerse") is None
    assert detect_store_submit_platform("gradle :packages:domain-core:jvmTest") is None
    assert detect_store_submit_platform("echo 'fastlane deliver'") is None
    assert detect_store_submit_platform("git commit -m 'asc builds upload & fastlane deliver'") is None

    # Verify inspect_store_compliance maps exit 0 -> pass, exit 2 -> deny, exit 1 -> ask
    with tempfile.TemporaryDirectory(prefix="secret-guard-store-") as tmp:
        mock_root = Path(tmp)
        mock_scripts = mock_root / "scripts"
        mock_scripts.mkdir(parents=True)
        mock_script = mock_scripts / "check-store-compliance.sh"
        mock_script.write_text(
            "#!/usr/bin/env bash\n"
            "echo \"REPORT_STDOUT mode=$MOCK_STORE_RC\"\n"
            "echo \"minor stderr\" >&2\n"
            "exit \"${MOCK_STORE_RC:-0}\"\n",
            encoding="utf-8",
        )
        mock_script.chmod(0o755)
        old_rc = os.environ.get("MOCK_STORE_RC")
        try:
            os.environ["MOCK_STORE_RC"] = "0"
            assert inspect_store_compliance("asc builds upload --ipa x.ipa", mock_root)[0] == "pass"
            os.environ["MOCK_STORE_RC"] = "2"
            d2, r2 = inspect_store_compliance("asc builds upload --ipa x.ipa", mock_root)
            assert d2 == "deny" and r2 is not None and "REPORT_STDOUT" in r2
            d2_sub, r2_sub = inspect_store_compliance(
                'asc review submissions-submit --id "SUBMISSION_ID" --confirm',
                mock_root,
            )
            assert d2_sub == "deny" and r2_sub is not None and "REPORT_STDOUT" in r2_sub
            os.environ["MOCK_STORE_RC"] = "1"
            d1, r1 = inspect_store_compliance("asc builds upload --ipa x.ipa", mock_root)
            assert d1 == "ask" and r1 is not None and "REPORT_STDOUT" in r1
        finally:
            if old_rc is None:
                os.environ.pop("MOCK_STORE_RC", None)
            else:
                os.environ["MOCK_STORE_RC"] = old_rc

    # Verify mandatory --milestone guard on `gh issue create`
    assert detect_missing_issue_milestone('gh issue create --title "test"') is True
    assert detect_missing_issue_milestone('echo ok && gh issue create --title x') is True
    assert detect_missing_issue_milestone('echo ok\ngh issue create --title x') is True
    assert detect_missing_issue_milestone('echo ok;gh issue create --title x') is True
    assert detect_missing_issue_milestone('gh issue create --title "x --milestone fake"') is True
    assert detect_missing_issue_milestone('gh issue create --title "x -m fake" --body "--milestone v1"') is True
    assert detect_missing_issue_milestone('gh issue create --title --milestone') is True
    assert detect_missing_issue_milestone('gh issue create --title x --milestone ""') is True
    assert detect_missing_issue_milestone('gh issue create --title x --milestone=') is True
    assert detect_missing_issue_milestone('gh issue create --title x --milestone') is True
    assert detect_missing_issue_milestone('gh issue create --title "x" --milestone "v0.1.0 — Internal Alpha"') is False
    assert detect_missing_issue_milestone('gh issue create --title "x" -m "v0.1.0 — Internal Alpha"') is False
    assert detect_missing_issue_milestone('gh issue create --title "x" --milestone="v0.1.0 — Internal Alpha"') is False
    assert detect_missing_issue_milestone('gh issue create --title "x" -mv0.1.0') is False
    assert detect_missing_issue_milestone('gh issue create --help') is False
    assert detect_missing_issue_milestone('gh issue create -h') is False
    assert detect_missing_issue_milestone('gh issue create --dry-run --title x') is False
    assert detect_missing_issue_milestone('ALLOW_NO_MILESTONE=1 gh issue create --title x') is False
    assert detect_missing_issue_milestone('env ALLOW_NO_MILESTONE=1 gh issue create --title x') is False
    assert detect_missing_issue_milestone("echo 'gh issue create --title x'") is False
    assert detect_missing_issue_milestone('gh --repo iiiivaska/TraVerse issue create --title x --body y') is True
    assert detect_missing_issue_milestone('gh -R iiiivaska/TraVerse issue create --title x') is True
    assert detect_missing_issue_milestone('gh --repo=iiiivaska/TraVerse issue create --title x') is True
    assert detect_missing_issue_milestone('gh issue --repo iiiivaska/TraVerse create --title x') is True
    assert detect_missing_issue_milestone('gh issue -R iiiivaska/TraVerse create --title x') is True
    assert detect_missing_issue_milestone('gh --repo iiiivaska/TraVerse issue create --title x --milestone "v0.1.0 — Internal Alpha"') is False
    assert detect_missing_issue_milestone('gh -R iiiivaska/TraVerse issue create --title x -m "v0.1.0 — Internal Alpha"') is False
    assert detect_missing_issue_milestone('gh --repo iiiivaska/TraVerse issue create --help') is False
    assert detect_missing_issue_milestone('gh --repo iiiivaska/TraVerse pr create --title x') is False
    assert detect_missing_issue_milestone('gh issue new --title x --body y') is True
    assert detect_missing_issue_milestone('gh --repo iiiivaska/TraVerse issue new --title x') is True
    assert detect_missing_issue_milestone('gh issue new --title x --milestone "v0.1.0 — Internal Alpha"') is False
    assert detect_missing_issue_milestone('gh issue list --state open') is False

    # Verify cross-agent shell evaluation denies missing milestone and passes valid milestone
    for proto_payload in (
        {"toolCall": {"name": "run_command", "args": {"CommandLine": 'gh issue create --title "x"'}}},
        {"toolCall": {"name": "run_command", "args": {"CommandLine": 'gh issue new --title "x"'}}},
        {"hook_event_name": "PreToolUse", "tool_name": "Bash", "tool_input": {"command": 'echo ok && gh issue create --title "x --milestone fake"'}, "cwd": repo},
        {"hook_event_name": "BeforeTool", "tool_name": "run_shell_command", "tool_input": {"command": 'gh issue create --title "x"'}, "cwd": repo},
        {"command": 'gh issue create --title "x"', "cwd": repo},
    ):
        d_ms, r_ms = evaluate(scanner, proto_payload)
        assert d_ms == "deny" and r_ms is not None and "--milestone" in r_ms
    d_ms_ok, _ = evaluate(
        scanner,
        {"toolCall": {"name": "run_command", "args": {"CommandLine": 'gh issue create --title "x" --milestone "v0.1.0 — Internal Alpha"'}}},
    )
    assert d_ms_ok == "pass"

    print(
        f"secret-guard self-test: PASS ({len(cases)} cross-agent cases + 4 merge-gate + "
        f"7 readme-sync + 26 pr-only-main + 31 store-compliance + 39 issue-milestone cases)"
    )
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Universal cross-agent secret & git-safety guard")
    parser.add_argument(
        "--protocol",
        choices=["auto", "antigravity", "claude", "codex", "gemini", "cursor"],
        default="auto",
        help="Calling agent hook protocol",
    )
    parser.add_argument("--self-test", action="store_true", help="Run built-in cross-agent self-tests")
    cli_args = parser.parse_args()

    if cli_args.self_test:
        return run_self_test()

    try:
        payload = json.load(sys.stdin)
        if not isinstance(payload, dict):
            payload = {}
    except Exception:
        payload = {}

    protocol = detect_protocol(payload, cli_args.protocol)

    try:
        scanner = load_scanner()
        decision, reason = evaluate(scanner, payload)
    except Exception:
        decision, reason = "pass", None

    return emit_decision(protocol, decision, reason)


if __name__ == "__main__":
    raise SystemExit(main())
