"""Compare matching float32 WAV renders (no perceptual quality claim)."""
import json
import struct
import sys
from pathlib import Path

import numpy as np


def load(path):
    raw = Path(path).read_bytes()
    if raw[:4] != b"RIFF" or raw[8:12] != b"WAVE":
        raise ValueError("Not WAV")
    pos = 12
    fmt = data = None
    while pos + 8 <= len(raw):
        tag, size = struct.unpack_from("<4sI", raw, pos)
        chunk = raw[pos + 8:pos + 8 + size]
        if tag == b"fmt ":
            fmt = chunk
        if tag == b"data":
            data = chunk
        pos += 8 + size + (size & 1)
    kind, channels, rate = struct.unpack_from("<HHI", fmt)
    bits = struct.unpack_from("<H", fmt, 14)[0]
    if kind == 0xFFFE:
        kind = struct.unpack_from("<H", fmt, 24)[0]
    if kind != 3 or bits != 32:
        raise ValueError("Expected float32 WAV")
    return np.frombuffer(data, dtype="<f4").astype(np.float64).reshape(-1, channels), rate


a, ra = load(sys.argv[1])
b, rb = load(sys.argv[2])
if ra != rb or a.shape != b.shape or not np.isfinite(a).all() or not np.isfinite(b).all():
    raise SystemExit("Mismatched or nonfinite audio")
error = b - a
rms = lambda x: float(np.sqrt(np.mean(x * x)))
# Per-channel short-time magnitude spectra; no phase alignment or gain fitting.
window = np.hanning(2048)
sa = np.abs(np.fft.rfft(np.lib.stride_tricks.sliding_window_view(a, 2048, axis=0)[::512] * window, axis=-1))
sb = np.abs(np.fft.rfft(np.lib.stride_tricks.sliding_window_view(b, 2048, axis=0)[::512] * window, axis=-1))
report = {
    "duration": len(a) / ra,
    "reference_rms": rms(a),
    "candidate_rms": rms(b),
    "rmse": rms(error),
    "max_absolute_error": float(np.max(np.abs(error))),
    "sample_correlation": float(np.corrcoef(a.ravel(), b.ravel())[0, 1]),
    "snr_db": float(20 * np.log10(rms(a) / max(rms(error), 1e-30))),
    "magnitude_spectral_relative_error": float(np.linalg.norm(sb - sa) / np.linalg.norm(sa)),
}
print(json.dumps(report, indent=2))
