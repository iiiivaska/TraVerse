"""Local-only fixtures. No transport is needed to exercise either reader."""

import hashlib
import json
import runpy
import unittest
from copy import deepcopy
from pathlib import Path
from unittest.mock import Mock, patch

SCRIPT = Path(__file__).resolve().parents[1] / "observe-pr357.py"
m = runpy.run_path(str(SCRIPT))
D = m["Diagnostic"]
G = m["observe"].__globals__
offline = runpy.run_path(str(Path(__file__).with_name("test_codex_review_diagnostic.py")))
HEAD, BASE = offline["HEAD"], offline["BASE"]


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
