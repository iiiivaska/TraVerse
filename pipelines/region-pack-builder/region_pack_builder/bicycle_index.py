"""Opt-in TVBA0001 export for an immutable bicycle graph or its selected tiles."""

from __future__ import annotations

import argparse
import hashlib
from importlib.metadata import version
import json
from pathlib import Path
import shutil
import struct
import tempfile

from .epoch import DEFAULT_GRAPH_LUA_PATH, sha256_file
from .routing_tar import RoutingTarSummary, build_routing_tar

INCOMPLETE, CONDITIONAL, DENIED, DISMOUNT, BARRIER, VERIFIED = 2, 3, 4, 5, 6, 9
LUA_SHA = "78e9a0ba023c6e1a036ee587fce0a5958f1cff929995b5346582c3e85283f437"
MAX_BYTES = 64 << 20
HEADER = struct.Struct("<8s6I")
WAY = struct.Struct("<QQQII")
NODE = struct.Struct("<QiiII")
TURN = struct.Struct("<QQQI4x")
_SAFE_ACCESS = {None, "yes", "designated"}
_BANNED = {"private", "no"}
_TURN_NAMES = {"left_turn", "right_turn", "straight_on"}


def _conditional(tags):
    return any("conditional" in k.split(":") or k in {"opening_hours", "seasonal"} for k in tags)


def _access(tags, denied):
    if _conditional(tags):
        return CONDITIONAL
    effective = tags.get("bicycle", tags.get("vehicle", tags.get("access")))
    if effective in _BANNED:
        return denied
    if effective == "dismount":
        return DISMOUNT
    return VERIFIED if effective in _SAFE_ACCESS else INCOMPLETE


def classify_way(tags):
    verdict = _access(tags, DENIED)
    if verdict != VERIFIED:
        return verdict, verdict
    if tags.get("highway") == "steps":
        return DISMOUNT, DISMOUNT
    if (tags.keys() - {"highway", "surface", "name", "oneway", "oneway:bicycle", "access", "vehicle", "bicycle"}
            or tags.get("highway") not in {"cycleway", "residential", "living_street"}
            or tags.get("surface") not in {"asphalt", "concrete", "paved"}):
        return INCOMPLETE, INCOMPLETE
    direction = tags.get("oneway:bicycle", tags.get("oneway", "no"))
    if direction in {"no", "false", "0"}:
        return VERIFIED, VERIFIED
    if direction in {"yes", "true", "1"}:
        return VERIFIED, DENIED
    if direction == "-1":
        return DENIED, VERIFIED
    return INCOMPLETE, INCOMPLETE


def classify_node(tags):
    status = _access(tags, BARRIER)
    if status != VERIFIED:
        return status
    return INCOMPLETE if tags.keys() - {"name", "access", "vehicle", "bicycle"} else VERIFIED


def classify_turn(tags):
    if _conditional(tags) or tags.keys() - {"type", "restriction", "restriction:bicycle", "except"}:
        return None
    if "except" in tags and "restriction:bicycle" not in tags:
        if "bicycle" in tags["except"].split(";"):
            return 0
        return None
    restriction = tags.get("restriction:bicycle", tags.get("restriction", ""))
    prefix, _, direction = restriction.partition("_")
    if direction not in _TURN_NAMES:
        return None
    return {"no": 1, "only": 2}.get(prefix)


