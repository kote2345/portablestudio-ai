#include <jni.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "audio-preview.h"

int mm_synth_main(int,char **);
std::atomic<bool> minimax_android_cancelled{false};
static std::mutex operation;
static AudioPreview preview;
static int preview_frames = 0;
// The shared Android preview player consumes 48 kHz interleaved PCM.
// Resample only the preview; final MiniMax audio remains at its native 44.1 kHz.
void minimax_android_preview(const float * audio,int frames,int total,bool first,bool last) {
    if(!preview.enabled())return;
    if(first)preview_frames=0;
    int end=(int)((int64_t)(last?frames:std::max(0,frames-1))*48000/44100);
    int count=end-preview_frames;
    if(count<=0)return;
    std::vector<float> left(count),right(count);
    for(int n=0;n<count;n++){
        double pos=(double)(preview_frames+n)*44100/48000;
        int i=(int)pos,j=std::min(i+1,frames-1);float a=(float)(pos-i);
        left[n]=audio[i*2]*(1-a)+audio[j*2]*a;
        right[n]=audio[i*2+1]*(1-a)+audio[j*2+1]*a;
    }
    preview.write(left.data(),right.data(),count,preview_frames,
        (int)((int64_t)total*48000/44100));
    preview_frames=end;
}
extern "C" JNIEXPORT void JNICALL
Java_com_acestep_mobile_MiniMaxEngine_cancel(JNIEnv *,jclass) {
    minimax_android_cancelled.store(true);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_acestep_mobile_MiniMaxEngine_run(JNIEnv * env,jclass,jobjectArray input,jstring log,jint threads) {
    std::lock_guard<std::mutex> lock(operation);
    minimax_android_cancelled.store(false);
    setenv("MM3_ANDROID_THREADS",std::to_string(threads).c_str(),1);
    std::vector<std::string> args{"mm-synth"};
    for(jsize i=0;i<env->GetArrayLength(input);i++) {
        auto value=static_cast<jstring>(env->GetObjectArrayElement(input,i));
        if(!value)return -1;
        const char * text=env->GetStringUTFChars(value,nullptr);
        if(!text){env->DeleteLocalRef(value);return -1;}
        args.emplace_back(text);
        env->ReleaseStringUTFChars(value,text);env->DeleteLocalRef(value);
    }
    preview.set("");
    for(size_t i=1;i+1<args.size();i++){
        if(args[i]=="--android-preview"){
            preview.set(args[i+1]);
            args.erase(args.begin()+i,args.begin()+i+2);
            break;
        }
    }
    const char * path=env->GetStringUTFChars(log,nullptr);
    if(!path)return -1;
    FILE * file=fopen(path,"ab");
    env->ReleaseStringUTFChars(log,path);
    if(!file)return -1;
    fflush(stderr);
    int saved=dup(STDERR_FILENO);
    if(saved<0 || dup2(fileno(file),STDERR_FILENO)<0) {
        if(saved>=0)close(saved);
        fclose(file);return -1;
    }
    std::vector<char *> argv;
    for(auto & arg:args)argv.push_back(arg.data());
    bool npu=false;
    for(size_t i=1;i+1<args.size();i++)
        if(args[i]=="--device" && args[i+1].rfind("HTP",0)==0)npu=true;
    if(npu)setenv("MM3_NPU_CONVT_SHUFFLE","1",1);
    else unsetenv("MM3_NPU_CONVT_SHUFFLE");
    int result=-1;
    try { result=mm_synth_main(static_cast<int>(argv.size()),argv.data()); }
    catch(const std::exception & e){fprintf(stderr,"MiniMax: %s\n",e.what());}
    catch(...){fprintf(stderr,"MiniMax: native exception\n");}
    preview.set("");
    fflush(stderr);dup2(saved,STDERR_FILENO);close(saved);fclose(file);
    return result;
}
