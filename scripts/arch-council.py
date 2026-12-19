#!/usr/bin/env python3
"""Dual-Gemini Architecture Advisory Council for TraVerse (Antigravity-only).

Convenes two independent senior technical lenses in parallel via `agy`
(strictly read-only, zero paid API billing — Antigravity subscription quota only):
  1. Gemini Carbon (latest `gemini-*-carbon`, baseline `gemini-4-carbon`,
     default `--effort high`) — adversarial risk, failure modes, security/privacy,
     data integrity, and platform/ToS edge-case lens.
  2. Gemini Neon (latest `gemini-*-neon`, baseline `gemini-4-neon`,
     default `--effort high`) — systems architecture, module boundaries,
     alternatives, testability, and MAU unit-economics lens.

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

DEFAULT_CARBON_MODEL = "gemini-4-carbon"
DEFAULT_CARBON_EFFORT = "high"
DEFAULT_NEON_MODEL = "gemini-4-neon"
DEFAULT_NEON_EFFORT = "high"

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

GEMINI_CARBON_RE = re.compile(
    r"^gemini-(\d+)(?:[.-](\d+))?(?:[.-](\d+))?-carbon(?:-(?:low|medium|high|xhigh|max))?$"
)
GEMINI_NEON_RE = re.compile(
    r"^gemini-(\d+)(?:[.-](\d+))?(?:[.-](\d+))?-neon(?:-(?:low|medium|high|xhigh|max))?$"
)
EFFORT_SUFFIX_RE = re.compile(r"-(low|medium|high|xhigh|max)$")

ADVISOR_LENSES: dict[str, dict[str, str]] = {
    "carbon": {
        "title": "Gemini Carbon — Adversarial Risk & Failure-Mode Lens",
        "focus": (
            "Твоя специализация в совете — **Adversarial Risk & Failure-Mode Audit**: "
            "прицельно ищи скрытые сценарии потери офлайн-данных (`Track`/`Ride`/`Hex`/WAL), "
            "баги памяти/ABI/JNI/SQLite, гонки потоков, утечки приватности (`Privacy Zone` / HealthKit 5.1.3), "
            "нарушения ToS/лицензий и деградацию батареи или памяти на слабых устройствах."
        ),
    },
    "neon": {
        "title": "Gemini Neon — Systems Architecture & Alternatives Lens",
        "focus": (
            "Твоя специализация в совете — **Systems Architecture, Simplicity & Alternatives**: "
            "прицельно оценивай границы модулей и публичных интерфейсов, избыточную сложность (YAGNI), "
            "жизнеспособные альтернативные паттерны/библиотеки, тестируемость (`tdd` по швам), "
            "миграционную совместимость схем и влияние на MAU unit-economics."
        ),
    },
}


def _version_tuple(match: re.Match[str]) -> tuple[int, int, int]:
    return (
        int(match.group(1) or 0),
        int(match.group(2) or 0),
        int(match.group(3) or 0),
    )


def pick_latest_gemini_carbon(model_ids: list[str], fallback: str = DEFAULT_CARBON_MODEL) -> str:
    """Pick the highest-version `gemini-*-carbon` base model ID from Antigravity's model catalog."""
    best: tuple[tuple[int, int, int], str] | None = None
    for raw in model_ids:
        cleaned = raw.strip()
        m = GEMINI_CARBON_RE.match(cleaned)
        if not m:
            continue
        base = EFFORT_SUFFIX_RE.sub("", cleaned)
        ver = _version_tuple(m)
        if best is None or ver > best[0]:
            best = (ver, base)
    return best[1] if best else fallback


def pick_latest_gemini_neon(model_ids: list[str], fallback: str = DEFAULT_NEON_MODEL) -> str:
    """Pick the highest-version `gemini-*-neon` base model ID from Antigravity's model catalog."""
    best: tuple[tuple[int, int, int], str] | None = None
    for raw in model_ids:
        cleaned = raw.strip()
        m = GEMINI_NEON_RE.match(cleaned)
        if not m:
            continue
        base = EFFORT_SUFFIX_RE.sub("", cleaned)
        ver = _version_tuple(m)
        if best is None or ver > best[0]:
            best = (ver, base)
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
    agent: str = "antigravity",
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


