"""Local-only fixtures. No transport is needed to exercise either reader."""

import hashlib
import json
import runpy
import unittest
from copy import deepcopy
from io import BytesIO
from pathlib import Path
from unittest.mock import Mock, patch

SCRIPT = Path(__file__).resolve().parents[1] / "observe-pr357.py"
m = runpy.run_path(str(SCRIPT))
D = m["Diagnostic"]
G = m["observe"].__globals__
offline = runpy.run_path(str(Path(__file__).with_name("test_codex_review_diagnostic.py")))
HEAD, BASE = offline["HEAD"], offline["BASE"]


class BoundaryTests(unittest.TestCase):
    def setUp(self):
        self.target = {"head": "a" * 40, "base": "b" * 40}
        self.merge = "c" * 40
        self.reader = m["Reader"]

    def exercise(self, *, change=None, name="main", at=1, remote_error=None, missing=None):
        target = self.target
        rest = {
            "id": 6143952865,
            "number": 357,
            "state": "open",
            "draft": False,
            "mergeable": True,
            "comments": 1,
            "review_comments": 0,
            "node_id": "pr",
            "merge_commit_sha": self.merge,
        }
        paths = {
            "head": "refs/heads/test/codex-review-smoke",
            "base": "refs/heads/" + name,
            "merge": "refs/pull/357/merge",
            "pull": "refs/pull/357/head",
        }
        for k in ("head", "base"):
            rest[k] = {
                "sha": target[k],
                "ref": paths[k].removeprefix("refs/heads/"),
                "repo": {"id": m["RID"], "full_name": m["REPO"]},
            }
        graph = {
            "id": "pr",
            "number": 357,
            "fullDatabaseId": "6143952865",
            "state": "OPEN",
            "isDraft": False,
            "potentialMergeCommit": {
                "oid": self.merge,
                "parents": {"totalCount": 2, "nodes": [{"oid": target["base"]}, {"oid": target["head"]}]},
            },
        }
        for k in ("head", "base"):
            graph[k + "RefName"] = rest[k]["ref"]
            graph[k + "RefOid"] = target[k]
            graph[k + "Ref"] = {
                "name": rest[k]["ref"],
                "repository": {"databaseId": m["RID"]},
                "target": {"oid": target[k]},
            }
        refs = {paths[k]: v for k, v in dict(target, merge=self.merge, pull=target["head"]).items()}
        state = {
            "pr": rest,
            "graph": graph,
            "git": refs.copy(),
            "api": refs.copy(),
            "parents": [target["base"], target["head"]],
        }
        calls = 0

        def request(path, *args):
            nonlocal calls
            if path == missing:
                raise OSError()
            if path == "pulls/357":
                calls += 1
                if change and calls == at:
                    change(state, paths)
                return deepcopy(rest), None
            if path == "graphql":
                return {"data": {"repository": {"databaseId": m["RID"], "pullRequest": graph}}}, None
            if path.startswith("git/ref/"):
                key = path[len("git/ref/") :]
                v = state["api"]["refs/" + key]
                return {
                    "ref": "refs/" + key,
                    "url": m["API"] + "/git/refs/" + key,
                    "object": {"type": "commit", "sha": v, "url": m["API"] + "/git/commits/" + v},
                }, None
            self.assertEqual(path, "git/commits/" + self.merge)
            return {"sha": self.merge, "parents": [{"sha": s} for s in state["parents"]]}, None

        def git(args, **opts):
            self.assertEqual(args[0], "/usr/bin/git")
            self.assertIn("https://github.com/iiiivaska/TraVerse.git", args)
            self.assertIn("ls-remote", args)
            self.assertEqual(set(args[-4:]), set(paths.values()))
            self.assertEqual(opts["cwd"], "/")
            self.assertFalse(opts.get("shell"))
            self.assertNotIn("GIT_CONFIG_COUNT", opts["env"])
            if remote_error:
                raise remote_error
            return Mock(stdout="".join(v + "\t" + k + "\n" for k, v in state["git"].items()).encode(), stderr=b"")

        with patch.dict(sample.__globals__, HEAD=target["head"]):
            green = sample()
        green["head"]["statuses"][0]["state"] = "success"
        green["rollup"][-1]["state"] = "SUCCESS"
        with (
            patch.dict(G, request=request, EXPECTED=target, sys=Mock(flags=Mock(isolated=1, no_site=1))),
            patch("subprocess.run", side_effect=git),
            patch.object(self.reader, "comments", return_value={"has_any_findings": False, "status": "completed"}),
            patch.object(self.reader, "reviews", return_value=green["review"]),
            patch.object(self.reader, "ci", side_effect=[green["head"], green["merge"]] * 2) as ci,
            patch.object(self.reader, "graph", side_effect=[green["rollup"], None] * 2),
        ):
            result = m["observe"](["read", "357"])
        self.assertEqual(result["qa"], "UNVERIFIED")
        return result, ci.call_count

    def test_conflict_and_changed_target_preempt_even_green_ci(self):
        for side in ("base", "head"):

            def move(s, paths, side=side):
                s["git"][paths[side]] = s["api"][paths[side]] = s["graph"][side + "Ref"]["target"]["oid"] = (
                    "d" * 40
                )

            for at in (1, 2, 3):
                with self.subTest(side=side, at=at):
                    d, calls = self.exercise(change=move, at=at)
                    self.assertEqual(calls, 0 if at < 3 else 2)
                    self.assertIn("REF_CONFLICT", d["reasons"])
                    self.assertIn(side.upper() + "_CHANGED", d["reasons"])
                    self.assertIn("d" * 40, json.dumps(d["ref_checks"]))
                    self.assertNotIn("observation", d)

    def test_unanimous_new_pair_is_still_outside_the_pinned_revisions(self):
        def move(s, paths):
            for i, side in enumerate(("base", "head")):
                new = ("d" if i == 0 else "e") * 40
                s["pr"][side]["sha"] = s["graph"][side + "RefOid"] = new
                s["git"][paths[side]] = s["api"][paths[side]] = s["graph"][side + "Ref"]["target"]["oid"] = new
                s["parents"][i] = s["graph"]["potentialMergeCommit"]["parents"]["nodes"][i]["oid"] = new
            s["git"][paths["pull"]] = s["api"][paths["pull"]] = s["parents"][1]

        d, calls = self.exercise(change=move)
        self.assertEqual(calls, 0)
        self.assertEqual(set(d["reasons"]), {"HEAD_CHANGED", "BASE_CHANGED"})

    def test_remote_requires_clean_unambiguous_output(self):
        row = b"a" * 40 + b"\trefs/heads/main\n"
        for data, err in ((row * 2, b""), (row + b"unexpected\n", b""), (row, b"warning")):
            with (
                patch("subprocess.run", return_value=Mock(stdout=data, stderr=err)),
                self.assertRaises((D, ValueError)),
            ):
                m["remote_refs"](["refs/heads/main"])

    def test_attempt_clock_is_not_normalized(self):
        row = {
            "id": 1,
            "workflow_id": 443785139,
            "check_suite_id": 2,
            "run_attempt": 2,
            "event": "pull_request",
            "path": ".github/workflows/presentation-core-ci.yml",
            "created_at": "2026-01-01T00:00:02Z",
            "run_started_at": "2026-01-01T00:00:00Z",
            "head_sha": HEAD,
            "repository": {"id": m["RID"]},
            "head_repository": {"id": m["RID"]},
            "pull_requests": [
                {
                    "number": 357,
                    **{k: {"sha": v, "repo": {"id": m["RID"]}} for k, v in (("head", HEAD), ("base", BASE))},
                }
            ],
        }
        with self.assertRaises(D) as failure:
            m["run_identity"](row, HEAD, offline["PAIR"])
        self.assertEqual(failure.exception.reasons, ["ACTIONS_CHRONOLOGY"])
        self.assertEqual(failure.exception.state, "UNVERIFIED")

    def test_source_disagreement_is_not_itself_a_proven_change(self):
        for change in (
            lambda s, p: s["git"].update({p["base"]: "d" * 40}),
            lambda s, p: s["api"].update({p["pull"]: "e" * 40}),
            lambda s, p: s["graph"].update(baseRefOid="d" * 40),
            lambda s, p: s["graph"]["headRef"]["target"].update(oid="d" * 40),
            lambda s, p: s["api"].update({p["merge"]: "e" * 40}),
            lambda s, p: s["parents"].reverse(),
            lambda s, p: s["graph"]["potentialMergeCommit"]["parents"]["nodes"].reverse(),
        ):
            d, calls = self.exercise(change=change)
            self.assertEqual(calls, 0)
            self.assertIn("REF_CONFLICT", d["reasons"])
            self.assertNotIn("BASE_CHANGED", d["reasons"])
            self.assertNotIn("HEAD_CHANGED", d["reasons"])

    def test_unavailable_or_incomplete_sources_preempt_ci(self):
        for args in (
            {"remote_error": OSError()},
            {"missing": "git/ref/heads/main"},
            {"missing": "graphql"},
            {"change": lambda s, p: s["git"].pop(p["merge"])},
            {"change": lambda s, p: s["git"].update({p["head"]: "a" * 7})},
            {"change": lambda s, p: s["graph"].update(fullDatabaseId=True)},
            {"change": lambda s, p: s["graph"]["headRef"]["repository"].update(databaseId=1)},
            {"change": lambda s, p: s["graph"]["baseRef"].update(name="other")},
            {"change": lambda s, p: s["graph"]["potentialMergeCommit"]["parents"].update(totalCount=3)},
            {"change": lambda s, p: s["pr"].update(merge_commit_sha=None, mergeable=None)},
        ):
            d, calls = self.exercise(**args)
            self.assertEqual(calls, 0)
            self.assertIn("PAIR_UNVERIFIED", d["reasons"])
            self.assertNotIn("observation", d)

    def test_return_and_two_matching_reads_never_restore_qa(self):
        d, calls = self.exercise(name="test/codex-review-base-357")
        self.assertEqual(calls, 0)
        self.assertIn("BASE_NAME", d["reasons"])
        self.assertNotIn("BASE_CHANGED", d["reasons"])
        d, calls = self.exercise()
        self.assertEqual(calls, 4)
        self.assertEqual(d["stage"], "observed")
        self.assertEqual(d["result"], "UNVERIFIED")
        self.assertTrue(d["qa_refresh_required"])


