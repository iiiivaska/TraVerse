"""Explicit offline inspection only. No transport and no positive CLI result."""

from __future__ import annotations

import json
import re
import sys
from datetime import datetime
from pathlib import Path

REPO_ID = 1485894347
BOT_ID = 199175422
APP_ID = 1144995
SUMMARY = "<!-- codex-pull-request-review-summary -->"
STATE = "<!-- codex-review-state:v1 "
LIMIT = 4 * 1024 * 1024

# Archived PR 357 profile. No policy is accepted from a file or the environment.
CHECKS = {
    "PR Title, Body & Repo Hygiene": (15368, 443175095),
    "Secret & Forbidden File Scan": (15368, 443175097),
    "Update AI Code Review Gate Status": (15368, 445898870),
    "L3 — DAG Gate & KMP JVM Tests (without --configure-on-demand)": (15368, 443785139),
    "L3 — macOS iOS Simulator Arm64 & SKIE Compile Check": (15368, 443785139),
    "GitGuardian Security Checks": (46505, None),
}
GATE = "AI Code Review Gate"


class Diagnostic(Exception):
    def __init__(self, state="UNVERIFIED"):
        self.state = state
        super().__init__(state)


def require(valid):
    if not valid:
        raise Diagnostic()


def reject(conflict):
    if conflict:
        raise Diagnostic("BLOCKED")


def integer(value):
    require(type(value) is int and value > 0)
    return value


def text(value):
    require(type(value) is str and value.strip())
    return value


def sha(value):
    require(re.fullmatch("[0-9a-f]{40}", text(value)) and int(value, 16))
    return value


def utc(value):
    require(
        re.fullmatch(
            r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:[.][0-9]{1,6})?(?:Z|[+]00:00)", text(value)
        )
    )
    value = value.removesuffix("Z").removesuffix("+00:00")
    return datetime.fromisoformat(re.sub(r"[.]([0-9]+)", lambda m: "." + m[1].ljust(6, "0"), value) + "+00:00")


def decode(raw):
    def unique(pairs):
        require(len(dict(pairs)) == len(pairs) and not any(k in ("error", "errors") for k, _ in pairs))
        return dict(pairs)

    def unsupported(_):
        raise Diagnostic()

    return json.loads(raw, object_pairs_hook=unique, parse_float=unsupported, parse_constant=unsupported)


def shape(obj, *keys):
    require(type(obj) is dict and set(obj) == set(keys))


def scope(observed, target):
    shape(observed, "repo_id", "pr", "head", "base")
    reject(integer(observed["repo_id"]) != REPO_ID or integer(observed["pr"]) != target["pr"])
    reject(sha(observed["head"]) != target["head"] or sha(observed["base"]) != target["base"])


def collect(pages, target):
    require(type(pages) is list and pages)
    ids, cursors, rows = set(), set(), []
    after = total = None
    for i, page in enumerate(pages):
        shape(page, "scope", "nodes", "totalCount", "after", "endCursor", "hasNextPage")
        scope(page["scope"], target)
        n = page["totalCount"]
        require(type(n) is int and n >= 0 and (total is None or n == total))
        total = n
        nodes = page["nodes"]
        require(type(nodes) is list and len(nodes) <= 100 and (nodes or (n == 0 and len(pages) == 1)))
        require(page["after"] == after and page["hasNextPage"] is (i + 1 < len(pages)))
        after = page["endCursor"]
        if nodes:
            require(text(after) not in cursors)
            cursors.add(after)
        else:
            require(after is None)
        for node in nodes:
            require(type(node) is dict and "errors" not in node and "error" not in node)
            require(text(node["id"]) not in ids)
            ids.add(node["id"])
            rows.append(node)
    require(len(rows) == total)
    return rows


def actor_identity(actor):
    shape(actor, "__typename", "id", "databaseId")
    require(actor["__typename"] in ("User", "Bot"))
    return actor["__typename"], text(actor["id"]), integer(actor["databaseId"])


