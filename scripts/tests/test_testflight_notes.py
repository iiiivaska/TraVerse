#!/usr/bin/env python3
"""Unit tests for scripts/generate-testflight-notes.py."""

from __future__ import annotations

import importlib.util
import io
import json
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from typing import Any, Dict, Tuple

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT_PATH = REPO_ROOT / "scripts" / "generate-testflight-notes.py"

_SPEC = importlib.util.spec_from_file_location("generate_testflight_notes", SCRIPT_PATH)
assert _SPEC and _SPEC.loader
mod = importlib.util.module_from_spec(_SPEC)
import sys

sys.modules[_SPEC.name] = mod
_SPEC.loader.exec_module(mod)


def _init_temp_git_repo(tmp_dir: Path) -> Path:
    repo = tmp_dir / "repo"
    repo.mkdir()
    env = {
        "GIT_AUTHOR_NAME": "Test Rider",
        "GIT_AUTHOR_EMAIL": "rider@example.com",
        "GIT_COMMITTER_NAME": "Test Rider",
        "GIT_COMMITTER_EMAIL": "rider@example.com",
        "HOME": str(tmp_dir),
    }

    def git(*args: str) -> None:
        subprocess.run(
            ["git", "-C", str(repo), *args],
            check=True,
            capture_output=True,
            text=True,
            env=env,
        )

    git("init", "-b", "main")
    commits = [
        ("base.txt", "chore: initial repository scaffold"),
        ("a.txt", "feat(fog): render H3 res 10 corridor overlay (#101)"),
        ("b.txt", "feat(ios): add Bike Garage quick switcher (#102)"),
        ("c.txt", "fix(paywall): restore purchases button alignment (#103)"),
        ("d.txt", "perf(storage): optimize sqlite batch insert (#104)"),
    ]
    for idx, (fname, msg) in enumerate(commits):
        (repo / fname).write_text(f"v{idx}\n", encoding="utf-8")
        git("add", fname)
        git("commit", "-m", msg)
        if idx == 0:
            git("tag", "tf-internal-last")
    return repo


