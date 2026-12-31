#!/usr/bin/env python3
"""Summarize physical-remote timing annotations from a baseline CSV."""

import argparse
import csv
import math
import statistics
from collections import defaultdict


def summarize(source, fps):
    groups = defaultdict(list)
    reader = csv.DictReader(source)
    required = {"path", "press_frame", "usable_frame", "cover_frame", "outcome"}
    if not required.issubset(reader.fieldnames or []):
        raise ValueError("CSV requires " + ", ".join(sorted(required)))

    for line, row in enumerate(reader, start=2):
        path = row["path"]
        outcome = row["outcome"]
        if not path or outcome not in {"ok", "miss", "duplicate"}:
            raise ValueError(f"Line {line}: provide a path and a valid outcome")
        press = int(row["press_frame"])
        usable = int(row["usable_frame"]) if row["usable_frame"] else None
        cover = int(row["cover_frame"]) if row["cover_frame"] else None
        if press < 0 or any(frame < press for frame in (usable, cover) if frame is not None):
            raise ValueError(f"Line {line}: invalid frame order")
        if (outcome == "miss") != (usable is None):
            raise ValueError(f"Line {line}: only a miss may omit the usable frame")
        groups[path].append((press, usable, cover, outcome))

    for path, trials in sorted(groups.items()):
        print(f"{path} ({len(trials)} trials)")
        for index, label in ((1, "usable launcher"), (2, "cover")):
            times = sorted((row[index] - row[0]) * 1000 / fps for row in trials
                           if row[index] is not None)
            if times:
                p95 = times[math.ceil(0.95 * len(times)) - 1]
                print(f"  {label}: n={len(times)}, median={statistics.median(times):.1f} ms,"
                      f" p95={p95:.1f} ms")
        for outcome in ("miss", "duplicate"):
            print(f"  {outcome}: {sum(row[3] == outcome for row in trials)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv_file", type=argparse.FileType("r"))
    parser.add_argument("--fps", required=True, type=float)
    args = parser.parse_args()
    if not math.isfinite(args.fps) or args.fps <= 0:
        parser.error("--fps must be finite and positive")
    try:
        summarize(args.csv_file, args.fps)
    except ValueError as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
