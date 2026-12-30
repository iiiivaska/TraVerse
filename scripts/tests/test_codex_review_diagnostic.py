"""Only this test harness models an independently supplied snapshot."""

from __future__ import annotations

import json
import os
import runpy
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/diagnose-codex-review.py"
DIAG = runpy.run_path(str(SCRIPT))
HEAD = "4d076dca67f30c53c9df5c9b8aaab9de7a32ce55"
BASE = "7df5d275a62469d56862b0aeb5885535ba5b7690"
PAIR = {"repo_id": 1485894347, "pr": 357, "head": HEAD, "base": BASE}
BOT = {"__typename": "Bot", "databaseId": 199175422, "id": "bot-node"}
LAST = "2026-12-30T14:09:11Z"
CREATED = "2026-12-30T14:08:27Z"


def pages(rows):
    return [
        {
            "scope": PAIR.copy(),
            "after": None,
            "endCursor": "end" if rows else None,
            "hasNextPage": False,
            "totalCount": len(rows),
            "nodes": rows,
        }
    ]


def fixture():
    state = {
        "code_review": {
            "commit_sha": HEAD,
            "status": "completed",
            "has_any_findings": False,
            "has_unresolved_findings": False,
        }
    }
    body = "<!-- codex-pull-request-review-summary -->\n<!-- codex-review-state:v1 " + json.dumps(state) + " -->"
    edits = [
        {"id": f"edit{i}", "comment_id": "comment-node", "editor": BOT.copy(), "editedAt": t, "deletedAt": None}
        for i, t in enumerate(("2026-12-30T14:08:28Z", LAST))
    ]
    comment = {
        "id": "comment-node",
        "rest": {
            "id": 8223465531,
            "node_id": "comment-node",
            "html_url": "https://github.com/iiiivaska/TraVerse/pull/357#issuecomment-8223465531",
            "user": {"type": "Bot", "id": 199175422, "node_id": "bot-node"},
            "performed_via_github_app": {"id": 1144995},
            "body": body,
            "created_at": CREATED,
            "updated_at": LAST,
        },
        "graphql": {
            "id": "comment-node",
            "databaseId": 8223465531,
            "body": body,
            "author": BOT.copy(),
            "editor": BOT.copy(),
            "createdAt": CREATED,
            "lastEditedAt": LAST,
            "isMinimized": False,
            "userContentEdits": pages(edits),
        },
    }
    checks = [
        {
            "id": f"ci-{i}",
            "kind": "CheckRun",
            "head": HEAD,
            "name": name,
            "app_id": app,
            "workflow_id": workflow,
            "run_id": workflow + 1 if workflow else None,
            "attempt": 1 if workflow else None,
            "status": "COMPLETED",
            "conclusion": "SUCCESS",
        }
        for i, (name, (app, workflow)) in enumerate(DIAG["CHECKS"].items())
    ]
    checks.append(
        {
            "id": "status-node",
            "kind": "StatusContext",
            "head": HEAD,
            "name": "AI Code Review Gate",
            "creator_id": 41898282,
            "state": "SUCCESS",
        }
    )
    return {
        "schema": 1,
        "before": PAIR.copy(),
        "after": PAIR.copy(),
        "comments": pages([comment]),
        "reviews": pages([]),
        "reviewThreads": pages([]),
        "ci": pages(checks),
    }


def model(data):
    try:
        DIAG["_inspect_snapshot"](json.dumps(data), PAIR)
    except DIAG["Diagnostic"] as exc:
        return exc.state
    return "MANUAL_QA_REQUIRED"