class GenerateTestFlightNotesTests(unittest.TestCase):
    def test_deterministic_grouping_strips_prefixes_and_detects_tag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = _init_temp_git_repo(Path(tmp))
            payload = mod.build_notes_payload(
                repo_root=repo,
                group="internal",
                version="1.0.0",
                build_number="12",
                env={},
            )

            self.assertEqual(payload["mode"], "deterministic")
            self.assertEqual(payload["since_ref"], "tf-internal-last")
            self.assertEqual(payload["commit_count"], 4)

            ru = payload["ru"]
            en = payload["en-US"]
            self.assertIn("v1.0.0 (12) · Internal", ru)
            self.assertIn("Новое:", ru)
            self.assertIn("Карта и оффлайн:", ru)
            self.assertIn("Исправления:", ru)
            self.assertIn("Улучшения:", ru)
            self.assertIn("New:", en)
            self.assertIn("Map & Offline:", en)
            self.assertIn("Fixes:", en)
            self.assertIn("Improvements:", en)

            # Raw Conventional Commit prefixes must be stripped.
            for raw_prefix in ("feat(fog):", "feat(ios):", "fix(paywall):", "perf(storage):"):
                self.assertNotIn(raw_prefix, ru)
                self.assertNotIn(raw_prefix, en)

            # First commit before tag is excluded.
            self.assertNotIn("initial repository scaffold", ru.lower())
            self.assertLessEqual(len(ru), 4000)
            self.assertLessEqual(len(en), 4000)

    def test_custom_notes_override_formats_both_locales_and_caps_4000(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = _init_temp_git_repo(Path(tmp))
            huge_custom = "Проверка сборки для внешнего бета-теста. " * 200
            payload = mod.build_notes_payload(
                repo_root=repo,
                group="external",
                version="1.0.0",
                build_number="15",
                custom_notes=huge_custom,
                max_chars=5000,  # Must still be clamped to Apple 4000 limit
                env={"GEMINI_API_KEY": "placeholder_unused_in_custom_mode"},
            )
            self.assertEqual(payload["mode"], "custom")
            self.assertIn("External Beta", payload["ru"])
            self.assertIn("External Beta", payload["en-US"])
            self.assertLessEqual(len(payload["ru"]), 4000)
            self.assertLessEqual(len(payload["en-US"]), 4000)
            self.assertTrue(payload["ru"].endswith("…"))

    def test_deterministic_hard_cap_4000_chars(self) -> None:
        commits = [
            mod.CommitEntry(sha=f"{i:07x}", subject=f"feat(ios): feature description item {i} " + ("x" * 120))
            for i in range(60)
        ]
        notes = mod.generate_deterministic_notes(
            commits=commits,
            group_slug="rc",
            group_name="Release Candidate",
            version="1.0.0",
            build_number="99",
            head_sha="abcdef1",
            since_ref="tf-rc-last",
        )
        self.assertLessEqual(len(notes["ru"]), 4000)
        self.assertLessEqual(len(notes["en-US"]), 4000)
        self.assertTrue(notes["ru"].endswith("…"))
        self.assertTrue(notes["en-US"].endswith("…"))

    def test_gemini_ai_mode_success_uses_header_not_query(self) -> None:
        captured: Dict[str, Any] = {}

        def fake_post(
            url: str, headers: Dict[str, str], payload: Dict[str, Any], timeout: float
        ) -> Tuple[int, str]:
            captured["url"] = url
            captured["headers"] = headers
            captured["timeout"] = timeout
            response = {
                "candidates": [
                    {
                        "content": {
                            "parts": [
                                {
                                    "text": json.dumps(
                                        {
                                            "ru": "TraVerse v1.0.0 (20) · Internal\n• Обновлён рендер Fog of War",
                                            "en-US": "TraVerse v1.0.0 (20) · Internal\n• Updated Fog of War rendering",
                                        }
                                    )
                                }
                            ]
                        }
                    }
                ]
            }
            return 200, json.dumps(response)

        with tempfile.TemporaryDirectory() as tmp:
            repo = _init_temp_git_repo(Path(tmp))
            dummy_key = "test_key_gemini_placeholder"
            payload = mod.build_notes_payload(
                repo_root=repo,
                group="internal",
                version="1.0.0",
                build_number="20",
                env={"GEMINI_API_KEY": dummy_key},
                http_post_fn=fake_post,
            )

            self.assertEqual(payload["mode"], "ai:gemini")
            self.assertNotIn(dummy_key, captured["url"])
            self.assertEqual(captured["headers"].get("x-goog-api-key"), dummy_key)
            self.assertIn("Fog of War", payload["ru"])
            self.assertIn("Fog of War", payload["en-US"])
            self.assertLessEqual(len(payload["ru"]), 4000)
            self.assertLessEqual(len(payload["en-US"]), 4000)

    def test_openai_ai_mode_success_when_gemini_absent(self) -> None:
        captured: Dict[str, Any] = {}

        def fake_post(
            url: str, headers: Dict[str, str], payload: Dict[str, Any], timeout: float
        ) -> Tuple[int, str]:
            captured["url"] = url
            captured["headers"] = headers
            captured["model"] = payload.get("model")
            response = {
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "ru": "TraVerse · Release Candidate\n• Готово к проверке",
                                    "en-US": "TraVerse · Release Candidate\n• Ready for verification",
                                }
                            )
                        }
                    }
                ]
            }
            return 200, json.dumps(response)

        with tempfile.TemporaryDirectory() as tmp:
            repo = _init_temp_git_repo(Path(tmp))
            dummy_key = "test_key_openai_placeholder"
            payload = mod.build_notes_payload(
                repo_root=repo,
                group="rc",
                env={"OPENAI_API_KEY": dummy_key},
                http_post_fn=fake_post,
            )
            self.assertEqual(payload["mode"], "ai:openai")
            self.assertEqual(captured["model"], "gpt-4o-mini")
            self.assertEqual(captured["headers"].get("Authorization"), f"Bearer {dummy_key}")
            self.assertIn("Готово к проверке", payload["ru"])

    def test_graceful_fallback_on_429_500_timeout_and_malformed_json(self) -> None:
        secret_key = "placeholder_sensitive_token_value"
        scenarios = [
            ("http_429", lambda u, h, p, t: (429, '{"error":"quota exceeded"}')),
            ("http_500", lambda u, h, p, t: (500, "internal server error")),
            ("timeout", lambda u, h, p, t: (_ for _ in ()).throw(TimeoutError(f"timed out with {secret_key}"))),
            ("malformed_json", lambda u, h, p, t: (200, "{not valid json")),
            ("missing_locale", lambda u, h, p, t: (200, json.dumps({"candidates": [{"content": {"parts": [{"text": '{"ru":"only ru"}'}]}}]}))),
        ]

        with tempfile.TemporaryDirectory() as tmp:
            repo = _init_temp_git_repo(Path(tmp))
            for name, fn in scenarios:
                with self.subTest(scenario=name):
                    stderr_buf = io.StringIO()
                    with redirect_stderr(stderr_buf):
                        payload = mod.build_notes_payload(
                            repo_root=repo,
                            group="internal",
                            version="1.0.0",
                            build_number="30",
                            env={"GEMINI_API_KEY": secret_key},
                            http_post_fn=fn,
                        )
                    self.assertEqual(payload["mode"], "deterministic")
                    self.assertIn("fallback_reason", payload)
                    self.assertNotIn(secret_key, payload["fallback_reason"])
                    self.assertNotIn(secret_key, stderr_buf.getvalue())
                    self.assertTrue(payload["ru"])
                    self.assertTrue(payload["en-US"])
                    self.assertLessEqual(len(payload["ru"]), 4000)
                    self.assertLessEqual(len(payload["en-US"]), 4000)

    def test_cli_writes_output_and_markdown_summary(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            repo = _init_temp_git_repo(tmp_path)
            out_json = tmp_path / "notes.json"
            out_md = tmp_path / "summary.md"
            rc = mod.main(
                [
                    "--repo-root",
                    str(repo),
                    "--group",
                    "internal",
                    "--version",
                    "1.0.0",
                    "--build-number",
                    "7",
                    "--output",
                    str(out_json),
                    "--markdown-summary",
                    str(out_md),
                ]
            )
            self.assertEqual(rc, 0)
            data = json.loads(out_json.read_text(encoding="utf-8"))
            self.assertEqual(data["version"], "1.0.0")
            self.assertEqual(data["build_number"], "7")
            md = out_md.read_text(encoding="utf-8")
            self.assertIn("What to Test", md)
            self.assertIn("Русский (`ru`)", md)
            self.assertIn("English (`en-US`)", md)


if __name__ == "__main__":
    unittest.main()
