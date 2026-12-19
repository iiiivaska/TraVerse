"""Unit tests for scripts/arch-council.py (Gemini-only headless agy + safe context inlining)."""

from __future__ import annotations

import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[1]
SCRIPT_PATH = REPO_ROOT / "scripts" / "arch-council.py"


def _load_arch_council():
    spec = importlib.util.spec_from_file_location("arch_council", SCRIPT_PATH)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


arch_council = _load_arch_council()


class ContextFileInliningTests(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name).resolve()
        (self.root / "docs").mkdir()
        (self.root / "docs" / "spec.md").write_text("Line 1\nLine 2\n", encoding="utf-8")
        (self.root / "CONTEXT.md").write_text("# Domain Glossary\nHex = H3 cell.\n", encoding="utf-8")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_inlines_valid_context_files_and_forbids_tool_calls(self) -> None:
        prompt, meta = arch_council.build_council_prompt(
            topic="H3 Fog Engine",
            kind="architecture",
            proposal_text="Use H3 resolution 10.",
            context_files=["CONTEXT.md", "docs/spec.md"],
            question="Is res 10 enough?",
            repo_root=self.root,
            return_metadata=True,
        )
        self.assertIn("Hex = H3 cell.", prompt)
        self.assertIn("Line 1\nLine 2", prompt)
        self.assertIn("НЕ вызывай никаких инструментов", prompt)
        self.assertIn("read_file", prompt)
        self.assertIn("run_command", prompt)
        self.assertEqual([m["path"] for m in meta], ["CONTEXT.md", "docs/spec.md"])
        self.assertTrue(all(not m["truncated"] for m in meta))

    def test_distinct_lenses_inject_different_focus_instructions(self) -> None:
        carbon_prompt = arch_council.build_council_prompt(
            topic="SQLite Dual-DB",
            kind="adr",
            proposal_text="Use two SQLite files.",
            context_files=["CONTEXT.md"],
            question=None,
            lens="carbon",
            repo_root=self.root,
        )
        neon_prompt = arch_council.build_council_prompt(
            topic="SQLite Dual-DB",
            kind="adr",
            proposal_text="Use two SQLite files.",
            context_files=["CONTEXT.md"],
            question=None,
            lens="neon",
            repo_root=self.root,
        )
        self.assertIn("Adversarial Risk & Failure-Mode Audit", carbon_prompt)
        self.assertNotIn("Systems Architecture, Simplicity & Alternatives", carbon_prompt)
        self.assertIn("Systems Architecture, Simplicity & Alternatives", neon_prompt)
        self.assertNotIn("Adversarial Risk & Failure-Mode Audit", neon_prompt)

    def test_deduplicates_repeated_context_files(self) -> None:
        prompt, meta = arch_council.build_council_prompt(
            topic="Dedup test",
            kind="adr",
            proposal_text="Proposal body.",
            context_files=["CONTEXT.md", "./CONTEXT.md"],
            question=None,
            repo_root=self.root,
            return_metadata=True,
        )
        self.assertEqual(len(meta), 1)
        self.assertEqual(prompt.count("Hex = H3 cell."), 1)

    def test_truncates_per_file_and_total_budget(self) -> None:
        (self.root / "a.md").write_text("A" * 100, encoding="utf-8")
        (self.root / "b.md").write_text("B" * 100, encoding="utf-8")
        (self.root / "c.md").write_text("C" * 100, encoding="utf-8")

        prompt, meta = arch_council.build_council_prompt(
            topic="Budget test",
            kind="architecture",
            proposal_text="Check truncation.",
            context_files=["a.md", "b.md", "c.md"],
            question=None,
            repo_root=self.root,
            max_context_file_chars=60,
            max_context_total_chars=100,
            return_metadata=True,
        )
        self.assertEqual([m["includedChars"] for m in meta], [60, 40, 0])
        self.assertEqual([m["truncated"] for m in meta], [True, True, True])
        self.assertIn("[truncated", prompt)
        self.assertIn("A" * 60, prompt)
        self.assertNotIn("A" * 61, prompt)
        self.assertIn("B" * 40, prompt)
        self.assertNotIn("B" * 41, prompt)
        self.assertNotIn("CCCCC", prompt)

    def test_blocks_path_traversal_and_absolute_paths_outside_repo(self) -> None:
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as outside:
            outside.write("top secret outside repo")
            outside_path = Path(outside.name)
        try:
            with self.assertRaises(ValueError):
                arch_council.load_context_files([str(outside_path)], repo_root=self.root)
            rel_escape = os.path.relpath(outside_path, self.root)
            with self.assertRaises(ValueError):
                arch_council.load_context_files([rel_escape], repo_root=self.root)
        finally:
            outside_path.unlink(missing_ok=True)

    def test_blocks_symlink_escaping_repo_root(self) -> None:
        with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False, encoding="utf-8") as outside:
            outside.write("secret via symlink")
            outside_path = Path(outside.name)
        link_path = self.root / "escape.md"
        link_path.symlink_to(outside_path)
        try:
            with self.assertRaises(ValueError):
                arch_council.load_context_files(["escape.md"], repo_root=self.root)
        finally:
            link_path.unlink(missing_ok=True)
            outside_path.unlink(missing_ok=True)

    def test_blocks_secret_files_and_git_dir_but_allows_env_example(self) -> None:
        (self.root / ".env").write_text("TOKEN_FIXTURE=1\n", encoding="utf-8")
        (self.root / ".env.local").write_text("TOKEN_FIXTURE=2\n", encoding="utf-8")
        (self.root / ".env.example").write_text("TOKEN_FIXTURE=placeholder\n", encoding="utf-8")
        (self.root / "private.pem").write_text("dummy-pem-fixture\n", encoding="utf-8")
        (self.root / "tls.key").write_text("dummy-key-fixture\n", encoding="utf-8")
        (self.root / ".git").mkdir()
        (self.root / ".git" / "config").write_text("[core]\n", encoding="utf-8")
        (self.root / ".secrets").mkdir()
        (self.root / ".secrets" / "config.json").write_text('{"k":"v"}\n', encoding="utf-8")
        (self.root / "prod-service-account.json").write_text('{"type":"sa"}\n', encoding="utf-8")
        (self.root / "gcp_service_account_prod.json").write_text('{"type":"sa"}\n', encoding="utf-8")
        (self.root / "cloud_credentials.json").write_text('{"client":"x"}\n', encoding="utf-8")
        (self.root / "vault.secret").write_text("secret-fixture\n", encoding="utf-8")

        for blocked in (
            ".env",
            ".env.local",
            "private.pem",
            "tls.key",
            ".git/config",
            ".secrets/config.json",
            "prod-service-account.json",
            "gcp_service_account_prod.json",
            "cloud_credentials.json",
            "vault.secret",
        ):
            with self.subTest(blocked=blocked):
                with self.assertRaises(ValueError):
                    arch_council.load_context_files([blocked], repo_root=self.root)

        allowed = arch_council.load_context_files([".env.example"], repo_root=self.root)
        self.assertEqual(len(allowed), 1)
        self.assertIn("placeholder", allowed[0]["content"])

    def test_blocks_binary_files(self) -> None:
        (self.root / "blob.bin").write_bytes(b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR")
        with self.assertRaises(ValueError):
            arch_council.load_context_files(["blob.bin"], repo_root=self.root)
        (self.root / "corrupt.txt").write_bytes(b"\xff\xfe\xfd\xfc\x80\x81")
        with self.assertRaises(ValueError):
            arch_council.load_context_files(["corrupt.txt"], repo_root=self.root)

    def test_blocks_symlink_to_secret_file_inside_repo_and_missing_file(self) -> None:
        (self.root / ".env").write_text("TOKEN_FIXTURE=1\n", encoding="utf-8")
        alias = self.root / "harmless.md"
        alias.symlink_to(self.root / ".env")
        with self.assertRaises(ValueError):
            arch_council.load_context_files(["harmless.md"], repo_root=self.root)
        with self.assertRaises(ValueError):
            arch_council.load_context_files(["does-not-exist.md"], repo_root=self.root)


class AdvisorExecutionTests(unittest.TestCase):
    def test_carbon_and_neon_commands_strip_api_keys_and_use_stdin_via_agy(self) -> None:
        captured: dict[str, Any] = {}
        large_prompt = "Proposal " + ("X" * 50_000)

        def fake_runner(
            cmd: list[str],
            *,
            cwd: Path | None = None,
            env: dict[str, str] | None = None,
            stdin_text: str | None = None,
            timeout: int = 300,
        ) -> tuple[int, str, str]:
            self.assertEqual(cmd[0], "agy")
            model = cmd[cmd.index("--model") + 1]
            key = "carbon" if "carbon" in model else "neon"
            captured[f"{key}_cmd"] = cmd
            captured[f"{key}_env"] = env
            captured[f"{key}_stdin"] = stdin_text
            ndjson = "\n".join([
                json.dumps({"event": "init", "conversation_id": f"cid-{key}"}),
                json.dumps({
                    "event": "result",
                    "result": {
                        "conversation_id": f"cid-{key}",
                        "status": "SUCCESS",
                        "response": f"### 5. Вердикт\nAPPROVE — {key} чисто.",
                    },
                }),
            ])
            return 0, ndjson, ""

        os.environ["GEMINI_API_KEY"] = "dummy-gemini-value"
        os.environ["GOOGLE_API_KEY"] = "dummy-google-value"
        try:
            carbon_res = arch_council._run_gemini_advisor(
                advisor="carbon",
                prompt=large_prompt,
                model="gemini-4-carbon",
                effort="high",
                timeout=180,
                runner=fake_runner,
            )
            neon_res = arch_council._run_gemini_advisor(
                advisor="neon",
                prompt=large_prompt,
                model="gemini-4-neon",
                effort="high",
                timeout=180,
                runner=fake_runner,
            )
        finally:
            os.environ.pop("GEMINI_API_KEY", None)
            os.environ.pop("GOOGLE_API_KEY", None)

        for key, res in (("carbon", carbon_res), ("neon", neon_res)):
            with self.subTest(advisor=key):
                self.assertTrue(res["ok"])
                self.assertIn(f"APPROVE — {key} чисто.", res["response"])
                self.assertNotIn("GEMINI_API_KEY", captured[f"{key}_env"])
                self.assertNotIn("GOOGLE_API_KEY", captured[f"{key}_env"])
                self.assertNotIn("-p", captured[f"{key}_cmd"])
                self.assertNotIn(large_prompt, captured[f"{key}_cmd"])
                self.assertIn("--input-format", captured[f"{key}_cmd"])
                self.assertIn("stream-json", captured[f"{key}_cmd"])
                self.assertIn("--output-format", captured[f"{key}_cmd"])
                self.assertIn("--disable-slash-commands", captured[f"{key}_cmd"])
                self.assertIn("--mode", captured[f"{key}_cmd"])
                self.assertIn("plan", captured[f"{key}_cmd"])
                self.assertIn("--sandbox", captured[f"{key}_cmd"])
                payload = json.loads(captured[f"{key}_stdin"].strip())
                self.assertEqual(payload["event"], "user")
                self.assertEqual(payload["message"]["content"], large_prompt)

    def test_surfaces_stream_json_error_result(self) -> None:
        def error_runner(cmd, **kwargs):
            ndjson = json.dumps({
                "event": "result",
                "result": {
                    "status": "ERROR",
                    "response": "",
                    "error": "rate limit exceeded",
                },
            })
            return 1, ndjson, ""

        res = arch_council._run_gemini_advisor(
            advisor="carbon",
            prompt="test",
            model="gemini-4-carbon",
            effort="high",
            timeout=60,
            runner=error_runner,
        )
        self.assertFalse(res["ok"])
        self.assertIn("rate limit exceeded", res["error"])

    def test_stream_json_delta_fallback_and_zero_exit_error_status(self) -> None:
        def delta_runner(cmd, **kwargs):
            ndjson = "\n".join([
                json.dumps({
                    "event": "step_update",
                    "step_update": {"step_type": "agent_response", "text_delta": "Part 1 "},
                }),
                json.dumps({
                    "event": "step_update",
                    "step_update": {"step_type": "agent_response", "text_delta": "Part 2"},
                }),
                json.dumps({
                    "event": "result",
                    "result": {"status": "SUCCESS", "response": ""},
                }),
            ])
            return 0, ndjson, ""

        ok_res = arch_council._run_gemini_advisor(
            advisor="neon",
            prompt="test",
            model="gemini-4-neon",
            effort="high",
            timeout=60,
            runner=delta_runner,
        )
        self.assertTrue(ok_res["ok"])
        self.assertEqual(ok_res["response"], "Part 1 Part 2")

        def rc0_error_runner(cmd, **kwargs):
            ndjson = json.dumps({
                "event": "result",
                "result": {"status": "ERROR", "response": "", "error": "model rejected request"},
            })
            return 0, ndjson, ""

        err_res = arch_council._run_gemini_advisor(
            advisor="carbon",
            prompt="test",
            model="gemini-4-carbon",
            effort="high",
            timeout=60,
            runner=rc0_error_runner,
        )
        self.assertFalse(err_res["ok"])
        self.assertIn("model rejected request", err_res["error"])


class DryRunCliTests(unittest.TestCase):
    def test_dry_run_cli_outputs_inlined_prompts_and_both_gemini_agy_commands(self) -> None:
        with tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as prop:
            prop.write("# Proposal\nEvaluate offline H3 cache.\n")
            prop_path = Path(prop.name)
        try:
            proc = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT_PATH),
                    "--topic",
                    "Dry-run smoke",
                    "--kind",
                    "adr",
                    "--proposal-file",
                    str(prop_path),
                    "--context-files",
                    "PRODUCT.md",
                    "CONTEXT.md",
                    "--carbon-model",
                    "gemini-4-carbon",
                    "--neon-model",
                    "gemini-4-neon",
                    "--dry-run",
                ],
                cwd=str(REPO_ROOT),
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr)
            data = json.loads(proc.stdout)
            self.assertTrue(data["ok"])
            self.assertTrue(data["dryRun"])
            self.assertIn("prompt", data)
            self.assertIn("prompts", data)
            self.assertIn("НЕ вызывай никаких инструментов", data["prompt"])
            self.assertIn("PRODUCT.md", data["prompt"])
            self.assertIn("CONTEXT.md", data["prompt"])
            self.assertIn("Adversarial Risk & Failure-Mode Audit", data["prompts"]["carbon"])
            self.assertIn("Systems Architecture, Simplicity & Alternatives", data["prompts"]["neon"])
            self.assertEqual(len(data["contextFiles"]), 2)
            advisors = {a["advisor"]: a for a in data["advisors"]}
            self.assertEqual(set(advisors.keys()), {"carbon", "neon"})
            self.assertEqual(advisors["carbon"]["command"][0], "agy")
            self.assertIn("gemini-4-carbon", advisors["carbon"]["command"])
            self.assertIn("--input-format", advisors["carbon"]["command"])
            self.assertEqual(advisors["neon"]["command"][0], "agy")
            self.assertIn("gemini-4-neon", advisors["neon"]["command"])
            self.assertIn("--input-format", advisors["neon"]["command"])
        finally:
            prop_path.unlink(missing_ok=True)

    def test_cli_rejects_blocked_context_file_with_exit_2(self) -> None:
        with tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as prop:
            prop.write("# Proposal\nTest blocked path.\n")
            prop_path = Path(prop.name)
        try:
            proc = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPT_PATH),
                    "--topic",
                    "Blocked path test",
                    "--proposal-file",
                    str(prop_path),
                    "--context-files",
                    "/etc/hosts",
                    "--carbon-model",
                    "gemini-4-carbon",
                    "--neon-model",
                    "gemini-4-neon",
                    "--dry-run",
                ],
                cwd=str(REPO_ROOT),
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(proc.returncode, 2)
            self.assertIn("ERROR:", proc.stderr)
        finally:
            prop_path.unlink(missing_ok=True)


if __name__ == "__main__":
    unittest.main()
