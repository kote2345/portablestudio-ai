#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <exception>
#include <thread>
#include <unistd.h>
#include <cstdio>
#include <atomic>
#include <cstdlib>
#include <cmath>
#include <algorithm>
#include <cstdint>
#include "audio-preview.h"
#ifdef ACESTEP_HEXAGON
#include "ggml-hexagon.h"
#endif
static std::mutex engine_mutex;
static std::string adapters_path;
static std::string source_path;
static std::string reference_path;
static AudioPreview preview;
static const float * previewSource = nullptr;
static int previewSourceFrames = 0, previewRegionStart = 0, previewRegionEnd = 0;
void ace_android_preview_source(const float * source, int frames, int start, int end) {
    previewSource = source; previewSourceFrames = frames;
    previewRegionStart = start; previewRegionEnd = end;
}
static std::atomic<bool> cancelled{false};

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_setPreviewPath(JNIEnv * env, jclass, jstring path) {
    const char * value = env->GetStringUTFChars(path, nullptr);
    if (!value) return;
    std::lock_guard<std::mutex> lock(engine_mutex);
    preview.set(value);
    env->ReleaseStringUTFChars(path, value);
}

// Preview only: final output retains its original full-track normalization.
void ace_android_audio_chunk(const float * left, const float * right, int count, int offset, int total) {
    if (cancelled.load()) return;
    if (!previewSource) { preview.write(left, right, count, offset, total); return; }
    std::vector<float> l(left,left+count), r(right,right+count);
    for (int i=0;i<count;i++) {
        const int frame=offset+i;
        if (frame<previewSourceFrames && (frame<previewRegionStart || frame>=previewRegionEnd)) {
            l[i]=previewSource[(size_t)frame*2];
            r[i]=previewSource[(size_t)frame*2+1];
        }
    }
    preview.write(l.data(),r.data(),count,offset,total);
}

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_setReferencePath(JNIEnv * env, jclass, jstring path) {
    const char * value=env->GetStringUTFChars(path,nullptr);
    if(!value)return;
    std::lock_guard<std::mutex> lock(engine_mutex);
    reference_path=value;
    env->ReleaseStringUTFChars(path,value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_setSourcePath(JNIEnv * env, jclass, jstring path) {
    const char * value = env->GetStringUTFChars(path, nullptr);
    if (!value) return;
    std::lock_guard<std::mutex> lock(engine_mutex);
    source_path = value;
    env->ReleaseStringUTFChars(path, value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_setAdaptersPath(JNIEnv * env, jclass, jstring path) {
    const char * value=env->GetStringUTFChars(path,nullptr);
    if(!value)return;
    std::lock_guard<std::mutex> lock(engine_mutex);
    adapters_path=value;
    env->ReleaseStringUTFChars(path,value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_setNpuPath(JNIEnv * env, jclass, jstring path) {
    const char * value = env->GetStringUTFChars(path, nullptr);
    if (!value) return;
    std::lock_guard<std::mutex> lock(engine_mutex);
    setenv("ADSP_LIBRARY_PATH", value, 1);
    env->ReleaseStringUTFChars(path, value);
}

int ace_lm_main(int argc, char ** argv);
int ace_synth_main(int argc, char ** argv);
static std::mutex log_mutex;
static std::string log_tail;
static std::string log_path;
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_setLogPath(JNIEnv * env, jclass, jstring path) {
    const char * value = env->GetStringUTFChars(path, nullptr);
    if (!value) return;
    std::lock_guard<std::mutex> lock(engine_mutex);
    log_path = value;
    env->ReleaseStringUTFChars(path, value);
}
bool ace_android_cancel(void *) { return cancelled.load(); }

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_cancel(JNIEnv *, jclass) { cancelled.store(true); }

extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_Engine_prepare(JNIEnv *, jclass) { cancelled.store(false); }

extern "C" JNIEXPORT jstring JNICALL
Java_com_acestep_mobile_Engine_logTail(JNIEnv * env, jclass) {
    std::lock_guard<std::mutex> lock(log_mutex);
    return env->NewStringUTF(log_tail.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_acestep_mobile_Engine_run(JNIEnv * env, jclass, jstring models, jstring request, jboolean synth, jint threads, jstring device, jint flags, jint nodes, jint chunk, jint overlap) {
    std::lock_guard<std::mutex> lock(engine_mutex);
    if (cancelled.load()) return -2;
    std::string thread_count = std::to_string(threads);
    setenv("ACESTEP_ANDROID_THREADS", thread_count.c_str(), 1);
    const char * m = env->GetStringUTFChars(models, nullptr);
    const char * r = env->GetStringUTFChars(request, nullptr);
    const char * d = env->GetStringUTFChars(device, nullptr);
    if (!m || !r || !d) {
        if (m) env->ReleaseStringUTFChars(models, m);
        if (r) env->ReleaseStringUTFChars(request, r);
        if (d) env->ReleaseStringUTFChars(device, d);
        return -1;
    }
    const bool vulkan = std::string(d).find("Vulkan") == 0;
    const bool hexagon = std::string(d).find("HTP") == 0;
    if (hexagon) {
        setenv("ACE_HEXAGON_MLP_SCALE", "1", 1);
        setenv("ACE_NPU_CONVT_SHUFFLE", "1", 1);
#ifdef ACESTEP_HEXAGON
        ggml_backend_hexagon_reg();
#endif
    } else {
        unsetenv("ACE_HEXAGON_MLP_SCALE");
        unsetenv("ACE_NPU_CONVT_SHUFFLE");
    }
    if (vulkan && (flags & 8)) setenv("ACE_VULKAN_FLASH_ATTENTION", "1", 1);
    else unsetenv("ACE_VULKAN_FLASH_ATTENTION");
    if (!vulkan) {
        setenv("ACE_CPU_FAST_ATTENTION", "1", 1);
        unsetenv("GGML_VK_DISABLE_ASYNC");
        unsetenv("GGML_VK_DISABLE_FUSION");
        unsetenv("GGML_VK_DISABLE_INTEGER_DOT_PRODUCT");
        unsetenv("GGML_VK_MAX_NODES_PER_SUBMIT");
    } else {
        unsetenv("ACE_CPU_FAST_ATTENTION");
        // Conservative profile from the other Android port. This is a driver
        // workaround, not a guarantee of compatibility with every Adreno.
        if (flags & 1) unsetenv("GGML_VK_DISABLE_ASYNC"); else setenv("GGML_VK_DISABLE_ASYNC", "1", 1);
        if (flags & 2) unsetenv("GGML_VK_DISABLE_FUSION"); else setenv("GGML_VK_DISABLE_FUSION", "1", 1);
        if (flags & 4) unsetenv("GGML_VK_DISABLE_INTEGER_DOT_PRODUCT"); else setenv("GGML_VK_DISABLE_INTEGER_DOT_PRODUCT", "1", 1);
        setenv("GGML_VK_MAX_NODES_PER_SUBMIT", std::to_string(nodes).c_str(), 1);
    }
    std::vector<std::string> args = {synth ? "ace-synth" : "ace-lm", "--models", m, "--request", r,
                                      "--device", d};
    if (synth && !adapters_path.empty()) args.insert(args.end(), {"--adapters", adapters_path});
    if (synth && !source_path.empty()) args.insert(args.end(), {"--src-audio", source_path});
    if (synth && !reference_path.empty()) args.insert(args.end(), {"--ref-audio", reference_path});
    if (vulkan) {
        if (!(flags & 8)) args.push_back("--no-fa");
        if (!(flags & 16)) args.push_back("--no-batch-cfg");
        if (synth) {
            // Smaller tiles reduce peak VAE activation memory and GPU job time.
            args.insert(args.end(), {"--vae-chunk", std::to_string(chunk), "--vae-overlap", std::to_string(overlap)});
        }
    }
    std::vector<char *> argv;
    if (hexagon && synth)
        args.insert(args.end(), {"--vae-chunk", "128", "--vae-overlap", "16"});
    if (hexagon && !synth)
        args.insert(args.end(), {"--max-seq", "4096"});
    for (auto & s : args) argv.push_back(&s[0]);
    {
        std::lock_guard<std::mutex> log_lock(log_mutex);
        log_tail.clear();
    }
    // Capture the upstream CLI's stderr so the UI can show live progress.
    // Retain only printable ASCII: arbitrary prompt bytes are not valid JNI
    // modified UTF-8, and should not be exposed in the progress display.
    int pipes[2] = {-1, -1};
    int saved_stderr = -1;
    std::thread reader;
    if (pipe(pipes) == 0) {
        fflush(stderr);
        saved_stderr = dup(STDERR_FILENO);
        if (saved_stderr >= 0 && dup2(pipes[1], STDERR_FILENO) >= 0) {
            close(pipes[1]); pipes[1] = -1;
            reader = std::thread([fd = pipes[0]] {
                FILE * log = log_path.empty() ? nullptr : fopen(log_path.c_str(), "ab");
                char data[1024];
                ssize_t n;
                while ((n = read(fd, data, sizeof(data))) > 0) {
                    if (log) { fwrite(data, 1, n, log); fflush(log); }
                    std::lock_guard<std::mutex> log_lock(log_mutex);
                    for (ssize_t i = 0; i < n; ++i) {
                        unsigned char c = static_cast<unsigned char>(data[i]);
                        if (c == '\r' || c == '\n') log_tail.push_back('\n');
                        else if (c >= 32 && c <= 126) log_tail.push_back(static_cast<char>(c));
                    }
                    if (log_tail.size() > 6000) log_tail.erase(0, log_tail.size() - 6000);
                }
                close(fd);
                if (log) fclose(log);
            });
        } else {
            if (saved_stderr >= 0) close(saved_stderr);
            saved_stderr = -1;
            close(pipes[0]); close(pipes[1]);
        }
    }
    int result = -1;
    fprintf(stderr, "[Android] device=%s threads=%d flags=%d nodes=%d vae_chunk=%d overlap=%d\n",
            d, threads, flags, nodes, chunk, overlap);
    try { result = synth ? ace_synth_main((int) argv.size(), argv.data()) : ace_lm_main((int) argv.size(), argv.data()); }
    catch (const std::exception & e) {
        fprintf(stderr, "\n[Android JNI] Native exception: %s\n", e.what());
        result = -1;
    }
    catch (...) {
        fprintf(stderr, "\n[Android JNI] Unknown native exception\n");
        result = -1;
    }
    if (saved_stderr >= 0) {
        fflush(stderr);
        dup2(saved_stderr, STDERR_FILENO);
        close(saved_stderr);
        reader.join();
    }
    env->ReleaseStringUTFChars(models, m);
    env->ReleaseStringUTFChars(request, r);
    env->ReleaseStringUTFChars(device, d);
    return result;
}
