"""Explicit, read-only observation of one documentation PR. Never a gate."""

import hashlib
import json
import os
import pwd
import re
import runpy
import subprocess
import sys
from contextlib import contextmanager
from datetime import datetime, timezone
from pathlib import Path
from threading import Timer
from urllib.parse import parse_qsl, urlencode, urlsplit

profile = runpy.run_path(str(Path(__file__).with_name("diagnose-codex-review.py")))
Diagnostic, require, reject, integer, text, sha, utc, decode, shape = (
    profile[k] for k in ("Diagnostic", "require", "reject", "integer", "text", "sha", "utc", "decode", "shape")
)
REPO = "iiiivaska/TraVerse"
RID = profile["REPO_ID"]
PR = 357
API = "https://api.github.com/repos/" + REPO
SIZE = 5
GH = "/opt/homebrew/bin/gh"
TEMPLATE_SHA = "364e8ee29f693fc662c682c26602b2311c204bafe037629051dc3d4fd242354c"
ACTOR = "{__typename ... on Bot{id databaseId} ... on User{id databaseId}}"
PAGE = "totalCount pageInfo{hasNextPage endCursor} nodes"
COMMENT = "id databaseId body createdAt lastEditedAt isMinimized author" + ACTOR + " editor" + ACTOR
FIELDS = {
    "comments": COMMENT,
    "reviews": "id state commit{oid}",
    "reviewThreads": "id isResolved isOutdated",
    "contexts": """__typename ... on CheckRun{id databaseId name status conclusion
        checkSuite{databaseId app{databaseId} commit{oid}}}
        ... on StatusContext{id context state creator"""
    + ACTOR
    + "}",
    "userContentEdits": "id editedAt deletedAt editor" + ACTOR,
}


def now():
    return datetime.now(timezone.utc).isoformat()  # noqa: UP017 - system Python 3.9


def gh_env():
    # Keep gh's normal credential store, without inheriting host, token, proxy or debug overrides.
    return {
        "HOME": pwd.getpwuid(os.getuid()).pw_dir,
        "PATH": "/usr/bin:/bin",
        "GH_PROMPT_DISABLED": "1",
        "GH_NO_UPDATE_NOTIFIER": "1",
        "GH_NO_EXTENSION_UPDATE_NOTIFIER": "1",
    }


def request(path, query=None, variables=None):
    args = [GH, "api", "--hostname", "github.com", "--include"]
    if query is None:
        require(
            path.startswith(("pulls/", "issues/", "commits/", "actions/runs", "git/commits/", "git/ref/"))
            or path == f"contents/.github/workflows/presentation-core-ci.yml?ref={MERGE}"
        )
        args.extend(["--method", "GET", "repos/" + REPO + "/" + path])
    else:
        require(path == "graphql" and query.startswith("query("))
        args.extend(["--method", "POST", "graphql", "-f", "query=" + query])
        for key, value in variables.items():
            args.extend(["-f", key + "=" + text(value)])
    raw = subprocess.run(
        args, cwd="/", env=gh_env(), stdin=subprocess.DEVNULL, capture_output=True, check=True, timeout=30
    ).stdout.decode("utf8")
    headers, sep, body = raw.replace("\r\n", "\n").partition("\n\n")
    require(sep and re.match(r"HTTP/[\d.]+ 200(?: |$)", headers.splitlines()[0]))
    values = re.findall(r"^link:\s*(.*)$", headers, re.IGNORECASE | re.MULTILINE)
    require(len(values) <= 1 and (not values or query is None))
    return decode(body), text(values[0]) if values else None


def links(header, path, params, page):
    if header is None:
        require(page == 1)
        return {}
    seen = {}
    for entry in header.split(","):
        match = re.fullmatch(r'<([^>]+)>; rel="(next|prev|first|last)"', entry.strip())
        require(match)
        url, rel = match.groups()
        parts = urlsplit(url)
        require(parts.scheme == "https" and parts.netloc == "api.github.com" and not parts.fragment)
        require(parts.path in (f"/repositories/{RID}/{path}", f"/repos/{REPO}/{path}"))
        values = parse_qsl(parts.query, keep_blank_values=True, strict_parsing=True)
        args = dict(values)
        require(len(values) == len(args) and rel not in seen)
        n = args.pop("page")
        require(n.isascii() and n.isdigit() and str(int(n)) == n and int(n) > 0)
        require(args == dict(params, per_page=str(SIZE)))
        seen[rel] = int(n)
    require(("prev" in seen) == (page > 1) and seen.get("prev", page - 1) == page - 1)
    require(seen.get("first", 1) == 1 and seen.get("next", page + 1) == page + 1)
    require("last" not in seen or ("next" in seen and seen["last"] >= seen["next"]))
    return seen


def index(rows, field="id"):
    result = {}
    for row in rows:
        key = integer(row[field]) if field == "id" else text(row[field])
        require(key not in result)
        result[key] = row
    return result


def pick(row, fields):
    return {k: row[k] for k in fields.split()}


EXPECTED = {
    "head": "59dda73e2660ce3b518ebccc90ddd28327639ad7",
    "base": "7df5d275a62469d56862b0aeb5885535ba5b7690",
}
HEAD_BRANCH = "test/codex-review-smoke"
TEST_BASE = "test/codex-review-base-357"
REF_QUERY = """query($owner:String!){repository(owner:$owner,name:"TraVerse"){databaseId
    pullRequest(number:357){id fullDatabaseId number state isDraft headRefName headRefOid baseRefName baseRefOid
    headRef{name repository{databaseId} target{oid}} baseRef{name repository{databaseId} target{oid}}
    potentialMergeCommit{oid parents(first:3){totalCount nodes{oid}}}}}}"""
READ_ERRORS = (
    ValueError,
    TypeError,
    KeyError,
    AttributeError,
    IndexError,
    RecursionError,
    OSError,
    subprocess.SubprocessError,
)