def validate_comment(record, target, edit_ids):
    shape(record, "id", "rest", "graphql")
    rest, gql = record["rest"], record["graphql"]
    shape(
        rest, "id", "node_id", "html_url", "user", "performed_via_github_app", "body", "created_at", "updated_at"
    )
    shape(
        gql,
        "id",
        "databaseId",
        "body",
        "author",
        "editor",
        "createdAt",
        "lastEditedAt",
        "isMinimized",
        "userContentEdits",
    )
    database_id = integer(rest["id"])
    url = f"https://github.com/iiiivaska/TraVerse/pull/{target['pr']}#issuecomment-{database_id}"
    reject(rest["html_url"] != url or integer(gql["databaseId"]) != database_id)
    reject(record["id"] != text(rest["node_id"]) or gql["id"] != record["id"])
    require(type(rest["body"]) is str and gql["body"] == rest["body"])
    author = rest["user"]
    shape(author, "type", "id", "node_id")
    identity = text(author["type"]), text(author["node_id"]), integer(author["id"])
    reject(actor_identity(gql["author"]) != identity)
    app = rest["performed_via_github_app"]
    if app is not None:
        shape(app, "id")
        integer(app["id"])
    require(type(gql["isMinimized"]) is bool)
    created, updated = utc(rest["created_at"]), utc(rest["updated_at"])
    require(created == utc(gql["createdAt"]) and updated >= created)
    edits = collect(gql["userContentEdits"], target)
    editors = {}
    for edit in edits:
        shape(edit, "id", "comment_id", "editor", "editedAt", "deletedAt")
        require(edit["comment_id"] == record["id"] and edit["deletedAt"] is None)
        edit_ids.append(edit["id"])
        stamp = utc(edit["editedAt"])
        require(created <= stamp <= updated and stamp not in editors)
        editors[stamp] = actor_identity(edit["editor"])
    if updated != created or editors or gql["lastEditedAt"] is not None or gql["editor"] is not None:
        require(editors and max(editors) == utc(gql["lastEditedAt"]) == updated)
        reject(actor_identity(gql["editor"]) != editors[updated])
    # The observed history belongs to this comment even if the summary moves.
    if database_id == 8223465531 and len(editors) < 2:
        reject(any(editor != identity for editor in editors.values()))
        raise Diagnostic()
    return identity, editors


def mentions_summary(record):
    return re.search("codex-review-state|codex-pull-request-review-summary", record["rest"]["body"], re.IGNORECASE)


def summary(target, record, identity, editors):
    rest, gql = record["rest"], record["graphql"]
    # Match the entire normalized envelope. Never search prose or markup for a usable substring.
    body = rest["body"].replace("\r\n", "\n").removesuffix("\n")
    prefix = SUMMARY + "\n" + STATE
    require(body.startswith(prefix) and body.endswith(" -->"))
    fragment = body[len(prefix) : -4]
    require(re.fullmatch(r"\{[^<>\r\n]*\}", fragment))
    state = decode(fragment)
    shape(state, "code_review")
    review = state["code_review"]
    shape(review, "commit_sha", "status", "has_any_findings", "has_unresolved_findings")
    require(rest["performed_via_github_app"] is not None and not gql["isMinimized"])
    reject(identity[0] != "Bot" or identity[2] != BOT_ID or rest["performed_via_github_app"]["id"] != APP_ID)
    reject(any(editor != identity for editor in editors.values()))
    reject(sha(review["commit_sha"]) != target["head"])
    require(review["status"] in ("running", "completed", "failed"))
    reject(review["status"] != "completed")
    require(type(review["has_any_findings"]) is bool and type(review["has_unresolved_findings"]) is bool)
    reject(review["has_unresolved_findings"])
    return review["has_any_findings"]