def _render_council_prompt(
    *,
    topic: str,
    kind: str,
    proposal_text: str,
    inlined_entries: list[dict[str, Any]],
    question: str | None,
    lens: str | None = None,
) -> str:
    kind_focus = {
        "architecture": "архитектурный план нового модуля / изменения архитектуры",
        "adr": "черновик ADR (труднообратимое архитектурное решение)",
        "framework": "выбор фреймворка, SDK или библиотеки",
        "bug": "разбор сложного/неуловимого бага и плана его устранения",
        "tradeoff": "спорный технический компромисс между вариантами",
    }.get(kind, "техническое предложение")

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

    lens_block = ""
    if lens and lens in ADVISOR_LENSES:
        lens_cfg = ADVISOR_LENSES[lens]
        lens_block = f"\n## Фокус твоей перспективы ({lens_cfg['title']})\n- {lens_cfg['focus']}\n"

    return f"""Ты — независимый главный архитектор-советник проекта TraVerse (офлайн-first велоприложение iOS + Android с Fog of War / H3-гексами, офлайн-маршрутизацией, записью GPS, сравнением с друзьями, велогаражом и импортом треков).
{lens_block}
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


def build_council_prompt(
    *,
    topic: str,
    kind: str,
    proposal_text: str,
    context_files: list[str],
    question: str | None,
    lens: str | None = None,
    repo_root: Path = REPO_ROOT,
    max_context_file_chars: int = DEFAULT_MAX_CONTEXT_FILE_CHARS,
    max_context_total_chars: int = DEFAULT_MAX_CONTEXT_TOTAL_CHARS,
    return_metadata: bool = False,
) -> str | tuple[str, list[dict[str, Any]]]:
    inlined_entries = load_context_files(
        context_files,
        repo_root=repo_root,
        max_file_chars=max_context_file_chars,
        max_total_chars=max_context_total_chars,
    )
    prompt = _render_council_prompt(
        topic=topic,
        kind=kind,
        proposal_text=proposal_text,
        inlined_entries=inlined_entries,
        question=question,
        lens=lens,
    )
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


def _build_agy_cmd(*, model: str, effort: str, timeout: int) -> list[str]:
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


def _run_gemini_advisor(
    *,
    advisor: str,
    prompt: str,
    model: str,
    effort: str,
    timeout: int,
    runner: Callable[..., tuple[int, str, str]],
) -> dict[str, Any]:
    started = time.monotonic()
    env = dict(os.environ)
    # INVARIANT: strip direct Gemini API keys so `agy` strictly uses Antigravity subscription quota.
    env.pop("GEMINI_API_KEY", None)
    env.pop("GOOGLE_API_KEY", None)
    lens_title = ADVISOR_LENSES.get(advisor, {}).get("title", f"Gemini ({advisor})")
    label = f"{lens_title} ({model}, Antigravity subscription, effort={effort})"
    cmd = _build_agy_cmd(model=model, effort=effort, timeout=timeout)
    stdin_payload = json.dumps({"event": "user", "message": {"content": prompt}}, ensure_ascii=False) + "\n"
    try:
        rc, out, err = runner(cmd, cwd=REPO_ROOT, env=env, stdin_text=stdin_payload, timeout=timeout + 20)
        elapsed = round(time.monotonic() - started, 1)
        text, parse_error = _parse_agy_stream_output(out)
        ok = rc == 0 and parse_error is None and bool(text)
        return {
            "advisor": advisor,
            "label": label,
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
            "advisor": advisor,
            "label": label,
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
            "advisor": advisor,
            "label": label,
            "model": model,
            "effort": effort,
            "ok": False,
            "exit_code": 1,
            "elapsed_sec": round(time.monotonic() - started, 1),
            "response": "",
            "error": str(exc)[:500],
        }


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
        "| Замечание / идея | Источник (Carbon / Neon / Оба) | Решение (`Принять` / `Отклонить` / `На решение фаундеру`) | Обоснование |",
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
    carbon_model: str | None = None,
    carbon_effort: str = DEFAULT_CARBON_EFFORT,
    neon_model: str | None = None,
    neon_effort: str = DEFAULT_NEON_EFFORT,
    timeout: int = 300,
    max_context_file_chars: int = DEFAULT_MAX_CONTEXT_FILE_CHARS,
    max_context_total_chars: int = DEFAULT_MAX_CONTEXT_TOTAL_CHARS,
    repo_root: Path = REPO_ROOT,
    dry_run: bool = False,
    runner: Callable[..., tuple[int, str, str]] = _default_exec,
) -> dict[str, Any]:
    selected: list[str] = ["carbon", "neon"] if reviewers == "both" else [reviewers]

    catalog_models: list[str] | None = None
    needs_catalog = ("carbon" in selected and not carbon_model) or ("neon" in selected and not neon_model)
    if needs_catalog:
        catalog_models = discover_catalog_models("antigravity", runner=runner)

    resolved_carbon = carbon_model
    if "carbon" in selected and not resolved_carbon:
        resolved_carbon = pick_latest_gemini_carbon(catalog_models or [])

    resolved_neon = neon_model
    if "neon" in selected and not resolved_neon:
        resolved_neon = pick_latest_gemini_neon(catalog_models or [])

    inlined_entries = load_context_files(
        context_files,
        repo_root=repo_root,
        max_file_chars=max_context_file_chars,
        max_total_chars=max_context_total_chars,
    )
    context_meta = [
        {
            "path": e["path"],
            "originalChars": e["originalChars"],
            "includedChars": e["includedChars"],
            "truncated": e["truncated"],
        }
        for e in inlined_entries
    ]
    prompts_by_advisor = {
        name: _render_council_prompt(
            topic=topic,
            kind=kind,
            proposal_text=proposal_text,
            inlined_entries=inlined_entries,
            question=question,
            lens=name,
        )
        for name in selected
    }
    primary_prompt = prompts_by_advisor[selected[0]]

    if dry_run:
        plan: list[dict[str, Any]] = []
        if "carbon" in selected:
            plan.append({
                "advisor": "carbon",
                "lens": ADVISOR_LENSES["carbon"]["title"],
                "model": resolved_carbon,
                "effort": carbon_effort,
                "quota": "Antigravity subscription (GEMINI_API_KEY/GOOGLE_API_KEY stripped)",
                "transport": "stdin (stream-json NDJSON)",
                "promptChars": len(prompts_by_advisor["carbon"]),
                "command": _build_agy_cmd(
                    model=resolved_carbon or DEFAULT_CARBON_MODEL,
                    effort=carbon_effort,
                    timeout=timeout,
                ),
            })
        if "neon" in selected:
            plan.append({
                "advisor": "neon",
                "lens": ADVISOR_LENSES["neon"]["title"],
                "model": resolved_neon,
                "effort": neon_effort,
                "quota": "Antigravity subscription (GEMINI_API_KEY/GOOGLE_API_KEY stripped)",
                "transport": "stdin (stream-json NDJSON)",
                "promptChars": len(prompts_by_advisor["neon"]),
                "command": _build_agy_cmd(
                    model=resolved_neon or DEFAULT_NEON_MODEL,
                    effort=neon_effort,
                    timeout=timeout,
                ),
            })
        return {
            "ok": True,
            "dryRun": True,
            "topic": topic,
            "kind": kind,
            "promptChars": len(primary_prompt),
            "maxContextFileChars": max_context_file_chars,
            "maxContextTotalChars": max_context_total_chars,
            "contextFiles": context_meta,
            "advisors": plan,
            "prompt": primary_prompt,
            "prompts": prompts_by_advisor,
        }

    results_by_name: dict[str, dict[str, Any]] = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(selected)) as pool:
        futures: dict[str, concurrent.futures.Future[dict[str, Any]]] = {}
        if "carbon" in selected:
            futures["carbon"] = pool.submit(
                _run_gemini_advisor,
                advisor="carbon",
                prompt=prompts_by_advisor["carbon"],
                model=resolved_carbon or DEFAULT_CARBON_MODEL,
                effort=carbon_effort,
                timeout=timeout,
                runner=runner,
            )
        if "neon" in selected:
            futures["neon"] = pool.submit(
                _run_gemini_advisor,
                advisor="neon",
                prompt=prompts_by_advisor["neon"],
                model=resolved_neon or DEFAULT_NEON_MODEL,
                effort=neon_effort,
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
    # 1. Dynamic latest-version resolution (Gemini-only: Carbon + Neon)
    assert pick_latest_gemini_carbon(["gemini-4-neon", "gemini-4-carbon", "gemini-4.5-carbon-high"]) == "gemini-4.5-carbon"
    assert pick_latest_gemini_carbon(["gemini-4-carbon-high"]) == "gemini-4-carbon"
    assert pick_latest_gemini_carbon(["gemini-4-neon"]) == DEFAULT_CARBON_MODEL
    assert pick_latest_gemini_neon(["gemini-4-carbon", "gemini-4-neon", "gemini-5.0-neon-xhigh"]) == "gemini-5.0-neon"
    assert pick_latest_gemini_neon(["gemini-4-carbon"]) == DEFAULT_NEON_MODEL

    # 2. Parallel dual-Gemini execution via agy + distinct lenses + API key stripping
    seen: dict[str, str] = {}

    def fake_runner(
        cmd: list[str],
        *,
        cwd: Path | None = None,
        env: dict[str, str] | None = None,
        stdin_text: str | None = None,
        timeout: int = 300,
    ) -> tuple[int, str, str]:
        if cmd[:3] == ["orca", "agent", "models"]:
            assert cmd[4] == "antigravity"
            return 0, json.dumps({
                "ok": True,
                "result": {"models": [{"id": "gemini-4-carbon"}, {"id": "gemini-4-neon"}]},
            }), ""
        if cmd[0] == "agy":
            assert env is not None and "GEMINI_API_KEY" not in env and "GOOGLE_API_KEY" not in env
            assert "--mode" in cmd and "plan" in cmd
            assert "--disable-slash-commands" in cmd
            assert "--input-format" in cmd and "stream-json" in cmd
            assert "-p" not in cmd
            assert stdin_text is not None
            user_msg = json.loads(stdin_text.strip())
            assert user_msg["event"] == "user"
            content = user_msg["message"]["content"]
            assert "H3 storage" in content
            assert "НЕ вызывай никаких инструментов" in content
            model = cmd[cmd.index("--model") + 1]
            effort = cmd[cmd.index("--effort") + 1]
            assert effort == "high"
            if model == "gemini-4-carbon":
                assert "Adversarial Risk & Failure-Mode Audit" in content
                seen["carbon"] = model
                resp = "### 5. Вердикт\nAPPROVE WITH CHANGES — уточнить SQLite WAL."
            elif model == "gemini-4-neon":
                assert "Systems Architecture, Simplicity & Alternatives" in content
                seen["neon"] = model
                resp = "### 5. Вердикт\nAPPROVE — схема и швы модулей устойчивы."
            else:
                raise AssertionError(f"Unexpected model: {model}")
            ndjson = json.dumps({
                "event": "result",
                "result": {"status": "SUCCESS", "response": resp},
            })
            return 0, ndjson, ""
        raise AssertionError(f"Unexpected cmd: {cmd}")

    os.environ["GEMINI_API_KEY"] = "dummy-must-be-stripped"
    os.environ["GOOGLE_API_KEY"] = "dummy-must-be-stripped"
    try:
        res = convene_council(
            topic="H3 storage engine",
            kind="adr",
            proposal_text="H3 storage with SQLite + R-Tree.",
            context_files=["CONTEXT.md"],
            runner=fake_runner,
        )
    finally:
        os.environ.pop("GEMINI_API_KEY", None)
        os.environ.pop("GOOGLE_API_KEY", None)

    assert res["ok"] is True and res["allSucceeded"] is True
    assert seen == {"carbon": "gemini-4-carbon", "neon": "gemini-4-neon"}
    assert "SQLite WAL" in res["markdown"] and "схема и швы модулей устойчивы" in res["markdown"]
    assert "Carbon / Neon / Оба" in res["markdown"]

    # 3. Partial failure resilience (one Gemini advisor fails -> the other still returns cleanly)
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
            model = cmd[cmd.index("--model") + 1]
            if model == DEFAULT_CARBON_MODEL:
                return 1, "", "rate limit exceeded"
            ndjson = json.dumps({
                "event": "result",
                "result": {"status": "SUCCESS", "response": "Neon review OK"},
            })
            return 0, ndjson, ""
        raise AssertionError(f"Unexpected cmd: {cmd}")

    res_partial = convene_council(
        topic="Offline sync race",
        kind="bug",
        proposal_text="Hypothesis: concurrent write.",
        context_files=[],
        runner=partial_fail_runner,
    )
    assert res_partial["ok"] is True and res_partial["allSucceeded"] is False
    assert "rate limit exceeded" in res_partial["markdown"]
    assert "Neon review OK" in res_partial["markdown"]

    print("arch-council self-test: PASS (3 suites)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Run parallel read-only architecture review with Gemini Carbon + Gemini Neon via Antigravity (agy)"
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
    parser.add_argument("--reviewers", choices=["both", "carbon", "neon"], default="both")
    parser.add_argument("--carbon-model", help="Override Antigravity Gemini Carbon model ID (default: latest Carbon)")
    parser.add_argument("--carbon-effort", choices=["low", "medium", "high", "xhigh"], default=DEFAULT_CARBON_EFFORT)
    parser.add_argument("--neon-model", help="Override Antigravity Gemini Neon model ID (default: latest Neon)")
    parser.add_argument("--neon-effort", choices=["low", "medium", "high", "xhigh"], default=DEFAULT_NEON_EFFORT)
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
            carbon_model=args.carbon_model,
            carbon_effort=args.carbon_effort,
            neon_model=args.neon_model,
            neon_effort=args.neon_effort,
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