class PresentationTests(unittest.TestCase):
    def setUp(self):
        self.target = {**m["EXPECTED"], "merge": m["MERGE"]}
        self.run = {
            "id": m["PRESENTATION_RUN"],
            "event": "pull_request",
            "path": ".github/workflows/presentation-core-ci.yml",
            "workflow_id": m["PRESENTATION"],
            "check_suite_id": 11,
            "run_number": 17,
            "run_attempt": 2,
            "created_at": self.time(0),
            "run_started_at": self.time(20),
            "updated_at": self.time(59),
            "previous_attempt_url": f"{m['API']}/actions/runs/{m['PRESENTATION_RUN']}/attempts/1",
            "head_sha": self.target["head"],
            "repository": {"id": m["RID"]},
            "head_repository": {"id": m["RID"]},
            "pull_requests": [
                {
                    "number": 357,
                    **{
                        k: {"sha": self.target[k], "ref": ref, "repo": {"id": m["RID"]}}
                        for k, ref in (("head", m["HEAD_BRANCH"]), ("base", "main"))
                    },
                }
            ],
            "status": "completed",
            "conclusion": "success",
        }
        self.attempt = dict(self.run, created_at=self.time(22))
        self.job = self.fresh(1, 1)
        self.new = self.fresh(2, 25)

    @staticmethod
    def time(s):
        return f"2026-01-01T00:00:{s:02d}Z"

    def fresh(self, n, start):
        name = next(iter(m["STEP_PROFILE"]))
        label, template = m["STEP_PROFILE"][name]
        steps = [
            {
                "number": number,
                "name": title,
                "status": "completed",
                "conclusion": "success",
                "started_at": self.time(start + i),
                "completed_at": self.time(start + i + 1),
            }
            for i, (number, title) in enumerate(template)
        ]
        return {
            "id": n,
            "run_id": self.run["id"],
            "run_attempt": n,
            "name": name,
            "runner_id": 5,
            "labels": [label],
            "status": "completed",
            "conclusion": "success",
            "head_sha": self.target["head"],
            "created_at": self.time(start),
            "started_at": self.time(start),
            "completed_at": self.time(start + len(steps)),
            "steps": steps,
            "external_ids": [f"00000000-0000-0000-0000-{n * 100 + i:012d}" for i in range(len(steps))],
        }

    def test_registration_clock_does_not_replace_start_or_lineage(self):
        read = m["run_identity"]
        current = read(self.run, self.target["head"], self.target)
        linked = read(self.attempt, self.target["head"], self.target, parent=current)
        for k in ("created_at", "run_started_at", "updated_at"):
            self.assertEqual(linked[k], self.attempt[k])
        for bad in (
            {"previous_attempt_url": None},
            {"run_number": 18},
            {"check_suite_id": False},
            {"head_repository": {"id": 1}},
            {"run_started_at": self.time(59), "updated_at": self.time(58)},
        ):
            with self.assertRaises(D):
                read(dict(self.attempt, **bad), self.target["head"], self.target, parent=current)

    def test_inheritance_requires_exact_old_execution(self):
        check = m["validate_execution"]
        history, seen = {}, set()
        first = dict(self.run, run_attempt=1, run_started_at=self.time(0), updated_at=self.time(19))
        self.assertIsNone(check(self.job, first, history, seen))
        carry = dict(self.job, id=3, run_attempt=2, created_at=self.time(23))
        self.assertEqual(check(carry, self.attempt, history, seen), 1)
        self.assertEqual(carry["carried_from"], 1)
        for bad in (
            dict(carry, runner_id=7),
            dict(carry, external_ids=self.new["external_ids"]),
            dict(self.new, external_ids=self.job["external_ids"]),
            dict(self.new, started_at=self.time(19)),
            dict(self.new, completed_at=self.time(30)),
            dict(self.new, steps=self.new["steps"][:-1]),
        ):
            with self.assertRaises(D):
                check(bad, self.attempt, history, seen)
        self.assertIsNone(check(self.new, self.attempt, history, seen))

    def test_checkout_is_bound_to_step_merge_action_and_command(self):
        step = self.new["steps"][1]
        lines = [
            f"Download action repository 'actions/checkout@v7' (SHA:{m['CHECKOUT_ACTION']})",
            "Complete job name: " + self.new["name"],
            "##[group]Run actions/checkout@v7",
            "[command]/usr/bin/git checkout --progress --force refs/remotes/pull/357/merge",
            "[command]/usr/bin/git log -1 --format=%H",
            m["MERGE"],
        ]

        def parse(items, stamp=step["completed_at"]):
            raw = "".join(
                (step["started_at"] if i < 5 else stamp) + " " + line + "\n" for i, line in enumerate(items)
            )
            return m["checkout_proof"](BytesIO(raw.encode()), self.new)

        self.assertEqual(parse(lines)["step"], self.new["external_ids"][1])
        for i in range(len(lines)):
            with self.assertRaises(D):
                parse(lines[:i] + ["untrusted"] + lines[i + 1 :])
        for items in (
            lines[-1:],
            lines[:-1] + [self.target["head"]],
            ["##[group]Run arbitrary"] + lines,
            lines[:3] + ["##[group]Run tests"] + lines[3:],
        ):
            with self.assertRaises(D):
                parse(items)
        with self.assertRaises(D):
            parse(lines, step["completed_at"].replace("Z", ".0000001Z"))

    def test_log_request_is_job_specific_and_never_uses_terminal_output(self):
        for header, valid in (
            (b"HTTP/2.0 200 OK\r\nContent-Type: text/plain\r\n\r\n", True),
            (b"HTTP/2.0 403\r\nContent-Type: text/plain\r\n\r\n", False),
            (b"HTTP/2.0 200 OK\r\nContent-Type: application/json\r\n\r\n", False),
        ):
            with patch("subprocess.Popen") as popen:
                proc = popen.return_value.__enter__.return_value
                proc.stdout = BytesIO(header + b"X")
                proc.poll.return_value = 0
                if valid:
                    with m["checkout_stream"](17) as stream:
                        self.assertEqual(stream.read(), b"X")
                else:
                    with self.assertRaises(D), m["checkout_stream"](17):
                        self.fail("unexpected log stream")
                args = popen.call_args.args[0]
                self.assertEqual(args[-1], "repos/iiiivaska/TraVerse/actions/jobs/17/logs")
                self.assertEqual(args[args.index("--method") + 1], "GET")
                self.assertEqual(popen.call_args.kwargs["stdout"], G["subprocess"].PIPE)
                self.assertNotIn("GH_TOKEN", popen.call_args.kwargs["env"])


