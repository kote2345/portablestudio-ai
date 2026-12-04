# HeartMuLa NPU optimization audit

The existing shared GGML/DSP remains in use. Do not change CFG, solver steps,
model quantization or codec window size to claim an implementation speedup.

| Existing optimization | HeartMuLa status |
| --- | --- |
| 30 ms bounded completion polling | Connected to engine and diagnostic binary; A/B measurements in progress. `PORTABLESTUDIO_DISABLE_BOUNDED_POLLING=1` selects blocking baseline. |
| SIN HVX kernel | Inherited through shared DSP. |
| Runtime weight repacking, HMX/HVX selection, operation fusion | Inherited through shared backend, unchanged defaults. |
| CPU thread setting | Passed to both generator and codec. |
| Transposed-convolution shuffle | Implemented for codec K=2*S as F32 interleave + overlap-add. Identical scalar output to COL2IM on captured latents. |
| LeVo VAE chunking | Not directly portable: different codec. Large HeartCodec Conv1d matrices are already split into exact overlapping input windows. |
| YuE2 restricted vocabulary head | Model-specific; HeartMuLa already uses separate audio heads, not the YuE2 mixed vocabulary window. |
| ACE Qwen3 MLP power-of-two scaling | Overflow protection for that model, not a general latency optimization. No HeartMuLa overflow demonstrated; do not add blindly. |
| FlashAttention | Existing HTP kernel rejects F32 K/V. HeartMuLa uses its unfused attention without downcasting the cache. Optimization remains open. |

Recent correctness findings: quantized CPU is not an exact oracle. One sampled
Q8_0 Flow projection compared to dequantized-weight FP64 dots measured relative
RMS 0.236693% on CPU and 0.0385147% on NPU. This does not validate full-model
perceptual quality. An experimental F32-attention backend patch did not improve
CPU agreement and was removed.

Use identical saved codes/latents for codec A/B tests. Compare bounded polling
against blocking in the same executable, and repeat in reverse order before
attributing changes to polling. Diagnostic timing excludes or explicitly labels
model loading; report AR and codec separately.

First 5-second AR comparison in the same executable: blocking 21.002 s,
bounded polling 19.474 s (7.3% less AR time). Generated code hashes differed,
so this is preliminary, not an equivalence or reproducibility result.
A fixed-code codec comparison is running next, polling first then blocking.

Fixed-code codec first pair: bounded polling 72.602 s; blocking 74.177 s
(2.1% difference, including codec loading). Output cosine 0.9958375 and
relative RMS difference 9.229%; not byte-equivalent. Repeat of blocking with
the same codes/seed is needed before attributing the output difference to
polling. These measurements do not establish a strong overall speedup.

Blocking repeat: 74.234 s (first blocking 74.177 s), but output versus the
first blocking run had cosine 0.99805007 and relative RMS difference 6.278%.
Thus nondeterminism also occurs without changing the waiting mode; the
polling comparison alone cannot establish the cause. Do not claim bytewise
equivalence or that polling introduced the discrepancy.

## Long-context AR component probe (2026-12-04)

Added `HEARTMULA_BENCH_CONTEXT=N` to `heartmula-native-test`. It imports a
deterministic synthetic F32 KV prefix, uses batch=2 (CFG shape), and runs one
cold + four warm backbone steps. It does not run prefill, sampling, frame
embedding, depth decoder or codec. Model loading is outside the timings;
cold includes graph construction/import. Synthetic KV is a latency test, not
a quality test. `HEARTMULA_BENCH_CONTEXT_OUTPUT=file` dumps logits and hidden
for all five steps as F32. Do not set `HEARTMULA_BENCH_CODES_INPUT` with it.

On the connected v81 device, existing Q8_0 package and existing DSP:

| Prefix | Existing warm backbone step | Experimental grouped attention |
| --- | --- | --- |
| 128 | 92.2–93.9 ms | not measured |
| 2251 | 532.4–576.9 ms | 124.9–145.2 ms |
| 2251 repeated pair | 535.7–606.8 ms | 123.5–124.6 ms |

The repeated pair's complete logits + hidden dumps matched byte-for-byte
(`cmp`, all five steps). This is component evidence, not full-generation
equivalence. A one-second AR A/B with the existing tags/lyrics completed but
codes differed; baseline nondeterminism must be checked before attributing
this to the new path. At this stage the optimization was opt-in. The
restricted default rollout below supersedes that initial setting.
No full-audio quality claim or overall AR speedup claim.

`HEARTMULA_HEXAGON_GROUPED_ATTN=1` enables the experimental path only for
HeartMuLa Hexagon cached single-token attention (backbone and depth decoder).
Query heads sharing a KV head are folded into the matmul query dimension;
K/V no longer need explicit head replication. Cache, scores and outputs stay
F32; mask is repeated across the grouped query dimension. CFG, sampling,
heads, context retention, prefill and other families are unchanged.

Source audit:

- `compute_backend_graph` validates every Hexagon op and directly executes
  the graph; AR does not use a CPU fallback scheduler. An unsupported op
  throws. This differs from diagnostic scheduler-based operation tests.
