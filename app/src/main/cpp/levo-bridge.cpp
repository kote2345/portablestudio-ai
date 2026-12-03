#include <jni.h>
#include <atomic>
#include <chrono>
#include <mutex>
#include <string>
#include <cstdio>
#include <unistd.h>
#include "levo.h"
#include "audio-preview.h"

static std::atomic<bool> cancelled{false};
static AudioPreview preview;
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_LevoEngine_setPreviewPath(JNIEnv * env, jclass, jstring path) {
    const char * value=env->GetStringUTFChars(path,nullptr);
    if(!value)return;
    preview.set(value);
    env->ReleaseStringUTFChars(path,value);
}
bool levo_android_preview_enabled() { return preview.enabled(); }
void levo_android_audio_chunk(const float * left,const float * right,int count,int offset,int total) {
    if(!cancelled.load())preview.write(left,right,count,offset,total);
}
static std::mutex lock;
static std::string status;
static std::chrono::steady_clock::time_point lastLog;
static std::string lastStage;
static void update(const std::string & value) {
    std::lock_guard<std::mutex> guard(lock); status = value;
    fprintf(stderr, "[LeVo] %s\n", value.c_str());fflush(stderr);
}
static void updateProgress(const std::string & stage, const std::string & detail) {
    std::lock_guard<std::mutex> guard(lock);
    status = stage + detail;
    const auto now = std::chrono::steady_clock::now();
    if (stage != lastStage || lastLog.time_since_epoch().count() == 0 ||
        now - lastLog >= std::chrono::seconds(1)) {
        fprintf(stderr, "[LeVo] %s\n", status.c_str());fflush(stderr);
        lastStage = stage;lastLog = now;
    }
}
static std::string text(JNIEnv * env, jstring value) {
    const char * p = env->GetStringUTFChars(value, nullptr);
    if (!p) throw std::runtime_error("Cannot read request");
    std::string result(p); env->ReleaseStringUTFChars(value, p); return result;
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_acestep_mobile_LevoEngine_smoke(JNIEnv * env, jclass) {
    try {
        const auto values = levo::backend_smoke(levo::backend_kind::cpu);
        if (values.size() != 4) throw std::runtime_error("Unexpected CPU smoke result");
        for (float value : values) if (value != 5.0f) throw std::runtime_error("CPU smoke mismatch");
        return env->NewStringUTF("CPU backend ready");
    } catch (const std::exception & e) { return env->NewStringUTF(e.what()); }
}
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_LevoEngine_cancel(JNIEnv *, jclass) { cancelled = true; }
extern "C" JNIEXPORT jstring JNICALL
Java_com_acestep_mobile_LevoEngine_status(JNIEnv * env, jclass) {
    std::lock_guard<std::mutex> guard(lock); return env->NewStringUTF(status.c_str());
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_acestep_mobile_LevoEngine_run(JNIEnv * env, jclass, jstring lm, jstring flow,
    jstring vae, jstring caption, jstring lyrics, jstring output, jstring logPath,
    jint seconds, jint steps, jlong seed, jfloat cfg, jfloat flowCfg, jfloat temperature, jint threads,
    jboolean npu,jstring npuPath) {
    cancelled = false;
    { std::lock_guard<std::mutex> guard(lock);lastStage.clear();lastLog={};status="Preparing"; }
    struct LogRedirect {
        int saved = -1;
        explicit LogRedirect(const std::string & path) {
            FILE * file=fopen(path.c_str(),"ab");
            if(file){fflush(stderr);saved=dup(STDERR_FILENO);
                if(saved>=0)dup2(fileno(file),STDERR_FILENO);fclose(file);}
        }
        ~LogRedirect(){fflush(stderr);if(saved>=0){dup2(saved,STDERR_FILENO);close(saved);}}
    };
    try {
        LogRedirect log(text(env, logPath));
        const std::string threadValue=std::to_string(threads);
        setenv("LEVO_ANDROID_CPU_THREADS",threadValue.c_str(),1);
        setenv("LEVO_ANDROID_VAE_CHUNK","64",1);
        if(npu){
            const std::string dir=text(env,npuPath);
            setenv("ADSP_LIBRARY_PATH",dir.c_str(),1);
            setenv("LEVO_ANDROID_DEVICE","HTP0",1);
        }else unsetenv("LEVO_ANDROID_DEVICE");
        fprintf(stderr,"[LeVo] CPU threads: %d\n",threads);
        fprintf(stderr,"[LeVo] Backend: %s\n",npu?"HTP0 + CPU fallback":"CPU");
        std::string out = text(env, output), tokens = out + ".tokens.npy";
        levo::generation_config g;
        g.model_path = text(env, lm); g.description = text(env, caption);
        g.lyrics = text(env, lyrics); g.duration_seconds = seconds;
        g.backend = levo::backend_kind::cpu; g.seed_present = true; g.seed = seed;
        g.cfg_scale = cfg;g.sampling.temperature=temperature;
        g.cancelled = [] { return cancelled.load(); };
        auto generated = levo::generate_tokens(g, [](const levo::generation_progress & p) {
            static const char * stages[] = {"Initializing CPU", "Loading LeLM", "Conditioning",
                "Prefill", "Generating tokens", "Tokens ready"};
            std::string detail;
            if(p.total_steps>0)detail=" · "+std::to_string(p.completed_steps)+"/"+std::to_string(p.total_steps);
            updateProgress(stages[static_cast<int>(p.stage)],detail);
        });
        if (cancelled) throw levo::operation_cancelled();
        levo::write_generation_artifact(tokens, generated, g);
        levo::render_config r;
        r.tokens_path = tokens; r.flow_model_path = text(env, flow);
        r.vae_model_path = text(env, vae); r.backend = levo::backend_kind::cpu;
        r.euler_steps = steps; r.seed = seed;
        r.cfg_scale=flowCfg;
        r.cancelled = [] { return cancelled.load(); };
        auto audio = levo::render_tokens_to_audio(r, [](const levo::render_progress & p) {
            static const char * stages[] = {"Loading tokens", "Initializing CPU", "Loading Flow",
                "Flow synthesis", "Releasing Flow", "Loading VAE", "Decoding audio",
                "Assembling audio", "Audio ready"};
            std::string detail;
            if(p.total_windows>0 && p.current_window>0)
                detail+=" · window "+std::to_string(p.current_window)+"/"+std::to_string(p.total_windows);
            if(p.total_steps>0)detail+=" · "+std::to_string(p.completed_steps)+"/"+std::to_string(p.total_steps);
            updateProgress(stages[static_cast<int>(p.stage)],detail);
        });
        if (cancelled) throw levo::operation_cancelled();
        if (audio.interleaved_stereo.empty()) throw std::runtime_error("Empty audio output");
        levo::write_render_wav(out, audio);
        update("Complete");
        return env->NewStringUTF("");
    } catch (const std::exception & e) { update(e.what()); return env->NewStringUTF(e.what()); }
}
