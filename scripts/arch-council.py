#!/usr/bin/env python3
"""Dual-model Architecture Advisory Council for TraVerse.

Convenes two independent senior technical advisors in parallel (strictly read-only,
zero paid API billing — subscription quotas only):
  1. Claude Opus (latest in Antigravity catalog, baseline `claude-opus-5-5`,
     default `--effort medium` to conserve weekly Antigravity Claude quota) via `agy`.
  2. ChatGPT Astra (latest in Codex catalog, baseline `gpt-6.2-astra`,
     default `--effort high`) via `codex exec` (ChatGPT subscription OAuth).

Intended ONLY for high-leverage moments: core module architecture plans, ADRs,
framework/library trade-offs, contested technical choices, and stubborn deep bugs.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import importlib.util
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Any, Callable

REPO_ROOT = Path(__file__).resolve().parents[1]


def _load_check_secrets_module():
    scanner_path = REPO_ROOT / "scripts" / "check-secrets.py"
    if not scanner_path.is_file():
        return None
    spec = importlib.util.spec_from_file_location("traverse_check_secrets", scanner_path)
    if spec is None or spec.loader is None:
        return None
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


_CHECK_SECRETS = _load_check_secrets_module()

DEFAULT_CLAUDE_MODEL = "claude-opus-5-5"
DEFAULT_CLAUDE_EFFORT = "medium"
DEFAULT_ASTRA_MODEL = "gpt-6.2-astra"
DEFAULT_ASTRA_EFFORT = "high"

DEFAULT_MAX_CONTEXT_FILE_CHARS = 24_000
DEFAULT_MAX_CONTEXT_TOTAL_CHARS = 90_000

_ALLOWED_ENV_TEMPLATES = frozenset({".env.example", ".env.sample", ".env.template"})
_BLOCKED_DIR_PARTS = frozenset({".git", ".ssh"})
_BLOCKED_SECRET_EXTENSIONS = frozenset({
    ".pem", ".key", ".p12", ".pfx", ".jks", ".keystore", ".kdbx",
    ".p8", ".mobileprovision", ".crt", ".cer", ".der",
})
_BLOCKED_SECRET_NAMES = frozenset({
    "id_rsa", "id_ed25519", "id_ecdsa", "id_dsa",
    ".netrc", ".npmrc", ".pypirc", ".htpasswd",
    "credentials.json", "service-account.json",
    "google-services.json", "googleservice-info.plist",
    "secrets.yaml", "secrets.yml", "secrets.json", "secrets.toml",
})
_BLOCKED_BINARY_EXTENSIONS = frozenset({
    ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".pdf",
    ".zip", ".tar", ".gz", ".bz2", ".xz", ".7z",
    ".sqlite", ".sqlite3", ".db", ".pbf", ".pmtiles", ".mbtiles",
    ".so", ".dylib", ".dll", ".exe", ".bin",
    ".woff", ".woff2", ".ttf", ".otf", ".mp4", ".mov", ".mp3", ".wav",
})

CLAUDE_OPUS_RE = re.compile(r"^claude-opus-(\d+)(?:[.-](\d+))?(?:[.-](\d+))?(?:-(?:low|medium|high|xhigh|max))?$")
GPT_ASTRA_RE = re.compile(r"^gpt-(\d+)(?:[.-](\d+))?(?:[.-](\d+))?-astra$")
EFFORT_SUFFIX_RE = re.compile(r"-(low|medium|high|xhigh|max)$")


def _version_tuple(match: re.Match[str]) -> tuple[int, int, int]:
    return (
        int(match.group(1) or 0),
        int(match.group(2) or 0),
        int(match.group(3) or 0),
    )


def pick_latest_claude_opus(model_ids: list[str], fallback: str = DEFAULT_CLAUDE_MODEL) -> str:
    """Pick the highest-version `claude-opus-*` base model ID from Antigravity's model catalog."""
    best: tuple[tuple[int, int, int], str] | None = None
    for raw in model_ids:
        cleaned = raw.strip()
        m = CLAUDE_OPUS_RE.match(cleaned)
        if not m:
            continue
        base = EFFORT_SUFFIX_RE.sub("", cleaned)
        ver = _version_tuple(m)
        if best is None or ver > best[0]:
            best = (ver, base)
    return best[1] if best else fallback


