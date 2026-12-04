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
attention with cache capacity >= 512 and GQA repeat <= 4.** The attention of
the short-cache backbone, depth decoder and prefill, plus CPU, Vulkan, codec
and other model families, keeps its previous path. The separate head rollout
below does not widen this GQA change. No precision, CFG, sampling or context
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

## Cached F32 depth-decoder heads (2026-12-04)

Enabled by default for HeartMuLa Hexagon **only when `audio_head` is F32
and the requested storage is Native/F32**. `HEARTMULA_HEXAGON_CACHED_HEAD=0`
restores the previous implementation; `=1` explicitly enables it subject to
the same dtype guard. Configure before loading weights. CPU/Vulkan, codec,
other families, sampling/CFG and all seven output heads remain unchanged.

The package stores `audio_head` as `[7, 3072, 8197]`. The original graph
selects a whole 100,724,736-byte head with GET_ROWS and transposes it before
each projection. The same operation is repeated for seven heads per frame.
DSP profile of one warm depth step:

- GET_ROWS: about 3.6–3.9 ms.
- 101 MB transpose: about 17.3–18.1 ms.
- Actual F32 head MUL_MAT: about 1.4 ms.
- Complete depth cached step: about 28.7–29.7 ms.

New loading code transposes the bank once, in bounded row tiles, directly
into its final allocation; **it replaces the original bank, not an extra
persistent copy**. The source is decoded to F32 once during load. The
temporary source vector is released after upload. The inference bank has
the same F32 element count; per-step head gather/transpose workspaces vanish.
Seven small, reusable projection graphs use static views of the prepared
heads. Decoder hidden is already read by the existing API; the new head
graph uploads that small hidden, not the head weights.

Precision safeguard: physical bank `[3072,8197,1,7]` prevents automatic
F32->F16 tiled repacking; each projection uses a 2D **view** of that untiled
bank. Profiling confirms `f32 x f32`, `hvx-flat`, not a tiled F16 head.
`MUL_MAT_ID` was investigated but rejected: the existing backend does not
support its untiled F32 path. No shared backend/DSP changes were made.

Validation on v81:

- `HEARTMULA_BENCH_HEAD_ONLY=1`: all seven heads, batches 1/2/4, complete
  logits matched the original gather/transpose/projection byte-for-byte
  for identical hidden inputs. Cold/warm, batch changes, cache clearing,
  and workspace release/rebuild were exercised.
- Independent FP64 dots against eight original source rows per head
  (including vocabulary endpoints): worst relative RMS **3.54e-7**.
- Complete depth cached steps, including the new small graph:
  **8.5–10.1 ms**, versus about 29 ms originally.
- Three-second AR A/B/A (38 frames, codec skipped): original **13.864 s**,
  cached heads **6.836 s**, original repeat **11.690 s**.
- Final-default three-second AR against explicit rollback, with stage
  profiling: **7.231 s versus 12.767 s**. Median steady frame:
  **125.0 versus 274.5 ms**. Timings exclude asset/weight loading but include
  prompt prefill and graph cold costs.

Final warm median stage times per frame:

| Stage | Original heads | Cached heads |
| --- | ---: | ---: |
| Backbone (short context) | 66.04 ms | 66.52 ms |
| Decoder prefill | 28.17 ms | 7.77 ms |
| Six decoder cached steps, total | 174.66 ms | 44.51 ms |
| Codebook embeddings, total | 4.21 ms | 4.25 ms |
| Sampling, total | 0.91 ms | 0.89 ms |

The final default also preserved the existing long-context backbone probe's
entire logits/hidden dump byte-for-byte at context 2251. CPU decoder smoke
test with the cache-head override set passed (the override is ignored on CPU).
Native tests and release APK build successfully. These are short/component
tests; no multi-minute generation or listening test was performed. The
previous full-generation nondeterminism still prevents claiming identical
sampled codes across independent renders.

New diagnostic switch: `HEARTMULA_AR_PROFILE=1` logs per-frame CPU sampling,
embeddings, decoder prefill/steps and backbone timing; disabled otherwise.
Logs and codes for this round: `build/reports/heartmula-head-cache/`.

Additional rejected experiment: passing the original strided K directly to
the grouped matmul removed a copy and retained exact outputs/reference
agreement, but warmed backbone latency increased to about **195 ms** at
context 2251. It was removed, not enabled. Current long-context profiling
still attributes about 45 ms per backbone step to K/V layout copies
(roughly 18.5 ms K and 26.9 ms V); avoiding those copies needs a kernel/layout
solution, not merely deleting CONT. This and the remaining backbone/decoder
matrix work are the next significant targets. Q2–Q6 support remains separate
and unimplemented.

## Further investigation: scalar decode bias broadcast

The user's three-minute run log contains seven codec chunks and three flow
steps per chunk. The log has no timestamps, so it does **not** establish a
per-stage split of the reported 11:21. A separate fixed-code component probe
with three flow steps took 59.8 s including codec load; flow reached scalar
input at 10.0 s. A fixed-latent scalar-only profile took 53.7 s including
load; approximately 38.9 s on DSP was spent in explicit REPEAT operations,
mostly expanding convolution biases across very long time dimensions.

The optimization uses the
existing Hexagon scalar-per-channel ADD broadcast. The graph splits time
into bounded 16384-sample views and concatenates with a balanced tree,
because directly broadcasting an entire very wide row is not supported by
the HTP VTCM planner. It changes neither convolution nor bias arithmetic.
One fixed-latent scalar test completed in 15.6 s including load; Conv1d and
ConvTranspose1d scalar reference tests passed for T=9 and T=65541.

