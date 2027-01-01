"""Single-writer local publisher. Only the private release ledger defines order."""

from __future__ import annotations

import json
import sqlite3
from contextlib import closing
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

from region_pack_builder.catalog import (
    CATALOG_SCHEMA_VERSION,
    CatalogError,
    build_catalog_from_packs_dir,
    validate_catalog_dict,
    validate_release_seq,
    validate_strict_pack_id,
    write_catalog_json,
)


def initialize_local_publisher(state_path: Path, *, origin: str, channel: str) -> None:
    try:
        url = urlsplit(origin)
        port = url.port
    except ValueError as exc:
        raise CatalogError("Invalid origin") from exc
    if (
        not url.hostname or origin != f"https://{url.netloc}" or url.username is not None
        or origin.endswith(":") or port == 0 or "\\" in origin or any(c.isspace() for c in origin)
    ):
        raise CatalogError("Expected a trusted HTTPS origin")
    validate_strict_pack_id(channel, "channel")
    # Exclusive directory creation prevents a lost SQLite file from implicitly resetting the channel.
    if state_path.exists():
        raise CatalogError("Publisher directory already exists. Restore its ledger instead of resetting it")
    state_path.mkdir(mode=0o700)
    with closing(sqlite3.connect(state_path / "releases.sqlite")) as db, db:
        db.execute("CREATE TABLE scope(origin TEXT NOT NULL, channel TEXT NOT NULL, stamp TEXT, pending TEXT)")
        db.execute("INSERT INTO scope(origin, channel) VALUES (?, ?)", (origin, channel))
        db.execute(
            "CREATE TABLE releases(id TEXT, seq INTEGER, path TEXT, sha TEXT, kind TEXT, source INTEGER, "
            "entry TEXT, active INTEGER, PRIMARY KEY(id, seq))"
        )


def publish_local_release(
    pack_dir: Path,
    *,
    state_path: Path,
    output_path: Path,
    origin: str,
    channel: str,
    release_seq: int,
    initial_sha256: str | None = None,
    rollback_from_seq: int | None = None,
    generated_at: str | None = None,
    path_prefix: str = "packs",
) -> dict:
    seq = validate_release_seq(release_seq)
    if not (pack_dir / "manifest.json").is_file() or pack_dir.is_symlink():
        raise CatalogError("A local release requires exactly one pack directory")
    if pack_dir.resolve() in output_path.resolve().parents:
        raise CatalogError("Catalog output must be outside the immutable pack")
    catalog = build_catalog_from_packs_dir(pack_dir, generated_at=generated_at, path_prefix=path_prefix)
    entry, = catalog["packs"]
    entry["release_seq"] = seq
    kind = "publish"
    if initial_sha256 is not None:
        if initial_sha256 != entry["manifest_sha256"] or rollback_from_seq is not None:
            raise CatalogError("First binding requires the exact verified manifest SHA and no rollback")
        kind = "bind"
    if rollback_from_seq is not None:
        entry["rollback_from_seq"] = validate_release_seq(rollback_from_seq, "rollback_from_seq")
        kind = "rollback"
    validate_catalog_dict(catalog)
    return _publish(state_path, output_path, origin, channel, entry["pack_id"], seq, kind, entry, catalog["generated_at"])


def remove_local_release(
    pack_id: str, *, state_path: Path, output_path: Path, origin: str, channel: str, expected_seq: int
) -> dict:
    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    return _publish(state_path, output_path, origin, channel, validate_strict_pack_id(pack_id),
                    validate_release_seq(expected_seq), "remove", None, stamp)