def pick_latest_astra(model_ids: list[str], fallback: str = DEFAULT_ASTRA_MODEL) -> str:
    """Pick the highest-version `gpt-*-astra` model ID from Codex's model catalog."""
    best: tuple[tuple[int, int, int], str] | None = None
    for raw in model_ids:
        cleaned = raw.strip()
        m = GPT_ASTRA_RE.match(cleaned)
        if not m:
            continue
        ver = _version_tuple(m)
        if best is None or ver > best[0]:
            best = (ver, cleaned)
    return best[1] if best else fallback


def _default_exec(
    cmd: list[str],
    *,
    cwd: Path | None = None,
    env: dict[str, str] | None = None,
    stdin_text: str | None = None,
    timeout: int = 300,
) -> tuple[int, str, str]:
    proc = subprocess.run(
        cmd,
        cwd=str(cwd) if cwd else None,
        env=env,
        input=stdin_text,
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
    )
    return proc.returncode, proc.stdout, proc.stderr


def discover_catalog_models(
    agent: str,
    *,
    runner: Callable[..., tuple[int, str, str]] = _default_exec,
) -> list[str]:
    try:
        rc, out, _ = runner(
            ["orca", "agent", "models", "--agent", agent, "--environment", "local", "--json"],
            cwd=REPO_ROOT,
            timeout=15,
        )
        if rc == 0 and out.strip():
            parsed = json.loads(out)
            models = parsed.get("result", {}).get("models")
            if isinstance(models, list):
                return [str(m["id"]) for m in models if isinstance(m, dict) and m.get("id")]
    except Exception:
        pass
    return []


def _is_sensitive_context_path(rel_path: Path) -> str | None:
    rel_posix = rel_path.as_posix()
    parts_lower = [p.lower() for p in rel_path.parts]
    if any(part in _BLOCKED_DIR_PARTS for part in parts_lower):
        return f"Forbidden directory in path: {rel_posix}"
    if _CHECK_SECRETS is not None:
        canonical_reason = _CHECK_SECRETS.is_forbidden_path(rel_posix)
        if canonical_reason:
            return canonical_reason
    name_lower = rel_path.name.lower()
    if name_lower == ".env" or (name_lower.startswith(".env.") and name_lower not in _ALLOWED_ENV_TEMPLATES):
        return f"Forbidden .env file: {rel_posix}"
    if name_lower in _BLOCKED_SECRET_NAMES:
        return f"Forbidden secret filename: {rel_posix}"
    if rel_path.suffix.lower() in _BLOCKED_SECRET_EXTENSIONS:
        return f"Forbidden secret extension: {rel_posix}"
    return None


def load_context_files(
    context_files: list[str],
    *,
    repo_root: Path = REPO_ROOT,
    max_file_chars: int = DEFAULT_MAX_CONTEXT_FILE_CHARS,
    max_total_chars: int = DEFAULT_MAX_CONTEXT_TOTAL_CHARS,
) -> list[dict[str, Any]]:
    """Validate and safely read repo-internal text context files within char budgets."""
    if max_file_chars <= 0:
        raise ValueError("max_context_file_chars must be > 0")
    if max_total_chars <= 0:
        raise ValueError("max_context_total_chars must be > 0")

    root_resolved = repo_root.resolve()
    seen_resolved: set[Path] = set()
    entries: list[dict[str, Any]] = []
    total_used = 0

    for raw in context_files:
        raw_clean = raw.strip()
        if not raw_clean:
            raise ValueError("Empty path in --context-files")

        candidate = Path(raw_clean).expanduser()
        if not candidate.is_absolute():
            candidate = root_resolved / candidate

        resolved = candidate.resolve(strict=False)
        if not resolved.is_relative_to(root_resolved):
            raise ValueError(f"Context file must reside inside repository root: {raw}")

        rel_path = resolved.relative_to(root_resolved)
        sensitive_reason = _is_sensitive_context_path(rel_path)
        if sensitive_reason:
            raise ValueError(f"Sensitive/secret context file blocked ({sensitive_reason}): {raw}")

        if not resolved.is_file():
            raise ValueError(f"Context file not found or not a regular file: {raw}")

        if resolved in seen_resolved:
            continue
        seen_resolved.add(resolved)

        if resolved.suffix.lower() in _BLOCKED_BINARY_EXTENSIONS:
            raise ValueError(f"Binary context file blocked: {raw}")

        raw_bytes = resolved.read_bytes()
        if b"\x00" in raw_bytes[:8192]:
            raise ValueError(f"Binary context file blocked (NUL bytes detected): {raw}")
        try:
            text = raw_bytes.decode("utf-8")
        except UnicodeDecodeError as exc:
            raise ValueError(f"Non-UTF-8 / binary context file blocked: {raw}") from exc

        if _CHECK_SECRETS is not None and rel_path.as_posix() not in _CHECK_SECRETS.CONTENT_SCAN_ALLOWLIST:
            secret_findings = _CHECK_SECRETS.scan_text(text, source_label=rel_path.as_posix())
            if secret_findings:
                raise ValueError(f"Secret literal detected in context file ({secret_findings[0]}): {raw}")

        original_chars = len(text)
        remaining = max_total_chars - total_used
        if remaining <= 0:
            entries.append({
                "path": rel_path.as_posix(),
                "originalChars": original_chars,
                "includedChars": 0,
                "truncated": True,
                "content": (
                    f"[truncated: omitted all {original_chars} chars — "
                    f"total context budget ({max_total_chars} chars) exhausted]"
                ),
            })
            continue

        allowed = min(max_file_chars, remaining)
        if original_chars > allowed:
            included_text = (
                text[:allowed]
                + f"\n... [truncated: showing first {allowed} of {original_chars} chars "
                f"(file limit={max_file_chars}, total budget={max_total_chars})] ..."
            )
            included_chars = allowed
            truncated = True
        else:
            included_text = text
            included_chars = original_chars
            truncated = False

        total_used += included_chars
        entries.append({
            "path": rel_path.as_posix(),
            "originalChars": original_chars,
            "includedChars": included_chars,
            "truncated": truncated,
            "content": included_text,
        })

    return entries


