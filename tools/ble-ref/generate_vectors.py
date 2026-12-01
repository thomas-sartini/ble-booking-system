#!/usr/bin/env python3
"""Write docs/api/ble-test-vectors.json from the TEST-ONLY material in bleref.testkeys.

Usage:
    python generate_vectors.py            # write the file
    python generate_vectors.py --check    # exit 1 if the file is missing or differs
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from bleref import vectors

DEFAULT_OUT = Path(__file__).resolve().parents[2] / "docs" / "api" / "ble-test-vectors.json"


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=DEFAULT_OUT)
    ap.add_argument("--check", action="store_true", help="only compare, do not write")
    args = ap.parse_args(argv)
    text = vectors.dumps(vectors.build())
    if args.check:
        current = args.out.read_text(encoding="utf-8") if args.out.exists() else None
        if current != text:
            print(f"{args.out} is out of date; run generate_vectors.py", file=sys.stderr)
            return 1
        print(f"{args.out} is up to date")
        return 0
    args.out.write_text(text, encoding="utf-8")
    print(f"wrote {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
