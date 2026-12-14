#!/usr/bin/env python3
"""Generate TestFlight "What to Test" release notes (ru + en-US) from git history.

Zero external pip dependencies (Python 3 stdlib only).
Modes:
  1. Custom notes override (--custom-notes)
  2. AI editor via Gemini (GEMINI_API_KEY -> gemini-2.5-flash) or OpenAI
     (OPENAI_API_KEY -> gpt-4o-mini) with strict timeout and guaranteed
     graceful fallback to deterministic mode on any network/HTTP/schema error.
  3. Deterministic Conventional Commits parser ($0, zero API keys).
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

APPLE_TESTFLIGHT_MAX_CHARS = 4000
DEFAULT_FALLBACK_COMMITS = 20
MAX_RANGE_COMMITS = 80

GROUP_DISPLAY_NAMES: Dict[str, str] = {
    "internal": "Internal",
    "external": "External Beta",
    "rc": "Release Candidate",
}

CONVENTIONAL_RE = re.compile(
    r"^(?P<type>feat|fix|perf|refactor|docs|chore|ci|build|test|style|revert|research)"
    r"(?:\((?P<scope>[^)]+)\))?(?P<breaking>!)?:\s*(?P<subject>.+)$",
    re.IGNORECASE,
)

MAP_OFFLINE_KEYWORDS_RE = re.compile(
    r"\b(?:map|maplibre|fog|hex|h3|valhalla|rout(?:e|ing)|offline|region[-_\s]?pack|"
    r"pmtiles|tile|gps|wal|track|quest|atlas|nav(?:igation)?|tzdata)\b",
    re.IGNORECASE,
)

HttpPostFn = Callable[[str, Dict[str, str], Dict[str, Any], float], Tuple[int, str]]


@dataclass(frozen=True)
class CommitEntry:
    sha: str
    subject: str


def normalize_group_slug(raw: str) -> str:
    slug = re.sub(r"[^a-z0-9-]+", "-", raw.strip().lower()).strip("-")
    return slug or "internal"


def resolve_group_name(group_slug: str, explicit_name: Optional[str] = None) -> str:
    if explicit_name and explicit_name.strip():
        return explicit_name.strip()
    return GROUP_DISPLAY_NAMES.get(group_slug, group_slug.replace("-", " ").title())


def truncate_notes(text: str, max_chars: int = APPLE_TESTFLIGHT_MAX_CHARS) -> str:
    limit = min(max(1, max_chars), APPLE_TESTFLIGHT_MAX_CHARS)
    cleaned = text.replace("\r\n", "\n").replace("\r", "\n").strip()
    if len(cleaned) <= limit:
        return cleaned
    if limit == 1:
        return cleaned[:1]
    budget = limit - 1
    candidate = cleaned[:budget]
    nl_pos = candidate.rfind("\n")
    if nl_pos >= int(budget * 0.6):
        candidate = candidate[:nl_pos].rstrip()
    else:
        sp_pos = candidate.rfind(" ")
        if sp_pos >= int(budget * 0.7):
            candidate = candidate[:sp_pos].rstrip()
        else:
            candidate = candidate.rstrip()
    return f"{candidate}…"


def _run_git(args: Sequence[str], repo_root: Path) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", "-C", str(repo_root), *args],
        capture_output=True,
        text=True,
        check=False,
    )


def _git_ref_exists(ref: str, repo_root: Path) -> bool:
    if not ref:
        return False
    res = _run_git(["rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}"], repo_root)
    return res.returncode == 0


def collect_commits(
    repo_root: Path,
    group_slug: str,
    since_ref: Optional[str] = None,
    head_ref: str = "HEAD",
    fallback_count: int = DEFAULT_FALLBACK_COMMITS,
) -> Tuple[List[CommitEntry], Optional[str], str]:
    """Collect commit entries, resolved since_ref (if any), and short head SHA."""
    head_proc = _run_git(["rev-parse", "--short", head_ref], repo_root)
    head_sha = head_proc.stdout.strip() if head_proc.returncode == 0 else "unknown"

    resolved_since: Optional[str] = None
    if since_ref and since_ref.strip():
        candidate = since_ref.strip()
        if _git_ref_exists(candidate, repo_root):
            resolved_since = candidate
        else:
            sys.stderr.write(
                f"warning: --since-ref '{candidate}' not found in git; "
                f"falling back to last {fallback_count} commits.\n"
            )
    else:
        auto_tag = f"tf-{group_slug}-last"
        if _git_ref_exists(f"refs/tags/{auto_tag}", repo_root):
            resolved_since = auto_tag

    if resolved_since:
        log_args = [
            "log",
            "--no-merges",
            f"-n{MAX_RANGE_COMMITS}",
            "--pretty=format:%h%x1f%s",
            f"{resolved_since}..{head_ref}",
        ]
    else:
        log_args = [
            "log",
            "--no-merges",
            f"-n{max(1, fallback_count)}",
            "--pretty=format:%h%x1f%s",
            head_ref,
        ]

    log_proc = _run_git(log_args, repo_root)
    commits: List[CommitEntry] = []
    if log_proc.returncode == 0:
        for line in log_proc.stdout.splitlines():
            if not line.strip():
                continue
            parts = line.split("\x1f", 1)
            if len(parts) == 2:
                commits.append(CommitEntry(sha=parts[0].strip(), subject=parts[1].strip()))
            else:
                commits.append(CommitEntry(sha="", subject=line.strip()))

    return commits, resolved_since, head_sha


def _clean_subject(raw_subject: str) -> Tuple[str, str, str]:
    """Parse Conventional Commit and return (ctype, scope, cleaned_subject)."""
    subject = raw_subject.strip()
    m = CONVENTIONAL_RE.match(subject)
    if not m:
        cleaned = re.sub(r"\s+", " ", subject).strip()
        return "", "", cleaned
    ctype = (m.group("type") or "").lower()
    scope = (m.group("scope") or "").strip()
    body = re.sub(r"\s+", " ", (m.group("subject") or "").strip())
    if body and not re.match(r"^(?:v\d|[a-z][A-Z])", body):
        body = body[0].upper() + body[1:]
    return ctype, scope, body


def _categorize_commit(ctype: str, scope: str, cleaned: str) -> str:
    combined = f"{scope} {cleaned}"
    if MAP_OFFLINE_KEYWORDS_RE.search(combined):
        return "map_offline"
    if ctype == "feat":
        return "new"
    if ctype in ("fix", "revert"):
        return "fixes"
    return "improvements"


def _build_header(
    group_name: str,
    version: Optional[str],
    build_number: Optional[str],
    head_sha: str,
    since_ref: Optional[str],
    lang: str,
) -> str:
    parts = ["TraVerse"]
    if version and build_number:
        parts.append(f"v{version} ({build_number})")
    elif version:
        parts.append(f"v{version}")
    elif build_number:
        parts.append(f"build {build_number}")
    parts.append(group_name)
    if head_sha and head_sha != "unknown":
        parts.append(head_sha)
    line1 = " · ".join(parts)
    if since_ref:
        if lang == "ru":
            return f"{line1}\nИзменения с {since_ref}"
        return f"{line1}\nChanges since {since_ref}"
    return line1


def _checklist_block(group_slug: str, lang: str) -> str:
    if lang == "ru":
        if group_slug == "rc":
            items = [
                "Проверка полного цикла: первый запуск без логина, загрузка Region Pack и офлайн-карта",
                "Запись короткой поездки (1Hz GPS + блокировка экрана) и раскрытие Fog of War",
                "Проверка Privacy Zone, Paywall (цены, «Продолжить бесплатно», «Восстановить покупки») и ссылок Privacy/Terms",
            ]
        elif group_slug == "external":
            items = [
                "Офлайн-загрузка Region Pack и плавность карты с Fog of War",
                "Запись реальной велопоездки (включая фон / заблокированный экран) и офлайн-квест",
                "Импорт .gpx/.fit/.tcx и отправка обратной связи через скриншот в TestFlight при любой ошибке",
            ]
        else:
            items = [
                "Запуск приложения, загрузка Region Pack и рендер карты с Fog of War",
                "Запись тестовой поездки (GPS / фон) и офлайн-маршрутизация Valhalla",
                "Проверка новых правок из списка выше и отсутствие падений",
            ]
        return "Что проверить:\n" + "\n".join(f"• {item}" for item in items)

    if group_slug == "rc":
        items = [
            "End-to-end smoke check: zero-login launch, Region Pack download, and offline map rendering",
            "Short Ride recording (1Hz GPS + locked screen) and Fog of War hex reveal",
            "Privacy Zone masking, Paywall (pricing, Continue Free, Restore Purchases), and Privacy/Terms links",
        ]
    elif group_slug == "external":
        items = [
            "Offline Region Pack download and smooth Fog of War map pan/zoom",
            "Live cycling Ride recording (including background / locked screen) and offline Quest routing",
            "Local .gpx/.fit/.tcx import and TestFlight screenshot feedback for any glitches",
        ]
    else:
        items = [
            "App launch, Region Pack download, and Fog of War map rendering",
            "Test Ride recording (GPS / background) and offline Valhalla routing",
            "Verify the changes listed above with zero crashes",
        ]
    return "What to check:\n" + "\n".join(f"• {item}" for item in items)


def generate_deterministic_notes(
    commits: Sequence[CommitEntry],
    group_slug: str,
    group_name: str,
    version: Optional[str],
    build_number: Optional[str],
    head_sha: str,
    since_ref: Optional[str],
    max_chars: int = APPLE_TESTFLIGHT_MAX_CHARS,
) -> Dict[str, str]:
    buckets: Dict[str, List[str]] = {
        "new": [],
        "map_offline": [],
        "fixes": [],
        "improvements": [],
    }
    seen: set[str] = set()

    for entry in commits:
        ctype, scope, cleaned = _clean_subject(entry.subject)
        if not cleaned:
            continue
        dedup_key = cleaned.lower()
        if dedup_key in seen:
            continue
        seen.add(dedup_key)
        cat = _categorize_commit(ctype, scope, cleaned)
        buckets[cat].append(cleaned)

    ru_titles = [
        ("new", "Новое"),
        ("map_offline", "Карта и оффлайн"),
        ("fixes", "Исправления"),
        ("improvements", "Улучшения"),
    ]
    en_titles = [
        ("new", "New"),
        ("map_offline", "Map & Offline"),
        ("fixes", "Fixes"),
        ("improvements", "Improvements"),
    ]

    def render_locale(lang: str, titles: List[Tuple[str, str]]) -> str:
        sections: List[str] = [
            _build_header(group_name, version, build_number, head_sha, since_ref, lang)
        ]
        any_items = False
        for key, heading in titles:
            items = buckets[key]
            if not items:
                continue
            any_items = True
            lines = [f"{heading}:"] + [f"• {item}" for item in items]
            sections.append("\n".join(lines))

        if not any_items:
            if lang == "ru":
                sections.append("Техническая пересборка для проверки стабильности (новых коммитов с прошлого билда нет).")
            else:
                sections.append("Maintenance rebuild for stability verification (no new commits since the previous build).")

        sections.append(_checklist_block(group_slug, lang))
        return truncate_notes("\n\n".join(sections), max_chars=max_chars)

    return {
        "ru": render_locale("ru", ru_titles),
        "en-US": render_locale("en-US", en_titles),
    }


def generate_custom_notes(
    custom_notes: str,
    group_name: str,
    version: Optional[str],
    build_number: Optional[str],
    head_sha: str,
    max_chars: int = APPLE_TESTFLIGHT_MAX_CHARS,
) -> Dict[str, str]:
    body = custom_notes.strip()
    ru_header = _build_header(group_name, version, build_number, head_sha, None, "ru")
    en_header = _build_header(group_name, version, build_number, head_sha, None, "en-US")
    return {
        "ru": truncate_notes(f"{ru_header}\n\n{body}", max_chars=max_chars),
        "en-US": truncate_notes(f"{en_header}\n\n{body}", max_chars=max_chars),
    }


def _default_http_post(
    url: str,
    headers: Dict[str, str],
    payload: Dict[str, Any],
    timeout: float,
) -> Tuple[int, str]:
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            status = getattr(resp, "status", 200)
            body = resp.read().decode("utf-8", errors="replace")
            return int(status), body
    except urllib.error.HTTPError as exc:
        err_body = ""
        try:
            err_body = exc.read().decode("utf-8", errors="replace")[:300]
        except Exception:
            pass
        raise RuntimeError(f"HTTP {exc.code}: {err_body or exc.reason}") from None


def _strip_json_fences(raw: str) -> str:
    text = raw.strip()
    if text.startswith("```"):
        text = re.sub(r"^```(?:json)?\s*", "", text)
        text = re.sub(r"\s*```$", "", text)
    return text.strip()


def _parse_llm_locales(raw_text: str) -> Dict[str, str]:
    parsed = json.loads(_strip_json_fences(raw_text))
    if not isinstance(parsed, dict):
        raise ValueError("LLM response JSON is not an object")
    ru = parsed.get("ru")
    en_us = parsed.get("en-US") or parsed.get("en_US") or parsed.get("en")
    if not isinstance(ru, str) or not ru.strip():
        raise ValueError("LLM response missing non-empty 'ru' string")
    if not isinstance(en_us, str) or not en_us.strip():
        raise ValueError("LLM response missing non-empty 'en-US' string")
    return {"ru": ru.strip(), "en-US": en_us.strip()}


def _build_llm_prompt(
    commits: Sequence[CommitEntry],
    group_name: str,
    version: Optional[str],
    build_number: Optional[str],
    head_sha: str,
    since_ref: Optional[str],
    max_chars: int,
) -> str:
    commit_lines = "\n".join(
        f"- {c.sha}: {c.subject}" if c.sha else f"- {c.subject}" for c in commits[:60]
    )
    if not commit_lines:
        commit_lines = "- (no new commits since previous build)"
    meta = {
        "app": "TraVerse: Cycling Atlas (offline-first cycling exploration app, Fog of War, H3 hexes, Valhalla offline routing)",
        "group": group_name,
        "version": version or "",
        "build_number": build_number or "",
        "head_sha": head_sha,
        "since_ref": since_ref or "",
        "max_chars_per_locale": min(max_chars, APPLE_TESTFLIGHT_MAX_CHARS),
    }
    return (
        "You are an iOS TestFlight release-notes editor.\n"
        "Convert the git commits below into concise, friendly, human-readable 'What to Test' notes "
        "in BOTH Russian ('ru') and English ('en-US').\n"
        "Rules:\n"
        "1. Return ONLY a strict JSON object with keys \"ru\" and \"en-US\".\n"
        "2. Strip raw Conventional Commit prefixes (feat/fix/chore/etc.) and internal CI trivia.\n"
        "3. Include a 1-line header with app version/build/group/SHA, short categorized bullets, "
        "and a 2-3 bullet test checklist.\n"
        "4. Each locale value MUST be plain text (no Markdown bold/links) and strictly <= "
        f"{min(max_chars, APPLE_TESTFLIGHT_MAX_CHARS)} characters.\n"
        f"Metadata: {json.dumps(meta, ensure_ascii=False)}\n"
        f"Commits:\n{commit_lines}\n"
    )


def generate_ai_notes(
    provider: str,
    api_key: str,
    commits: Sequence[CommitEntry],
    group_name: str,
    version: Optional[str],
    build_number: Optional[str],
    head_sha: str,
    since_ref: Optional[str],
    max_chars: int = APPLE_TESTFLIGHT_MAX_CHARS,
    timeout: float = 20.0,
    http_post_fn: HttpPostFn = _default_http_post,
) -> Dict[str, str]:
    prompt = _build_llm_prompt(
        commits=commits,
        group_name=group_name,
        version=version,
        build_number=build_number,
        head_sha=head_sha,
        since_ref=since_ref,
        max_chars=max_chars,
    )

    if provider == "gemini":
        url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        # Pass key via header (not URL query) so urllib error messages can never leak it.
        headers = {
            "Content-Type": "application/json",
            "x-goog-api-key": api_key,
        }
        payload = {
            "contents": [{"parts": [{"text": prompt}]}],
            "generationConfig": {
                "responseMimeType": "application/json",
                "temperature": 0.2,
            },
        }
        status, body = http_post_fn(url, headers, payload, timeout)
        if status < 200 or status >= 300:
            raise RuntimeError(f"Gemini API HTTP {status}")
        data = json.loads(body)
        candidates = data.get("candidates") or []
        if not candidates:
            raise ValueError("Gemini response has no candidates")
        parts = (candidates[0].get("content") or {}).get("parts") or []
        if not parts or not isinstance(parts[0].get("text"), str):
            raise ValueError("Gemini response missing text part")
        locales = _parse_llm_locales(parts[0]["text"])
    elif provider == "openai":
        url = "https://api.openai.com/v1/chat/completions"
        headers = {
            "Content-Type": "application/json",
            "Authorization": f"Bearer {api_key}",
        }
        payload = {
            "model": "gpt-4o-mini",
            "temperature": 0.2,
            "response_format": {"type": "json_object"},
            "messages": [
                {"role": "system", "content": "Output valid JSON with keys 'ru' and 'en-US' only."},
                {"role": "user", "content": prompt},
            ],
        }
        status, body = http_post_fn(url, headers, payload, timeout)
        if status < 200 or status >= 300:
            raise RuntimeError(f"OpenAI API HTTP {status}")
        data = json.loads(body)
        choices = data.get("choices") or []
        if not choices:
            raise ValueError("OpenAI response has no choices")
        content = (choices[0].get("message") or {}).get("content")
        if not isinstance(content, str):
            raise ValueError("OpenAI response missing message content")
        locales = _parse_llm_locales(content)
    else:
        raise ValueError(f"Unsupported AI provider: {provider}")

    return {
        "ru": truncate_notes(locales["ru"], max_chars=max_chars),
        "en-US": truncate_notes(locales["en-US"], max_chars=max_chars),
    }


def build_notes_payload(
    repo_root: Path,
    group: str = "internal",
    group_name: Optional[str] = None,
    since_ref: Optional[str] = None,
    head_ref: str = "HEAD",
    version: Optional[str] = None,
    build_number: Optional[str] = None,
    custom_notes: Optional[str] = None,
    max_chars: int = APPLE_TESTFLIGHT_MAX_CHARS,
    fallback_commits: int = DEFAULT_FALLBACK_COMMITS,
    timeout: float = 20.0,
    env: Optional[Dict[str, str]] = None,
    http_post_fn: HttpPostFn = _default_http_post,
) -> Dict[str, Any]:
    effective_env = os.environ if env is None else env
    group_slug = normalize_group_slug(group)
    resolved_group_name = resolve_group_name(group_slug, group_name)
    commits, resolved_since, head_sha = collect_commits(
        repo_root=repo_root,
        group_slug=group_slug,
        since_ref=since_ref,
        head_ref=head_ref,
        fallback_count=fallback_commits,
    )

    fallback_reason: Optional[str] = None
    mode = "deterministic"

    if custom_notes and custom_notes.strip():
        locales = generate_custom_notes(
            custom_notes=custom_notes,
            group_name=resolved_group_name,
            version=version,
            build_number=build_number,
            head_sha=head_sha,
            max_chars=max_chars,
        )
        mode = "custom"
    else:
        gemini_key = (effective_env.get("GEMINI_API_KEY") or "").strip()
        openai_key = (effective_env.get("OPENAI_API_KEY") or "").strip()
        ai_provider: Optional[str] = None
        ai_key = ""
        if gemini_key:
            ai_provider = "gemini"
            ai_key = gemini_key
        elif openai_key:
            ai_provider = "openai"
            ai_key = openai_key

        locales = None
        if ai_provider:
            try:
                locales = generate_ai_notes(
                    provider=ai_provider,
                    api_key=ai_key,
                    commits=commits,
                    group_name=resolved_group_name,
                    version=version,
                    build_number=build_number,
                    head_sha=head_sha,
                    since_ref=resolved_since,
                    max_chars=max_chars,
                    timeout=timeout,
                    http_post_fn=http_post_fn,
                )
                mode = f"ai:{ai_provider}"
            except Exception as exc:
                safe_msg = str(exc)
                if ai_key:
                    safe_msg = safe_msg.replace(ai_key, "***")
                fallback_reason = f"{ai_provider} error ({type(exc).__name__}: {safe_msg})"
                sys.stderr.write(
                    f"warning: AI notes generation failed ({fallback_reason}); "
                    "falling back to deterministic changelog.\n"
                )

        if locales is None:
            locales = generate_deterministic_notes(
                commits=commits,
                group_slug=group_slug,
                group_name=resolved_group_name,
                version=version,
                build_number=build_number,
                head_sha=head_sha,
                since_ref=resolved_since,
                max_chars=max_chars,
            )
            mode = "deterministic"

    result: Dict[str, Any] = {
        "ru": locales["ru"],
        "en-US": locales["en-US"],
        "mode": mode,
        "group": group_slug,
        "group_name": resolved_group_name,
        "head_sha": head_sha,
        "since_ref": resolved_since,
        "commit_count": len(commits),
    }
    if version:
        result["version"] = version
    if build_number:
        result["build_number"] = build_number
    if fallback_reason:
        result["fallback_reason"] = fallback_reason
    return result


def render_markdown_summary(payload: Dict[str, Any]) -> str:
    lines = [
        f"### What to Test — {payload.get('group_name', payload.get('group', ''))}",
        "",
        f"- **Режим генерации**: `{payload.get('mode', 'deterministic')}`",
        f"- **Коммитов в диапазоне**: `{payload.get('commit_count', 0)}` (база: `{payload.get('since_ref') or 'last-20'}`, HEAD: `{payload.get('head_sha', 'unknown')}`)",
    ]
    if payload.get("fallback_reason"):
        lines.append(f"- **Fallback**: `{payload['fallback_reason']}`")
    lines.extend(
        [
            "",
            "#### Русский (`ru`)",
            "```text",
            payload["ru"],
            "```",
            "",
            "#### English (`en-US`)",
            "```text",
            payload["en-US"],
            "```",
            "",
        ]
    )
    return "\n".join(lines)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate TestFlight What to Test notes (ru + en-US) from git history"
    )
    parser.add_argument("--group", default="internal", help="Target TestFlight group slug (internal/external/rc)")
    parser.add_argument("--group-name", default=None, help="Display name for the Beta Group")
    parser.add_argument("--since-ref", default=None, help="Git ref/tag start boundary (default: auto tf-<group>-last)")
    parser.add_argument("--head-ref", default="HEAD", help="Git ref end boundary (default: HEAD)")
    parser.add_argument("--version", "--marketing-version", dest="version", default=None, help="App marketing version")
    parser.add_argument("--build-number", default=None, help="CFBundleVersion build number")
    parser.add_argument("--custom-notes", default=None, help="Manual release notes override")
    parser.add_argument("--max-chars", type=int, default=APPLE_TESTFLIGHT_MAX_CHARS, help="Max characters per locale (<= 4000)")
    parser.add_argument("--fallback-commits", type=int, default=DEFAULT_FALLBACK_COMMITS, help="Commits to inspect when no tag exists")
    parser.add_argument("--timeout", type=float, default=20.0, help="HTTP timeout in seconds for optional AI editor")
    parser.add_argument("--repo-root", default=None, help="Git repository root (default: cwd)")
    parser.add_argument("--output", default=None, help="Write resulting JSON payload to this path")
    parser.add_argument("--markdown-summary", default=None, help="Write Markdown summary (e.g. for GITHUB_STEP_SUMMARY)")
    args = parser.parse_args(argv)

    repo_root = Path(args.repo_root).resolve() if args.repo_root else Path.cwd()
    payload = build_notes_payload(
        repo_root=repo_root,
        group=args.group,
        group_name=args.group_name,
        since_ref=args.since_ref,
        head_ref=args.head_ref,
        version=args.version,
        build_number=args.build_number,
        custom_notes=args.custom_notes,
        max_chars=args.max_chars,
        fallback_commits=args.fallback_commits,
        timeout=args.timeout,
    )

    rendered_json = json.dumps(payload, ensure_ascii=False, indent=2) + "\n"
    if args.output:
        out_path = Path(args.output)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(rendered_json, encoding="utf-8")
    else:
        sys.stdout.write(rendered_json)

    if args.markdown_summary:
        md_path = Path(args.markdown_summary)
        md_path.parent.mkdir(parents=True, exist_ok=True)
        md_path.write_text(render_markdown_summary(payload), encoding="utf-8")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