def build_council_prompt(
    *,
    topic: str,
    kind: str,
    proposal_text: str,
    context_files: list[str],
    question: str | None,
    repo_root: Path = REPO_ROOT,
    max_context_file_chars: int = DEFAULT_MAX_CONTEXT_FILE_CHARS,
    max_context_total_chars: int = DEFAULT_MAX_CONTEXT_TOTAL_CHARS,
    return_metadata: bool = False,
) -> str | tuple[str, list[dict[str, Any]]]:
    kind_focus = {
        "architecture": "архитектурный план нового модуля / изменения архитектуры",
        "adr": "черновик ADR (труднообратимое архитектурное решение)",
        "framework": "выбор фреймворка, SDK или библиотеки",
        "bug": "разбор сложного/неуловимого бага и плана его устранения",
        "tradeoff": "спорный технический компромисс между вариантами",
    }.get(kind, "техническое предложение")

    inlined_entries = load_context_files(
        context_files,
        repo_root=repo_root,
        max_file_chars=max_context_file_chars,
        max_total_chars=max_context_total_chars,
    )
    if inlined_entries:
        rendered_files = []
        for entry in inlined_entries:
            trunc_note = " (truncated)" if entry["truncated"] else ""
            rendered_files.append(
                f"### Файл: `{entry['path']}` ({entry['includedChars']}/{entry['originalChars']} chars{trunc_note})\n"
                f"<context_file path=\"{entry['path']}\">\n"
                f"{entry['content']}\n"
                f"</context_file>"
            )
        files_block = "\n\n".join(rendered_files)
    else:
        files_block = (
            "Дополнительные файлы контекста не прикреплены — опирайся исключительно на текст предложения ниже."
        )

    question_block = (
        f"\n## Конкретный спорный вопрос\n{question.strip()}\n"
        if question and question.strip()
        else ""
    )

    prompt = f"""Ты — независимый главный архитектор-советник проекта TraVerse (офлайн-first велоприложение iOS + Android с Fog of War / H3-гексами, офлайн-маршрутизацией, записью GPS, сравнением с друзьями, велогаражом и импортом треков).

## Режим работы (строго)
- **ТОЛЬКО ЧТЕНИЕ И ЧИСТЫЙ АНАЛИЗ**: не изменяй файлы, не запускай коммиты, не устанавливай пакеты.
- **БЕЗ ВЫЗОВА ИНСТРУМЕНТОВ**: всё релевантное содержимое `--context-files` уже встроено прямо в этот промпт ниже. **НЕ вызывай никаких инструментов** (`read_file`, `run_command`, поиск по файлам, веб-поиск, MCP и т.д.) — отвечай строго на основе текста предложения и встроенных файлов ниже.
- Отвечай **на русском языке** (кодовые идентификаторы, пути и термины из `CONTEXT.md` оставляй на английском).
- Будь максимально конкретным, критичным и лаконичным (без воды, общих фраз и вкусовщины).

## Объект ревью ({kind_focus})
**Тема:** {topic}
{question_block}
## Предложение архитектора на ревью
{proposal_text.strip()}

## Встроенный контекст из репозитория (`--context-files`)
{files_block}

## Формат твоего ответа (строго по секциям)
### 1. Критичные риски и блокеры (`[P0]`)
Что приведёт к потере офлайн-данных, падениям, утечке приватности/GPS, нарушению ToS, критической деградации батареи/памяти или архитектурному тупику. Если блокеров нет — явно напиши «Не обнаружено».

### 2. Слепые зоны и скрытые компромиссы (`[P1]`)
Что не учтено в плане (edge-cases iOS/Android, офлайн/туннели, миграции схемы, MAU unit-economics, тестируемость, сложные гонки).

### 3. Спорные решения и альтернативы
Где стоит рассмотреть другой подход/библиотеку (с конкретным аргументом «почему»), или явно подтверди, что выбранный вариант оптимален и почему.

### 4. Конкретные правки в план (максимум 5–7 пунктов)
Нумерованный список чётких, реализуемых изменений.

### 5. Вердикт
Одно из: `APPROVE` / `APPROVE WITH CHANGES` / `RETHINK` + 1–2 предложения резюме.
"""
    if return_metadata:
        meta = [
            {
                "path": e["path"],
                "originalChars": e["originalChars"],
                "includedChars": e["includedChars"],
                "truncated": e["truncated"],
            }
            for e in inlined_entries
        ]
        return prompt, meta
    return prompt