Enabled by default for Hexagon HeartCodec convolutions after same-input
validation: A/B/A/B fixed-latent scalar renders produced byte-for-byte
identical PCM across both implementations and repeats. Scalar tests,
including loading: old 52.6 and 57.2 s; new 15.6 and 15.3 s. A separate
final-default run also matched the baseline byte-for-byte (21.8 s including
6.98 s load). With the same cached codes, three-step full codec test took
31.2 s versus 59.8 s baseline, including load. The latter are separate runs,
not controlled thermal A/B/A and flow outputs can be nondeterministic; they
do not establish identical full-render audio or project the overall speedup.
Rollback: `HEARTMULA_HEXAGON_CONV_BIAS_BROADCAST=0` before graph creation.
No DSP binary change; CPU/Vulkan and other families are unaffected.
Neither a full song nor a listening test was run. Local raw evidence remains
in `/data/local/tmp/minimax-bench/codec-bias-*.log` and `.f32`.

### Balanced convolution chunk assembly

Long Hexagon Conv1d windows previously used a left-growing CONCAT chain,
copying the accumulated prefix on every append. The default now uses a
balanced tree, preserving chunk order and all convolution computations.
Rollback: `HEARTMULA_HEXAGON_BALANCED_CONV=0` before graph construction.
The same tree helper is reused for the already-balanced bias path.
CPU/Vulkan and other families are untouched.

Fixed-latent A/B/B comparison: original assembly 15.595 s total, scalar
input at 2.137 s (13.458 s scalar); balanced 13.555/13.447 s total, scalar
input at 2.074/1.681 s (11.481/11.766 s scalar). Full PCM matched the
previous original scalar baseline byte-for-byte, and matched the current
assembly rollback. Conv1d/ConvTranspose1d short/long reference probes passed.
This is about 13–15% less scalar execution time on the tested block, not
a measured full-track speedup.

### Apply Conv1d bias before chunk assembly

Hexagon Conv1d now adds each channel bias to bounded per-batch windows before
assembling long convolution outputs, avoiding a separate whole-output
split/bias/concat pass. Arithmetic, window overlap and chunk ordering remain
unchanged. Transposed convolutions retain the previous bias implementation.
Rollback: `HEARTMULA_HEXAGON_CHUNK_BIAS=0` before graph construction.

On identical saved latents: previous path 12.970 s including 1.455 s load
(11.515 s scalar); chunk-local bias 11.775/11.914 s including
1.823/1.522 s load (9.952/10.392 s scalar). All complete PCM dumps compared
byte-for-byte equal to the previous original baseline and the current
control. Final refactored/default implementation passed the component
Conv1d/ConvTranspose1d reference probes and full saved-latent PCM comparison.
Release APK builds; no full-track timing or listening test, no installation.
This adds about 10–14% scalar-stage improvement, not total-track improvement.

### Avoid copying already-contiguous batch slices

Current scalar profile: 9.806 s DSP total, CONT 4.520 s, CONCAT 1.510 s,
PAD 1.063 s, IM2COL 0.906 s, MUL_MAT 0.898 s, REPEAT 0.064 s.
Thus the previous REPEAT bottleneck is gone; layout movement now dominates.

Hexagon convolution batch slices now stay views if `ggml_is_contiguous`
confirms their layout, instead of making an unconditional CONT copy.
Noncontiguous slices and CPU/Vulkan retain their previous behavior.
Rollback: `HEARTMULA_HEXAGON_BATCH_VIEW=0` before graph construction.
Component Conv1d/ConvTranspose1d probes passed, full fixed-latent PCM
matched the previous baseline and the current rollback byte-for-byte.
Same-executable fixed-latent comparison: rollback scalar 10.145 s,
view 9.858/9.684 s (loading excluded), a modest 3–5% difference, not a
demonstrated major total-track improvement. Larger phase interleaves still
account for much of CONT time and need separate changes and validation.

### Transpose columns before phase interleave

Hexagon K=2*S transposed convolution now first materializes a full matrix
transpose of GEMM columns, then extracts/interleaves its two phases. This
replaces the especially expensive tiny-width gathers across a large stride.
The phase addition, padding/cropping, weights and arithmetic remain the same;
no F16 change or fused DSP kernel. It adds a full-size transposed intermediate,
so peak memory should be checked separately under device memory pressure.
Rollback: `HEARTMULA_HEXAGON_PHASE_TRANSPOSE=0`.

Conv1d/ConvTranspose1d reference probes passed, and full fixed-latent scalar
PCM matched both the older original baseline and the same-executable control
byte-for-byte. Optimized scalar timings: 9.078-1.350 = 7.728 s and
9.009-1.798 = 7.211 s; control 11.383-2.092 = 9.291 s.
Approximately 17–22% less scalar execution in these short tests, not total
track timing. CPU/Vulkan and other model families are unchanged. No full
song render, perceptual test or memory-pressure validation performed.

An independent experimental F32 AV kernel avoided the V transpose and passed
48 isolated attention checks (max absolute error to FP64 9.7e-8), but on a
full backbone test at 2251 it measured 123.6–126.6 ms versus
125.7–144.6 ms for the original path, while outputs changed due to reduction
order. It was removed; it is not a demonstrated speedup or quality match.