class Refusal(Diagnostic):
    def __init__(self, reasons):
        super().__init__(
            "BLOCKED"
            if {"HEAD_CHANGED", "BASE_CHANGED", "REF_CONFLICT", "MERGE_CONFLICT"} & set(reasons)
            else "UNVERIFIED"
        )
        self.reasons = reasons


def remote_refs(paths):
    # Avoid repository config, URL rewrites, helpers, prompts and ambient Git transport overrides.
    proc = subprocess.run(
        [
            "/usr/bin/git",
            "-c",
            "http.followRedirects=false",
            "-c",
            "credential.helper=",
            "ls-remote",
            "--refs",
            "https://github.com/iiiivaska/TraVerse.git",
            *paths,
        ],
        env={
            "PATH": "/usr/bin:/bin",
            "HOME": "/var/empty",
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_CONFIG_GLOBAL": "/dev/null",
            "GIT_ALLOW_PROTOCOL": "https",
            "GIT_TERMINAL_PROMPT": "0",
        },
        cwd="/",
        stdin=subprocess.DEVNULL,
        capture_output=True,
        timeout=30,
        check=True,
    )
    require(not proc.stderr)
    found = {}
    for line in proc.stdout.decode("ascii").splitlines():
        oid, ref = line.split("\t")
        require(ref in paths and ref not in found)
        found[ref] = sha(oid)
    return found


def single(path, *args):
    data, link = request(path, *args)
    require(link is None)
    return data


def rest_ref(ref):
    path = ref.removeprefix("refs/")
    row = single("git/ref/" + path)
    require(row["ref"] == ref and row["url"] == API + "/git/" + ref)
    obj = row["object"]
    oid = sha(obj["sha"])
    require(obj["type"] == "commit" and obj["url"] == API + "/git/commits/" + oid)
    return oid


def read_boundary(pair, evidence):
    name = pair["base_name"]
    require(name in ("main", TEST_BASE))
    paths = {
        "base": "refs/heads/" + name,
        "head": "refs/heads/" + HEAD_BRANCH,
        "pull": "refs/pull/357/head",
        "merge": "refs/pull/357/merge",
    }
    evidence.update(base_name=name, rest_pr=pick(pair, "head base merge"))
    missing = []

    def read(key, fn):
        try:
            evidence[key] = fn()
        except (Diagnostic, *READ_ERRORS):
            missing.append(key)

    def graphql():
        repo = single("graphql", REF_QUERY, {"owner": "iiiivaska"})["data"]["repository"]
        pr = repo["pullRequest"]
        require(integer(repo["databaseId"]) == RID and integer(pr["number"]) == PR)
        require(pr["id"] == pair["node"] and pr["fullDatabaseId"] == "6143952865")
        require(pr["state"] == "OPEN" and pr["isDraft"] is False)
        require(pr["headRefName"] == HEAD_BRANCH and pr["baseRefName"] in ("main", TEST_BASE))
        for side in ("base", "head"):
            ref = pr[side + "Ref"]
            require(ref["name"] == pr[side + "RefName"] and integer(ref["repository"]["databaseId"]) == RID)
        read("graphql_merge", lambda: gql_merge(pr["potentialMergeCommit"]))
        return {
            "base_name": pr["baseRefName"],
            "base": sha(pr["baseRefOid"]),
            "head": sha(pr["headRefOid"]),
            "base_target": sha(pr["baseRef"]["target"]["oid"]),
            "head_target": sha(pr["headRef"]["target"]["oid"]),
        }

    def parents():
        obj = single("git/commits/" + pair["merge"])
        evidence["commit"] = sha(obj["sha"])
        require(type(obj["parents"]) is list)
        return [sha(p["sha"]) for p in obj["parents"]]

    def gql_merge(merge):
        parents = merge["parents"]
        require(type(parents["nodes"]) is list and integer(parents["totalCount"]) == len(parents["nodes"]) == 2)
        return {"merge": sha(merge["oid"]), "parents": [sha(p["oid"]) for p in parents["nodes"]]}

    read("git", lambda: remote_refs(paths.values()))
    if "git" in evidence:
        missing.extend(path for path in paths.values() if path not in evidence["git"])
    for role, ref in paths.items():
        read("ref_" + role, lambda ref=ref: rest_ref(ref))
    read("graphql", graphql)
    if pair["merge"] is not None:
        read("parents", parents)
    else:
        missing.append("merge")
    if missing:
        evidence["unavailable"] = missing

    reasons = []
    git = evidence.get("git", {})
    gql = evidence.get("graphql", {})
    merge = evidence.get("graphql_merge", {})
    conflict = gql.get("base_name", name) != name
    for side in ("base", "head"):
        direct = git.get(paths[side])
        rest = evidence.get("ref_" + side)
        if direct and direct == rest and direct != EXPECTED[side]:
            reasons.append(side.upper() + "_CHANGED")
        values = {pair[side], direct, rest, gql.get(side), gql.get(side + "_target")}
        if side == "head":
            values.update((git.get(paths["pull"]), evidence.get("ref_pull")))
        conflict |= len(values - {None}) > 1
    merge_oids = {
        pair["merge"],
        git.get(paths["merge"]),
        evidence.get("ref_merge"),
        merge.get("merge"),
        evidence.get("commit"),
    }
    conflict |= len(merge_oids - {None}) > 1
    for seq in (evidence.get("parents"), merge.get("parents")):
        conflict |= seq is not None and seq != [pair["base"], pair["head"]]
    if conflict:
        reasons.append("REF_CONFLICT")
    if pair["mergeable"] is False:
        reasons.append("MERGE_CONFLICT")
    if missing or conflict or pair["mergeable"] is not True:
        reasons.append("PAIR_UNVERIFIED")
    if name != "main":
        reasons.append("BASE_NAME")
    if reasons:
        raise Refusal(reasons)