def _build_claude_cmd(*, model: str, effort: str, timeout: int) -> list[str]:
    return [
        "agy",
        "--model",
        model,
        "--effort",
        effort,
        "--mode",
        "plan",
        "--sandbox",
        "--disable-slash-commands",
        "--input-format",
        "stream-json",
        "--output-format",
        "stream-json",
        "--print-timeout",
        f"{timeout}s",
    ]


def _build_astra_cmd(*, model: str, effort: str, out_file: str) -> list[str]:
    return [
        "codex",
        "exec",
        "-m",
        model,
        "-c",
        f'model_reasoning_effort="{effort}"',
        "-c",
        'approval_policy="never"',
        "-s",
        "read-only",
        "--ephemeral",
        "-o",
        out_file,
        "-",
    ]


def _parse_agy_stream_output(stdout: str) -> tuple[str, str | None]:
    """Parse NDJSON output from `agy --input-format stream-json --output-format stream-json`."""
    parsed_any_json = False
    result_event: dict[str, Any] | None = None
    delta_chunks: list[str] = []

    for line in stdout.splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        try:
            obj = json.loads(stripped)
        except json.JSONDecodeError:
            continue
        if not isinstance(obj, dict):
            continue
        parsed_any_json = True
        event = obj.get("event")
        if event == "result" and isinstance(obj.get("result"), dict):
            result_event = obj["result"]
        elif event == "step_update" and isinstance(obj.get("step_update"), dict):
            su = obj["step_update"]
            if su.get("step_type") == "agent_response" and isinstance(su.get("text_delta"), str):
                delta_chunks.append(su["text_delta"])

    if result_event is not None:
        status = str(result_event.get("status") or "").upper()
        response = str(result_event.get("response") or "").strip()
        if not response and delta_chunks:
            response = "".join(delta_chunks).strip()
        err_msg = str(result_event.get("error") or "").strip()
        if status == "SUCCESS" and response:
            return response, None
        return "", (err_msg or f"agy stream-json returned status={status or 'UNKNOWN'}")

    if parsed_any_json:
        combined = "".join(delta_chunks).strip()
        if combined:
            return combined, None
        return "", "agy stream-json exited without a result event"

    return stdout.strip(), None


