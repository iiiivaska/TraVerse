#!/usr/bin/env python3
from __future__ import annotations

import sys
from pathlib import Path

_PIPELINE_ROOT = str(Path(__file__).resolve().parent)
if _PIPELINE_ROOT not in sys.path:
    sys.path.insert(0, _PIPELINE_ROOT)

from region_pack_builder.cli import main

if __name__ == "__main__":
    raise SystemExit(main())
