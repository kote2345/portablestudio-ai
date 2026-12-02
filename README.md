<h1>
  <img src="app/src/main/res/drawable-nodpi/portable_icon.png" alt="" width="40" align="absmiddle">
  PortableStudio AI
</h1>

Generate music locally on your Android device with **ACE-Step 1.5**, including
the **XL** family, and **YuE2**. No generation server or account is required.

## Screenshots

<p align="center">
  <img src="1.jpg" alt="PortableStudio AI screenshot 1" width="23%">
  <img src="2.jpg" alt="PortableStudio AI screenshot 2" width="23%">
  <img src="3.jpg" alt="PortableStudio AI screenshot 3" width="23%">
  <img src="4.jpg" alt="PortableStudio AI screenshot 4" width="23%">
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

### More

- Background generation and a built-in track library.
- Download or import GGUF models and manage them on your device.
- English and Russian interface.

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

## Models

### LeVo 2

An additional CPU-based workflow is available under **Models → LeVo 2**:
Medium/Large GGUF selection, LeLM + Flow + VAE downloads or imports,
lyrics or instrumental generation, background processing, and WAV output
to the shared library. See [LeVo 2 setup](docs/LEVO2.md).

LeVo's upstream license restricts its engine and models to academic,
research and educational use; commercial and production use are prohibited.

Models are not included in this repository. Download them through the app
or import compatible GGUF files. ACE-Step and YuE2 use separate model
components; use the matching VAE for each family. Check the model's license
before distributing its weights.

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