def _run_claude_advisor(
    *,
    prompt: str,
    model: str,
    effort: str,
    timeout: int,
    runner: Callable[..., tuple[int, str, str]],
) -> dict[str, Any]:
    started = time.monotonic()
    env = dict(os.environ)
    env.pop("ANTHROPIC_API_KEY", None)
    cmd = _build_claude_cmd(model=model, effort=effort, timeout=timeout)
    stdin_payload = json.dumps({"event": "user", "message": {"content": prompt}}, ensure_ascii=False) + "\n"
    try:
        rc, out, err = runner(cmd, cwd=REPO_ROOT, env=env, stdin_text=stdin_payload, timeout=timeout + 20)
        elapsed = round(time.monotonic() - started, 1)
        text, parse_error = _parse_agy_stream_output(out)
        ok = rc == 0 and parse_error is None and bool(text)
        return {
            "advisor": "claude",
            "label": f"Claude Opus ({model}, Antigravity subscription, effort={effort})",
            "model": model,
            "effort": effort,
            "ok": ok,
            "exit_code": rc,
            "elapsed_sec": elapsed,
            "response": text,
            "error": None if ok else (parse_error or err.strip() or text or f"agy exited with {rc}")[:500],
        }
    except subprocess.TimeoutExpired:
        return {
            "advisor": "claude",
            "label": f"Claude Opus ({model}, Antigravity subscription, effort={effort})",
            "model": model,
            "effort": effort,
            "ok": False,
            "exit_code": 124,
            "elapsed_sec": round(time.monotonic() - started, 1),
            "response": "",
            "error": f"Timed out after {timeout}s",
        }
    except Exception as exc:
        return {
            "advisor": "claude",
            "label": f"Claude Opus ({model}, Antigravity subscription, effort={effort})",
            "model": model,
            "effort": effort,
            "ok": False,
            "exit_code": 1,
            "elapsed_sec": round(time.monotonic() - started, 1),
            "response": "",
            "error": str(exc)[:500],
        }


def _run_astra_advisor(
    *,
    prompt: str,
    model: str,
    effort: str,
    timeout: int,
    runner: Callable[..., tuple[int, str, str]],
) -> dict[str, Any]:
    started = time.monotonic()
    env = dict(os.environ)
    env.pop("OPENAI_API_KEY", None)
    with tempfile.NamedTemporaryFile(prefix="arch-council-astra-", suffix=".md", delete=False) as tf:
        out_file = Path(tf.name)

    cmd = _build_astra_cmd(model=model, effort=effort, out_file=str(out_file))
    try:
        rc, stdout, err = runner(cmd, cwd=REPO_ROOT, env=env, stdin_text=prompt, timeout=timeout + 20)
        elapsed = round(time.monotonic() - started, 1)
        file_text = out_file.read_text(encoding="utf-8", errors="replace").strip() if out_file.is_file() else ""
        text = file_text or stdout.strip()
        ok = rc == 0 and bool(text)
        return {
            "advisor": "astra",
            "label": f"ChatGPT Astra ({model}, Codex/ChatGPT subscription, effort={effort})",
            "model": model,
            "effort": effort,
            "ok": ok,
            "exit_code": rc,
            "elapsed_sec": elapsed,
            "response": text,
            "error": None if ok else (err.strip() or text or f"codex exited with {rc}")[:500],
        }
    except subprocess.TimeoutExpired:
        return {
            "advisor": "astra",
            "label": f"ChatGPT Astra ({model}, Codex/ChatGPT subscription, effort={effort})",
            "model": model,
            "effort": effort,
            "ok": False,
            "exit_code": 124,
            "elapsed_sec": round(time.monotonic() - started, 1),
            "response": "",
            "error": f"Timed out after {timeout}s",
        }
    except Exception as exc:
        return {
            "advisor": "astra",
            "label": f"ChatGPT Astra ({model}, Codex/ChatGPT subscription, effort={effort})",
            "model": model,
            "effort": effort,
            "ok": False,
            "exit_code": 1,
            "elapsed_sec": round(time.monotonic() - started, 1),
            "response": "",
            "error": str(exc)[:500],
        }
    finally:
        out_file.unlink(missing_ok=True)


def render_markdown_report(
    *,
    topic: str,
    kind: str,
    results: list[dict[str, Any]],
) -> str:
    lines = [
        f"# Архитектурный совет: {topic}",
        "",
        f"- **Тип консультации**: `{kind}`",
        "- **Участники**:",
    ]
    for r in results:
        status = f"OK ({r['elapsed_sec']}s)" if r["ok"] else f"ERROR: {r['error']}"
        lines.append(f"  - **{r['label']}** — {status}")
    lines.append("")

    for idx, r in enumerate(results, 1):
        lines.append("---")
        lines.append("")
        lines.append(f"## {idx}. {r['label']}")
        lines.append("")
        if r["ok"]:
            lines.append(r["response"])
        else:
            lines.append(f"> [!WARNING]\n> Советник не смог завершить ревью: `{r['error']}`")
        lines.append("")

    lines.extend([
        "---",
        "",
        "## Синтез архитектора (заполняется после разбора обеих позиций)",
        "",
        "| Замечание / идея | Источник (Claude / Astra / Оба) | Решение (`Принять` / `Отклонить` / `На решение фаундеру`) | Обоснование |",
        "| --- | --- | --- | --- |",
        "| … | … | … | … |",
        "",
    ])
    return "\n".join(lines)


