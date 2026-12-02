#include "../vendor/LeVo2.cpp/src/levo-audio-ops.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <vector>

static bool run(ggml_backend_t htp, bool mixed, std::vector<float> & out) {
    auto * ctx = ggml_init({2 * 1024 * 1024, nullptr, true});
    auto * wc = ggml_init({1024 * 1024, nullptr, true});
    auto cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(cpu, 2);
    auto * w = ggml_new_tensor_3d(wc, GGML_TYPE_F32, 3, 4, 8);
    auto * alpha = ggml_new_tensor_3d(wc, GGML_TYPE_F32, 1, 8, 1);
    auto * beta = ggml_new_tensor_3d(wc, GGML_TYPE_F32, 1, 8, 1);
    auto wb = ggml_backend_alloc_ctx_tensors(wc, mixed ? htp : cpu);
    if (!wb) return false;
    ggml_backend_buffer_set_usage(wb, GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
    std::vector<float> weights(3 * 4 * 8), params(8, 0.1f);
    for (size_t i = 0; i < weights.size(); ++i) weights[i] = float(int(i % 17)-8)*0.01f;
    ggml_backend_tensor_set(w, weights.data(), 0, weights.size()*sizeof(float));
    ggml_backend_tensor_set(alpha, params.data(), 0, params.size()*sizeof(float));
    ggml_backend_tensor_set(beta, params.data(), 0, params.size()*sizeof(float));
    auto * input = ggml_new_tensor_3d(ctx, GGML_TYPE_F32, 32, 4, 1);
    ggml_set_input(input);
    auto * conv = levo::detail::conv_1d_f32(ctx, w, input, nullptr, 1, 1, 1);
    auto * result = levo::detail::snake_beta(ctx, conv, alpha, beta);
    ggml_set_output(result);
    auto * graph = ggml_new_graph_custom(ctx, 256, false);
    ggml_build_forward_expand(graph, result);
    ggml_backend_t backends[] = {htp, cpu};
    auto sched = mixed ? ggml_backend_sched_new(backends, nullptr, 2, 1024, false, true)
                       : ggml_backend_sched_new(&cpu, nullptr, 1, 1024, false, false);
    bool ok = sched && ggml_backend_sched_alloc_graph(sched, graph);
    if (ok) {
        int hn=0, cn=0;
        for (int i=0; i<ggml_graph_n_nodes(graph); ++i) {
            auto assigned=ggml_backend_sched_get_tensor_backend(sched, ggml_graph_node(graph,i));
            hn += assigned == htp && mixed;
            cn += assigned == cpu;
        }
        if (mixed) printf("VAE conv + SnakeBeta assigned HTP=%d CPU=%d\n", hn, cn);
        std::vector<float> x(32*4);
        for (size_t i=0; i<x.size(); ++i) x[i]=float(int(i%13)-6)*0.03f;
        ggml_backend_tensor_set(input, x.data(), 0, x.size()*sizeof(float));
        ok = ggml_backend_sched_graph_compute(sched, graph) == GGML_STATUS_SUCCESS;
        if (ok) ggml_backend_tensor_get(result,out.data(),0,out.size()*sizeof(float));
    }
    if (sched) ggml_backend_sched_free(sched);
    ggml_backend_buffer_free(wb);
    ggml_backend_free(cpu);
    ggml_free(ctx);
    ggml_free(wc);
    return ok;
}
int main() {
    ggml_backend_load_all();
    auto htp=ggml_backend_init_by_name("HTP0",nullptr);
    if (!htp) return 1;
    std::vector<float> cpu(32*8), mixed(cpu.size());
    bool ok=run(htp,false,cpu) && run(htp,true,mixed);
    float error=0;
    if (ok) for(size_t i=0;i<cpu.size();++i) {
        if(!std::isfinite(mixed[i])) ok=false;
        error=std::max(error,std::fabs(cpu[i]-mixed[i]));
    }
    printf("VAE conv + SnakeBeta max error %.8f: %s\n",error,ok && error<0.001f ? "PASS":"FAIL");
    ggml_backend_free(htp);
    return ok && error<0.001f ? 0:2;
}