class Reader:
    def __init__(self, checks=None):
        self.checks = [] if checks is None else checks
        self.presentation = []
        self.trace = {}
        self.before = self.pair()

    def pair(self):
        pr, link = request("pulls/357")
        require(link is None and integer(pr["number"]) == PR and integer(pr["id"]) == 6143952865)
        reject(pr["state"] != "open" or pr["draft"] is not False)
        require(type(pr["mergeable"]) is bool or pr["mergeable"] is None)
        for side in ("head", "base"):
            repo = pr[side]["repo"]
            require(integer(repo["id"]) == RID and repo["full_name"] == REPO)
        require(pr["head"]["ref"] == HEAD_BRANCH and pr["base"]["ref"] in ("main", TEST_BASE))
        for key in ("comments", "review_comments"):
            require(type(pr[key]) is int and pr[key] >= 0)
        result = {
            "repo_id": RID,
            "pr": PR,
            "head": sha(pr["head"]["sha"]),
            "base": sha(pr["base"]["sha"]),
            "base_name": pr["base"]["ref"],
            "merge": sha(pr["merge_commit_sha"]) if pr["merge_commit_sha"] is not None else None,
            "mergeable": pr["mergeable"],
            "node": text(pr["node_id"]),
            "comments": pr["comments"],
            "inline": pr["review_comments"],
        }
        require(len({result[k] for k in ("head", "base", "merge")}) == 3)
        return result

    def rest(self, path, field=None, **params):
        rows, total, last = [], None, None
        trace = self.trace[path + "?" + urlencode(params)] = []
        for page in range(1, 201):
            obj, link = request(path + "?" + urlencode(dict(params, per_page=SIZE, page=page)))
            relations = links(link, path, params, page)
            more = "next" in relations
            if "last" in relations:
                require(last in (None, relations["last"]))
                last = relations["last"]
            require(last is None or (page <= last and more == (page < last)))
            if field:
                n = obj["total_count"]
                require(type(n) is int and n >= 0 and total in (None, n))
                total = n
                obj = obj[field]
            require(type(obj) is list and len(obj) <= SIZE and (obj or page == 1))
            require(not more or len(obj) == SIZE)
            trace.append({"page": page, "count": len(obj), "relations": relations, "total": total})
            rows.extend(obj)
            if not more:
                index(rows)
                require(total in (None, len(rows)))
                if total is None and len(obj) == SIZE:
                    empty, trailing = request(path + "?" + urlencode(dict(params, per_page=SIZE, page=page + 1)))
                    require(
                        empty == [] and (trailing is None or "next" not in links(trailing, path, params, page + 1))
                    )
                    trace.append({"page": page + 1, "count": 0, "probe": True})
                return rows
        raise Diagnostic()

    def graph(self, kind, parent=None, *, merge=False):
        target = self.before
        name = kind if parent is None else kind + "/" + parent["id"]
        trace = self.trace["merge/" + name if merge else name] = []
        conn = kind + "(first:5,after:$cursor){" + PAGE + "{" + FIELDS[kind] + "}}"
        variables = {}
        extra = by_oid = by_id = ""
        if merge:
            require(kind == "contexts" and parent is None)
            variables["merge"] = target["merge"]
            extra = ",$merge:GitObjectID!"
            by_oid = " object(oid:$merge){... on Commit{oid statusCheckRollup{" + conn + "}}}"
            conn = ""
        elif kind == "contexts":
            conn = "commits(last:1){nodes{commit{oid statusCheckRollup{" + conn + "}}}}"
        if parent is not None:
            require(kind == "userContentEdits")
            extra = ",$comment:ID!"
            variables["comment"] = parent["id"]
            by_id = " node(id:$comment){... on IssueComment{" + COMMENT + " " + conn + "}}"
            conn = ""
        query = (
            "query($cursor:String" + extra + '){repository(owner:"iiiivaska",name:"TraVerse"){databaseId '
            "pullRequest(number:357){id number headRefOid baseRefOid state isDraft "
            + conn
            + "}"
            + by_oid
            + "}"
            + by_id
            + "}"
        )
        rows, ids, cursors, total = [], set(), set(), None
        for _ in range(200):
            result, _link = request("graphql", query, variables)
            data = result["data"]
            repo = data["repository"]
            pr = repo["pullRequest"]
            require(
                integer(repo["databaseId"]) == RID and integer(pr["number"]) == PR and pr["id"] == target["node"]
            )
            require(pr["state"] == "OPEN" and pr["isDraft"] is False)
            if pr["headRefOid"] != target["head"] or pr["baseRefOid"] != target["base"]:
                self.checks.append(
                    {"stage": kind, "graphql": {"head": sha(pr["headRefOid"]), "base": sha(pr["baseRefOid"])}}
                )
                raise Refusal(["REF_CONFLICT", "PAIR_UNVERIFIED"])
            if parent is not None:
                node = data["node"]
                require(digest({k: node[k] for k in parent}) == digest(parent))
                collection = node[kind]
            elif merge:
                obj = repo["object"]
                require(obj["oid"] == target["merge"])
                if obj["statusCheckRollup"] is None:
                    require(not trace)
                    trace.append({"rollup": None})
                    return None
                collection = obj["statusCheckRollup"][kind]
            elif kind == "contexts":
                (only,) = pr["commits"]["nodes"]
                require(only["commit"]["oid"] == target["head"])
                collection = only["commit"]["statusCheckRollup"][kind]
            else:
                collection = pr[kind]
            n, batch, info = collection["totalCount"], collection["nodes"], collection["pageInfo"]
            require(type(n) is int and n >= 0 and total in (None, n))
            total = n
            require(type(batch) is list and len(batch) <= SIZE and (batch or n == 0 and not rows))
            more, cursor = info["hasNextPage"], info["endCursor"]
            require(type(more) is bool and more == (len(rows) + len(batch) < n))
            require((text(cursor) not in cursors) if batch else cursor is None)
            trace.append(
                {"after": variables.get("cursor"), "end": cursor, "count": len(batch), "next": more, "total": n}
            )
            for item in batch:
                require(text(item["id"]) not in ids)
                ids.add(item["id"])
                rows.append(item)
            if not more:
                require(len(rows) == total)
                return rows
            cursors.add(cursor)
            variables["cursor"] = cursor
        raise Diagnostic()

    def comments(self):
        target = self.before
        rest = index(self.rest("issues/357/comments"), "node_id")
        nodes = self.graph("comments")
        require(len(rest) == len(nodes) == target["comments"])
        checked, edits_seen, fingerprints = {}, [], {}
        for node in nodes:
            key = node["id"]
            original = rest[key]
            require(original["issue_url"] == API + "/issues/357")
            app = original["performed_via_github_app"]
            fields = pick(original, "id node_id html_url body created_at updated_at")
            fields.update(
                user=pick(original["user"], "id node_id type"),
                performed_via_github_app=None if app is None else pick(app, "id"),
            )
            edits = self.graph("userContentEdits", node)
            for edit in edits:
                shape(edit, "id", "editedAt", "deletedAt", "editor")
                edit["comment_id"] = key
            graph = dict(node, userContentEdits=project(edits, target))
            record = {"id": key, "rest": fields, "graphql": graph}
            identity, editors = profile["validate_comment"](record, target, edits_seen)
            checked[fields["id"]] = record, identity, editors, edits
            fingerprints[key] = digest(record)
        require(8223465531 in checked and len(set(edits_seen)) == len(edits_seen))
        candidates = [item for item in checked.values() if profile["mentions_summary"](item[0])]
        require(len(candidates) == 1)
        record, identity, editors, edits = candidates[0]
        require(record["rest"]["id"] == 8223465531)
        body = record["rest"]["body"]
        normalized = wire(body, target["head"], record["rest"], edit_count=len(editors))
        record["rest"]["body"] = record["graphql"]["body"] = normalized
        findings = profile["summary"](target, record, identity, editors)
        return {
            "comment": record["rest"]["id"],
            "node": record["id"],
            "app": profile["APP_ID"],
            "bot": identity[2],
            "author_node": identity[1],
            "editor": record["graphql"]["editor"],
            "edits": edits,
            "created": record["rest"]["created_at"],
            "edited": record["graphql"]["lastEditedAt"],
            "body_sha256": hashlib.sha256(body.encode()).hexdigest(),
            "comments_digest": digest(fingerprints),
            "version": 1,
            "commit": target["head"],
            "status": "completed",
            "has_any_findings": findings,
            "has_unresolved_findings": False,
            "security_review": "inactive",
        }

    def reviews(self):
        rest = index(self.rest("pulls/357/reviews"), "node_id")
        nodes = self.graph("reviews")
        require(len(rest) == len(nodes))
        output = []
        for node in nodes:
            item = rest[node["id"]]
            require(item["pull_request_url"] == API + "/pulls/357")
            require(
                node["state"]
                == item["state"]
                in ("APPROVED", "COMMENTED", "PENDING", "CHANGES_REQUESTED", "DISMISSED")
            )
            require(sha(node["commit"]["oid"]) == item["commit_id"])
            output.append(pick(item, "id node_id state commit_id"))
        threads = self.graph("reviewThreads")
        for thread in threads:
            require(type(thread["isResolved"]) is bool and type(thread["isOutdated"]) is bool)
        inline = self.rest("pulls/357/comments")
        require(len(inline) == self.before["inline"])
        for row in inline:
            require(row["pull_request_url"] == API + "/pulls/357")
            sha(row["commit_id"])
        require(bool(threads) == bool(inline))
        return {"reviews": output, "threads": threads, "inline": [pick(i, "id commit_id") for i in inline]}

    def actions(self, revision, checks):
        runs = self.rest("actions/runs", "workflow_runs", head_sha=revision)
        result = []
        for run in runs:
            current = run_identity(run, revision, self.before)
            attempts = []
            require(current["run_attempt"] <= 100)
            for number in range(1, current["run_attempt"] + 1):
                route = f"actions/runs/{current['id']}/attempts/{number}"
                data = single(route)
                attempt = run_identity(data, revision, self.before, parent=current)
                require(attempt["run_attempt"] == number)
                if attempts:
                    require(utc(attempts[-1]["updated_at"]) <= utc(attempt["run_started_at"]))
                if number == current["run_attempt"]:
                    require(all(attempt[k] == current[k] for k in current if k != "created_at"))
                rows = self.rest(route + "/jobs", "jobs")
                jobs = []
                for row in rows:
                    require(integer(row["run_id"]) == current["id"] and integer(row["run_attempt"]) == number)
                    require(
                        row["head_sha"] == revision
                        and row["check_run_url"] == API + "/check-runs/" + str(row["id"])
                    )
                    require(row["name"] in profile["CHECKS"])
                    jobs.append(dict(pick(row, "id run_id run_attempt head_sha name"), **timing(row)))
                require(jobs)
                attempts.append(dict(attempt, jobs=jobs))
                if current["workflow_id"] == PRESENTATION:
                    for job, row in zip(jobs, rows):
                        job.update(pick(row, "steps created_at runner_id labels"))
            result.append(dict(current, attempts=attempts))
        if revision == EXPECTED["head"]:
            selected = [run for run in result if run["workflow_id"] == PRESENTATION]
            require(len(selected) == 1)
            verify_presentation(self, selected[0], checks)
            require(all(r["run_attempt"] == 1 for r in result if r["workflow_id"] != PRESENTATION))
        return result

    def ci(self, revision):
        base = "commits/" + revision
        suites = self.rest(base + "/check-suites", "check_suites")
        checks = self.rest(base + "/check-runs", "check_runs", filter="all")
        statuses = self.rest(base + "/statuses")
        for row in suites + checks:
            require(row["head_sha"] == revision)
            integer(row["app"]["id"])
            outcome(row)
        for row in suites:
            require(integer(row["repository"]["id"]) == RID)
            require(type(row["latest_check_runs_count"]) is int and row["latest_check_runs_count"] >= 0)
        for row in checks:
            require(row["name"] in profile["CHECKS"])
            text(row["node_id"])
        for row in statuses:
            require(row["url"] == API + "/statuses/" + revision and row["context"] == profile["GATE"])
            require(row["state"] in ("pending", "success", "error", "failure"))
            text(row["node_id"])
            utc(row["created_at"])
        return {
            "sha": revision,
            "suites": [
                dict(pick(x, "id status conclusion latest_check_runs_count"), app=x["app"]["id"]) for x in suites
            ],
            "checks": [
                dict(
                    pick(x, "id node_id name"),
                    app=x["app"]["id"],
                    suite=integer(x["check_suite"]["id"]),
                    **timing(x),
                )
                for x in checks
            ],
            "statuses": [
                dict(pick(x, "id node_id context state created_at"), creator=integer(x["creator"]["id"]))
                for x in statuses
            ],
            "runs": self.actions(revision, checks),
        }

    def boundary(self, stage):
        check = {"stage": stage}
        self.checks.append(check)
        try:
            pair = self.before if stage == "start" else self.pair()
        except (Diagnostic, *READ_ERRORS) as exc:
            check["unavailable"] = ["rest_pr"]
            raise Refusal(["PAIR_UNVERIFIED"]) from exc
        read_boundary(pair, check)
        if pair != self.before or check["rest_pr"] != self.checks[0]["rest_pr"]:
            raise Refusal(["SNAPSHOT_CHANGED", "PAIR_UNVERIFIED"])
        return pair

    def sweep(self):
        before = self.before
        self.boundary("start")
        try:
            signal = self.comments()
            reviews = self.reviews()
        finally:
            self.boundary("before_ci")
        try:
            head = self.ci(before["head"])
            merge_ci = self.ci(before["merge"])
            rollup = self.graph("contexts")
            merge_rollup = self.graph("contexts", merge=True)
        finally:
            after = self.boundary("after_ci")
        return {
            "before": before,
            "after": after,
            "signal": signal,
            "review": reviews,
            "head": head,
            "merge": merge_ci,
            "rollup": rollup,
            "merge_rollup": merge_rollup,
            "pages": self.trace,
        }


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def project(rows, target):
    # The original GraphQL page chain is checked separately and retained in the trace.
    scope = pick(target, "repo_id pr head base")
    return [
        {
            "scope": scope,
            "nodes": rows[i : i + 100],
            "totalCount": len(rows),
            "after": str(i) if i else None,
            "endCursor": str(i + 100) if rows else None,
            "hasNextPage": i + 100 < len(rows),
        }
        for i in range(0, max(len(rows), 1), 100)
    ]


