#!/usr/bin/env python3
"""AI-Agent CLI for inspecting TraVerse JSONL v=1 diagnostics (ADR-006 §6.5).

Pure Python 3 stdlib CLI supporting:
  - --source simctl  (iOS Simulator app container rotated JSONL v=1)
  - --source adb     (Android device/emulator run-as rotated JSONL v=1)
  - --source zip     (Rider-exported traverse-diagnostics-<utc>.zip or raw JSONL)
  - --source sentry  (Sanitized Sentry EU de.sentry.io issue summary via read-only token)

Always validates JSONL v=1 records and sorts canonically by (sess, mono_ns, seq).
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Tuple

LEVEL_ORDER: Dict[str, int] = {
    "TRACE": 0,
    "DEBUG": 1,
    "INFO": 2,
    "WARN": 3,
    "ERROR": 4,
    "FATAL": 5,
}

REQUIRED_JSONL_V1_FIELDS: Tuple[str, ...] = (
    "v",
    "seq",
    "dropped_count",
    "mono_ns",
    "ts",
    "lvl",
    "ch",
    "ev",
    "tid",
    "sess",
    "build",
    "dict_v",
    "kv",
)

MAX_ZIP_ENTRIES = 64
MAX_ZIP_TOTAL_BYTES = 32 * 1024 * 1024
DEFAULT_SENTRY_BASE_URL = "https://de.sentry.io"


class InspectLogsError(RuntimeError):
    pass


@dataclass(frozen=True)
class DropReport:
    max_dropped_count: int
    records_with_drops: int
    sequence_gaps: int

    @property
    def has_drops(self) -> bool:
        return self.max_dropped_count > 0 or self.sequence_gaps > 0


def validate_jsonl_v1_record(obj: Any, line_label: str = "record") -> Dict[str, Any]:
    if not isinstance(obj, dict):
        raise InspectLogsError(f"{line_label}: JSONL record must be a JSON object")
    missing = [f for f in REQUIRED_JSONL_V1_FIELDS if f not in obj]
    if missing:
        raise InspectLogsError(f"{line_label}: missing required JSONL v=1 fields: {', '.join(missing)}")
    if obj["v"] != 1:
        raise InspectLogsError(f"{line_label}: unsupported JSONL schema version v={obj['v']!r} (expected 1)")
    for int_field in ("seq", "dropped_count", "mono_ns", "tid", "dict_v"):
        val = obj[int_field]
        if isinstance(val, bool) or not isinstance(val, int) or val < 0:
            raise InspectLogsError(f"{line_label}: field '{int_field}' must be a non-negative integer")
    for str_field in ("ts", "lvl", "ch", "ev", "sess", "build"):
        if not isinstance(obj[str_field], str) or not obj[str_field]:
            raise InspectLogsError(f"{line_label}: field '{str_field}' must be a non-empty string")
    if obj["lvl"] not in LEVEL_ORDER:
        raise InspectLogsError(f"{line_label}: invalid level '{obj['lvl']}'")
    if not isinstance(obj["kv"], dict):
        raise InspectLogsError(f"{line_label}: field 'kv' must be a JSON object")
    return obj


def parse_jsonl_lines(text: str, source_label: str = "<input>", strict: bool = True) -> List[Dict[str, Any]]:
    records: List[Dict[str, Any]] = []
    for lineno, raw_line in enumerate(text.splitlines(), start=1):
        line = raw_line.strip()
        if not line:
            continue
        try:
            parsed = json.loads(line)
        except json.JSONDecodeError as exc:
            if strict:
                raise InspectLogsError(f"{source_label}:{lineno}: invalid JSON ({exc})") from exc
            continue
        try:
            records.append(validate_jsonl_v1_record(parsed, f"{source_label}:{lineno}"))
        except InspectLogsError:
            if strict:
                raise
    return records


def canonical_sort_records(records: Iterable[Dict[str, Any]]) -> List[Dict[str, Any]]:
    # INVARIANT: ADR-006 §4.2 & §6.5 — always order by (sess, mono_ns, seq), never wall-clock ts.
    return sorted(records, key=lambda r: (str(r["sess"]), int(r["mono_ns"]), int(r["seq"])))


def filter_records(
    records: Iterable[Dict[str, Any]],
    channels: Optional[Sequence[str]] = None,
    min_level: Optional[str] = None,
    events: Optional[Sequence[str]] = None,
    since_mono_ns: Optional[int] = None,
) -> List[Dict[str, Any]]:
    min_rank = LEVEL_ORDER[min_level.upper()] if min_level else -1
    channel_prefixes = [c.strip() for c in (channels or ()) if c.strip()]
    event_set = {e.strip() for e in (events or ()) if e.strip()}

    out: List[Dict[str, Any]] = []
    for rec in records:
        if min_rank >= 0 and LEVEL_ORDER.get(rec["lvl"], -1) < min_rank:
            continue
        if channel_prefixes:
            ch = rec["ch"]
            if not any(ch == pref or ch.startswith(pref + ".") for pref in channel_prefixes):
                continue
        if event_set and rec["ev"] not in event_set:
            continue
        if since_mono_ns is not None and int(rec["mono_ns"]) < since_mono_ns:
            continue
        out.append(rec)
    return canonical_sort_records(out)


def analyze_drops(records: Sequence[Dict[str, Any]]) -> DropReport:
    ordered = canonical_sort_records(records)
    max_dropped = 0
    records_with_drops = 0
    seq_gaps = 0
    last_seq_by_sess: Dict[str, int] = {}

    for rec in ordered:
        d = int(rec["dropped_count"])
        if d > 0:
            records_with_drops += 1
            if d > max_dropped:
                max_dropped = d
        sess = str(rec["sess"])
        seq = int(rec["seq"])
        prev = last_seq_by_sess.get(sess)
        if prev is not None and seq > prev + 1:
            seq_gaps += seq - prev - 1
        last_seq_by_sess[sess] = seq

    return DropReport(
        max_dropped_count=max_dropped,
        records_with_drops=records_with_drops,
        sequence_gaps=seq_gaps,
    )


def _validate_zip_entry_name(name: str) -> None:
    if not name or name.startswith("/") or name.startswith("\\") or "\\" in name or "\x00" in name:
        raise InspectLogsError(f"Unsafe ZIP entry path: {name!r}")
    if ".." in Path(name).parts:
        raise InspectLogsError(f"Path traversal in ZIP entry: {name!r}")


def load_from_zip(path: Path, strict: bool = True) -> List[Dict[str, Any]]:
    if not path.is_file():
        raise InspectLogsError(f"Diagnostic archive not found: {path}")
    if path.suffix.lower() == ".jsonl":
        return canonical_sort_records(parse_jsonl_lines(path.read_text(encoding="utf-8"), str(path), strict=strict))

    records: List[Dict[str, Any]] = []
    try:
        with zipfile.ZipFile(path, "r") as zf:
            infos = zf.infolist()
            if len(infos) > MAX_ZIP_ENTRIES:
                raise InspectLogsError(f"ZIP exceeds max diagnostic entries ({MAX_ZIP_ENTRIES})")
            total_bytes = 0
            jsonl_found = False
            for info in sorted(infos, key=lambda item: item.filename):
                _validate_zip_entry_name(info.filename)
                if info.is_dir():
                    continue
                total_bytes += info.file_size
                if total_bytes > MAX_ZIP_TOTAL_BYTES:
                    raise InspectLogsError("ZIP exceeds maximum diagnostic uncompressed size cap (32 MiB)")
                if info.filename.endswith(".jsonl"):
                    jsonl_found = True
                    text = zf.read(info).decode("utf-8", errors="strict")
                    records.extend(parse_jsonl_lines(text, f"{path.name}!{info.filename}", strict=strict))
            if not jsonl_found:
                raise InspectLogsError(f"No .jsonl entries found inside {path}")
    except zipfile.BadZipFile as exc:
        raise InspectLogsError(f"Invalid ZIP archive {path}: {exc}") from exc

    return canonical_sort_records(records)


def load_from_simctl(
    bundle_id: str,
    device: str = "booted",
    strict: bool = True,
    runner: Optional[Callable[[Sequence[str]], subprocess.CompletedProcess[str]]] = None,
) -> List[Dict[str, Any]]:
    run_cmd = runner or (lambda cmd: subprocess.run(cmd, capture_output=True, text=True, check=False))
    proc = run_cmd(["xcrun", "simctl", "get_app_container", device, bundle_id, "data"])
    if proc.returncode != 0:
        raise InspectLogsError(f"xcrun simctl failed (exit {proc.returncode}): {proc.stderr.strip()}")
    container = Path(proc.stdout.strip())
    diag_dir = container / "Library" / "Application Support" / "TraVerseDiagnostics"
    if not diag_dir.is_dir():
        raise InspectLogsError(f"Diagnostics directory not found in simulator container: {diag_dir}")
    records: List[Dict[str, Any]] = []
    for jsonl_file in sorted(diag_dir.glob("*.jsonl")):
        records.extend(parse_jsonl_lines(jsonl_file.read_text(encoding="utf-8"), str(jsonl_file), strict=strict))
    return canonical_sort_records(records)


def load_from_adb(
    package_name: str,
    serial: Optional[str] = None,
    strict: bool = True,
    runner: Optional[Callable[[Sequence[str]], subprocess.CompletedProcess[str]]] = None,
) -> List[Dict[str, Any]]:
    run_cmd = runner or (lambda cmd: subprocess.run(cmd, capture_output=True, text=True, check=False))
    base_cmd = ["adb"]
    if serial:
        base_cmd.extend(["-s", serial])
    list_cmd = base_cmd + ["exec-out", "run-as", package_name, "sh", "-c", "ls no_backup/TraVerseDiagnostics/*.jsonl 2>/dev/null || true"]
    listed = run_cmd(list_cmd)
    if listed.returncode != 0:
        raise InspectLogsError(f"adb list diagnostics failed (exit {listed.returncode}): {listed.stderr.strip()}")
    files = [line.strip() for line in listed.stdout.splitlines() if line.strip().endswith(".jsonl")]
    records: List[Dict[str, Any]] = []
    for rel_path in sorted(files):
        if ".." in rel_path or rel_path.startswith("/") or ";" in rel_path or "&" in rel_path or "|" in rel_path:
            raise InspectLogsError(f"Refusing unsafe remote diagnostic path: {rel_path!r}")
        cat_cmd = base_cmd + ["exec-out", "run-as", package_name, "cat", rel_path]
        content = run_cmd(cat_cmd)
        if content.returncode != 0:
            raise InspectLogsError(f"adb cat {rel_path} failed (exit {content.returncode}): {content.stderr.strip()}")
        records.extend(parse_jsonl_lines(content.stdout, f"adb:{rel_path}", strict=strict))
    return canonical_sort_records(records)


def load_from_sentry(
    issue_id: str,
    base_url: str = DEFAULT_SENTRY_BASE_URL,
    token: Optional[str] = None,
    allow_custom_host: bool = False,
    http_get: Optional[Callable[[str, Dict[str, str]], str]] = None,
) -> List[Dict[str, Any]]:
    if not issue_id or not issue_id.isdigit():
        raise InspectLogsError(f"Invalid Sentry issue ID: {issue_id!r} (expected numeric ID)")

    parsed_url = urllib.parse.urlparse(base_url)
    host = (parsed_url.hostname or "").lower()
    if not allow_custom_host and not (host == "de.sentry.io" or host.endswith(".de.sentry.io")):
        raise InspectLogsError(f"Sentry base URL must target EU residency (de.sentry.io), got {base_url!r}")

    resolved_token = token if token is not None else os.environ.get("SENTRY_READ_TOKEN", "")
    if not resolved_token:
        raise InspectLogsError("Missing SENTRY_READ_TOKEN environment variable for --source sentry")

    endpoint = f"{base_url.rstrip('/')}/api/0/issues/{issue_id}/events/latest/"
    headers = {
        "Authorization": f"Bearer {resolved_token}",
        "Accept": "application/json",
    }

    if http_get is not None:
        raw_body = http_get(endpoint, headers)
    else:
        req = urllib.request.Request(endpoint, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(req, timeout=15) as resp:
                raw_body = resp.read().decode("utf-8", errors="replace")
        except urllib.error.URLError as exc:
            raise InspectLogsError(f"Sentry EU request failed: {exc}") from exc

    try:
        payload = json.loads(raw_body)
    except json.JSONDecodeError as exc:
        raise InspectLogsError(f"Invalid JSON from Sentry EU API: {exc}") from exc

    tags = {
        str(t.get("key", "")): str(t.get("value", ""))
        for t in (payload.get("tags") or [])
        if isinstance(t, dict) and t.get("key")
    }
    level = str(tags.get("level", payload.get("level", "ERROR"))).upper()
    if level not in LEVEL_ORDER:
        level = "ERROR"
    release = str(tags.get("release", payload.get("release", "unknown")))
    channel = str(tags.get("channel", "core.adapter.observability"))
    event_name = str(payload.get("type", "SENTRY_ISSUE_EVENT")).upper()
    ts = str(payload.get("dateCreated", "1970-01-01T00:00:00.000Z"))
    event_id = str(payload.get("eventID", issue_id))

    safe_kv: Dict[str, Any] = {
        "issue_id": int(issue_id),
        "environment": str(tags.get("environment", "production")),
    }
    record = validate_jsonl_v1_record(
        {
            "v": 1,
            "seq": 1,
            "dropped_count": 0,
            "mono_ns": 0,
            "ts": ts,
            "lvl": level,
            "ch": channel,
            "ev": event_name,
            "tid": 0,
            "sess": f"sentry-{event_id}",
            "build": release,
            "dict_v": 1,
            "kv": safe_kv,
        },
        line_label=f"sentry:{issue_id}",
    )
    return [record]


def format_output(records: Sequence[Dict[str, Any]], fmt: str) -> str:
    if fmt == "jsonl":
        return "\n".join(json.dumps(rec, separators=(",", ":"), sort_keys=False) for rec in records)

    headers = ("SESS", "MONO_NS", "SEQ", "DROP", "LVL", "CHANNEL", "EVENT", "KV")
    rows: List[Tuple[str, ...]] = []
    for rec in records:
        sess_short = str(rec["sess"])[:12]
        kv_str = json.dumps(rec["kv"], separators=(",", ":"), sort_keys=True)
        rows.append(
            (
                sess_short,
                str(rec["mono_ns"]),
                str(rec["seq"]),
                str(rec["dropped_count"]),
                str(rec["lvl"]),
                str(rec["ch"]),
                str(rec["ev"]),
                kv_str,
            )
        )

    widths = [len(h) for h in headers]
    for row in rows:
        for i, col in enumerate(row):
            if len(col) > widths[i]:
                widths[i] = len(col)

    def fmt_row(cols: Tuple[str, ...]) -> str:
        return " | ".join(col.ljust(widths[i]) for i, col in enumerate(cols))

    lines = [fmt_row(headers), "-+-".join("-" * w for w in widths)]
    lines.extend(fmt_row(row) for row in rows)
    return "\n".join(lines)


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="TraVerse AI-Agent structured log inspector (ADR-006 §6.5, JSONL v=1)"
    )
    parser.add_argument(
        "--source",
        required=True,
        choices=("simctl", "adb", "zip", "sentry"),
        help="Diagnostic telemetry source",
    )
    parser.add_argument(
        "target_path",
        nargs="?",
        default=None,
        help="Path to Diagnostic .zip or .jsonl file (used with --source zip)",
    )
    parser.add_argument("--path", dest="zip_path", default=None, help="Explicit path for --source zip")
    parser.add_argument("--bundle-id", default="com.traverse.app", help="iOS bundle identifier for simctl")
    parser.add_argument("--device", default="booted", help="iOS Simulator device UUID or 'booted'")
    parser.add_argument("--package", dest="package_name", default="com.traverse.app", help="Android package name for adb")
    parser.add_argument("--serial", default=None, help="Optional adb device serial")
    parser.add_argument("--issue", dest="issue_id", default=None, help="Sentry EU issue ID for --source sentry")
    parser.add_argument("--sentry-base-url", default=DEFAULT_SENTRY_BASE_URL, help="Sentry EU base URL")
    parser.add_argument("--channel", action="append", default=[], help="Filter by channel name or prefix (repeatable)")
    parser.add_argument("--level", default=None, choices=tuple(LEVEL_ORDER.keys()), help="Minimum log level filter")
    parser.add_argument("--event", action="append", default=[], help="Filter by event name (repeatable or comma-separated)")
    parser.add_argument("--since-mono-ns", type=int, default=None, help="Filter records with mono_ns >= value")
    parser.add_argument("--check-drops", action="store_true", help="Flag dropped_count > 0 or sequence gaps (exit 2)")
    parser.add_argument("--format", dest="out_format", choices=("jsonl", "table"), default="jsonl", help="Output format")
    parser.add_argument("--non-strict", action="store_true", help="Skip malformed lines instead of failing")
    return parser


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = build_arg_parser()
    args = parser.parse_args(argv)
    strict = not args.non_strict

    try:
        if args.source == "zip":
            raw_path = args.zip_path or args.target_path
            if not raw_path:
                raise InspectLogsError("--source zip requires a diagnostic .zip or .jsonl path")
            records = load_from_zip(Path(raw_path), strict=strict)
        elif args.source == "simctl":
            records = load_from_simctl(bundle_id=args.bundle_id, device=args.device, strict=strict)
        elif args.source == "adb":
            records = load_from_adb(package_name=args.package_name, serial=args.serial, strict=strict)
        elif args.source == "sentry":
            if not args.issue_id:
                raise InspectLogsError("--source sentry requires --issue <id>")
            records = load_from_sentry(issue_id=args.issue_id, base_url=args.sentry_base_url)
        else:
            raise InspectLogsError(f"Unsupported source: {args.source}")

        expanded_events: List[str] = []
        for item in args.event:
            expanded_events.extend(part.strip() for part in item.split(",") if part.strip())

        filtered = filter_records(
            records,
            channels=args.channel,
            min_level=args.level,
            events=expanded_events,
            since_mono_ns=args.since_mono_ns,
        )
    except InspectLogsError as exc:
        print(f"inspect-logs error: {exc}", file=sys.stderr)
        return 1

    output = format_output(filtered, args.out_format)
    if output:
        print(output)

    if args.check_drops:
        drop_report = analyze_drops(filtered)
        if drop_report.has_drops:
            print(
                f"DROP CHECK ALERT: max_dropped_count={drop_report.max_dropped_count}, "
                f"records_with_drops={drop_report.records_with_drops}, sequence_gaps={drop_report.sequence_gaps}",
                file=sys.stderr,
            )
            return 2

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
