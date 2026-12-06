#!/usr/bin/env python3
"""
Split an OSM .pbf extract into two overlapping halves along a canonical latitude or longitude
seam so Experiment C2 can run two *independent* `valhalla_build_tiles` builds (even with a
generous overlap buffer across the seam!) and test whether their sliced canonical tiles can
stitch cleanly across the border.

Usage:
  uv run --with osmium python3 split_pbf_for_c2.py \
      --input /tmp/valhalla-multipack-gate/georgia/georgia-latest.osm.pbf \
      --axis lon --seam 44.0 --buffer-deg 0.05 \
      --out-low /tmp/valhalla-multipack-gate/c2/georgia_west_buf.osm.pbf \
      --out-high /tmp/valhalla-multipack-gate/c2/georgia_east_buf.osm.pbf
"""
import argparse
from pathlib import Path
import osmium


class NodeCollector(osmium.SimpleHandler):
    """Pass 1: record node IDs falling in the low-side and high-side buffered ranges."""

    def __init__(self, axis: str, low_max: float, high_min: float):
        super().__init__()
        self.axis = axis
        self.low_max = low_max
        self.high_min = high_min
        self.low_nodes: set[int] = set()
        self.high_nodes: set[int] = set()

    def node(self, n):
        if not n.location.valid():
            return
        val = n.location.lon if self.axis == "lon" else n.location.lat
        if val <= self.low_max:
            self.low_nodes.add(n.id)
        if val >= self.high_min:
            self.high_nodes.add(n.id)


class WayNodeExpander(osmium.SimpleHandler):
    """Pass 2: include all nodes of any way that touches the side so ways stay valid/complete."""

    def __init__(self, low_nodes: set[int], high_nodes: set[int]):
        super().__init__()
        self.low_nodes = low_nodes
        self.high_nodes = high_nodes
        self.low_ways: set[int] = set()
        self.high_ways: set[int] = set()
        self.low_extra_nodes: set[int] = set()
        self.high_extra_nodes: set[int] = set()

    def way(self, w):
        refs = [nd.ref for nd in w.nodes]
        if any(r in self.low_nodes for r in refs):
            self.low_ways.add(w.id)
            self.low_extra_nodes.update(refs)
        if any(r in self.high_nodes for r in refs):
            self.high_ways.add(w.id)
            self.high_extra_nodes.update(refs)


class SplitWriter(osmium.SimpleHandler):
    """Pass 3: write complete nodes, ways, and relations to each buffered half."""

    def __init__(
        self,
        low_nodes: set[int],
        high_nodes: set[int],
        low_ways: set[int],
        high_ways: set[int],
        writer_low: osmium.SimpleWriter,
        writer_high: osmium.SimpleWriter,
    ):
        super().__init__()
        self.low_nodes = low_nodes
        self.high_nodes = high_nodes
        self.low_ways = low_ways
        self.high_ways = high_ways
        self.writer_low = writer_low
        self.writer_high = writer_high
        self.stats = {"low_nodes": 0, "high_nodes": 0, "low_ways": 0, "high_ways": 0}

    def node(self, n):
        if n.id in self.low_nodes:
            self.writer_low.add_node(n)
            self.stats["low_nodes"] += 1
        if n.id in self.high_nodes:
            self.writer_high.add_node(n)
            self.stats["high_nodes"] += 1

    def way(self, w):
        if w.id in self.low_ways:
            self.writer_low.add_way(w)
            self.stats["low_ways"] += 1
        if w.id in self.high_ways:
            self.writer_high.add_way(w)
            self.stats["high_ways"] += 1

    def relation(self, r):
        in_low = False
        in_high = False
        for m in r.members:
            if m.type == "w":
                if m.ref in self.low_ways:
                    in_low = True
                if m.ref in self.high_ways:
                    in_high = True
            elif m.type == "n":
                if m.ref in self.low_nodes:
                    in_low = True
                if m.ref in self.high_nodes:
                    in_high = True
            if in_low and in_high:
                break
        if in_low:
            self.writer_low.add_relation(r)
        if in_high:
            self.writer_high.add_relation(r)


def main():
    parser = argparse.ArgumentParser(description="Split OSM PBF into two buffered halves for C2.")
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--axis", required=True, choices=["lat", "lon"])
    parser.add_argument("--seam", required=True, type=float)
    parser.add_argument("--buffer-deg", type=float, default=0.05)
    parser.add_argument("--out-low", required=True, type=Path)
    parser.add_argument("--out-high", required=True, type=Path)
    args = parser.parse_args()

    low_max = args.seam + args.buffer_deg
    high_min = args.seam - args.buffer_deg

    args.out_low.parent.mkdir(parents=True, exist_ok=True)
    args.out_high.parent.mkdir(parents=True, exist_ok=True)
    if args.out_low.exists():
        args.out_low.unlink()
    if args.out_high.exists():
        args.out_high.unlink()

    c1 = NodeCollector(args.axis, low_max=low_max, high_min=high_min)
    c1.apply_file(str(args.input), locations=True)

    c2 = WayNodeExpander(c1.low_nodes, c1.high_nodes)
    c2.apply_file(str(args.input), locations=False)
    low_nodes = c1.low_nodes | c2.low_extra_nodes
    high_nodes = c1.high_nodes | c2.high_extra_nodes

    w_low = osmium.SimpleWriter(str(args.out_low))
    w_high = osmium.SimpleWriter(str(args.out_high))
    try:
        sw = SplitWriter(low_nodes, high_nodes, c2.low_ways, c2.high_ways, w_low, w_high)
        sw.apply_file(str(args.input), locations=False)
    finally:
        w_low.close()
        w_high.close()

    print(
        f"Split {args.input.name} at {args.axis}={args.seam} (+/-{args.buffer_deg} deg): "
        f"low({sw.stats['low_nodes']} nodes, {sw.stats['low_ways']} ways), "
        f"high({sw.stats['high_nodes']} nodes, {sw.stats['high_ways']} ways)"
    )


if __name__ == "__main__":
    main()
