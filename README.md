<h1>
  <img src="app/src/main/res/drawable-nodpi/portable_icon.png" alt="" width="40" align="absmiddle">
  PortableStudio AI
</h1>

Generate music locally on your Android device with **ACE-Step 1.5**, including
the **XL** family, **YuE2**, **LeVo 2**, **MiniMax Music 3**, and **HeartMuLa**.
No generation server or account is required.

## Screenshots

<p align="center">
  <img src="pics/1.jpg" alt="PortableStudio AI screenshot 1" width="23%">
  <img src="pics/2.jpg" alt="PortableStudio AI screenshot 2" width="23%">
  <img src="pics/3.jpg" alt="PortableStudio AI screenshot 3" width="23%">
  <img src="pics/4.jpg" alt="PortableStudio AI screenshot 4" width="23%">
</p>

## Features

### ACE-Step 1.5

- Generate music from a text description, with lyrics or as an instrumental.
- Use an optional language model to plan generation.
- Create covers, repaint sections, and work with individual tracks.
- Customize duration, tempo, seed, sampling and generation settings.
- Use LoRA adapters.

### YuE2

- Generate music from a style description and lyrics.
- Choose full, melody or off planning modes; provide ABC notation.
- Customize duration, seeds, sampling and generation settings.
- Use LoRA adapters, including multiple adapters.
- Generate an ABC score separately, edit it with a notation preview, and use
  it for music generation.
- Transcribe an audio recording into an ABC score or melody, and extract
  semantic tokens for cover and continuation workflows.
- Import WAV, MP3 or FLAC audio, ABC scores, semantic-token CSV files, and
  JSON replay requests.
- Encode audio to latents and decode saved latents to WAV or MP3.
- Download or import optional MERT, SheetSage2 and tokenizer models.
  Transcription and tokenization require MERT and a corresponding model
  with matching quantization.

### LeVo 2

> **Experimental, testing only. Requires a device with at least 16 GB of RAM.**
> Generation is extremely slow, even on the NPU, and is not practical for
> everyday music generation on a phone.

- Generate music from a text description, with lyrics or as an instrumental.
- Choose Medium or Large LeLM models and matching Flow and VAE components.
- Customize duration, seed, sampling, CFG and Flow generation settings.
- Use CPU or Qualcomm Hexagon NPU.

### MiniMax Music 3

> **Experimental, testing only. Requires a device with at least 16 GB of RAM.**
> Generation is extremely slow, even on the NPU, and is not practical for
> everyday music generation on a phone.

- Generate music from a text description and lyrics.
- Select GGUF components for the language model, depth decoder, DiT and VAE.
- Customize duration, generation steps, seeds, LM and DiT CFG, and LM Top K.
- Select the compute backend and CPU thread count.

### HeartMuLa

- Generate music from style tags and lyrics.
- Download or import a compatible HeartMuLa GGUF package.
- Customize duration, generation steps, seed, temperature, LM Top K, and
  separate LM and HeartCodec CFG settings.
- Select the compute backend and CPU thread count.

### More

- Background generation and a built-in track library.
- Preview audio as it is generated, with a progressively drawn waveform.
- Download or import GGUF models and manage them on your device.
- English and Russian interface.
- Model weights are not included; download them through the app or import
  compatible GGUF files.

## Performance and compatibility

| Backend | Notes |
| --- | --- |
| CPU | Slow |
| GPU (Vulkan) | Unstable |
| NPU (Qualcomm Hexagon) | Recommended |

Tested on **Snapdragon 8 Gen 3**, **Snapdragon 8 Gen 5**,
**Snapdragon 8 Elite**, and **Snapdragon 8 Elite 5**.

Requires Android 9 or later and an arm64 device. Models can require several
gigabytes of storage and substantial memory; performance depends on the
device and selected model.

### Music Generation Performance