class ReaderTests(unittest.TestCase):
    def test_only_the_open_same_repo_pair_is_read(self):
        source = {
            "number": 357,
            "id": 6143952865,
            "node_id": "pr",
            "merge_commit_sha": "c" * 40,
            "state": "open",
            "draft": False,
            "mergeable": True,
            "comments": 1,
            "review_comments": 0,
            "head": {"ref": "test/codex-review-smoke", "sha": HEAD},
            "base": {"ref": "main", "sha": BASE},
        }
        for side in ("head", "base"):
            source[side]["repo"] = {"id": m["RID"], "full_name": m["REPO"]}
        with patch.dict(G, request=Mock(return_value=(source, None))):
            self.assertEqual(m["Reader"]().before["head"], HEAD)
        for mutate in (
            lambda s: s.update(number=352),
            lambda s: s["head"]["repo"].update(id=True),
            lambda s: s["base"]["repo"].update(full_name="another/repo"),
            lambda s: s["head"].update(sha=HEAD[:7]),
            lambda s: s["base"].update(ref="another"),
            lambda s: s.update(draft=0),
        ):
            row = deepcopy(source)
            mutate(row)
            with patch.dict(G, request=Mock(return_value=(row, None))), self.assertRaises(D):
                m["Reader"]()

    def test_failed_older_attempt_cannot_fill_current_job(self):
        snapshot = sample()
        head = snapshot["head"]
        run = next(item for item in head["runs"] if len(item["attempts"][0]["jobs"]) == 1)
        current = run["attempts"][0]
        old = deepcopy(current)
        old["jobs"][0].update(id=101, node_id="old", conclusion="failure")
        head["checks"].append(old["jobs"][0])
        run["run_attempt"] = current["run_attempt"] = current["jobs"][0]["run_attempt"] = 2
        run["attempts"].insert(0, old)
        self.assertEqual(m["verify_ci"](snapshot), "pending")
        current["jobs"].clear()
        with self.assertRaises(D):
            m["verify_ci"](snapshot)

    def test_explicit_invocation_only(self):
        with patch("subprocess.run", side_effect=AssertionError):
            for args in ([], ["read", "357", "trust"], ["read", "352"], ["read", "https://example.org"]):
                self.assertEqual(m["observe"](args), {"origin": "UNVERIFIED", "result": "UNVERIFIED"})

    def test_rest_continuation(self):
        link = '<https://api.github.com/repositories/1485894347/pulls/357/reviews?per_page=5&page=2>; rel="next"'
        self.assertTrue(m["links"](link, "pulls/357/reviews", {}, 1))
        for bad in ("353/reviews", "357/comments", "357/reviews?bad"):
            with self.assertRaises(D):
                m["links"](link.replace("357/reviews", bad), "pulls/357/reviews", {}, 1)

    def test_api_cannot_use_an_input_host_or_method(self):
        with patch("subprocess.run") as call:
            call.return_value.stdout = b"HTTP/2.0 200 OK\r\n\r\n{}"
            with patch.dict("os.environ", {"GH_HOST": "example.org", "GH_DEBUG": "api", "TRUSTED": "1"}):
                m["request"]("pulls/357")
            args = call.call_args.args[0]
            self.assertEqual(args[-2:], ["GET", "repos/iiiivaska/TraVerse/pulls/357"])
            self.assertEqual(args[args.index("--hostname") + 1], "github.com")
            self.assertFalse({"GH_HOST", "GH_DEBUG", "TRUSTED"} & call.call_args.kwargs["env"].keys())
            for path, query in [("https://example.org/", None), ("graphql", "mutation{anything}")]:
                with self.assertRaises(D):
                    m["request"](path, query, {})
            self.assertEqual(call.call_count, 1)

    def test_rest_page_two_is_required(self):
        path = "commits/" + "a" * 40 + "/check-runs"
        first = [{"id": i + 1} for i in range(5)]
        url = "https://api.github.com/repositories/1485894347/" + path + "?filter=all&per_page=5&page="
        start = ({"total_count": 6, "check_runs": first}, f'<{url}2>; rel="next", <{url}2>; rel="last"')
        end = ({"total_count": 6, "check_runs": [{"id": 6}]}, f'<{url}1>; rel="prev"')

        def read(pages):
            r = reader()
            with patch.dict(G, request=Mock(side_effect=pages)):
                return r.rest(path, "check_runs", filter="all")

        self.assertEqual(len(read([start, end])), 6)
        for last in [
            D(),
            (end[0], None),
            ({"total_count": 7, "check_runs": [{"id": 6}]}, end[1]),
            ({"total_count": 6, "check_runs": []}, end[1]),
            ({"total_count": 6, "check_runs": [{"id": 1}]}, end[1]),
        ]:
            with self.assertRaises(D):
                read([start, last])
        with self.assertRaises(D):
            read([(start[0], None)])

    def test_graphql_second_page_and_partial_error(self):
        for kind in ("comments", "reviews", "reviewThreads", "userContentEdits", "contexts"):
            for failure in ("none", "error", "repeat", "missing", "scope", "count", "cursor", "boolean"):
                with self.subTest(kind=kind, failure=failure):
                    r = reader()

                    def response(i, kind=kind, failure=failure):
                        item = {"id": str(i)}
                        page = {
                            "totalCount": 2,
                            "pageInfo": {"hasNextPage": i == 1, "endCursor": str(i)},
                            "nodes": [item],
                        }
                        pr = {
                            "id": "pr",
                            "number": 357,
                            "headRefOid": HEAD,
                            "baseRefOid": BASE,
                            "state": "OPEN",
                            "isDraft": False,
                        }
                        data = {"repository": {"databaseId": m["RID"], "pullRequest": pr}}
                        obj = {"data": data}
                        if kind == "contexts":
                            pr["commits"] = {
                                "nodes": [{"commit": {"oid": HEAD, "statusCheckRollup": {"contexts": page}}}]
                            }
                        elif kind == "userContentEdits":
                            data["node"] = {"id": "comment", "userContentEdits": page}
                        else:
                            pr[kind] = page
                        if i == 2:
                            if failure == "error":
                                obj["errors"] = [{}]
                            if failure == "repeat":
                                item["id"] = "1"
                            if failure == "missing":
                                page["nodes"] = []
                            if failure == "scope":
                                pr["baseRefOid"] = HEAD
                            if failure == "count":
                                page["totalCount"] = 1
                            if failure == "cursor":
                                page["pageInfo"]["endCursor"] = "1"
                            if failure == "boolean":
                                page["pageInfo"]["hasNextPage"] = 0
                        return type("Response", (), {"stdout": b"HTTP/2.0 200 OK\n\n" + json.dumps(obj).encode()})

                    parent = {"id": "comment"} if kind == "userContentEdits" else None
                    with patch("subprocess.run", side_effect=[response(1), response(2)]) as calls:
                        if failure == "none":
                            self.assertEqual(len(r.graph(kind, parent)), 2)
                        else:
                            with self.assertRaises(D):
                                r.graph(kind, parent)
                        args = calls.call_args.args[0]
                        self.assertIn("query=query(", next(x for x in args if x.startswith("query=")))
                        self.assertIn("cursor=1", args)

    def test_comment_authority_and_history(self):
        for case in (
            "valid",
            "bot",
            "app",
            "editor",
            "latest",
            "lost",
            "time",
            "parent",
            "other",
            "sha",
            "security",
            "markup",
            "new_valid",
            "new_short",
            "new_duplicate",
            "new_editor",
            "new_stale",
            "new_unknown",
        ):
            with self.subTest(case=case):
                r = reader()
                fixture = offline["fixture"]()["comments"][0]["nodes"][0]
                rest, gql = fixture["rest"], fixture["graphql"]
                rest["issue_url"] = m["API"] + "/issues/357"
                edits = gql.pop("userContentEdits")[0]["nodes"]
                for edit in edits:
                    del edit["comment_id"]
                state = json.loads(rest["body"].split("v1 ")[1][:-4])
                state["security_review"] = dict.fromkeys(state["code_review"])
                if case == "security":
                    state["security_review"]["status"] = "completed"
                if case == "sha":
                    state["code_review"]["commit_sha"] = BASE
                if case == "bot":
                    rest["user"]["id"] = 1
                if case == "app":
                    rest["performed_via_github_app"]["id"] = True
                if case == "other":
                    rest["issue_url"] = m["API"] + "/issues/352"
                if case == "editor":
                    edits[0]["editor"]["id"] = "other"
                if case == "latest":
                    gql["editor"]["id"] = "other"
                if case == "lost":
                    edits.pop(0)
                if case == "time":
                    gql["lastEditedAt"] = None
                if case == "parent":
                    rest["node_id"] = "another"
                tail = (
                    "\n" * 8
                    + '| 📝 **Code Review** | ✅ **Completed** <relative-time datetime="2026-12-30T14:09:10Z">2026-12-30T14:09:10Z</relative-time> | `'
                    + HEAD[:7]
                    + "` | PR opened |"
                )
                if case.startswith("new_"):
                    tail = tail.replace("PR opened", "New commits" if case != "new_unknown" else "New commit")
                    edits[1:1] = [
                        dict(edits[0], id=f"extra{i}", editedAt=f"2026-12-30T14:08:3{i}Z") for i in range(2)
                    ]
                    if case == "new_short":
                        edits.pop(1)
                    if case == "new_duplicate":
                        edits[1]["id"] = edits[2]["id"]
                    if case == "new_editor":
                        edits[1]["editor"] = dict(edits[1]["editor"], id="other")
                    if case == "new_stale":
                        state["code_review"]["commit_sha"] = HEAD[:7] + "0" * 33
                prefix = "> " if case == "markup" else ""
                rest["body"] = gql["body"] = (
                    prefix
                    + m["profile"]["SUMMARY"]
                    + "\n"
                    + m["profile"]["STATE"]
                    + json.dumps(state)
                    + " -->\n"
                    + tail
                )
                r.rest = Mock(return_value=[rest])
                r.graph = Mock(side_effect=[[gql], edits])
                with patch.dict(G, TEMPLATE_SHA=hashlib.sha256(("\n" * 8 + "{row}").encode()).hexdigest()):
                    if case in ("valid", "new_valid"):
                        self.assertEqual(r.comments()["status"], "completed")
                    elif case in ("new_short", "new_duplicate", "new_editor", "new_stale", "new_unknown"):
                        with self.assertRaises(D) as error:
                            r.comments()
                        expected = "BLOCKED" if case in ("new_editor", "new_stale") else "UNVERIFIED"
                        self.assertEqual(error.exception.state, expected)
                    else:
                        with self.assertRaises((D, KeyError)):
                            r.comments()

    def test_ci_projection(self):
        data = sample()
        self.assertEqual(m["verify_ci"](data), "pending")
        for change in (
            lambda d: d["rollup"].pop(),
            lambda d: d["head"]["checks"].pop(),
            lambda d: d["head"]["runs"][0]["attempts"].clear(),
            lambda d: d["head"]["runs"][0]["attempts"][0]["jobs"].clear(),
            lambda d: d["head"]["runs"][0].update(run_attempt=2),
            lambda d: d["head"]["runs"][0]["attempts"][0]["jobs"][0].update(run_attempt=2),
            lambda d: d["head"]["runs"][0]["attempts"][0]["jobs"][0].update(head_sha=BASE),
            lambda d: d["head"]["checks"][0].update(app=17),
            lambda d: d["head"]["checks"][0].update(conclusion="failure"),
            lambda d: d["rollup"][0]["checkSuite"]["commit"].update(oid=BASE),
            lambda d: d["head"]["statuses"][0].update(creator=3),
            lambda d: d["merge"].update(runs=[{}]),
        ):
            d = deepcopy(data)
            change(d)
            with self.assertRaises((D, KeyError)):
                m["verify_ci"](d)

    @patch.dict(G, sys=Mock(flags=Mock(isolated=1, no_site=1)))
    def test_drift_and_unavailable(self):
        a = sample()
        a["review"]["threads"] = [{"id": "t", "isResolved": False}]
        for change in (
            lambda b: b["before"].update(head=BASE),
            lambda b: b["after"].update(base=HEAD),
            lambda b: b["review"]["threads"].clear(),
            lambda b: b["head"]["runs"][0]["attempts"].clear(),
            lambda b: b["signal"].update(body_sha256="changed"),
        ):
            b = deepcopy(a)
            change(b)
            with (
                patch.object(m["Reader"], "pair", return_value={}),
                patch.object(m["Reader"], "sweep", side_effect=[a, b]),
            ):
                result = m["observe"](["read", "357"])
                self.assertEqual(result["stage"], "stability")
                self.assertNotIn("observation", result)
        with patch("subprocess.run", side_effect=OSError):
            result = m["observe"](["read", "357"])
            self.assertEqual(result["result"], "UNVERIFIED")
            self.assertNotIn("observation", result)

    @patch.dict(G, sys=Mock(flags=Mock(isolated=1, no_site=1)))
    def test_no_positive_result_even_when_all_actions_succeed(self):
        for gate, open_thread, expected in [
            ("pending", False, "BLOCKED"),
            ("success", True, "BLOCKED"),
            ("success", False, "UNVERIFIED"),
        ]:
            data = sample()
            data["head"]["statuses"][0]["state"] = gate
            data["rollup"][-1]["state"] = gate.upper()
            if open_thread:
                data["review"]["threads"] = [{"id": "t", "isResolved": False}]
            with (
                patch.object(m["Reader"], "pair", return_value={}),
                patch.object(m["Reader"], "sweep", return_value=data),
            ):
                output = m["observe"](["read", "357"])
            self.assertEqual(output["stage"], "observed")
            self.assertEqual(output["result"], expected)
            self.assertEqual(output["qa"], "UNVERIFIED")
            self.assertEqual(output["origin"], "UNVERIFIED")


