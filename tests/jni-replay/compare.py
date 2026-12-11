#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Compare raw JNI captures; allow the reference to contain more replay cases."""

import argparse
from collections import Counter
import json
from pathlib import Path


def case_id(run):
    return run["case"], run["requestedWeight"]


def candidates(run):
    return [(word, kind & 0xff) for word, kind in zip(run["words"], run["types"])]


def first_difference(expected, actual):
    for field in sorted(expected.keys() | actual.keys()):
        left, right = expected.get(field), actual.get(field)
        if field in expected and field in actual and left == right:
            continue
        if isinstance(left, list) and isinstance(right, list) and len(left) == len(right):
            index = next(i for i, pair in enumerate(zip(left, right)) if pair[0] != pair[1])
            return f"{field}[{index}]: expected {left[index]!r}, got {right[index]!r}"
        return f"{field}: expected {left!r}, got {right!r}"
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("actual", type=Path)
    args = parser.parse_args()
    reference, actual = (json.loads(path.read_text()) for path in (args.reference, args.actual))
    expected_runs = {case_id(run): run for run in reference.pop("runs")}
    actual_runs = actual.pop("runs")
    if not actual_runs or len({case_id(run) for run in actual_runs}) != len(actual_runs):
        parser.error("actual capture has no cases or duplicate case IDs")
    difference = first_difference(reference, actual)
    if difference:
        print(f"Capture setup differs: {difference}")
        return 1

    passed = True
    for run in actual_runs:
        key = case_id(run)
        label = f"{key[0]} weight={key[1]}"
        if key not in expected_runs:
            print(f"{label}: missing reference case")
            passed = False
            continue
        expected = expected_runs[key]
        difference = first_difference(expected, run)
        print(f"{label}: {difference or 'match'}")
        if difference:
            passed = False
            left, right = map(Counter, (candidates(expected), candidates(run)))
            if left != right:
                print(f"  missing (word, kind): {list((left - right).elements())}")
                print(f"  extra   (word, kind): {list((right - left).elements())}")
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
