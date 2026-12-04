"""Compare same-input cached-step A/B/A dumps, without audio generation.

Usage: python scripts/compare-heartmula-probes.py artifact_directory
The device runner is scripts/heartmula-grouped-regression.sh.
"""
import array
import json
import math
from pathlib import Path
import re
import statistics
import sys


def compare(left, right):
    a, b = array.array("f"), array.array("f")
    left_bytes, right_bytes = left.read_bytes(), right.read_bytes()
    a.frombytes(left_bytes)
    b.frombytes(right_bytes)
    if len(a) != len(b) or not a:
        raise ValueError(f"Invalid dump sizes: {left}, {right}")
    if not all(math.isfinite(x) for values in (a, b) for x in values):
        raise ValueError(f"Nonfinite dump: {left}, {right}")
    error = sum((x - y) ** 2 for x, y in zip(a, b))
    norm = sum(x * x for x in a)
    return {
        "exact": left_bytes == right_bytes,
        "floats": len(a),
        "max_abs": max(abs(x - y) for x, y in zip(a, b)),
        "relative_rms": math.sqrt(error / norm) if norm else math.sqrt(error / len(a)),
    }


def timing(path):
    values = re.findall(r"\bwarm ms=([\d.]+)", path.read_text())
    return statistics.median(float(x) for x in values) if values else None


root = Path(sys.argv[1])
results = []
for baseline in sorted(root.glob("grouped-*-0.bin")):
    name = baseline.name.removesuffix("-0.bin")
    optimized, repeat = root / f"{name}-1.bin", root / f"{name}-repeat.bin"
    results.append({
        "name": name,
        "baseline_vs_grouped": compare(baseline, optimized),
        "baseline_vs_repeat": compare(baseline, repeat) if repeat.exists() else None,
        "baseline_warm_ms": timing(baseline.with_suffix(".log")),
        "grouped_warm_ms": timing(optimized.with_suffix(".log")),
        "repeat_warm_ms": timing(repeat.with_suffix(".log")) if repeat.exists() else None,
    })
if not results:
    raise SystemExit("No grouped A/B/A artifacts found")
print(json.dumps(results, indent=2))