def check_ci(rows, target):
    names = set()
    runs = {}
    for row in rows:
        reject(sha(row["head"]) != target["head"])
        name = text(row["name"])
        require(name not in names)
        names.add(name)
        if row["kind"] == "StatusContext":
            shape(row, "id", "kind", "head", "name", "creator_id", "state")
            require(name == GATE and integer(row["creator_id"]) == 41898282)
            require(row["state"] in ("SUCCESS", "PENDING", "ERROR", "FAILURE", "EXPECTED"))
            reject(row["state"] != "SUCCESS")
        else:
            shape(
                row,
                "id",
                "kind",
                "head",
                "name",
                "app_id",
                "workflow_id",
                "run_id",
                "attempt",
                "status",
                "conclusion",
            )
            require(row["kind"] == "CheckRun" and name in CHECKS)
            app, wf = CHECKS[name]
            reject(integer(row["app_id"]) != app)
            if wf is None:
                require(row["workflow_id"] is row["run_id"] is row["attempt"] is None)
            else:
                reject(integer(row["workflow_id"]) != wf)
                run = (integer(row["run_id"]), integer(row["attempt"]))
                require(runs.setdefault(wf, run) == run)
            require(row["status"] in ("COMPLETED", "IN_PROGRESS", "QUEUED", "PENDING", "REQUESTED", "WAITING"))
            reject(row["status"] != "COMPLETED")
            require(
                row["conclusion"]
                in (
                    "SUCCESS",
                    "FAILURE",
                    "NEUTRAL",
                    "SKIPPED",
                    "CANCELLED",
                    "TIMED_OUT",
                    "STALE",
                    "ACTION_REQUIRED",
                    "STARTUP_FAILURE",
                )
            )
            reject(row["conclusion"] != "SUCCESS")
    require(names == set(CHECKS) | {GATE} and len({run[0] for run in runs.values()}) == len(runs))


def _inspect_snapshot(raw, target):
    try:
        scope(target, target)
        require(target["pr"] == 357 and target["head"] != target["base"])
        data = decode(raw)
        shape(data, "schema", "before", "after", "comments", "reviews", "reviewThreads", "ci")
        require(integer(data["schema"]) == 1)
        scope(data["before"], target)
        comments = collect(data["comments"], target)
        require(len({integer(c["rest"]["id"]) for c in comments}) == len(comments))
        checked, edit_ids = [], []
        for record in comments:
            try:
                identity, editors = validate_comment(record, target, edit_ids)
            except Diagnostic as exc:
                if mentions_summary(record):
                    raise
                raise Diagnostic() from exc
            checked.append((record, identity, editors))
        summaries = [summary(target, *item) for item in checked if mentions_summary(item[0])]
        reject(len(summaries) > 1)
        require(len(summaries) == 1 and len(edit_ids) == len(set(edit_ids)))
        for review in collect(data["reviews"], target):
            shape(review, "id", "commit_sha", "state")
            sha(review["commit_sha"])
            require(review["state"] in ("APPROVED", "COMMENTED", "CHANGES_REQUESTED", "DISMISSED", "PENDING"))
            reject(review["state"] in ("CHANGES_REQUESTED", "PENDING"))
        threads = collect(data["reviewThreads"], target)
        require(not summaries[0] or threads)
        for thread in threads:
            shape(thread, "id", "isResolved", "isOutdated")
            require(type(thread["isResolved"]) is bool and type(thread["isOutdated"]) is bool)
            reject(not thread["isResolved"])
        check_ci(collect(data["ci"], target), target)
        scope(data["after"], target)
    except (ValueError, TypeError, KeyError, AttributeError, RecursionError) as exc:
        raise Diagnostic() from exc


def diagnose(raw, target):
    try:
        _inspect_snapshot(raw, target)
    except Diagnostic as exc:
        return exc.state
    return "UNVERIFIED"


def main(args):
    state = "UNVERIFIED"
    if len(args) == 5 and args[0] == "inspect":
        try:
            _, pr, head, base, file = args
            require(pr == "357")
            path = Path(file)
            require(path.is_file() and not path.is_symlink())
            with path.open("rb") as stream:
                raw = stream.read(LIMIT + 1)
            require(len(raw) <= LIMIT)
            state = diagnose(raw.decode("utf-8"), {"repo_id": REPO_ID, "pr": int(pr), "head": head, "base": base})
        except (Diagnostic, OSError, ValueError):
            pass
    print(json.dumps({"origin": "UNVERIFIED", "result": state}))
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
