#include "ggml.h"
#include "ggml-backend.h"
#include "../vendor/LeVo2.cpp/src/levo-android-graph.h"
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

// Small mixed graph: F32 matrix multiplication plus SIN, which must fall
// back if HTP does not support it. No model files or user data are touched.
int main() {
    ggml_backend_load_all();
    ggml_backend_t htp=ggml_backend_init_by_name("HTP0",nullptr);
    if(!htp){fprintf(stderr,"HTP0 unavailable\n");return 1;}
    ggml_init_params params={16*1024*1024,nullptr,true};
    ggml_context * ctx=ggml_init(params);
    if(!ctx){ggml_backend_free(htp);return 2;}
    ggml_tensor * weight=ggml_new_tensor_2d(ctx,GGML_TYPE_F32,64,64);
    ggml_tensor * input=ggml_new_tensor_2d(ctx,GGML_TYPE_F32,64,4);
    ggml_set_input(weight);ggml_set_input(input);
    ggml_tensor * mul=ggml_mul_mat(ctx,weight,input);
    ggml_tensor * result=ggml_sin(ctx,mul);
    ggml_set_name(mul,"probe.matmul");ggml_set_name(result,"probe.sin");
    ggml_set_output(result);
    ggml_cgraph * graph=ggml_new_graph_custom(ctx,128,false);
    ggml_build_forward_expand(graph,result);
    int exitCode=0;
    try {
        // Probe-only: explicitly test scheduler routing without changing the app.
        if(std::getenv("LEVO_PROBE_FORCE")){
            ggml_backend_t cpu=ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU,nullptr);
            if(!cpu)throw std::runtime_error("CPU backend unavailable");
            levo_android_set_threads(cpu);
            ggml_backend_t backends[]={htp,cpu};
            ggml_backend_sched_t scheduler=ggml_backend_sched_new(backends,nullptr,2,512,false,true);
            if(!scheduler)throw std::runtime_error("scheduler unavailable");
            if(ggml_backend_supports_op(htp,mul))ggml_backend_sched_set_tensor_backend(scheduler,mul,htp);
            if(!ggml_backend_sched_alloc_graph(scheduler,graph))throw std::runtime_error("scheduler allocation failed");
            std::vector<float> w(64*64),x(64*4),out(64*4);
            for(size_t i=0;i<w.size();++i)w[i]=static_cast<float>(static_cast<int>(i%11)-5)*0.01f;
            for(size_t i=0;i<x.size();++i)x[i]=static_cast<float>(static_cast<int>(i%7)-3)*0.03f;
            ggml_backend_tensor_set(weight,w.data(),0,w.size()*sizeof(float));
            ggml_backend_tensor_set(input,x.data(),0,x.size()*sizeof(float));
            printf("matmul=%s sin=%s\n",ggml_backend_name(ggml_backend_sched_get_tensor_backend(scheduler,mul)),
                ggml_backend_name(ggml_backend_sched_get_tensor_backend(scheduler,result)));
            if(ggml_backend_sched_graph_compute(scheduler,graph)!=GGML_STATUS_SUCCESS)throw std::runtime_error("graph compute failed");
            ggml_backend_tensor_get(result,out.data(),0,out.size()*sizeof(float));
            float error=0;
            for(int n=0;n<4;++n)for(int m=0;m<64;++m){
                float ref=0;for(int k=0;k<64;++k)ref+=w[m*64+k]*x[n*64+k];
                error=std::max(error,std::fabs(out[n*64+m]-std::sin(ref)));
            }
            printf("max absolute error: %.8f\n",error);
            if(!std::isfinite(error)||error>0.002f)exitCode=3;
            ggml_backend_sched_free(scheduler);ggml_backend_free(cpu);
            ggml_free(ctx);ggml_backend_free(htp);return exitCode;
        }
        levo_android_fallback fallback;
        levo_android_graph scheduled(htp,graph,fallback.get(htp));
        std::vector<float> w(64*64),x(64*4),out(64*4);
        for(size_t i=0;i<w.size();++i)w[i]=static_cast<float>(static_cast<int>(i%11)-5)*0.01f;
        for(size_t i=0;i<x.size();++i)x[i]=static_cast<float>(static_cast<int>(i%7)-3)*0.03f;
        ggml_backend_tensor_set(weight,w.data(),0,w.size()*sizeof(float));
        ggml_backend_tensor_set(input,x.data(),0,x.size()*sizeof(float));
        if(scheduled.compute(graph)!=GGML_STATUS_SUCCESS)throw std::runtime_error("graph compute failed");
        ggml_backend_tensor_get(result,out.data(),0,out.size()*sizeof(float));
        float maxError=0;
        for(int n=0;n<4;++n)for(int m=0;m<64;++m){
            float reference=0;
            for(int k=0;k<64;++k)reference+=w[m*64+k]*x[n*64+k];
            maxError=std::max(maxError,std::fabs(out[n*64+m]-std::sin(reference)));
        }
        printf("mixed graph max absolute error: %.8f\n",maxError);
        if(!std::isfinite(maxError)||maxError>0.002f)exitCode=3;
    }catch(const std::exception & e){fprintf(stderr,"probe failed: %s\n",e.what());exitCode=4;}
    ggml_free(ctx);ggml_backend_free(htp);return exitCode;
}