class DiagnosticTests(unittest.TestCase):
    def test_only_the_test_model_can_reach_manual_review(self):
        data = fixture()
        self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
        self.assertEqual(DIAG["diagnose"](json.dumps(data), PAIR), "UNVERIFIED")
        data["comments"][0]["nodes"][0]["graphql"]["editor"]["databaseId"] = 9
        self.assertEqual(model(data), "BLOCKED")

    def test_strict_envelope_and_nested_json(self):
        raw = json.dumps(fixture())
        for malformed in (
            "",
            "[]",
            raw[:-1],
            raw.replace('"schema": 1', '"schema": 1, "schema": 1'),
            raw.replace('"schema": 1', '"schema": true'),
            raw.replace('"schema": 1', '"schema": 2'),
            raw.replace('"schema": 1', '"schema": NaN'),
        ):
            self.assertEqual(DIAG["diagnose"](malformed, PAIR), "UNVERIFIED")
        for replacement in ("v2 ", "v0 ", "v1 [] ", 'v1 {"code_review":null} ', "v1 unknown "):
            data = fixture()
            for item in data["comments"][0]["nodes"][0].values():
                if isinstance(item, dict):
                    item["body"] = item["body"].replace("v1 ", replacement)
            self.assertEqual(model(data), "UNVERIFIED")
        for duplicate in ("commit_sha", "status", "has_any_findings", "has_unresolved_findings"):
            data = fixture()
            comment = data["comments"][0]["nodes"][0]
            for item in ("rest", "graphql"):
                comment[item]["body"] = comment[item]["body"].replace(
                    f'"{duplicate}":', f'"{duplicate}":null,"{duplicate}":'
                )
            self.assertEqual(model(data), "UNVERIFIED")

    def test_summary_conflicts_and_wrong_types(self):
        for key, value, state in (
            ("commit_sha", "c" * 40, "BLOCKED"),
            ("commit_sha", HEAD[:7], "UNVERIFIED"),
            ("status", "running", "BLOCKED"),
            ("status", "failed", "BLOCKED"),
            ("status", "unrecognized", "UNVERIFIED"),
            ("extra", False, "UNVERIFIED"),
            ("has_unresolved_findings", True, "BLOCKED"),
            ("has_any_findings", None, "UNVERIFIED"),
        ):
            with self.subTest(key=key):
                data = fixture()
                comment = data["comments"][0]["nodes"][0]
                body = comment["rest"]["body"]
                prefix, raw = body.split("v1 ")
                record = json.loads(raw.removesuffix(" -->"))
                record["code_review"][key] = value
                comment["rest"]["body"] = comment["graphql"]["body"] = prefix + "v1 " + json.dumps(record) + " -->"
                self.assertEqual(model(data), state)
        for value in (0, "false", None, [], {}):
            data = fixture()
            comment = data["comments"][0]["nodes"][0]
            for item in ("rest", "graphql"):
                comment[item]["body"] = comment[item]["body"].replace(
                    '"has_unresolved_findings": false', '"has_unresolved_findings": ' + json.dumps(value)
                )
            self.assertEqual(model(data), "UNVERIFIED")

    def test_duplicate_and_absent_summaries(self):
        data = fixture()
        first = data["comments"][0]["nodes"][0]
        other = deepcopy(first)
        other["id"] = other["graphql"]["id"] = other["rest"]["node_id"] = "another-node"
        other["rest"]["id"] = other["graphql"]["databaseId"] = 8223465532
        other["rest"]["html_url"] = other["rest"]["html_url"][:-1] + "2"
        for edit in other["graphql"]["userContentEdits"][0]["nodes"]:
            edit["comment_id"] = "another-node"
        data["comments"] = pages([first, other])
        self.assertEqual(model(data), "BLOCKED")
        data["comments"] = pages([])
        self.assertEqual(model(data), "UNVERIFIED")
        first["rest"]["body"] *= 2
        first["graphql"]["body"] = first["rest"]["body"]
        data["comments"] = pages([first])
        self.assertEqual(model(data), "UNVERIFIED")

    def test_comment_identity_and_edit_history(self):
        mutations = [
            (lambda r, g: r["performed_via_github_app"].update(id=11), "BLOCKED"),
            (lambda r, g: r["user"].update(id=99), "BLOCKED"),
            (lambda r, g: r["user"].update(type="User"), "BLOCKED"),
            (lambda r, g: g["author"].update(id="another-author"), "BLOCKED"),
            (lambda r, g: g.update(databaseId=42), "BLOCKED"),
            (lambda r, g: r.update(html_url=r["html_url"].replace("/357", "/358")), "BLOCKED"),
            (lambda r, g: g.update(editor=None), "UNVERIFIED"),
            (lambda r, g: g.update(body="different"), "UNVERIFIED"),
            (lambda r, g: g.update(lastEditedAt=CREATED), "UNVERIFIED"),
            (lambda r, g: g.update(isMinimized=True), "UNVERIFIED"),
            (lambda r, g: g.update(userContentEdits=pages([])), "UNVERIFIED"),
            (lambda r, g: g["userContentEdits"][0]["nodes"][0].update(comment_id="other"), "UNVERIFIED"),
            (lambda r, g: g["userContentEdits"][0]["nodes"][1].update(deletedAt=LAST), "UNVERIFIED"),
            (lambda r, g: g["userContentEdits"][0]["nodes"][1].update(editor=None), "UNVERIFIED"),
            (lambda r, g: g["userContentEdits"][0]["nodes"][0]["editor"].update(__typename="User"), "BLOCKED"),
            (lambda r, g: g["userContentEdits"][0]["nodes"][1]["editor"].update(id="other"), "BLOCKED"),
        ]
        for index, (change, state) in enumerate(mutations):
            with self.subTest(index=index):
                data = fixture()
                c = data["comments"][0]["nodes"][0]
                change(c["rest"], c["graphql"])
                self.assertEqual(model(data), state)
        for wrong in (True, False, 1144995.0, "1144995", None):
            data = fixture()
            data["comments"][0]["nodes"][0]["rest"]["performed_via_github_app"]["id"] = wrong
            self.assertEqual(model(data), "UNVERIFIED")

    def test_incomplete_pages_and_stale_scope(self):
        for field in ("comments", "reviews", "reviewThreads", "ci", "edits"):
            for name, value in (
                ("hasNextPage", True),
                ("after", "lost"),
                ("errors", []),
                ("totalCount", True),
                ("nodes", {}),
                ("totalCount", 17),
                ("endCursor", " "),
            ):
                data = fixture()
                source = (
                    data[field]
                    if field != "edits"
                    else data["comments"][0]["nodes"][0]["graphql"]["userContentEdits"]
                )
                source[0][name] = value
                with self.subTest(field=field, name=name):
                    self.assertEqual(model(data), "UNVERIFIED")
            for key, wrong in (("head", "d" * 40), ("base", "f" * 40), ("pr", 1), ("repo_id", 3)):
                data = fixture()
                source = (
                    data[field]
                    if field != "edits"
                    else data["comments"][0]["nodes"][0]["graphql"]["userContentEdits"]
                )
                source[0]["scope"][key] = wrong
                self.assertEqual(model(data), "BLOCKED")
        for field in ("before", "after"):
            for key in ("head", "base"):
                data = fixture()
                data[field][key] = "e" * 40
                self.assertEqual(model(data), "BLOCKED")

    def test_page_101_and_open_findings(self):
        data = fixture()
        threads = [{"id": str(i), "isResolved": True, "isOutdated": False} for i in range(101)]
        first = pages(threads[:100])[0]
        last = pages(threads[100:])[0]
        first.update(hasNextPage=True, totalCount=101, endCursor="100")
        last.update(after="100", totalCount=101)
        data["reviewThreads"] = [first, last]
        self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
        last["nodes"][0].update(isResolved=False, isOutdated=True)
        self.assertEqual(model(data), "BLOCKED")
        last["nodes"][0].update(isResolved=True, id="0")
        self.assertEqual(model(data), "UNVERIFIED")
        last["nodes"][0].update(id="100")
        last["endCursor"] = "100"
        self.assertEqual(model(data), "UNVERIFIED")
        data["reviewThreads"] = pages([])
        data["reviews"] = pages([{"id": "R1", "state": "CHANGES_REQUESTED", "commit_sha": HEAD}])
        self.assertEqual(model(data), "BLOCKED")

    def test_ci_is_required_and_cannot_be_substituted(self):
        for edit in (
            lambda rows: rows.clear(),
            lambda rows: rows.pop(),
            lambda rows: rows.pop(0),
            lambda rows: rows.append(rows[0]),
            lambda rows: rows[0].update(attempt=True),
            lambda rows: rows[0].update(head=BASE),
            lambda rows: rows[0].update(app_id=4),
            lambda rows: rows[0].update(status="IN_PROGRESS"),
            lambda rows: rows[0].update(conclusion="FAILURE"),
            lambda rows: rows[-1].update(state="PENDING"),
            lambda rows: rows[-1].update(creator_id=42),
        ):
            data = fixture()
            rows = data["ci"][0]["nodes"]
            edit(rows)
            data["ci"] = pages(rows)
            self.assertIn(model(data), ("UNVERIFIED", "BLOCKED"))

    def test_no_local_qa_or_trust_override(self):
        for key, value in (
            ("trusted", True),
            ("approved", True),
            ("verdict", "APPROVE"),
            ("qa", {"model": "gpt-6.3-astra", "verdict": "APPROVE"}),
            ("receipt", "SIMULATED_LOCAL_RECEIPT_ONLY"),
            ("errors", []),
        ):
            self.assertEqual(model(dict(fixture(), **{key: value})), "UNVERIFIED")

    def test_cli_never_grants_even_with_env_file_or_arguments(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "input.json"
            path.write_text(json.dumps(fixture()))
            cmd = [sys.executable, "-ISB", str(SCRIPT)]
            inspect = ["inspect", "357", HEAD, BASE, str(path)]
            env = {"CODEX_REVIEW": "1", "TRUSTED": "1", "QA_APPROVE": "1", "AI_REVIEW_GATE": "success"}
            for args in (
                [],
                inspect,
                inspect + ["--trusted"],
                ["--help"],
                ["inspect", "357", HEAD, BASE, str(path) + "-absent"],
            ):
                result = subprocess.run(cmd + args, env=env, capture_output=True, text=True, check=False)
                self.assertEqual(result.returncode, 2)
                self.assertEqual(json.loads(result.stdout), {"origin": "UNVERIFIED", "result": "UNVERIFIED"})
                self.assertEqual(result.stderr, "")
            data = fixture()
            data["comments"][0]["nodes"][0]["graphql"]["editor"]["id"] = "foreign"
            path.write_text(json.dumps(data))
            blocked = subprocess.run(cmd + inspect, env=env, capture_output=True, text=True, check=False)
            self.assertEqual(blocked.returncode, 2)
            self.assertEqual(json.loads(blocked.stdout), {"origin": "UNVERIFIED", "result": "BLOCKED"})

    def test_baseline_carbon_and_hook_are_independent(self):
        gate = runpy.run_path(str(ROOT / "scripts/check-pr-merge-gate.py"))
        guard = runpy.run_path(str(ROOT / ".agents/hooks/secret-guard.py"))
        scanner = guard["load_scanner"]()
        carbon = {"body": f"<!-- ai-review:antigravity head={HEAD} reviewer=gemini-4-carbon verdict=APPROVE -->"}
        fake = {"body": fixture()["comments"][0]["nodes"][0]["rest"]["body"]}

        def decisions():
            records = []
            for comments in ([], [fake], [carbon], [carbon, fake]):
                snap = {
                    "head_sha": HEAD,
                    "pr_state": "OPEN",
                    "is_draft": False,
                    "mergeable": "MERGEABLE",
                    "issue_comments": comments,
                    "reviews": [],
                    "review_threads": [],
                    "checks": [{"name": "CI", "status": "COMPLETED", "conclusion": "SUCCESS"}],
                }
                full = gate["evaluate_pr_snapshot"](snap)
                review = gate["evaluate_pr_snapshot"](snap, review_only=True)

                def transport(args, full=full, **kw):
                    self.assertEqual(args, ["python3", str(ROOT / "scripts/check-pr-merge-gate.py"), "357"])
                    return subprocess.CompletedProcess(args, 0 if full["allowed"] else 1, "", "fixture")

                with patch.object(subprocess, "run", side_effect=transport):
                    decision, _ = guard["inspect_shell_command"](scanner, "gh pr merge 357", ROOT)
                records.append((full["allowed"], review["allowed"], decision))
            return records

        before = decisions()
        self.assertEqual(before, [(False, False, "deny")] * 2 + [(True, True, "pass")] * 2)
        with (
            tempfile.TemporaryDirectory() as folder,
            patch.dict(os.environ, {"CODEX_REVIEW": "1", "QA_APPROVE": "1", "TRUSTED": "1"}),
        ):
            path = Path(folder) / "receipt.json"
            os.environ["QA_RECEIPT"] = str(path)
            path.write_text(json.dumps(dict(fixture(), verdict="APPROVE")))
            with redirect_stdout(StringIO()):
                self.assertEqual(DIAG["main"](["inspect", "357", HEAD, BASE, str(path)]), 2)
            self.assertEqual(decisions(), before)
            self.assertEqual(guard["inspect_shell_command"](scanner, "git commit --no-verify", ROOT)[0], "ask")
            with patch.object(subprocess, "run", side_effect=subprocess.TimeoutExpired("gate", 7)):
                self.assertEqual(guard["inspect_shell_command"](scanner, "gh pr merge 357", ROOT)[0], "ask")
        for name in (
            ".github/workflows/ai-review-gate.yml",
            ".agents/hooks/secret-guard.py",
            "scripts/check-pr-merge-gate.py",
        ):
            self.assertNotIn(SCRIPT.name, (ROOT / name).read_text())

    def test_second_edit_page_and_unknown_history(self):
        data = fixture()
        current = data["comments"][0]["nodes"][0]["graphql"]
        edits = current["userContentEdits"][0]["nodes"]
        first, last = pages(edits[:1])[0], pages(edits[1:])[0]
        first.update(totalCount=2, hasNextPage=True, endCursor="next")
        last.update(totalCount=2, after="next")
        current["userContentEdits"] = [first, last]
        self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
        last["nodes"][0]["editor"]["databaseId"] = 987
        self.assertEqual(model(data), "BLOCKED")
        current["userContentEdits"].pop()
        self.assertEqual(model(data), "UNVERIFIED")

    def test_duplicate_rest_identity_and_nested_errors(self):
        data = fixture()
        first = data["comments"][0]["nodes"][0]
        other = deepcopy(first)
        other["id"] = other["graphql"]["id"] = other["rest"]["node_id"] = "foreign"
        other["rest"]["body"] = other["graphql"]["body"] = "not a summary"
        data["comments"] = pages([first, other])
        self.assertEqual(model(data), "UNVERIFIED")
        data["comments"] = pages([first])
        first["graphql"]["author"]["errors"] = [{}]
        self.assertEqual(model(data), "UNVERIFIED")

    def test_edited_history_must_be_accounted_for(self):
        data = fixture()
        c = data["comments"][0]["nodes"][0]
        c["graphql"]["userContentEdits"][0]["nodes"][0]["editedAt"] = LAST
        self.assertEqual(model(data), "UNVERIFIED")
        c["graphql"].update(userContentEdits=pages([]), lastEditedAt=None, editor=None)
        self.assertEqual(model(data), "UNVERIFIED")

    def test_multiple_ci_jobs_cannot_disagree_on_attempt(self):
        data = fixture()
        jobs = data["ci"][0]["nodes"]
        matching = [j for j in jobs if j.get("workflow_id") == 443785139]
        self.assertEqual(len(matching), 2)
        matching[1]["attempt"] = 2
        self.assertEqual(model(data), "UNVERIFIED")
        matching[0]["attempt"] = 2
        self.assertEqual(model(data), "MANUAL_QA_REQUIRED")

    def test_nested_marker_and_unknown_outcome_cannot_promote(self):
        data = fixture()
        c = data["comments"][0]["nodes"][0]
        header, record = c["rest"]["body"].split("v1 ")
        obj = json.loads(record.removesuffix(" -->"))
        obj["code_review"]["has_any_findings"] = True
        c["rest"]["body"] = c["graphql"]["body"] = header + "v1 " + json.dumps(obj) + " -->"
        self.assertEqual(model(data), "UNVERIFIED")
        data["reviewThreads"] = pages([{"id": "T", "isResolved": True, "isOutdated": False}])
        self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
        c["rest"]["body"] = c["graphql"]["body"] = "```\n" + c["rest"]["body"] + "\n```"
        self.assertEqual(model(data), "UNVERIFIED")

    def test_validate_ordinary_comments_on_either_page_before_selection(self):
        for other_first in (True, False):
            data = fixture()
            summary = data["comments"][0]["nodes"][0]
            other = deepcopy(summary)
            rest, gql = other["rest"], other["graphql"]
            other["id"] = rest["node_id"] = gql["id"] = "human-comment"
            rest["id"] = gql["databaseId"] = 8223465532
            rest["html_url"] = rest["html_url"][:-1] + "2"
            rest["body"] = gql["body"] = "Ordinary comment"
            rest.update(
                user={"type": "User", "id": 42, "node_id": "human"},
                performed_via_github_app=None,
                updated_at=CREATED,
            )
            gql.update(
                author={"__typename": "User", "databaseId": 42, "id": "human"},
                editor=None,
                lastEditedAt=None,
                userContentEdits=pages([]),
            )
            first, last = [pages([row])[0] for row in ((other, summary) if other_first else (summary, other))]
            first.update(totalCount=2, hasNextPage=True, endCursor="next")
            last.update(totalCount=2, after="next")
            data["comments"] = [first, last]
            self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
            for mutation in (
                lambda g: g.update(userContentEdits=None),
                lambda g: g.update(userContentEdits=[]),
                lambda g: g["userContentEdits"][0].update(hasNextPage=True),
                lambda g: g["userContentEdits"][0]["scope"].update(base="a" * 40),
                lambda g: g["author"].update(extra=True),
                lambda g: g.update(lastEditedAt=LAST),
                lambda g: g["userContentEdits"][0].update(totalCount=1),
            ):
                candidate = deepcopy(data)
                mutation(candidate["comments"][0 if other_first else 1]["nodes"][0]["graphql"])
                with self.subTest(other_first=other_first):
                    self.assertEqual(model(candidate), "UNVERIFIED")
            rest["updated_at"] = gql["lastEditedAt"] = LAST
            gql["editor"] = {"__typename": "User", "databaseId": 47, "id": "moderator"}
            gql["userContentEdits"] = pages(
                [
                    {
                        "id": "human-edit",
                        "comment_id": other["id"],
                        "editor": gql["editor"],
                        "editedAt": LAST,
                        "deletedAt": None,
                    }
                ]
            )
            self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
            rest["performed_via_github_app"] = {"id": 1234}
            self.assertEqual(model(data), "MANUAL_QA_REQUIRED")
            gql["userContentEdits"][0]["nodes"][0]["id"] = "edit0"
            self.assertEqual(model(data), "UNVERIFIED")
            gql["userContentEdits"][0]["nodes"][0]["id"] = "human-edit"
            gql["userContentEdits"][0]["nodes"][0]["comment_id"] = summary["id"]
            self.assertEqual(model(data), "UNVERIFIED")

    def test_v1_envelope_must_stand_alone(self):
        for prefix, suffix in (
            ("Example `text\n", "\nend`"),
            ("<pre><code>\n", "\n</code></pre>"),
            ("<textarea>\n", "\n</textarea>"),
            ("<!-- outer\n", "\n-->"),
            ("> quote\n", ""),
            ("    ", ""),
            ("~", ""),
            ("", "\nadditional"),
            ("\n", ""),
            ("", "\n\n"),
            ("text\n", ""),
            ("\ufeff", ""),
        ):
            with self.subTest(prefix=prefix, suffix=suffix):
                data = fixture()
                c = data["comments"][0]["nodes"][0]
                c["rest"]["body"] = c["graphql"]["body"] = prefix + c["rest"]["body"] + suffix
                self.assertEqual(model(data), "UNVERIFIED")
        for ending in ("\n", "\r\n"):
            data = fixture()
            c = data["comments"][0]["nodes"][0]
            c["rest"]["body"] = c["graphql"]["body"] = c["rest"]["body"].replace("\n", ending) + ending
            self.assertEqual(model(data), "MANUAL_QA_REQUIRED")

    def test_known_history_cannot_be_recounted_away(self):
        data = fixture()
        c = data["comments"][0]["nodes"][0]
        edits = c["graphql"]["userContentEdits"][0]
        edits["nodes"].pop(0)
        edits["totalCount"] = 1
        self.assertEqual(model(data), "UNVERIFIED")
        c["graphql"].update(userContentEdits=pages([]), lastEditedAt=None, editor=None)
        c["rest"]["updated_at"] = CREATED
        self.assertEqual(model(data), "UNVERIFIED")

    def test_known_history_survives_summary_move(self):
        data = fixture()
        old = data["comments"][0]["nodes"][0]
        new = deepcopy(old)
        old["rest"]["body"] = old["graphql"]["body"] = "Earlier comment"
        rest, gql = new["rest"], new["graphql"]
        new["id"] = rest["node_id"] = gql["id"] = "replacement"
        rest["id"] = gql["databaseId"] = 8223465540
        rest["html_url"] = rest["html_url"].split("#")[0] + "#issuecomment-8223465540"
        rest["created_at"] = rest["updated_at"] = gql["createdAt"] = "2026-12-30T14:10:01Z"
        gql.update(editor=None, lastEditedAt=None, userContentEdits=pages([]))
        history = old["graphql"]["userContentEdits"][0]["nodes"]
        for count in (0, 1, 2):
            candidate = deepcopy(old)
            edits = pages(history[2 - count :])
            candidate["graphql"]["userContentEdits"] = edits
            if count == 0:
                candidate["rest"]["updated_at"] = CREATED
                candidate["graphql"].update(editor=None, lastEditedAt=None)
            for records in ([candidate, new], [new, candidate]):
                first, last = (pages([item])[0] for item in records)
                first.update(totalCount=2, hasNextPage=True, endCursor="next")
                last.update(totalCount=2, after="next")
                for layout in (pages(records), [first, last]):
                    for declared in (0, 1, 2):
                        with self.subTest(
                            count=count, declared=declared, first=records[0]["id"], pages=len(layout)
                        ):
                            edits[0]["totalCount"] = declared
                            data["comments"] = layout
                            expected = "MANUAL_QA_REQUIRED" if count == declared == 2 else "UNVERIFIED"
                            self.assertEqual(model(data), expected)
                            self.assertEqual(DIAG["diagnose"](json.dumps(data), PAIR), "UNVERIFIED")

    def test_explicit_foreign_editor_still_blocks_short_summary(self):
        data = fixture()
        gql = data["comments"][0]["nodes"][0]["graphql"]
        last = gql["userContentEdits"][0]["nodes"][-1]
        gql["editor"] = last["editor"] = {"__typename": "User", "id": "other", "databaseId": 15}
        gql["userContentEdits"] = pages([last])
        self.assertEqual(model(data), "BLOCKED")