- Cached-step reads logits and hidden back to host each call; KV stays
  backend-resident between calls. Capacity growth exports/imports KV through
  host, which is a separate cold cost, not a transfer of the whole KV on
  every frame.
- Existing unfused attention processes capacity rather than valid length
  and explicitly repeats full K/V for GQA. The experiment removes replication,
  but does not remove masked-tail work or host transfers at cache growth.
- YuE2's restricted mixed-vocabulary head is not applicable: HeartMuLa uses
  separate codebook heads. This change targets GQA layout, not vocabulary.

Example (from the device diagnostic directory with libraries/model present):

```sh
LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. HEARTMULA_BENCH_CONTEXT=2251 \
  HEARTMULA_BENCH_CONTEXT_OUTPUT=baseline.bin \
  ./heartmula-context-test hexagon heartmula-q8_0.gguf /dev/null /dev/null 1 unused
# Repeat with HEARTMULA_HEXAGON_GROUPED_ATTN=1 and a different dump filename.
```

Q2–Q6 split-package loading is still unimplemented; neither
compatibility nor NPU speedup for those quantizations is established here.

## Restricted default rollout (2026-12-04)

**Enabled by default only for HeartMuLa Hexagon backbone cached single-token
attention with cache capacity >= 512 and GQA repeat <= 4.** The short-cache
backbone, depth decoder, prefill, CPU, Vulkan, codec, and other model families
keep their previous paths. No precision, CFG, heads, sampling or context
retention change. No new DSP binary is required.

`HEARTMULA_HEXAGON_GROUPED_ATTN=0` disables it for rollback/A/B.
`=1` explicitly opts the short backbone and depth decoder into further
diagnostics too (still restricted to repeats <= 4). Values other than `1`
disable it. Set the environment before model/graph construction.

Validation of the final implementation on the connected v81:

- `--attention CPU` and `--attention HTP0`: 48 cases each, batches 1/2/4,
  GQA repeats 1/2/3/4 (including this model's backbone=3, decoder=2),
  dimensions 64/128, capacities 1/7/128/2256. Masks include a large finite
  poisoned tail. The grouped output's maximum absolute error versus an
  independent FP64 softmax/dot reference was **8.59e-8** on HTP0.
  CPU baseline and grouped outputs were identical. Larger groups are
  deliberately left on the old path: folding them can cross the backend's
  HMX threshold and introduce F16 staging.
- A/B/A full-backbone probes at context 2251, batch 1 and 2: all logits and
  hidden states of five successive steps matched byte-for-byte.
- Additional batch=2 full-backbone A/Bs at contexts 511, 1023, 2047 also
  matched byte-for-byte (graph capacities 516, 1028, 2052).
- The exact rollout boundary, capacity 512 (context 507), matched byte-for-byte
  for batches 1 and 2 as well.
- Context 2251 with requested capacity 4096 (initial graph capacity 2379,
  including 128 generated slots) matched byte-for-byte as well.
- Final **default**, without an override, matched the original path at
  context 2251. Rollback `=0` matched it too. Warm step: default
  **121.8–141.8 ms**, rollback **529.9–552.2 ms** (cold/import excluded).
- A one-second AR smoke test of the final default completed 13 frames
  without running HeartCodec. Release APK and native diagnostics build.

The A/B/A matrix also found **pre-existing short-context instability**:
original-vs-original full outputs differed at contexts 1/128 and in the
depth decoder; original-vs-grouped differences were of similar scale.
A repeated one-second original AR also produced different codes.
The standalone HTP original-attention test disagreed with the FP64 reference
in 21 of 48 cases in the final run, while the grouped path passed all cases.
This does not by itself localize the cause or establish a perceptual defect;
do not silently treat the unstable original as an exact quality oracle.
Those short-context/depth paths are **not switched by default**.

Reproduction:

- `scripts/heartmula-grouped-regression.sh`: short same-input backbone and
  decoder A/B/A, separate processes, batch 1/2. Run from the prepared device
  directory; it never runs codec or generates a long track.
- `scripts/compare-heartmula-probes.py <artifact_directory>`: checks dump
  sizes/finiteness, reports bitwise equality, max error, relative RMS and
  median warm timing. Repeat dumps are optional for additional A/B cases.
- Optional probe controls: `HEARTMULA_BENCH_BATCH=1|2|3|4`,
  `HEARTMULA_BENCH_DECODER=1`, `HEARTMULA_BENCH_CAPACITY=N`.
  Decoder probes cover all seven output-head indices.
- Local logs/dumps: `build/reports/heartmula-grouped/`;
  release APK: `app/build/outputs/apk/release/app-release.apk`.

Remaining: localize short-path nondeterminism before widening default
coverage; profile KV growth transfers and masked-tail work. The observed
roughly 4x improvement is **backbone component latency at long context**,
not a measured 4x reduction of total AR or full-track time. No long audio
render or perceptual listening test was performed for this rollout.