def convene_council(
    *,
    topic: str,
    kind: str,
    proposal_text: str,
    context_files: list[str],
    question: str | None = None,
    reviewers: str = "both",
    claude_model: str | None = None,
    claude_effort: str = DEFAULT_CLAUDE_EFFORT,
    astra_model: str | None = None,
    astra_effort: str = DEFAULT_ASTRA_EFFORT,
    timeout: int = 300,
    max_context_file_chars: int = DEFAULT_MAX_CONTEXT_FILE_CHARS,
    max_context_total_chars: int = DEFAULT_MAX_CONTEXT_TOTAL_CHARS,
    repo_root: Path = REPO_ROOT,
    dry_run: bool = False,
    runner: Callable[..., tuple[int, str, str]] = _default_exec,
) -> dict[str, Any]:
    selected: list[str] = ["claude", "astra"] if reviewers == "both" else [reviewers]

    resolved_claude = claude_model
    if "claude" in selected and not resolved_claude:
        resolved_claude = pick_latest_claude_opus(discover_catalog_models("antigravity", runner=runner))

    resolved_astra = astra_model
    if "astra" in selected and not resolved_astra:
        resolved_astra = pick_latest_astra(discover_catalog_models("codex", runner=runner))

    prompt_result = build_council_prompt(
        topic=topic,
        kind=kind,
        proposal_text=proposal_text,
        context_files=context_files,
        question=question,
        repo_root=repo_root,
        max_context_file_chars=max_context_file_chars,
        max_context_total_chars=max_context_total_chars,
        return_metadata=True,
    )
    assert isinstance(prompt_result, tuple)
    prompt, context_meta = prompt_result

    if dry_run:
        plan: list[dict[str, Any]] = []
        if "claude" in selected:
            plan.append({
                "advisor": "claude",
                "model": resolved_claude,
                "effort": claude_effort,
                "quota": "Antigravity subscription (ANTHROPIC_API_KEY stripped)",
                "transport": "stdin (stream-json NDJSON)",
                "command": _build_claude_cmd(
                    model=resolved_claude or DEFAULT_CLAUDE_MODEL,
                    effort=claude_effort,
                    timeout=timeout,
                ),
            })
        if "astra" in selected:
            plan.append({
                "advisor": "astra",
                "model": resolved_astra,
                "effort": astra_effort,
                "quota": "ChatGPT/Codex subscription (OPENAI_API_KEY stripped)",
                "transport": "stdin",
                "command": _build_astra_cmd(
                    model=resolved_astra or DEFAULT_ASTRA_MODEL,
                    effort=astra_effort,
                    out_file="<tmpfile>",
                ),
            })
        return {
            "ok": True,
            "dryRun": True,
            "topic": topic,
            "kind": kind,
            "promptChars": len(prompt),
            "maxContextFileChars": max_context_file_chars,
            "maxContextTotalChars": max_context_total_chars,
            "contextFiles": context_meta,
            "advisors": plan,
            "prompt": prompt,
        }

    results_by_name: dict[str, dict[str, Any]] = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(selected)) as pool:
        futures: dict[str, concurrent.futures.Future[dict[str, Any]]] = {}
        if "claude" in selected:
            futures["claude"] = pool.submit(
                _run_claude_advisor,
                prompt=prompt,
                model=resolved_claude or DEFAULT_CLAUDE_MODEL,
                effort=claude_effort,
                timeout=timeout,
                runner=runner,
            )
        if "astra" in selected:
            futures["astra"] = pool.submit(
                _run_astra_advisor,
                prompt=prompt,
                model=resolved_astra or DEFAULT_ASTRA_MODEL,
                effort=astra_effort,
                timeout=timeout,
                runner=runner,
            )
        for name, fut in futures.items():
            results_by_name[name] = fut.result()

    ordered_results = [results_by_name[name] for name in selected]
    any_ok = any(r["ok"] for r in ordered_results)
    report_md = render_markdown_report(topic=topic, kind=kind, results=ordered_results)

    return {
        "ok": any_ok,
        "allSucceeded": all(r["ok"] for r in ordered_results),
        "dryRun": False,
        "topic": topic,
        "kind": kind,
        "results": ordered_results,
        "markdown": report_md,
    }