def reader():
    with patch.object(m["Reader"], "pair", return_value=dict(offline["PAIR"], comments=1, node="pr")):
        return m["Reader"]()


def sample():
    checks, runs, suites, rollup = [], {}, {}, []
    done = {
        "status": "completed",
        "conclusion": "success",
        "started_at": offline["CREATED"],
        "completed_at": offline["LAST"],
    }
    for key, (name, (app, wf)) in enumerate(m["profile"]["CHECKS"].items(), 1):
        sid = wf or 91
        check = dict(done, id=key, node_id=f"check{key}", app=app, suite=sid, name=name)
        checks.append(check)
        suites.setdefault(sid, dict(done, id=sid, app=app, latest_check_runs_count=0))[
            "latest_check_runs_count"
        ] += 1
        if wf:
            run = runs.setdefault(
                wf,
                dict(
                    done,
                    id=wf,
                    head_sha=HEAD,
                    workflow_id=wf,
                    run_attempt=1,
                    attempts=[{"id": wf, "run_attempt": 1, "head_sha": HEAD, "check_suite_id": sid, "jobs": []}],
                ),
            )
            run["attempts"][0]["jobs"].append(dict(check, run_id=wf, run_attempt=1, head_sha=HEAD))
        rollup.append(
            {
                "__typename": "CheckRun",
                "id": check["node_id"],
                "databaseId": key,
                "name": name,
                "status": "COMPLETED",
                "conclusion": "SUCCESS",
                "checkSuite": {"databaseId": sid, "app": {"databaseId": app}, "commit": {"oid": HEAD}},
            }
        )
    gate = m["profile"]["GATE"]
    status = {"id": 9, "node_id": "gate", "context": gate, "state": "pending", "creator": 41898282}
    rollup.append(
        {
            "__typename": "StatusContext",
            "id": "gate",
            "context": gate,
            "state": "PENDING",
            "creator": {"__typename": "Bot", "id": "bot", "databaseId": 41898282},
        }
    )
    pair = dict(offline["PAIR"], merge="c" * 40)
    return {
        "before": pair,
        "after": pair.copy(),
        "head": {
            "sha": HEAD,
            "runs": list(runs.values()),
            "checks": checks,
            "suites": list(suites.values()),
            "statuses": [status],
        },
        "merge": {"sha": pair["merge"], "runs": [], "suites": [], "checks": [], "statuses": []},
        "merge_rollup": None,
        "rollup": rollup,
        "review": {"threads": [], "reviews": []},
        "signal": {"has_any_findings": False},
    }
