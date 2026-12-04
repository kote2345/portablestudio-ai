#include <jni.h>
#include <yyjson.h>
#include "engine/models/heartmula/generator.h"
#include "engine/framework/core/execution_context.h"
#include <atomic>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unistd.h>

namespace {
std::atomic<bool> cancelled{false};
std::mutex operation;
void require(bool value, const char * message) {
    if (!value) throw std::runtime_error(message);
}
struct LogFile {
    FILE * file = nullptr;
    int saved = -1;
    explicit LogFile(const char * path) {
        file = fopen(path, "ab");
        require(file != nullptr, "Could not open engine log");
        fflush(stderr);
        saved = dup(STDERR_FILENO);
        if (saved < 0 || dup2(fileno(file), STDERR_FILENO) < 0) {
            if (saved >= 0) close(saved);
            fclose(file); file = nullptr; saved = -1;
            throw std::runtime_error("Could not redirect engine log");
        }
    }
    ~LogFile() {
        fflush(stderr);
        if (saved >= 0) { dup2(saved, STDERR_FILENO); close(saved); }
        if (file) fclose(file);
    }
};
void write_wav(const std::string & path, const std::vector<float> & samples, int rate) {
    require(!samples.empty() && samples.size() % 2 == 0 && samples.size() < UINT32_MAX / 2 - 36,
        "Invalid PCM output size");
    require(access(path.c_str(), F_OK) != 0, "Output file already exists");
    const auto temporary = path + ".part";
    require(access(temporary.c_str(), F_OK) != 0, "Temporary output already exists");
    std::unique_ptr<FILE, decltype(&fclose)> file(fopen(temporary.c_str(), "wb"), fclose);
    require(file != nullptr, "Could not create WAV");
    auto bytes = [&](const void * value, size_t size) { require(fwrite(value, 1, size, file.get()) == size, "WAV write failed"); };
    auto u16 = [&](uint16_t v) { const uint8_t b[] = {(uint8_t)v, (uint8_t)(v >> 8)}; bytes(b, 2); };
    auto u32 = [&](uint32_t v) { const uint8_t b[] = {(uint8_t)v, (uint8_t)(v >> 8), (uint8_t)(v >> 16), (uint8_t)(v >> 24)}; bytes(b, 4); };
    try {
        bytes("RIFF", 4); u32(36 + (uint32_t)samples.size() * 2); bytes("WAVEfmt ", 8);
        u32(16); u16(1); u16(2); u32(rate); u32(rate * 4); u16(4); u16(16);
        bytes("data", 4); u32((uint32_t)samples.size() * 2);
        int16_t block[4096];
        for (size_t start = 0; start < samples.size(); start += 4096) {
            require(!cancelled.load(), "Generation cancelled");
            const size_t count = std::min<size_t>(4096, samples.size() - start);
            for (size_t i = 0; i < count; ++i) {
                const float value = samples[start + i];
                require(std::isfinite(value), "Nonfinite PCM output");
                block[i] = (int16_t)std::lrint(std::max(-1.f, std::min(1.f, value)) * 32767.f);
            }
            bytes(block, count * sizeof(int16_t));
        }
        require(fflush(file.get()) == 0, "Could not flush WAV");
        require(fclose(file.release()) == 0, "Could not close WAV");
        require(access(path.c_str(), F_OK) != 0 && rename(temporary.c_str(), path.c_str()) == 0, "Could not save WAV");
    } catch (...) {
        file.reset(); unlink(temporary.c_str()); throw;
    }
}
void generate(yyjson_val * root) {
    namespace hm = engine::models::heartmula;
    auto text = [&](const char * key) {
        const char * value = yyjson_get_str(yyjson_obj_get(root, key));
        require(value != nullptr, "Missing string request field");
        return std::string(value);
    };
    auto number = [&](const char * key) {
        auto value = yyjson_obj_get(root, key);
        require(yyjson_is_num(value), "Missing numeric request field");
        const double result = yyjson_get_num(value);
        require(std::isfinite(result), "Nonfinite request value");
        return result;
    };
    const auto model_path = text("model"), output_path = text("output");
    require(access(output_path.c_str(), F_OK) != 0, "Output file already exists");
    const auto device = text("backend");
    require(device == "CPU" || device == "Vulkan0" || device == "HTP0", "Unknown backend");
    const auto backend = device == "HTP0" ? engine::core::BackendType::Hexagon :
        device == "Vulkan0" ? engine::core::BackendType::Vulkan : engine::core::BackendType::Cpu;
    const int threads = (int)number("threads");
    require(threads > 0 && threads <= 256, "Invalid CPU thread count");
    hm::HeartMuLaPromptRequest request;
    request.tags = text("tags"); request.lyrics = text("lyrics");
    request.options.duration_seconds = (float)number("duration");
    request.options.temperature = (float)number("temperature");
    request.options.top_k = (int64_t)number("top_k");
    request.options.guidance_scale = (float)number("cfg");
    request.options.num_inference_steps = (int64_t)number("steps");
    request.options.codec_guidance_scale = (float)number("codec_cfg");
    auto seed_value = yyjson_obj_get(root, "seed");
    require(yyjson_is_uint(seed_value) || (yyjson_is_sint(seed_value) && yyjson_get_sint(seed_value) >= 0), "Invalid seed");
    const uint64_t seed = yyjson_get_uint(seed_value);
    require(request.options.duration_seconds >= 1 && request.options.duration_seconds <= 240 &&
        request.options.temperature > 0 && request.options.guidance_scale > 0 &&
        request.options.codec_guidance_scale > 0 && request.options.top_k > 0 &&
        request.options.num_inference_steps >= 1 && request.options.num_inference_steps <= 200 &&
        !request.lyrics.empty(), "Invalid generation parameters");
    fprintf(stderr, "[HeartMuLa] Loading package · %s · seed %llu\n", device.c_str(), (unsigned long long)seed);
    auto assets = hm::load_heartmula_assets(model_path);
    require(request.options.top_k <= assets->mula_config.audio_vocab_size, "Top K exceeds audio vocabulary");
    require(!cancelled.load(), "Generation cancelled");
    hm::HeartMuLaTextTokenizer tokenizer(assets);
    hm::HeartMuLaGeneratedFrames frames;
    {
        hm::HeartMuLaWeightsRuntime model(assets, backend, 0, threads,
            32ull << 20, 64ull << 20, 64ull << 20, 64ull << 20,
            32ull << 20, 32ull << 20, 32ull << 20);
        frames = hm::generate_heartmula_frames(request, tokenizer, model, seed,
            [](int64_t frame, int64_t total) {
                fprintf(stderr, "[AR] Frame %lld/%lld\n", (long long)frame, (long long)total);
                return !cancelled.load();
            });
    }
    require(!cancelled.load(), "Generation cancelled");
    fprintf(stderr, "[HeartCodec] Loading decoder\n");
    engine::core::ExecutionContext execution({backend, 0, threads});
    engine::codecs::HeartCodecRuntimeOptions runtime_options;
    runtime_options.scalar_input_observer = [](const std::vector<float> &, int64_t, int64_t) {
        require(!cancelled.load(), "Generation cancelled");
        fprintf(stderr, "[VAE] Decoding audio\n");
    };
    engine::codecs::HeartCodecRuntime codec(assets->codec_weights, execution, assets->codec_config, runtime_options);
    engine::codecs::HeartCodecDecodeOptions options;
    options.num_inference_steps = request.options.num_inference_steps;
    options.guidance_scale = request.options.codec_guidance_scale;
    options.progress = [](int64_t step, int64_t total) {
        fprintf(stderr, "[DiT] Step %lld/%lld\n", (long long)step, (long long)total);
        return !cancelled.load();
    };
    std::unique_ptr<FILE, decltype(&fclose)> preview(nullptr, fclose);
    if (auto value = yyjson_obj_get(root, "preview"); yyjson_is_str(value)) {
        const std::string path = std::string(yyjson_get_str(value)) + ".0";
        preview.reset(fopen(path.c_str(), "wb"));
        if (preview) {
            options.preview = [&](const float * left, const float * right, int64_t count, int64_t total) {
                if (ftell(preview.get()) == 0) {
                    uint64_t frames = (uint64_t)total;
                    fwrite(&frames, sizeof(frames), 1, preview.get());
                }
                for (int64_t i = 0; i < count && !cancelled.load(); ++i) {
                    float l = std::isfinite(left[i]) ? left[i] : 0;
                    float r = std::isfinite(right[i]) ? right[i] : 0;
                    int16_t pcm[2] = {
                        (int16_t)std::lrint(std::max(-1.f,std::min(1.f,l)) * 16383.f),
                        (int16_t)std::lrint(std::max(-1.f,std::min(1.f,r)) * 16383.f)};
                    if (fwrite(pcm,sizeof(pcm),1,preview.get()) != 1) break;
                }
                fflush(preview.get());
            };
        }
    }
    auto audio = codec.detokenize_codes(frames.codes, frames.frames, frames.codebooks, options, seed,
        frames.codec_randn_philox_offset, frames.codec_randn_call_offset_blocks);
    write_wav(output_path, audio.values, assets->codec_config.sample_rate);
    fprintf(stderr, "[HeartMuLa] Complete\n");
}
}
extern "C" JNIEXPORT void JNICALL Java_com_acestep_mobile_HeartMuLaEngine_cancel(JNIEnv *, jclass) {
    cancelled.store(true);
}
extern "C" JNIEXPORT jint JNICALL Java_com_acestep_mobile_HeartMuLaEngine_runNative(
    JNIEnv * env, jclass, jbyteArray input, jstring log_path) {
    std::lock_guard<std::mutex> guard(operation);
    cancelled.store(false);
    if (!input || !log_path) return 1;
    const char * path = env->GetStringUTFChars(log_path, nullptr);
    if (!path) return 1;
    std::string path_copy(path); env->ReleaseStringUTFChars(log_path, path);
    try {
        LogFile log(path_copy.c_str());
        try {
            const jsize length = env->GetArrayLength(input);
            require(length > 0 && length <= 2 * 1024 * 1024, "Invalid request size");
            std::string json((size_t)length, '\0');
            env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte *>(json.data()));
            require(!env->ExceptionCheck(), "Could not read request");
            std::unique_ptr<yyjson_doc, decltype(&yyjson_doc_free)> doc(
                yyjson_read(json.data(), json.size(), 0), yyjson_doc_free);
            require(doc != nullptr && yyjson_is_obj(yyjson_doc_get_root(doc.get())), "Invalid request JSON");
            generate(yyjson_doc_get_root(doc.get()));
            return 0;
        } catch (const std::exception & e) {
            fprintf(stderr, "[HeartMuLa] %s\n", e.what());
            return cancelled.load() ? 2 : 1;
        }
    } catch (...) { return 1; }
}
