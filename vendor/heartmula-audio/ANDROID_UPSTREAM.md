# HeartMuLa Android port

Selected HeartMuLa, HeartCodec and required framework sources from
https://github.com/0xShug0/audio.cpp at
`623fc1545f80da192d6e0a6879af6b79d730b2a0`.

The upstream license is preserved in `LICENSE`. Model weights are not included.
The port uses the application's existing GGML rather than replacing it.

Integration is in progress. The diagnostic build target is not packaged or
advertised as a working engine until native execution has been validated.

Android adaptation:

- Precision uses the application's native `ggml_prec_set_acc` API; no macro
  compatibility layer or second GGML copy.
- Shared GGML exposes `ggml_round_bf16` and F32 singleton-lane
  `ggml_rope_interleaved_pairs` as compositions of existing operations.
  Existing operation IDs and kernels are unchanged.
- Only the SiLU/LeakyReLU and 1D convolution implementations required by this
  model are retained. Transposed convolution uses F32 GEMM + COL2IM on CPU and
  Vulkan. Hexagon's K=2*S path uses interleaving and overlap-add, avoiding the
  experimental COL2IM kernel. Large NPU convolutions use overlapping input
  windows and disjoint output blocks.
- The prefill causal mask uses FILL + TRI + ADD.
- Named backend implementations, TQ2_1 and unsupported backend-specific
  lowering options are explicitly rejected, never silently substituted.
- Eighteen unused framework source files, 29 unreachable headers and duplicate
  GGML headers were removed. CMake lists sources explicitly.

`heartmula-native-test` compiles and links the generator and codec. On the
connected Android device, CPU, Vulkan and Hexagon-with-CPU-fallback pass deterministic
RoPE, BF16, causal-mask, batched Conv1d and ConvTranspose1d tests with zero
maximum error on the test inputs. BF16 casts fall back to CPU; RoPE arithmetic
and the mask are assigned to Hexagon. This is not a full-model test.
Batch slices are materialized before convolutions to satisfy Vulkan alignment.

The header of `themindstudio/HeartMuLa-GGUF/heartmula-q8_0.gguf` identifies the
recommended `HeartMuLa-oss-3B-happy-new-year` checkpoint and includes the
tokenizer/config resources and both `mula_weights`/`codec_weights` tensor
sources.

Full CPU smoke test: the verified Q8_0 package generated 63 frames and 483840
interleaved samples (5.04 seconds, stereo 48 kHz). AR elapsed time was 28.322 s;
this excludes loading and codec time. PCM was finite, RMS 0.065732755, peak
0.30202925, with no samples outside [-1, 1]. Listening/quality comparison is
still pending.

Hexagon integration exposed its missing tensor memset callback during KV-cache
initialization. The shared backend now implements synchronized bounded partial
memset; the standalone operation test checks preservation of surrounding bytes.
The production Hexagon path is not yet validated end to end.

Further Hexagon work:

- F32 cached attention uses the existing unfused path; no F16 KV conversion.
- Build contexts now carry the actual backend instead of defaulting to CPU.
- COS and F32 ROUND are appended DSP operations, without renumbering old ones.
  COS test max absolute error: 3.27826e-7; ROUND half-integer cases match CPU.
- REPEAT retains its ordinary-memory path and uses DMA64 copies for extended
  tensors instead of returning NO_SUPPORT.
- Host support validation remains enabled for Hexagon to reject unsupported
  operations before DSP submission.

The codec produced finite 5.04-second PCM on Hexagon with the experimental
COL2IM test path. On identical codes versus CPU its cosine was 0.99145565,
relative RMS difference 13.097%, so fidelity is **not** signed off.
Isolating scalar decoding with identical input latents gave cosine
0.999999914 and relative RMS difference 0.04218%. Flow is being isolated next.
These are numerical tests, not listening/quality approval or timing benchmarks.

Current integration:

- Full Hexagon generation without experimental flags passed: AR 18.519 s,
  codec including load 70.259 s, 483840 finite interleaved samples, 48 kHz.
  Waveform RMS 0.051538557, peak 0.2983043. Scalar overlap-add output is
  byte-identical to experimental COL2IM on identical captured latents.
- HVX-only Flow did not improve agreement with CPU (relative RMS 5.162%).
  The F32-attention experiment also did not help and was removed.
- CPU quantized output is not an exact numerical reference: one Flow Q8_0
  projection, sampled against dequantized weights and FP64 dot products,
  measured relative RMS error 0.236693% on CPU and 0.0385147% on Hexagon.
  This does not establish overall perceptual quality.
- Vulkan full Flow failed with ErrorDeviceLost on Adreno 840; UI warns before
  using this unvalidated mode.
- JNI, WAV output, progress, cancellation, unified model catalog/picker,
  download/import, generation form, RU/EN, library metadata, form restore,
  WavePlayer and export are integrated. JNI cancellation returned code 2.
- Shared picker rows and log-tail reading are also used by MiniMax.
- APK builds. Visual verification is blocked by the device lock screen.
- MiniMax regression with rebuilt DSP: LM output SHA-256 unchanged and depth
  codes unchanged at CFG 1.5.

Pending: successful JNI full-generation result, visual RU/EN verification,
listening comparison and longer-duration memory validation.

UI integration must reuse MainActivity's modelChoice, modelAction,
setSelectedModelSummary, startModelDownload, generationField, backendOptions,
EngineConsole and WavePlayer. Do not introduce independent colors, spacing,
download handling or console implementations. All visible strings require
Russian and English variants.
