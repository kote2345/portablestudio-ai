#include <jni.h>
#include <atomic>
#include <string>
#include <vector>
#include <mutex>
#include <thread>
#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "audio-preview.h"

int yue_synth_main(int argc, char ** argv);
static std::atomic<bool> cancelled{false};
static AudioPreview preview;
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_YueEngine_setPreviewPath(JNIEnv * env, jclass, jstring path) {
    const char * value = env->GetStringUTFChars(path, nullptr);
    if (!value) return;
    preview.set(value);
    env->ReleaseStringUTFChars(path, value);
}
void yue_android_audio_chunk(const float * left, const float * right, int count, int offset, int total) {
    if (!cancelled.load()) preview.write(left, right, count, offset, total);
}
static std::mutex log_mutex;
static std::string log_tail;
bool ace_android_cancel(void *) { return cancelled.load(); }
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_YueEngine_cancel(JNIEnv *, jclass) { cancelled.store(true); }
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_YueEngine_setThreads(JNIEnv *, jclass, jint threads) {
    std::string value = std::to_string(threads);
    setenv("YUE_ANDROID_CPU_THREADS", value.c_str(), 1);
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_acestep_mobile_YueEngine_logTail(JNIEnv * env, jclass) {
    std::lock_guard<std::mutex> lock(log_mutex);
    return env->NewStringUTF(log_tail.c_str());
}
extern "C" JNIEXPORT jint JNICALL
Java_com_acestep_mobile_YueEngine_run(JNIEnv * env, jclass, jobjectArray argv, jstring logPath) {
    cancelled.store(false);
    std::vector<std::string> args;
    args.emplace_back("yue-synth");
    for (jsize i=0; i<env->GetArrayLength(argv); ++i) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(argv,i));
        if (!value) return -1;
        const char * chars=env->GetStringUTFChars(value,nullptr);
        if (!chars) { env->DeleteLocalRef(value); return -1; }
        args.emplace_back(chars);
        env->ReleaseStringUTFChars(value,chars);
        env->DeleteLocalRef(value);
    }
    bool htp = false;
    for (size_t i=1; i+1<args.size(); ++i)
        if (args[i]=="--device" && args[i+1].rfind("HTP",0)==0) htp=true;
    if (htp) {
        setenv("YUE_HEXAGON_HEAD_SLICES","1",1);
        setenv("YUE_NPU_CONVT_SHUFFLE","1",1);
    } else {
        unsetenv("YUE_HEXAGON_HEAD_SLICES");
        unsetenv("YUE_NPU_CONVT_SHUFFLE");
    }
    std::vector<char *> ptrs;
    for(auto & s:args) ptrs.push_back(&s[0]);
    const char * chars=env->GetStringUTFChars(logPath,nullptr);
    std::string path=chars ? chars : "";
    if(chars) env->ReleaseStringUTFChars(logPath,chars);
    { std::lock_guard<std::mutex> lock(log_mutex); log_tail.clear(); }
    int pipes[2]={-1,-1}, saved=-1; std::thread reader;
    if(pipe(pipes)==0) {
        fflush(stderr); saved=dup(STDERR_FILENO);
        if(saved>=0 && dup2(pipes[1],STDERR_FILENO)>=0) {
            close(pipes[1]); pipes[1]=-1;
            reader=std::thread([fd=pipes[0],path] {
                FILE * log=path.empty()?nullptr:fopen(path.c_str(),"ab");
                char buf[2048]; ssize_t n;
                while((n=read(fd,buf,sizeof(buf)))>0) {
                    if(log){fwrite(buf,1,n,log);fflush(log);}
                    std::lock_guard<std::mutex> lock(log_mutex);
                    for(ssize_t i=0;i<n;i++){unsigned char c=buf[i];if(c=='\n'||c=='\r')log_tail+='\n';else if(c>=32&&c<=126)log_tail+=char(c);}
                    if(log_tail.size()>12000)log_tail.erase(0,log_tail.size()-12000);
                }
                close(fd); if(log)fclose(log);
            });
        } else {
            if(saved>=0)close(saved); saved=-1;close(pipes[0]);close(pipes[1]);
        }
    }
    int result=-1;
    try { result=yue_synth_main(static_cast<int>(ptrs.size()),ptrs.data()); }
    catch(const std::exception & e) { fprintf(stderr,"YuE2 error: %s\n",e.what()); }
    catch(...) { fprintf(stderr,"YuE2 unknown native error\n"); }
    fflush(stderr);
    if(saved>=0){dup2(saved,STDERR_FILENO);close(saved);}
    if(reader.joinable())reader.join();
    return result;
}
