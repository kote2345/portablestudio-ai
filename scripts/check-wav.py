"""Inspect a PCM/float WAV without additional audio libraries."""
import json
import struct
import sys
from pathlib import Path

import numpy as np

raw = Path(sys.argv[1]).read_bytes()
if raw[:4] != b"RIFF" or raw[8:12] != b"WAVE":
    raise SystemExit("Not a RIFF WAV")
offset = 12
fmt = payload = None
while offset + 8 <= len(raw):
    tag, size = struct.unpack_from("<4sI", raw, offset)
    chunk = raw[offset + 8:offset + 8 + size]
    if len(chunk) != size:
        raise SystemExit("Truncated WAV chunk")
    if tag == b"fmt ":
        fmt = chunk
    elif tag == b"data":
        payload = chunk
    offset += 8 + size + (size & 1)
if fmt is None or payload is None:
    raise SystemExit("Missing fmt/data")
kind, channels, rate, _, align, bits = struct.unpack_from("<HHIIHH", fmt)
if kind == 0xFFFE and len(fmt) >= 40:
    kind = struct.unpack_from("<H", fmt, 24)[0]
if kind == 3 and bits == 32:
    samples = np.frombuffer(payload, dtype="<f4").astype(np.float64)
elif kind == 1 and bits in (16, 32):
    samples = np.frombuffer(payload, dtype=f"<i{bits // 8}").astype(np.float64) / (2 ** (bits - 1))
else:
    raise SystemExit(f"Unsupported format {kind}, {bits} bits")
if not samples.size or not channels or not rate or not align or len(payload) % align:
    raise SystemExit("Invalid/empty audio")
finite = np.isfinite(samples)
valid = samples[finite]
report = dict(channels=channels, rate=rate, bits=bits,
              duration=len(payload) / align / rate,
              nonfinite=int((~finite).sum()),
              peak=float(np.max(np.abs(valid))) if valid.size else None,
              rms=float(np.sqrt(np.mean(valid ** 2))) if valid.size else None,
              outside_unit_range=int(np.sum(np.abs(valid) > 1.0)))
print(json.dumps(report, indent=2))
if not finite.all() or not valid.size or report["rms"] < 1e-7:
    raise SystemExit(1)