def wire(body, head, comment, *, edit_count=0):
    header, state, tail = body.split("\n", 2)
    require(header == profile["SUMMARY"] and state.startswith(profile["STATE"]) and state.endswith(" -->"))
    raw = state[len(profile["STATE"]) : -4]
    require(re.fullmatch(r"\{[^<>\r\n]*\}", raw))
    parsed = decode(raw)
    shape(parsed, "code_review", "security_review")
    security = parsed["security_review"]
    shape(security, "commit_sha", "status", "has_any_findings", "has_unresolved_findings")
    require(all(v is None for v in security.values()))
    lines = tail.split("\n")
    row = lines[8]
    match = re.fullmatch(
        r'\| 📝 \*\*Code Review\*\* \| ✅ \*\*Completed\*\* <relative-time datetime="([^"]+)">\1</relative-time> \| `([a-f0-9]{7})` \| (PR opened|New commits) \|',
        row,
    )
    require(match and match[2] == head[:7])
    # The second completed cycle on this comment already had four distinct edits.
    require(match[3] != "New commits" or edit_count >= 4)
    require(utc(comment["created_at"]) <= utc(match[1]) <= utc(comment["updated_at"]))
    lines[8] = "{row}"
    # Pin the static presentation surrounding the single varying result row.
    require(hashlib.sha256("\n".join(lines).encode()).hexdigest() == TEMPLATE_SHA)
    return header + "\n" + profile["STATE"] + json.dumps({"code_review": parsed["code_review"]}) + " -->"