def run_self_test() -> int:
    # 1. Dynamic latest-version resolution
    assert pick_latest_claude_opus(["gemini-4-neon", "claude-opus-5-5", "claude-opus-6-0-high", "claude-sonnet-6-0"]) == "claude-opus-6-0"
    assert pick_latest_claude_opus(["claude-opus-5-5-medium"]) == "claude-opus-5-5"
    assert pick_latest_claude_opus(["gemini-4-neon"]) == DEFAULT_CLAUDE_MODEL
    assert pick_latest_astra(["gpt-6.1-astra", "gpt-6.2-astra", "gpt-6.3-astra", "gpt-7.0-sol"]) == "gpt-6.3-astra"
    assert pick_latest_astra(["gpt-6.2-sol"]) == DEFAULT_ASTRA_MODEL

    # 2. Parallel execution + API key stripping + clean combined report
    seen: dict[str, Any] = {}

    def fake_runner(
        cmd: list[str],
        *,
        cwd: Path | None = None,
        env: dict[str, str] | None = None,
        stdin_text: str | None = None,
        timeout: int = 300,
    ) -> tuple[int, str, str]:
        if cmd[:3] == ["orca", "agent", "models"]:
            agent = cmd[4]
            if agent == "antigravity":
                return 0, json.dumps({"ok": True, "result": {"models": [{"id": "claude-opus-5-5"}]}}), ""
            return 0, json.dumps({"ok": True, "result": {"models": [{"id": "gpt-6.2-astra"}]}}), ""
        if cmd[0] == "agy":
            assert env is not None and "ANTHROPIC_API_KEY" not in env
            assert "--model" in cmd and "claude-opus-5-5" in cmd
            assert "--effort" in cmd and "medium" in cmd
            assert "--mode" in cmd and "plan" in cmd
            assert "--disable-slash-commands" in cmd
            assert "--input-format" in cmd and "stream-json" in cmd
            assert "-p" not in cmd
            assert stdin_text is not None
            user_msg = json.loads(stdin_text.strip())
            assert user_msg["event"] == "user"
            assert "H3 storage" in user_msg["message"]["content"]
            assert "НЕ вызывай никаких инструментов" in user_msg["message"]["content"]
            seen["claude"] = True
            ndjson = json.dumps({
                "event": "result",
                "result": {
                    "status": "SUCCESS",
                    "response": "### 5. Вердикт\nAPPROVE WITH CHANGES — уточнить SQLite WAL.",
                },
            })
            return 0, ndjson, ""
        if cmd[0] == "codex":
            assert env is not None and "OPENAI_API_KEY" not in env
            assert "-m" in cmd and "gpt-6.2-astra" in cmd
            assert 'model_reasoning_effort="high"' in cmd
            assert "-s" in cmd and "read-only" in cmd
            assert stdin_text and "H3 storage" in stdin_text
            out_idx = cmd.index("-o") + 1
            Path(cmd[out_idx]).write_text("### 5. Вердикт\nAPPROVE — схема устойчива.", encoding="utf-8")
            seen["astra"] = True
            return 0, "", ""
        raise AssertionError(f"Unexpected cmd: {cmd}")

    os.environ["ANTHROPIC_API_KEY"] = "dummy-must-be-stripped"
    os.environ["OPENAI_API_KEY"] = "dummy-must-be-stripped"
    try:
        res = convene_council(
            topic="H3 storage engine",
            kind="adr",
            proposal_text="H3 storage with SQLite + R-Tree.",
            context_files=["CONTEXT.md"],
            runner=fake_runner,
        )
    finally:
        os.environ.pop("ANTHROPIC_API_KEY", None)
        os.environ.pop("OPENAI_API_KEY", None)

    assert res["ok"] is True and res["allSucceeded"] is True
    assert seen == {"claude": True, "astra": True}
    assert "SQLite WAL" in res["markdown"] and "схема устойчива" in res["markdown"]
    assert "Синтез архитектора" in res["markdown"]

    # 3. Partial failure resilience (e.g., weekly Claude quota reached -> Astra still returned cleanly)
    def partial_fail_runner(
        cmd: list[str],
        *,
        cwd: Path | None = None,
        env: dict[str, str] | None = None,
        stdin_text: str | None = None,
        timeout: int = 300,
    ) -> tuple[int, str, str]:
        if cmd[:3] == ["orca", "agent", "models"]:
            return 1, "", "offline"
        if cmd[0] == "agy":
            return 1, "", "weekly quota exceeded"
        if cmd[0] == "codex":
            out_idx = cmd.index("-o") + 1
            Path(cmd[out_idx]).write_text("Astra review OK", encoding="utf-8")
            return 0, "", ""
        raise AssertionError(f"Unexpected cmd: {cmd}")

    res_partial = convene_council(
        topic="Offline sync race",
        kind="bug",
        proposal_text="Hypothesis: concurrent write.",
        context_files=[],
        runner=partial_fail_runner,
    )
    assert res_partial["ok"] is True and res_partial["allSucceeded"] is False
    assert "weekly quota exceeded" in res_partial["markdown"]
    assert "Astra review OK" in res_partial["markdown"]

    print("arch-council self-test: PASS (3 suites)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Run parallel read-only architecture review with Claude Opus (Antigravity) + ChatGPT Astra (Codex)"
    )
    parser.add_argument("--topic", help="Short title of the architectural plan, ADR, framework choice, or bug")
    parser.add_argument(
        "--kind",
        choices=["architecture", "adr", "framework", "bug", "tradeoff"],
        default="architecture",
    )
    parser.add_argument("--proposal-file", help="Path to Markdown file with the proposal or bug analysis")
    parser.add_argument("--context-files", nargs="*", default=[], help="Optional repo file paths to inline into prompt")
    parser.add_argument(
        "--max-context-file-chars",
        type=int,
        default=DEFAULT_MAX_CONTEXT_FILE_CHARS,
        help=f"Max characters inlined per context file (default: {DEFAULT_MAX_CONTEXT_FILE_CHARS})",
    )
    parser.add_argument(
        "--max-context-total-chars",
        type=int,
        default=DEFAULT_MAX_CONTEXT_TOTAL_CHARS,
        help=f"Max total characters inlined across all context files (default: {DEFAULT_MAX_CONTEXT_TOTAL_CHARS})",
    )
    parser.add_argument("--question", help="Optional focused contested question")
    parser.add_argument("--reviewers", choices=["both", "claude", "astra"], default="both")
    parser.add_argument("--claude-model", help="Override Antigravity Claude Opus model ID (default: latest Opus)")
    parser.add_argument("--claude-effort", choices=["low", "medium", "high"], default=DEFAULT_CLAUDE_EFFORT)
    parser.add_argument("--astra-model", help="Override Codex Astra model ID (default: latest Astra)")
    parser.add_argument("--astra-effort", choices=["low", "medium", "high", "xhigh", "max"], default=DEFAULT_ASTRA_EFFORT)
    parser.add_argument("--timeout", type=int, default=300, help="Per-advisor timeout in seconds")
    parser.add_argument("--out", help="Optional path to save the combined Markdown report")
    parser.add_argument("--dry-run", action="store_true", help="Resolve models and preview commands without calling models")
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    parser.add_argument("--self-test", action="store_true", help="Run built-in unit tests")
    args = parser.parse_args()

    if args.self_test:
        return run_self_test()

    if not args.topic or not args.proposal_file:
        parser.error("--topic and --proposal-file are required (unless using --self-test)")

    if args.max_context_file_chars <= 0:
        parser.error("--max-context-file-chars must be > 0")
    if args.max_context_total_chars <= 0:
        parser.error("--max-context-total-chars must be > 0")

    proposal_path = Path(args.proposal_file).expanduser()
    if not proposal_path.is_file():
        sys.stderr.write(f"ERROR: proposal file not found: {proposal_path}\n")
        return 2
    proposal_text = proposal_path.read_text(encoding="utf-8")
    if not proposal_text.strip():
        sys.stderr.write(f"ERROR: proposal file is empty: {proposal_path}\n")
        return 2

    try:
        result = convene_council(
            topic=args.topic,
            kind=args.kind,
            proposal_text=proposal_text,
            context_files=args.context_files,
            question=args.question,
            reviewers=args.reviewers,
            claude_model=args.claude_model,
            claude_effort=args.claude_effort,
            astra_model=args.astra_model,
            astra_effort=args.astra_effort,
            timeout=args.timeout,
            max_context_file_chars=args.max_context_file_chars,
            max_context_total_chars=args.max_context_total_chars,
            dry_run=args.dry_run,
        )
    except ValueError as exc:
        sys.stderr.write(f"ERROR: {exc}\n")
        return 2

    if args.out and not args.dry_run and result.get("markdown"):
        out_path = Path(args.out).expanduser()
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(result["markdown"], encoding="utf-8")

    if args.json or args.dry_run:
        sys.stdout.write(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    else:
        sys.stdout.write(result["markdown"] + "\n")

    return 0 if result.get("ok") else 1


if __name__ == "__main__":
    raise SystemExit(main())
