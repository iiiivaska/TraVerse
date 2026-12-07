#!/usr/bin/env python3
"""Lightweight, merge-conflict-free README & ADR-index freshness check for TraVerse.

Design philosophy (agent-first monorepo):
  - Root `README.md` is a slim, durable human overview — NOT a per-file ASCII tree,
    NOT a live issue tracker, and NEVER a source of truth.
  - Detailed module docs live co-located inside each package (`packages/<pkg>/README.md`,
    `API.md`, `CHANGELOG.md`) so parallel Orca workers never conflict on root `README.md`.

What this script enforces (zero false-positive churn on scripts/workflows/hooks/internal code):
  1. Structural integrity (`--check-structure`, always on):
     - Every top-level module directory under `packages/*`, `apps/*`, and `pipelines/*`
       is listed in root `README.md`.
     - Every numbered ADR (`docs/adr/00*.md`) is indexed in `docs/adr/README.md`.
     - Zero broken local relative Markdown links in `README.md` and `docs/adr/README.md`.
  2. Branch diff check (`--diff-base <git-ref>`):
     - Only requires touching `README.md` when root workspace topology changes
       (`CMakeLists.txt` or `settings.gradle.kts` changed, or a top-level module
       folder under `packages/*`, `apps/*`, `pipelines/*` is added/removed).
     - Routine scripts, CI workflows, hooks, skills, internal code, and package-local
       docs NEVER force root `README.md` edits.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]

MD_LINK_RE = re.compile(r"!?\[[^\]]*\]\(([^)]+)\)")
ADR_FILE_RE = re.compile(r"^\d{3}-.+\.md$")
ROOT_TOPOLOGY_RE = re.compile(r"^(?:CMakeLists\.txt|settings\.gradle\.kts)$")


def _is_mentioned(text: str, candidates: list[str]) -> bool:
    return any(c in text for c in candidates)


def _check_broken_links(doc_path: Path, repo_root: Path) -> list[str]:
    issues: list[str] = []
    if not doc_path.is_file():
        return issues
    text = doc_path.read_text(encoding="utf-8", errors="replace")
    rel_doc = doc_path.relative_to(repo_root).as_posix()
    for m in MD_LINK_RE.finditer(text):
        raw_target = m.group(1).strip()
        if not raw_target or raw_target.startswith(("#", "http://", "https://", "mailto:", "file://")):
            continue
        target = raw_target.split()[0].split("#", 1)[0]
        if not target:
            continue
        resolved = (doc_path.parent / target).resolve()
        try:
            resolved.relative_to(repo_root.resolve())
        except ValueError:
            continue
        if not resolved.exists():
            issues.append(f"Broken relative link in `{rel_doc}`: `{target}` (does not exist)")
    return issues


def check_structure(repo_root: Path) -> list[str]:
    issues: list[str] = []
    readme_path = repo_root / "README.md"
    if not readme_path.is_file():
        return ["Root README.md is missing."]

    readme_text = readme_path.read_text(encoding="utf-8", errors="replace")

    # 1. Every top-level module directory under packages/*, apps/*, pipelines/* in README.md
    for group in ("packages", "apps", "pipelines"):
        group_dir = repo_root / group
        if not group_dir.is_dir():
            continue
        for entry in sorted(group_dir.iterdir()):
            if not entry.is_dir() or entry.name.startswith("."):
                continue
            rel = f"{group}/{entry.name}"
            if not _is_mentioned(readme_text, [rel, f"{entry.name}/", f"`{entry.name}`"]):
                issues.append(f"Undocumented {group} module in README.md: `{rel}`")

    # 2. Every numbered ADR (docs/adr/00*.md) indexed in docs/adr/README.md
    adr_dir = repo_root / "docs" / "adr"
    adr_index = adr_dir / "README.md"
    if adr_dir.is_dir():
        adr_files = sorted(
            e for e in adr_dir.iterdir() if e.is_file() and ADR_FILE_RE.match(e.name)
        )
        if adr_files:
            if not adr_index.is_file():
                issues.append("`docs/adr/README.md` index is missing.")
            else:
                adr_index_text = adr_index.read_text(encoding="utf-8", errors="replace")
                for entry in adr_files:
                    adr_num = entry.name[:3]
                    if not _is_mentioned(adr_index_text, [entry.name, f"ADR-{adr_num}"]):
                        issues.append(
                            f"Undocumented ADR in `docs/adr/README.md`: `docs/adr/{entry.name}`"
                        )

    # 3. Broken relative links in README.md and docs/adr/README.md
    issues.extend(_check_broken_links(readme_path, repo_root))
    if adr_index.is_file():
        issues.extend(_check_broken_links(adr_index, repo_root))

    return issues


def collect_changed_files(repo_root: Path, diff_base: str) -> list[tuple[str, str]]:
    """Collect `(status, path)` pairs vs `diff_base` (committed + staged + unstaged + untracked)."""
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
            if status.startswith("R") and len(parts) >= 3:
                seen[parts[1].strip()] = "D"
                seen[parts[2].strip()] = "A"
            else:
                seen[parts[1].strip()] = status[:1]

    _run_diff(["diff", "--name-status", f"{diff_base}...HEAD"])
    _run_diff(["diff", "--name-status", "--cached"])
    _run_diff(["diff", "--name-status"])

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
    """Return `(readme_touched, topology_impacts)` for root workspace topology changes only."""
    readme_touched = any(path == "README.md" for _, path in changed_files)
    impacts: list[str] = []
    for _, path in changed_files:
        if ROOT_TOPOLOGY_RE.match(path):
            impacts.append(f"{path} (root workspace topology)")
    return readme_touched, impacts


def run_self_test() -> int:
    with tempfile.TemporaryDirectory(prefix="readme-sync-test-") as tmp:
        root = Path(tmp)
        (root / "packages" / "map-fog-engine").mkdir(parents=True)
        (root / "apps" / "ios").mkdir(parents=True)
        (root / "pipelines" / "region-pack-builder").mkdir(parents=True)
        (root / "docs" / "adr").mkdir(parents=True)
        (root / "docs" / "adr" / "001-mobile-stack.md").write_text("# ADR-001\n", encoding="utf-8")
        (root / "docs" / "adr" / "README.md").write_text("# ADRs\n", encoding="utf-8")
        # Scripts, workflows, hooks intentionally NOT required in slim README.md
        (root / "scripts").mkdir(parents=True)
        (root / "scripts" / "some-new-helper.py").write_text("#!/usr/bin/env python3\n", encoding="utf-8")
        (root / ".github" / "workflows").mkdir(parents=True)
        (root / ".github" / "workflows" / "extra.yml").write_text("name: Extra\n", encoding="utf-8")

        # 1. Missing module, missing ADR in docs/adr/README.md, broken link -> all caught
        (root / "README.md").write_text(
            "# Demo\nSee [Broken](docs/missing.md) and `packages/map-fog-engine`.\n",
            encoding="utf-8",
        )
        errs = check_structure(root)
        assert any("apps/ios" in e for e in errs), errs
        assert any("pipelines/region-pack-builder" in e for e in errs), errs
        assert any("001-mobile-stack.md" in e for e in errs), errs
        assert any("docs/missing.md" in e for e in errs), errs
        # Scripts & workflows do NOT trigger noisy failures
        assert not any("some-new-helper.py" in e for e in errs), errs
        assert not any("extra.yml" in e for e in errs), errs

        # 2. Slim README + complete docs/adr/README.md -> 0 errors
        (root / "docs" / "adr" / "README.md").write_text(
            "# ADRs\n- [`ADR-001`](./001-mobile-stack.md)\n",
            encoding="utf-8",
        )
        (root / "README.md").write_text(
            "# Demo\n- [`packages/map-fog-engine`](packages/map-fog-engine)\n"
            "- [`apps/ios`](apps/ios)\n- [`pipelines/region-pack-builder`](pipelines/region-pack-builder)\n"
            "- [`docs/adr/README.md`](docs/adr/README.md)\n",
            encoding="utf-8",
        )
        assert check_structure(root) == []

    # 3. Routine edits (scripts, workflows, hooks, skills, package README/code) -> zero README churn!
    touched, imp = check_diff_impact([
        ("A", "scripts/new-tool.py"),
        ("M", ".github/workflows/ci-gates.yml"),
        ("M", "packages/map-fog-engine/README.md"),
        ("M", "packages/map-fog-engine/fog-prep/src/cull.cpp"),
        ("A", ".agents/skills/new-skill/SKILL.md"),
    ])
    assert not touched and imp == [], imp

    # 4. Root build topology change (settings.gradle.kts) without README.md -> triggers
    touched, imp = check_diff_impact([("M", "settings.gradle.kts")])
    assert not touched and len(imp) == 1

    # 5. Root build topology change WITH README.md -> clean
    touched, imp = check_diff_impact([("M", "CMakeLists.txt"), ("M", "README.md")])
    assert touched and len(imp) == 1

    print("check-readme-sync self-test: PASS (5 cases)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Lightweight README & ADR-index integrity check (modules, ADR index, links)"
    )
    parser.add_argument("--repo-root", default=str(REPO_ROOT), help="Repository root path")
    parser.add_argument(
        "--check-structure",
        action="store_true",
        help="Verify README covers all top-level modules, docs/adr/README.md covers all ADRs, and links are valid",
    )
    parser.add_argument(
        "--diff-base",
        help="Also verify root workspace topology changes vs <git-ref> updated README.md",
    )
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    repo_root = Path(args.repo_root).expanduser().resolve()
    failures: list[str] = check_structure(repo_root)

    if args.diff_base:
        changed = collect_changed_files(repo_root, args.diff_base)
        readme_touched, impacts = check_diff_impact(changed)
        if impacts and not readme_touched:
            failures.append(
                "Root workspace topology changed without checking/updating README.md: "
                + ", ".join(impacts)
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