def outcome(row):
    state = row["status"]
    require(state in ("queued", "pending", "waiting", "requested", "in_progress", "completed"))
    if state == "completed":
        require(
            row["conclusion"]
            in (
                "success",
                "failure",
                "neutral",
                "cancelled",
                "skipped",
                "timed_out",
                "action_required",
                "stale",
                "startup_failure",
            )
        )
    else:
        require(row["conclusion"] is None)
    return pick(row, "status conclusion")


def timing(row):
    info = outcome(row)
    start, end = row["started_at"], row["completed_at"]
    require((end is not None) == (info["status"] == "completed"))
    if end is not None:
        require(utc(start) <= utc(end))
    elif start is not None:
        utc(start)
    return dict(info, started_at=start, completed_at=end)


WORKFLOWS = {
    445898870: "ai-review-gate",
    443175097: "security",
    443175095: "pr-checks",
    443785139: "presentation-core-ci",
}


PRESENTATION = 443785139
PRESENTATION_RUN = 52794221021
MERGE = "d41a225a4c6709398e1cd1cf0a8ff96930c39c7f"
WORKFLOW_BLOB = "8ce1caf8e36afd99842b8caf85e82afdd0ef94dc"
CHECKOUT_ACTION = "3d3c42e5aac5ba805825da76410c181273ba90b1"
STEP_QUERY = """query($id:ID!,$cursor:String){
 node(id:$id){... on CheckRun{id databaseId name status conclusion
 checkSuite{databaseId app{databaseId} commit{oid} workflowRun{databaseId runAttempt workflow{databaseId} file{path}}}
 steps(first:5,after:$cursor){totalCount pageInfo{hasNextPage endCursor}
 nodes{externalId number name status conclusion startedAt completedAt}}}}}"""


