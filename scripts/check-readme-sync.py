#!/usr/bin/env python3
"""Verify root README.md stays synchronized with the live repository structure and PR changes.

Two complementary checks (zero external dependencies):
  1. Structural audit (`--check-structure`, always on):
     - Every top-level module in `packages/*`, `apps/*`, `pipelines/*` is referenced in `README.md`.
     - Every numbered ADR (`docs/adr/00*.md`) is referenced in `README.md`.
     - Every script in `scripts/*.{py,sh}` is referenced in `README.md`.
     - Every GitHub Actions workflow in `.github/workflows/*.yml` is referenced in `README.md`.
     - Every cross-agent hook in `.agents/hooks/*.py` is referenced in `README.md`.
     - Every local relative Markdown link in `README.md` resolves to an existing file/directory.
  2. PR / branch diff audit (`--diff-base <git-ref>`):
     - Detects README-impacting changes on the current branch vs `<git-ref>` (new/deleted/renamed
       packages/apps/pipelines, package README/CHANGELOG milestone updates, ADRs, product specs,
       GTM/research/design docs, root build files, scripts, workflows, hooks, or skills).
     - Fails if any README-impacting file changed without a corresponding update to `README.md`.

Used by:
  - Cross-agent PreToolUse guard (`.agents/hooks/secret-guard.py`) before `gh pr create` / `gh pr ready`
  - GitHub Actions (`.github/workflows/pr-checks.yml` & `.github/workflows/security.yml`)
  - Manual runs (`python3 scripts/check-readme-sync.py --diff-base origin/main`)
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[1]

MD_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
ADR_FILE_RE = re.compile(r"^\d{3}-.+\.md$")

# Paths whose addition/deletion/modification signals a meaningful repo state change
# that should be reflected (or consciously checked) in root README.md before opening a PR.
DIFF_IMPACT_PATTERNS: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"^PRODUCT\.md$"), "product brief"),
    (re.compile(r"^CONTEXT\.md$"), "domain glossary"),
    (re.compile(r"^CHANGELOG\.md$"), "release changelog"),
    (re.compile(r"^CMakeLists\.txt$|^settings\.gradle\.kts$|^build\.gradle\.kts$"), "root build topology"),
    (re.compile(r"^packages/[^/]+/(?:README|CHANGELOG|API)\.md$"), "package milestone / API doc"),
    (re.compile(r"^apps/[^/]+/README\.md$"), "app shell doc"),
    (re.compile(r"^pipelines/[^/]+/README\.md$"), "pipeline doc"),
    (re.compile(r"^docs/adr/\d{3}-.+\.md$|^docs/adr/README\.md$"), "ADR decision"),
    (re.compile(r"^docs/product/(?:0\d-[^/]+|README)\.md$"), "product spec"),
    (re.compile(r"^docs/product/gtm/[^/]+\.md$"), "GTM / ASO doc"),
    (re.compile(r"^docs/research/(?:market|tech)/[^/]+\.md$"), "research / tech spike"),
    (re.compile(r"^docs/design/(?:README|CHANGELOG|[^/]+)\.md$"), "Figma design-first doc"),
    (re.compile(r"^scripts/[^/]+\.(?:py|sh)$"), "repo script"),
    (re.compile(r"^\.github/workflows/[^/]+\.ya?ml$"), "GitHub Actions workflow"),
    (re.compile(r"^\.agents/hooks/[^/]+\.py$"), "cross-agent hook"),
    (re.compile(r"^\.agents/skills/[^/]+/SKILL\.md$"), "agent skill"),
]


def _is_mentioned(readme_text: str, candidates: list[str]) -> bool:
    return any(c in readme_text for c in candidates)


def check_structure(repo_root: Path) -> list[str]:
    issues: list[str] = []
    readme_path = repo_root / "README.md"
    if not readme_path.is_file():
        return ["Root README.md is missing."]

    readme_text = readme_path.read_text(encoding="utf-8", errors="replace")

    # 1. packages/*, apps/*, pipelines/* directories
    for group in ("packages", "apps", "pipelines"):
        group_dir = repo_root / group
        if not group_dir.is_dir():
            continue
        for entry in sorted(group_dir.iterdir()):
            if not entry.is_dir() or entry.name.startswith("."):
                continue
            rel = f"{group}/{entry.name}"
            # Accept either exact `group/name` or tree line `entry.name/` (or `entry.name `)
            if not _is_mentioned(readme_text, [rel, f"{entry.name}/", f"`{entry.name}`"]):
                issues.append(f"Undocumented {group} module in README.md: `{rel}`")

    # 2. Numbered ADRs in docs/adr/
    adr_dir = repo_root / "docs" / "adr"
    if adr_dir.is_dir():
        for entry in sorted(adr_dir.iterdir()):
            if entry.is_file() and ADR_FILE_RE.match(entry.name):
                adr_num = entry.name[:3]
                if not _is_mentioned(readme_text, [entry.name, f"ADR-{adr_num}"]):
                    issues.append(f"Undocumented ADR in README.md: `docs/adr/{entry.name}`")

    # 3. Top-level scripts in scripts/
    scripts_dir = repo_root / "scripts"
    if scripts_dir.is_dir():
        for entry in sorted(scripts_dir.iterdir()):
            if entry.is_file() and entry.suffix in (".py", ".sh") and not entry.name.startswith("_"):
                if not _is_mentioned(readme_text, [entry.name]):
                    issues.append(f"Undocumented script in README.md: `scripts/{entry.name}`")

    # 4. GitHub Actions workflows
    wf_dir = repo_root / ".github" / "workflows"
    if wf_dir.is_dir():
        for entry in sorted(wf_dir.iterdir()):
            if entry.is_file() and entry.suffix in (".yml", ".yaml"):
                if not _is_mentioned(readme_text, [entry.name]):
                    issues.append(f"Undocumented workflow in README.md: `.github/workflows/{entry.name}`")

    # 5. Cross-agent hooks
    hooks_dir = repo_root / ".agents" / "hooks"
    if hooks_dir.is_dir():
        for entry in sorted(hooks_dir.iterdir()):
            if entry.is_file() and entry.suffix == ".py" and not entry.name.startswith("_"):
                if not _is_mentioned(readme_text, [entry.name]):
                    issues.append(f"Undocumented cross-agent hook in README.md: `.agents/hooks/{entry.name}`")

    # 6. Broken local relative Markdown links in README.md
    for m in MD_LINK_RE.finditer(readme_text):
        raw_target = m.group(1).strip()
        if not raw_target or raw_target.startswith(("#", "http://", "https://", "mailto:", "file://")):
            continue
        # Strip optional title (`path "title"`) and `#anchor`
        target = raw_target.split()[0].split("#", 1)[0]
        if not target:
            continue
        resolved = (repo_root / target).resolve()
        try:
            resolved.relative_to(repo_root.resolve())
        except ValueError:
            continue
        if not resolved.exists():
            issues.append(f"Broken relative link in README.md: `{target}` (does not exist)")

    return issues


def collect_changed_files(repo_root: Path, diff_base: str) -> list[tuple[str, str]]:
    """Collect `(status, path)` pairs vs `diff_base` (committed + staged + unstaged)."""
    seen: dict[str, str] = {}

    def _run_diff(args: list[str]) -> None:
        proc = subprocess.run(
            ["git", "-C", str(repo_root), *args],
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
        )
        if proc.returncode != 0:
            return
        for line in proc.stdout.splitlines():
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            status = parts[0].strip()
            # For renames (`R100 old new`), inspect the destination path (and old path)
            if status.startswith("R") and len(parts) >= 3:
                seen[parts[1].strip()] = "D"
                seen[parts[2].strip()] = "A"
            else:
                seen[parts[1].strip()] = status[:1]

    # Branch diff against merge-base (`diff_base...HEAD`)
    _run_diff(["diff", "--name-status", f"{diff_base}...HEAD"])
    # Include uncommitted local changes (staged + unstaged)
    _run_diff(["diff", "--name-status", "--cached"])
    _run_diff(["diff", "--name-status"])

    # Also include untracked files (excluding ignored)
    untracked = subprocess.run(
        ["git", "-C", str(repo_root), "ls-files", "--others", "--exclude-standard"],
        capture_output=True,
        text=True,
        timeout=10,
        check=False,
    )
    if untracked.returncode == 0:
        for line in untracked.stdout.splitlines():
            p = line.strip()
            if p and p not in seen:
                seen[p] = "A"

    return sorted((st, path) for path, st in seen.items())


def check_diff_impact(changed_files: list[tuple[str, str]]) -> tuple[bool, list[str]]:
    """Return `(readme_touched, impacted_reasons)` for a set of `(status, path)` changes."""
    readme_touched = any(path == "README.md" for _, path in changed_files)
    impacted: list[str] = []

    for status, path in changed_files:
        if path == "README.md":
            continue
        # Any newly added or deleted top-level directory entry inside packages/apps/pipelines
        if status in ("A", "D") and re.match(r"^(?:packages|apps|pipelines)/[^/]+/[^/]+$", path):
            impacted.append(f"{path} ({status}: module structure)")
            continue
        for pat, label in DIFF_IMPACT_PATTERNS:
            if pat.match(path):
                impacted.append(f"{path} ({label})")
                break

    return readme_touched, impacted


def run_self_test() -> int:
    with tempfile.TemporaryDirectory(prefix="readme-sync-test-") as tmp:
        root = Path(tmp)
        (root / "packages" / "map-fog-engine").mkdir(parents=True)
        (root / "apps" / "ios").mkdir(parents=True)
        (root / "pipelines" / "region-pack-builder").mkdir(parents=True)
        (root / "docs" / "adr").mkdir(parents=True)
        (root / "docs" / "adr" / "001-mobile-stack.md").write_text("# ADR-001\n", encoding="utf-8")
        (root / "scripts").mkdir(parents=True)
        (root / "scripts" / "check-readme-sync.py").write_text("#!/usr/bin/env python3\n", encoding="utf-8")
        (root / ".github" / "workflows").mkdir(parents=True)
        (root / ".github" / "workflows" / "security.yml").write_text("name: Sec\n", encoding="utf-8")
        (root / ".agents" / "hooks").mkdir(parents=True)
        (root / ".agents/hooks/secret-guard.py").write_text("#!/usr/bin/env python3\n", encoding="utf-8")

        # 1. Incomplete README -> flags every missing item + broken link
        (root / "README.md").write_text(
            "# Demo\nSee [Broken](docs/does-not-exist.md) and `packages/map-fog-engine`.\n",
            encoding="utf-8",
        )
        errs = check_structure(root)
        assert any("apps/ios" in e for e in errs), errs
        assert any("pipelines/region-pack-builder" in e for e in errs), errs
        assert any("001-mobile-stack.md" in e for e in errs), errs
        assert any("check-readme-sync.py" in e for e in errs), errs
        assert any("security.yml" in e for e in errs), errs
        assert any("secret-guard.py" in e for e in errs), errs
        assert any("docs/does-not-exist.md" in e for e in errs), errs

        # 2. Complete README -> 0 errors
        (root / "README.md").write_text(
            "# Demo\n"
            "- `packages/map-fog-engine`, `apps/ios`, `pipelines/region-pack-builder`\n"
            "- [`ADR-001`](docs/adr/001-mobile-stack.md)\n"
            "- `check-readme-sync.py`, `security.yml`, `secret-guard.py`\n",
            encoding="utf-8",
        )
        assert check_structure(root) == []

    # 3. Diff impact detection: internal code edit -> no README requirement
    touched, imp = check_diff_impact([("M", "packages/map-fog-engine/fog-prep/src/cull.cpp")])
    assert not touched and imp == []

    # 4. Diff impact detection: new ADR without README.md -> triggers
    touched, imp = check_diff_impact([("A", "docs/adr/006-sync.md")])
    assert not touched and len(imp) == 1

    # 5. Diff impact detection: new script WITH README.md updated -> clean
    touched, imp = check_diff_impact([("A", "scripts/new-tool.py"), ("M", "README.md")])
    assert touched and len(imp) == 1

    print("check-readme-sync self-test: PASS (5 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Check that root README.md is synchronized with repository state")
    parser.add_argument("--repo-root", default=str(REPO_ROOT), help="Repository root path")
    parser.add_argument("--check-structure", action="store_true", help="Verify README covers all live repo modules/ADRs/scripts/workflows/hooks and has no broken links")
    parser.add_argument("--diff-base", help="Also verify PR/branch diff against this git ref (e.g. origin/main) updated README.md when README-impacting files changed")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    repo_root = Path(args.repo_root).expanduser().resolve()
    run_structure = args.check_structure or not args.diff_base

    failures: list[str] = []

    if run_structure or args.diff_base:
        failures.extend(check_structure(repo_root))

    if args.diff_base:
        changed = collect_changed_files(repo_root, args.diff_base)
        readme_touched, impacted = check_diff_impact(changed)
        if impacted and not readme_touched:
            preview = ", ".join(impacted[:8])
            if len(impacted) > 8:
                preview += f" (+{len(impacted) - 8} more)"
            failures.append(
                "Branch modifies README-impacting files without updating root README.md: "
                f"{preview}. Sync README.md (status tables, tree, links) before opening/readying this PR."
            )

    if failures:
        sys.stderr.write("README SYNC CHECK FAILED:\n")
        for item in failures:
            sys.stderr.write(f"  - {item}\n")
        return 1

    sys.stdout.write("README sync check: PASS\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