User-measured results and completed runs recovered from device logs.
All times use **minutes:seconds**. Time to first audio
preview is measured from the start of generation; generation time is the total
time to complete the track. Results may vary with device temperature and settings.

| Model | Hardware | Backend | Track duration | Steps | CFG scale | Generation time | Time to first audio preview |
| --- | --- | --- | --- | ---: | ---: | --- | --- |
| ACE-Step 1.5 Turbo Q8, without LM | Snapdragon 8 Elite Gen 5 | NPU | 3:00 | 4 | 1 | 1:25 | 0:36 |
| ACE-Step 1.5 Turbo Q8 + 0.6B Q8 LM | Snapdragon 8 Elite Gen 5 | NPU | 3:00 | 4 | 1 | 2:19 | 1:12 |
| ACE-Step 1.5 XL Turbo Q8, without LM | Snapdragon 8 Elite Gen 5 | NPU | 3:00 | 4 | 1 | 2:43 | Not recorded |
| YuE2 3B Q8, with full ABC score planning | Snapdragon 8 Elite Gen 5 | NPU | 3:00 | 4 | 1 | 5:30 | 4:55 |
| YuE2 3B Q8, without score planning | Snapdragon 8 Elite Gen 5 | NPU | 3:00 | 4 | 1 | 4:36 | 3:58 |
| HeartMuLa Q8 | Snapdragon 8 Elite Gen 5 | NPU | 3:00 | 4 | 1 | 6:38 | 5:58 |
| MiniMax Music 3, LM Q5_K_M + DiT Q4_K_M | Snapdragon 8 Elite Gen 5 | NPU | 0:05 | 3 | 1 | 0:54 | Not recorded |
| LeVo 2 Medium Q4_K_M + Flow Q4_K_M | Snapdragon 8 Elite Gen 5 | NPU | 2:01 | 3 | 1 | 33:13 | Not recorded |

## Building

Open the project in Android Studio with JDK 17, Android SDK 35, NDK 27,
and CMake 3.31.6. A Gradle wrapper is not included. Vulkan builds also
require the Vulkan SDK; on Windows, install MSVC and the Windows SDK.

The default build enables Hexagon and uses a local SDK path in
`app/build.gradle.kts`. Install a compatible Qualcomm Hexagon SDK and update
`HEXAGON_SDK_ROOT` for your machine, or set `ACESTEP_HEXAGON` to `OFF` to
build without the NPU backend.

The `vendor/` directory contains both engines and GGML with local Android
changes. Keep these snapshots rather than replacing them with upstream
checkouts. Third-party licenses are included alongside their components.

The release configuration uses a debug signing key for local installation;
configure your own release signing key before distributing an APK.

## Model licenses and attribution

Model weights have their own licenses, separate from this application and its
third-party code. Check the terms for the exact model and components you use,
especially before commercial use or redistribution.

- **ACE-Step 1.5:** The [official model card](https://huggingface.co/ACE-Step/Ace-Step1.5)
  lists the model license as MIT.
- **YuE2:** [YuE2-3B and VAE weights](https://huggingface.co/m-a-p/YuE2-3B/blob/main/LICENSE)
  are licensed under CC BY-NC 4.0. The authors also describe an
  [additional permission for individual creators](https://github.com/multimodal-art-projection/YuE/blob/main/MODEL_LICENSE),
  subject to its conditions.
- **LeVo 2:** [SongGeneration license](https://github.com/levo-demo/LeVo/blob/main/LICENSE)
  permits academic, research and educational use; commercial and production
  use are prohibited.
- **MiniMax Music 3:** See the
  [official model repository](https://huggingface.co/MiniMaxAI/MiniMax-Music3)
  for the model license and usage terms.
- **HeartMuLa:** See the
  [GGUF package model card](https://huggingface.co/themindstudio/HeartMuLa-GGUF)
  and the licenses of the original HeartMuLa and HeartCodec weights used
  in the selected package.

PortableStudio AI is an independent project and is not affiliated with the
teams behind these models.