def run_identity(row, revision, target, *, parent=None):
    for k in ("id", "workflow_id", "check_suite_id", "run_attempt"):
        integer(row[k])
    require(row["head_sha"] == revision and row["event"] == "pull_request")
    require(row["path"] == ".github/workflows/" + WORKFLOWS[row["workflow_id"]] + ".yml")
    (pr,) = row["pull_requests"]
    require(integer(pr["number"]) == PR)
    for side in ("base", "head"):
        require(pr[side]["sha"] == target[side] and integer(pr[side]["repo"]["id"]) == RID)
    for k in ("repository", "head_repository"):
        require(integer(row[k]["id"]) == RID)
    created, started = utc(row["created_at"]), utc(row["run_started_at"])
    if parent is None and created > started:
        raise Refusal(["ACTIONS_CHRONOLOGY"])
    require(pr["head"]["ref"] == HEAD_BRANCH and pr["base"]["ref"] == "main")
    integer(row["run_number"])
    number = row["run_attempt"]
    previous = f"{API}/actions/runs/{row['id']}/attempts/{number - 1}" if number > 1 else None
    require(row["previous_attempt_url"] == previous)
    end = utc(row["updated_at"])
    require(created <= end and started <= end)
    if parent is not None:
        require(
            all(
                parent[k] == row[k]
                for k in ("id", "workflow_id", "check_suite_id", "path", "event", "head_sha", "run_number")
            )
        )
        require(utc(parent["created_at"]) <= min(created, started) and end <= utc(parent["updated_at"]))
    return dict(
        pick(
            row,
            "id workflow_id path check_suite_id event run_number run_attempt created_at run_started_at updated_at head_sha previous_attempt_url",
        ),
        **outcome(row),
    )


def step_ids(job, check, run):
    require(check["head_sha"] == job["head_sha"] == EXPECTED["head"])
    require(integer(check["app"]["id"]) == 15368 and integer(check["check_suite"]["id"]) == run["check_suite_id"])
    require(all(check[k] == job[k] for k in ("name", "started_at", "completed_at", "status", "conclusion")))
    params = {"id": text(check["node_id"])}
    steps = job["steps"]
    require(type(steps) is list and len(steps) <= len(STEP_PROFILE[job["name"]][1]))
    ids = []
    seen = set()
    while True:
        node = single("graphql", STEP_QUERY, params)["data"]["node"]
        require(
            node["id"] == params["id"] and integer(node["databaseId"]) == job["id"] and node["name"] == job["name"]
        )
        require(node["status"] == job["status"].upper() and node["conclusion"] == job["conclusion"].upper())
        suite = node["checkSuite"]
        source = suite["workflowRun"]
        require(
            integer(suite["databaseId"]) == run["check_suite_id"] and integer(suite["app"]["databaseId"]) == 15368
        )
        require(suite["commit"]["oid"] == job["head_sha"] and integer(source["databaseId"]) == run["id"])
        require(integer(source["runAttempt"]) == run["run_attempt"])
        require(
            integer(source["workflow"]["databaseId"]) == PRESENTATION and source["file"]["path"] == run["path"]
        )
        page = node["steps"]
        batch = page["nodes"]
        n = page["totalCount"]
        require(
            type(n) is int and n == len(steps) and type(batch) is list and len(batch) <= SIZE and (batch or n == 0)
        )
        for item in batch:
            require(len(ids) < n)
            step = steps[len(ids)]
            require(integer(item["number"]) == integer(step["number"]) and item["name"] == step["name"])
            require(item["startedAt"] == step["started_at"] and item["completedAt"] == step["completed_at"])
            require(item["status"] == step["status"].upper() and item["conclusion"] == step["conclusion"].upper())
            eid = text(item["externalId"])
            require(re.fullmatch("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}", eid) and eid not in ids)
            ids.append(eid)
        info = page["pageInfo"]
        cur = info["endCursor"]
        require(info["hasNextPage"] is (len(ids) < n) and (text(cur) not in seen if batch else cur is None))
        if len(ids) == n:
            return ids
        seen.add(cur)
        params["cursor"] = cur


def validate_execution(job, attempt, previous, identifiers):
    begin, end = utc(attempt["run_started_at"]), utc(attempt["updated_at"])
    require(begin <= utc(job["created_at"]) <= end)
    require(job["status"] == "completed" and type(job["runner_id"]) is int)
    start, finish = utc(job["started_at"]), utc(job["completed_at"])
    require(start <= finish <= end)
    name = job["name"]
    steps = job["steps"]
    spec = STEP_PROFILE[name]
    require(job["labels"] == [spec[0]])
    if not steps:
        require(job["conclusion"] == "cancelled" and job["runner_id"] == 0 and start >= begin)
        return None
    integer(job["runner_id"])
    require(job["conclusion"] == "success")
    require([(s["number"], s["name"]) for s in steps] == spec[1])
    last = start
    for step in steps:
        require(step["status"] == "completed" and step["conclusion"] == "success")
        require(last <= utc(step["started_at"]) <= utc(step["completed_at"]) <= finish)
        last = utc(step["completed_at"])
    fingerprint = digest(
        pick(job, "name runner_id head_sha started_at completed_at status conclusion steps external_ids")
    )
    if start < begin:
        require(finish <= begin and fingerprint in previous)
        job["carried_from"] = previous[fingerprint]
        return job["carried_from"]
    require(utc(job["created_at"]) <= start and not identifiers.intersection(job["external_ids"]))
    identifiers.update(job["external_ids"])
    previous[fingerprint] = job["id"]
    return None


