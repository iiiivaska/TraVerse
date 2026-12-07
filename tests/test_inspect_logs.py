from __future__ import annotations

import importlib.util
import io
import json
import subprocess
import sys
import tempfile
import unittest
import zipfile
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCRIPT_PATH = REPO_ROOT / "scripts" / "inspect-logs.py"


def _load_inspect_logs():
    spec = importlib.util.spec_from_file_location("inspect_logs_mod", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["inspect_logs_mod"] = mod
    spec.loader.exec_module(mod)
    return mod


MOD = _load_inspect_logs()


def _make_record(
    seq: int = 1,
    mono_ns: int = 1000,
    sess: str = "019af1d2-7c00-7000-8000-000000000001",
    lvl: str = "INFO",
    ch: str = "sdk.rec.wal",
    ev: str = "WAL_FSYNC_SLOW",
    dropped_count: int = 0,
    kv: dict | None = None,
) -> dict:
    return {
        "v": 1,
        "seq": seq,
        "dropped_count": dropped_count,
        "mono_ns": mono_ns,
        "ts": "2026-12-07T10:14:22.104Z",
        "lvl": lvl,
        "ch": ch,
        "ev": ev,
        "tid": 4019,
        "sess": sess,
        "build": "0.1.0+42-testflight",
        "dict_v": 1,
        "kv": kv if kv is not None else {"fsync_us": 18420},
    }


class TestInspectLogs(unittest.TestCase):
    def test_validates_schema_v1_and_rejects_malformed_records(self) -> None:
        valid = _make_record()
        self.assertEqual(MOD.validate_jsonl_v1_record(valid)["v"], 1)

        bad_version = dict(valid, v=2)
        with self.assertRaises(MOD.InspectLogsError):
            MOD.validate_jsonl_v1_record(bad_version)

        missing_field = dict(valid)
        del missing_field["mono_ns"]
        with self.assertRaises(MOD.InspectLogsError):
            MOD.validate_jsonl_v1_record(missing_field)

        bad_level = dict(valid, lvl="VERBOSE")
        with self.assertRaises(MOD.InspectLogsError):
            MOD.validate_jsonl_v1_record(bad_level)

    def test_canonical_sort_orders_by_sess_mono_ns_seq_ignoring_wall_clock(self) -> None:
        r_late = _make_record(seq=2, mono_ns=2000, sess="sess-a")
        r_late["ts"] = "2026-12-07T09:00:00.000Z"  # NTP jump backwards
        r_early = _make_record(seq=1, mono_ns=1000, sess="sess-a")
        r_early["ts"] = "2026-12-07T11:00:00.000Z"
        r_same_mono_seq2 = _make_record(seq=3, mono_ns=2000, sess="sess-a")
        r_other_sess = _make_record(seq=1, mono_ns=500, sess="sess-b")

        ordered = MOD.canonical_sort_records([r_other_sess, r_same_mono_seq2, r_late, r_early])
        self.assertEqual(
            [(r["sess"], r["mono_ns"], r["seq"]) for r in ordered],
            [
                ("sess-a", 1000, 1),
                ("sess-a", 2000, 2),
                ("sess-a", 2000, 3),
                ("sess-b", 500, 1),
            ],
        )

    def test_load_from_zip_filters_formats_table_and_checks_drops(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            zip_path = Path(td) / "traverse-diagnostics-20261207T101422Z.zip"
            recs = [
                _make_record(seq=3, mono_ns=3000, lvl="WARN", ch="core.storage.hk", ev="HK_READ_DEFERRED", dropped_count=2, kv={"status_code": 6}),
                _make_record(seq=1, mono_ns=1000, lvl="INFO", ch="sdk.rec.wal", ev="WAL_FSYNC_SLOW", dropped_count=0),
                _make_record(seq=2, mono_ns=2000, lvl="ERROR", ch="sdk.route.actor", ev="ROUTE_ERR", dropped_count=0, kv={"status_code": 171}),
            ]
            with zipfile.ZipFile(zip_path, "w") as zf:
                zf.writestr("manifest.json", json.dumps({"format_version": 1}))
                zf.writestr("logs.jsonl", "\n".join(json.dumps(r) for r in recs) + "\n")

            loaded = MOD.load_from_zip(zip_path)
            self.assertEqual([r["seq"] for r in loaded], [1, 2, 3])

            filtered = MOD.filter_records(loaded, channels=["sdk.route"], min_level="WARN", since_mono_ns=1500)
            self.assertEqual(len(filtered), 1)
            self.assertEqual(filtered[0]["ev"], "ROUTE_ERR")

            table = MOD.format_output(loaded, "table")
            self.assertIn("CHANNEL", table)
            self.assertIn("core.storage.hk", table)
            self.assertIn("HK_READ_DEFERRED", table)

            stdout_buf = io.StringIO()
            stderr_buf = io.StringIO()
            with redirect_stdout(stdout_buf), redirect_stderr(stderr_buf):
                rc = MOD.main(["--source", "zip", str(zip_path), "--check-drops", "--format", "table"])
            self.assertEqual(rc, 2)
            self.assertIn("DROP CHECK ALERT", stderr_buf.getvalue())
            self.assertIn("WAL_FSYNC_SLOW", stdout_buf.getvalue())

    def test_zip_slip_entry_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            bad_zip = Path(td) / "evil.zip"
            with zipfile.ZipFile(bad_zip, "w") as zf:
                zf.writestr("../escape.jsonl", json.dumps(_make_record()) + "\n")
            with self.assertRaises(MOD.InspectLogsError):
                MOD.load_from_zip(bad_zip)

    def test_simctl_and_adb_sources_use_expected_commands(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            container = Path(td)
            diag_dir = container / "Library" / "Application Support" / "TraVerseDiagnostics"
            diag_dir.mkdir(parents=True)
            (diag_dir / "log-0001.jsonl").write_text(json.dumps(_make_record(seq=1, mono_ns=500)) + "\n", encoding="utf-8")

            sim_recs = MOD.load_from_simctl(
                bundle_id="com.traverse.app",
                runner=lambda cmd: subprocess.CompletedProcess(cmd, 0, stdout=str(container) + "\n", stderr=""),
            )
            self.assertEqual(len(sim_recs), 1)
            self.assertEqual(sim_recs[0]["mono_ns"], 500)

            def fake_adb(cmd):
                if "ls" in cmd[-1]:
                    return subprocess.CompletedProcess(cmd, 0, stdout="no_backup/TraVerseDiagnostics/log-0001.jsonl\n", stderr="")
                return subprocess.CompletedProcess(cmd, 0, stdout=json.dumps(_make_record(seq=2, mono_ns=900)) + "\n", stderr="")

            adb_recs = MOD.load_from_adb(package_name="com.traverse.app", serial="emulator-5554", runner=fake_adb)
            self.assertEqual(len(adb_recs), 1)
            self.assertEqual(adb_recs[0]["seq"], 2)

    def test_sentry_source_enforces_eu_host_and_parses_issue(self) -> None:
        with self.assertRaises(MOD.InspectLogsError):
            MOD.load_from_sentry(issue_id="12345", base_url="https://us.sentry.io", token="read_tok")

        fake_payload = json.dumps(
            {
                "eventID": "abcdef123456",
                "dateCreated": "2026-12-07T11:00:00.000Z",
                "level": "error",
                "type": "error",
                "tags": [
                    {"key": "release", "value": "0.1.0+42-release"},
                    {"key": "channel", "value": "sdk.route.actor"},
                    {"key": "environment", "value": "production"},
                ],
            }
        )
        seen_headers: dict[str, str] = {}

        def fake_http(url: str, headers: dict[str, str]) -> str:
            self.assertTrue(url.startswith("https://de.sentry.io/api/0/issues/98765/"))
            seen_headers.update(headers)
            return fake_payload

        recs = MOD.load_from_sentry(issue_id="98765", token="secret_ro_token_xyz", http_get=fake_http)
        self.assertEqual(len(recs), 1)
        self.assertEqual(recs[0]["ch"], "sdk.route.actor")
        self.assertEqual(recs[0]["kv"]["issue_id"], 98765)
        self.assertEqual(seen_headers["Authorization"], "Bearer secret_ro_token_xyz")
        # Ensure token never leaks into formatted output
        rendered = MOD.format_output(recs, "jsonl")
        self.assertNotIn("secret_ro_token_xyz", rendered)


if __name__ == "__main__":
    unittest.main()