def _accept(db: sqlite3.Connection, pack_id: str, seq: int, kind: str, entry: dict | None) -> bool:
    head = db.execute(
        "SELECT seq, path, sha, kind, source, active FROM releases WHERE id=? ORDER BY seq DESC LIMIT 1",
        (pack_id,),
    ).fetchone()
    if entry is None:
        if not head or seq != head[0]:
            raise CatalogError("Removal requires the current sequence")
        db.execute("UPDATE releases SET active=0 WHERE id=? AND active=1", (pack_id,))
        return bool(head[5])

    path, sha, source = entry["manifest_path"], entry["manifest_sha256"], entry.get("rollback_from_seq")
    if head is None:
        if kind != "bind":
            raise CatalogError("First release requires an explicit manifest binding")
    else:
        highest, old_path, old_sha, old_kind, old_source, active = head
        same_target = (path, sha) == (old_path, old_sha)
        if seq == highest:
            if not active or not same_target or (kind, source) != (old_kind, old_source):
                raise CatalogError("Release sequence conflict")
            return False
        if kind == "bind" or seq != highest + 1:
            raise CatalogError("Expected the next release sequence without rebinding")
        previous = db.execute(
            "SELECT path, sha FROM releases WHERE id=? AND (path=? OR sha=?) LIMIT 1", (pack_id, path, sha)
        ).fetchone()
        if previous and previous != (path, sha):
            raise CatalogError("Manifest path or digest already bound to another target")
        if kind == "rollback":
            if not active or source != highest or not previous or same_target:
                raise CatalogError("Rollback must bind the active source to a verified earlier target")
        elif previous and (active or not same_target):
            raise CatalogError("Previously published content requires explicit rollback")
    db.execute("UPDATE releases SET active=0 WHERE id=? AND active=1", (pack_id,))
    db.execute("INSERT INTO releases VALUES (?, ?, ?, ?, ?, ?, ?, 1)",
               (pack_id, seq, path, sha, kind, source, json.dumps(entry)))
    return True


def _masked_rollbacks(db: sqlite3.Connection) -> set[tuple[str, int]]:
    # A client may have missed the rollback and its removal, even when another ID triggers publication.
    return set(db.execute(
        "SELECT r.id, r.seq FROM releases r WHERE r.active=1 AND r.kind='publish' AND EXISTS ("
        "SELECT 1 FROM releases h WHERE h.id=r.id AND h.path=r.path AND h.sha=r.sha AND h.kind='rollback')"
    ))


def _publish(
    state: Path, output: Path, origin: str, channel: str, pack_id: str,
    seq: int, kind: str, entry: dict | None, stamp: str,
) -> dict:
    ledger = state / "releases.sqlite"
    if not ledger.is_file() or ledger.is_symlink() or state.is_symlink():
        raise CatalogError("Missing publisher ledger. Restore trusted state before publishing")
    if state.resolve() in output.resolve().parents or state.resolve() == output.resolve():
        raise CatalogError("Catalog output must be outside the publisher directory")
    operation = json.dumps([pack_id, seq, kind, entry], sort_keys=True)
    try:
        with closing(sqlite3.connect(ledger.resolve().as_uri() + "?mode=rw", uri=True)) as db:
            with db:
                db.execute("BEGIN IMMEDIATE")
                scope = db.execute("SELECT origin, channel, stamp, pending FROM scope").fetchone()
                if not scope or scope[:2] != (origin, channel):
                    raise CatalogError("Invalid publisher scope")
                if scope[3] is not None and scope[3] != operation:
                    # A pending replay that would expose a masked rollback can only be repaired by withdrawing it.
                    if kind != "remove" or (pack_id, seq) not in _masked_rollbacks(db):
                        raise CatalogError("Retry the pending catalog replacement first")
                if _accept(db, pack_id, seq, kind, entry):
                    db.execute("UPDATE scope SET stamp=?, pending=?", (stamp, operation))
                else:
                    stamp = scope[2]
                if _masked_rollbacks(db):
                    raise CatalogError("A rollback target cannot be republished as an ordinary update")
                packs = [json.loads(row[0]) for row in db.execute(
                    "SELECT entry FROM releases WHERE active=1 ORDER BY id"
                )]
                result = validate_catalog_dict(
                    {"schema_version": CATALOG_SCHEMA_VERSION, "generated_at": stamp, "packs": packs}
                )
            # Reserve the binding durably before replacement. A crash permits only this exact replay.
            write_catalog_json(result, output)
            with db:
                db.execute("UPDATE scope SET pending=NULL")
            return result
    except sqlite3.Error as exc:
        raise CatalogError("Cannot read or commit trusted publisher state") from exc