def verify_presentation(reader, run, checks):
    require(run["id"] == PRESENTATION_RUN and run["run_attempt"] >= 2 and reader.before["merge"] == MERGE)
    require(all(reader.before[k] == v for k, v in EXPECTED.items()) and run["head_sha"] == EXPECTED["head"])
    source = single(f"contents/{run['path']}?ref={MERGE}")
    require(source["type"] == "file" and source["path"] == run["path"] and source["sha"] == WORKFLOW_BLOB)
    expected = {name for name, (_, wf) in profile["CHECKS"].items() if wf == PRESENTATION}
    by_id = index(checks)
    previous = {}
    identifiers = set()
    job_ids = set()
    for attempt in run["attempts"]:
        jobs = attempt["jobs"]
        require(len(jobs) == len(expected) and {j["name"] for j in jobs} == expected)
        require(attempt["status"] == "completed")
        require((attempt["conclusion"] == "success") == all(j["conclusion"] == "success" for j in jobs))
        summary = dict(
            pick(attempt, "run_attempt created_at run_started_at updated_at conclusion"),
            jobs=[],
            run_created_at=run["created_at"],
        )
        summary["registration_after_start"] = utc(attempt["created_at"]) > utc(attempt["run_started_at"])
        reader.presentation.append(summary)
        for job in jobs:
            key = integer(job["id"])
            require(key not in job_ids)
            job_ids.add(key)
            job["external_ids"] = step_ids(job, by_id[key], run)
            origin = validate_execution(job, attempt, previous, identifiers)
            summary["jobs"].append(
                dict(
                    pick(job, "id name started_at completed_at conclusion"),
                    carried_from=origin,
                    step_count=len(job["steps"]),
                )
            )
    require(job_ids == {c["id"] for c in checks if c["check_suite"]["id"] == run["check_suite_id"]})
    jobs = run["attempts"][-1]["jobs"]
    for mode, subset in (("all", job_ids), ("latest", {j["id"] for j in jobs})):
        rows = reader.rest(f"actions/runs/{run['id']}/jobs", "jobs", filter=mode)
        linked = index(rows)
        require(set(linked) == subset)
        for a in run["attempts"]:
            for job in a["jobs"]:
                if job["id"] in subset:
                    other = linked[job["id"]]
                    require(digest(pick(other, JOB_FIELDS)) == digest(pick(job, JOB_FIELDS)))
    if any("carried_from" in job for job in jobs):
        raise Refusal(["CARRIED_JOB"])
    require(run["conclusion"] == "success" and all(j["conclusion"] == "success" for j in jobs))
    for job in jobs:
        try:
            with checkout_stream(job["id"]) as lines:
                job["checkout"] = checkout_proof(lines, job)
        except (Diagnostic, *READ_ERRORS) as exc:
            raise Refusal(["CHECKOUT_UNVERIFIED"]) from exc


JOB_FIELDS = "id name head_sha run_id run_attempt runner_id labels status conclusion created_at started_at completed_at steps"

SETUP = [(1, "Set up job"), (2, "Checkout repository")]
JAVA = "Set up JDK 21 (Temurin)"
GRADLE = "Set up Gradle 8.13"
POST = ["Post " + GRADLE, "Post " + JAVA, "Post Checkout repository", "Complete job"]
STEP_PROFILE = {
    "L3 — DAG Gate & KMP JVM Tests (without --configure-on-demand)": (
        "ubuntu-latest",
        SETUP
        + [
            (3, "Gate 1 — Static DAG & L3 -> L1 boundary check"),
            (4, JAVA),
            (5, GRADLE),
            (6, "Run L3 presentation-core + L1 domain-core + L2 storage JVM tests"),
        ]
        + list(enumerate(POST, 10)),
    ),
    "L3 — macOS iOS Simulator Arm64 & SKIE Compile Check": (
        "macos-15",
        SETUP
        + [(3, JAVA), (4, GRADLE), (5, "Compile presentation-core for iosSimulatorArm64 with SKIE")]
        + list(enumerate(POST, 8)),
    ),
}


@contextmanager
def checkout_stream(job_id):
    # Only the trusted checkout prefix reaches the parser. Never emit or persist job output.
    args = [
        GH,
        "api",
        "--hostname",
        "github.com",
        "--method",
        "GET",
        "--include",
        "--allow-escape-sequences",
        f"repos/{REPO}/actions/jobs/{integer(job_id)}/logs",
    ]
    with subprocess.Popen(
        args, cwd="/", env=gh_env(), stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL
    ) as proc:
        timer = Timer(30, proc.kill)
        timer.start()
        try:
            require(re.fullmatch(rb"HTTP/[0-9.]+ 200(?: OK)?\r?\n", proc.stdout.readline(128)))
            plain = False
            for _ in range(100):
                header = proc.stdout.readline(16384)
                require(header.endswith(b"\n"))
                if header in (b"\r\n", b"\n"):
                    break
                if header.lower().startswith(b"content-type:"):
                    require(not plain and header.lower().split(b";")[0].strip() == b"content-type: text/plain")
                    plain = True
            else:
                raise Diagnostic()
            require(plain)
            yield proc.stdout
            require(timer.is_alive() and proc.poll() in (None, 0))
        finally:
            timer.cancel()
            timer.join()
            if proc.poll() is None:
                proc.kill()


def precise_time(value):
    # Runner timestamps can have seven fractional digits. Compare without rounding.
    match = re.fullmatch(r"(.{19})(?:\.(\d{1,7}))?Z", value)
    require(match)
    return utc(match[1] + "Z"), int((match[2] or "").ljust(7, "0"))


def checkout_proof(stream, job):
    step = job["steps"][1]
    require(step["number"] == 2 and step["name"] == "Checkout repository")
    start, end = precise_time(step["started_at"]), precise_time(step["completed_at"])
    last = precise_time(job["started_at"])
    action = f"Download action repository 'actions/checkout@v7' (SHA:{CHECKOUT_ACTION})"
    name = "Complete job name: " + job["name"]
    stage = 0
    git = r"\[command\](?:/[a-zA-Z0-9._-]+)+/git "
    for _ in range(512):
        line = stream.readline(16384)
        require(line.endswith(b"\n"))
        stamp, sep, raw = line.removeprefix(b"\xef\xbb\xbf").rstrip(b"\r\n").partition(b" ")
        require(sep)
        timestamp = stamp.decode("ascii")
        tick = precise_time(timestamp)
        require(last <= tick <= end)
        last = tick
        if stage == 5:
            require(raw == MERGE.encode())
            return dict(
                pick(job, "id run_id run_attempt"), merge=MERGE, time=timestamp, step=job["external_ids"][1]
            )
        if raw.startswith(b"##[group]Run "):
            require(stage == 2 and tick >= start and raw == b"##[group]Run actions/checkout@v7")
            stage = 3
        elif raw.startswith(b"Download action repository 'actions/checkout"):
            require(stage == 0 and raw == action.encode())
            stage = 1
        elif raw.startswith(b"Complete job name:"):
            require(stage == 1 and raw == name.encode())
            stage = 2
        elif re.fullmatch(git.encode() + rb"checkout --progress --force refs/remotes/pull/357/merge", raw):
            require(stage == 3)
            stage = 4
        elif re.fullmatch(git.encode() + rb"log -1 --format=%H", raw):
            require(stage == 4)
            stage = 5
    raise Diagnostic()