def _records(pbf):
    import osmium

    nodes, ways, turns = {}, {}, set()
    unknown_transitions = set()
    for obj in osmium.FileProcessor(str(pbf)):
        tags = dict(obj.tags)
        if obj.id <= 0 or len(tags) != len(obj.tags) or not obj.visible:
            raise ValueError("Invalid source entity")
        if obj.is_node():
            if obj.id in nodes:
                raise ValueError("Duplicate node")
            nodes[obj.id] = (obj.location.y, obj.location.x, classify_node(tags))
        elif obj.is_way():
            if obj.id in ways:
                raise ValueError("Duplicate way")
            refs = [node.ref for node in obj.nodes]
            if len(refs) < 2 or not all(ref in nodes for ref in refs):
                raise ValueError("Incomplete source node references")
            status = classify_way(tags)
            # V1 cannot prove a compressed edge's interior nodes on longer ways.
            if len(refs) != 2 or refs[0] == refs[-1]:
                status = (INCOMPLETE, INCOMPLETE)
            ways[obj.id] = (refs[0], refs[-1], *status)
        elif obj.is_relation():
            if tags.get("type") == "route" and not any(k.startswith(("access", "bicycle", "restriction")) for k in tags):
                continue
            members = {(m.role, m.type): m.ref for m in obj.members}
            via = members.get(("via", "n"))
            before, after = members.get(("from", "w")), members.get(("to", "w"))
            if (len(obj.members) != 3 or len(members) != 3 or via not in nodes or
                    before not in ways or after not in ways or tags.get("type") != "restriction"):
                raise ValueError("Unsupported or clipped source relation")
            if via not in ways[before][:2] or via not in ways[after][:2]:
                raise ValueError("Unbound restriction")
            rule = classify_turn(tags)
            if rule is None or before == after:
                unknown_transitions.add(via)
            elif rule:
                turns.add((via, before, after, rule))
        if len(ways) * WAY.size + len(nodes) * NODE.size + len(turns) * TURN.size > MAX_BYTES - 160:
            raise ValueError("Source exceeds the local index budget")
    if not nodes or not ways:
        raise ValueError("Empty source")
    payload = bytearray()
    for key in sorted(ways):
        payload.extend(WAY.pack(key, *ways[key]))
    for key in sorted(nodes):
        payload.extend(NODE.pack(key, *nodes[key], INCOMPLETE if key in unknown_transitions else VERIFIED))
    for turn in sorted(turns):
        payload.extend(TURN.pack(*turn))
    return (len(ways), len(nodes), len(turns)), payload


def _encode(summary: RoutingTarSummary, source_sha: str, counts, records) -> bytes:
    header = HEADER.pack(b"TVBA0001", 30903, 1, *counts, 0x1E)
    return header + bytes.fromhex(LUA_SHA + source_sha + summary.tar_sha256 + summary.tile_catalog_sha256) + records


def pack_index(source: Path, expected_sha: str, summary: RoutingTarSummary) -> bytes:
    # Bind the full pre-filter snapshot to this exact tar, including cross-tile turn rules.
    if not expected_sha or source.is_symlink() or not source.is_file():
        raise ValueError("Unconfirmed bicycle source snapshot")
    with tempfile.TemporaryDirectory() as tmp:
        snapshot = Path(tmp) / "source.osm.pbf"
        shutil.copyfile(source, snapshot)
        if sha256_file(snapshot) != expected_sha:
            raise ValueError("Bicycle source snapshot changed")
        try:
            counts, records = _records(snapshot)
        except ModuleNotFoundError as exc:
            raise ValueError("Exporting routing.tar.tvba requires osmium") from exc
    return _encode(summary, expected_sha, counts, records)


def build_indexed_graph(source: Path, output: Path, *, complete_source_sha256: str):
    """The supplied digest must identify the complete source extract, before lossy road filtering."""
    from .moscow_live import build_graph

    if version("pyvalhalla") != "3.9.3" or sha256_file(DEFAULT_GRAPH_LUA_PATH) != LUA_SHA:
        raise ValueError("Unsupported builder or graph rules")
    if source.is_symlink() or sha256_file(source) != complete_source_sha256:
        raise ValueError("Unconfirmed source snapshot")
    counts, records = _records(source)
    if output.exists():
        raise FileExistsError("Use a new local graph directory")
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        work = Path(tmp)
        build_graph(source.resolve(), work)
        if sha256_file(source) != complete_source_sha256 or sha256_file(DEFAULT_GRAPH_LUA_PATH) != LUA_SHA:
            raise ValueError("Source changed during build")
        bundle = work / "bundle"
        summary = build_routing_tar(work / "tiles", bundle / "routing.tar")
        body = _encode(summary, complete_source_sha256, counts, records)
        epoch = "tvba1-" + hashlib.sha256(body).hexdigest()
        (bundle / "routing.tar.tvba").write_bytes(body)
        bundle.rename(output)
    return {"graph_epoch_id": epoch, "routing_sha256": summary.tar_sha256, "counts": counts}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--complete-source-sha256", required=True)
    args = parser.parse_args()
    print(json.dumps(build_indexed_graph(args.source, args.output, complete_source_sha256=args.complete_source_sha256)))
