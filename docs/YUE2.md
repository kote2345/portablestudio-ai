# YuE2 Android integration

Status: experimental standalone build only; not exposed in the APK.

Source: https://github.com/ServeurpersoCom/yue2.cpp
Checked-out release reports `e646d52` (2026-11-17).
GGML submodule: `ef4555b7aede4467a5de803b103615e0a5f30dd8`.

## Confirmed

- NDK 27, Android API 28, ARM64, static C++ runtime.
- CPU `yue-plan` and `yue-synth` compile.
- `yue-synth --help` runs on the connected SM8850.
- Vulkan `yue-plan` and `yue-synth` compile using the existing patched
  ACE-Step GGML tree and Vulkan SDK 1.4.350.0.
- Vulkan-linked `yue-synth` launches on the phone; a missing-model negative
  test exits at tokenizer loading as expected. This does not test GPU kernels.
- The phone's models directory contains ACE-Step weights only.
- No model weights downloaded, no generation or Hexagon tests yet.

## Integration constraints

- Separate model family, not an ACE-Step LM/DiT replacement.
- Backbone and YuE2 VAE must be selected together; ACE-Step VAE is incompatible.
- YuE2 requests use `style`, `lyrics`, `cot` (`full`, `melody`, `off`),
  `duration`, separate `lm_seed`/`seed`, and `steps`.
- Symbolic planning, semantic autoregression, flow matching and VAE have
  different progress and cancellation requirements.
- Keep separate native translation units/libraries: both engines define
  similarly named request/model-store symbols.
- Wire cancellation before enabling long runs in the app.
- Validate a short audio render and memory usage before claiming support.
- Read the upstream model license before distributing weights or presenting
  commercial-use claims.

Next: finish Vulkan compilation, enumerate the phone GPU, then add isolated
JNI integration and family-aware model selection without changing ACE-Step.

## Hexagon placement diagnostic (SM8850)

- Two-second Q5 test: LM's quantized `lm_head` view was assigned to CPU;
  NAR graph to HTP0; VAE alternated HTP0 with CPU SIN and COL2IM_1D.
- Experimental `YUE_HEXAGON_HEAD_SLICES=1` caches a separate quantized
  head window. HTP0 then runs logits MUL_MAT instead of CPU. The test's
  50 semantic tokens were identical to the original HTP0 run; semantic
  stage was 2.1 s versus 3.1 s in a separate earlier run.
- Not yet validated for full-score mode, long context, repeated requests,
  memory pressure, other models, or compared under controlled thermal state.
  The option is not enabled by default in the APK.
- VAE operations remain unmodified. `htp/hvx-sin-cos.h` contains an HVX
  sine approximation worth testing, but its accuracy and supported input
  range must be verified before using it for generated audio.

### Experimental VAE SIN (not enabled)

- `GGML_HEXAGON_EXPERIMENTAL_SIN=1` selects the experimental HTP opcode;
  host and DSP skeleton must be built from the same modified sources.
- On the same 2-second replay, output versus baseline HTP replay had
  correlation 0.9999998 and RMSE 0.0000494 (16-bit PCM).
- The vector version took 1.331 s for VAE versus 0.822 s in the earlier
  baseline, and scalar SIN took 1.669 s. Single runs are not a benchmark,
  but they do not justify enabling this path.
- COL2IM_1D remains on CPU; long-song performance and sine error bounds
  across actual activations have not been established.