def verify_ci(snapshot):
    head = snapshot["head"]
    require(head["sha"] == snapshot["before"]["head"])
    merge = snapshot["merge"]
    require(not snapshot["merge_rollup"])
    require(
        merge["sha"] == snapshot["before"]["merge"]
        and not any(merge[k] for k in ("runs", "suites", "checks", "statuses"))
    )
    suites = index(head["suites"])
    checks = index(head["checks"])
    runs = head["runs"]
    require(len(index(runs)) == len(WORKFLOWS) and {r["workflow_id"] for r in runs} == set(WORKFLOWS))
    active = {}
    jobs = set()
    for run in runs:
        require(run["head_sha"] == head["sha"])
        require([a["run_attempt"] for a in run["attempts"]] == list(range(1, run["run_attempt"] + 1)))
        for attempt in run["attempts"]:
            require(attempt["id"] == run["id"] and attempt["head_sha"] == head["sha"])
            for job in attempt["jobs"]:
                require(job["head_sha"] == head["sha"])
                key = job["id"]
                require(
                    key not in jobs and job["run_attempt"] == attempt["run_attempt"] and job["run_id"] == run["id"]
                )
                jobs.add(key)
                check = checks[key]
                require(check["suite"] == attempt["check_suite_id"] and check["app"] == 15368)
                require(profile["CHECKS"][job["name"]][1] == run["workflow_id"])
                require(
                    all(job[k] == check[k] for k in ("name", "status", "conclusion", "started_at", "completed_at"))
                )
                if attempt["run_attempt"] == run["run_attempt"]:
                    active[key] = check
    for key, check in checks.items():
        require(suites[check["suite"]]["app"] == check["app"] == profile["CHECKS"][check["name"]][0])
        if check["app"] != 15368:
            active[key] = check
        else:
            require(key in jobs)
    require(
        len(active) == len(profile["CHECKS"]) and {c["name"] for c in active.values()} == set(profile["CHECKS"])
    )
    for suite in suites.values():
        members = [c for c in active.values() if c["suite"] == suite["id"]]
        require(suite["latest_check_runs_count"] == len(members))
    statuses = head["statuses"]
    require(len(statuses) == 1 and statuses[0]["creator"] == 41898282)
    status = statuses[0]
    expected = index([*active.values(), status], "node_id")
    for item in snapshot["rollup"]:
        current = expected.pop(item["id"])
        if item["__typename"] == "StatusContext":
            require(
                current is status
                and item["context"] == status["context"]
                and item["state"] == status["state"].upper()
            )
            actor = profile["actor_identity"](item["creator"])
            require(actor[0] == "Bot" and actor[2] == status["creator"])
        else:
            require(item["__typename"] == "CheckRun" and integer(item["databaseId"]) == current["id"])
            suite = item["checkSuite"]
            require(suite["commit"]["oid"] == head["sha"] and integer(suite["databaseId"]) == current["suite"])
            require(integer(suite["app"]["databaseId"]) == current["app"] and item["name"] == current["name"])
            require(item["status"] == current["status"].upper())
            conclusion = current["conclusion"]
            require(item["conclusion"] == (conclusion.upper() if conclusion else None))
    require(not expected)
    return status["state"]


def observe(args):
    result = {"origin": "UNVERIFIED", "result": "UNVERIFIED"}
    if args != ["read", "357"] or not (sys.flags.isolated and sys.flags.no_site):
        return result
    result.update(started=now(), stage="read", qa="UNVERIFIED", ci="UNVERIFIED")
    result.update(ref_checks=[], expected=EXPECTED, qa_refresh_required=True)
    try:
        reader = Reader(result["ref_checks"])
        result["presentation"] = reader.presentation
        first = reader.sweep()
        second = Reader(result["ref_checks"]).sweep()
        result["stage"] = "stability"
        require(digest(first) == digest(second))
        result["stage"] = "coverage"
        gate = verify_ci(first)
        result.update(observation=first, stage="observed", gate=gate, matching_reads=2)
        review = first["review"]
        reject(any(t["isResolved"] is False for t in review["threads"]))
        reject(any(r["state"] in ("CHANGES_REQUESTED", "PENDING") for r in review["reviews"]))
        require(not first["signal"]["has_any_findings"] or review["threads"])
        reject(gate != "success")
        # History remains visible, but only the proven current Presentation execution contributes.
        historical = {
            job["id"]
            for run in first["head"]["runs"]
            if run["workflow_id"] == PRESENTATION
            for attempt in run["attempts"][:-1]
            for job in attempt["jobs"]
        }
        reject(
            any(
                x["conclusion"] != "success"
                for section in ("runs", "checks", "suites")
                for x in first["head"][section]
                if section != "checks" or x["id"] not in historical
            )
        )
    except Refusal as exc:
        result["result"] = exc.state
        result["reasons"] = exc.reasons
    except Diagnostic as exc:
        result["result"] = exc.state
    except READ_ERRORS:
        pass
    if not result["ref_checks"]:
        result["reasons"] = ["PAIR_UNVERIFIED"]
    result["finished"] = now()
    return result


if __name__ == "__main__":
    print(json.dumps(observe(sys.argv[1:]), sort_keys=True, ensure_ascii=True, indent=2))
    raise SystemExit(2)
