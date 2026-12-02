#include "ggml.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <vector>

static bool run(ggml_backend_t htp, bool use_htp, const std::vector<unsigned char> & quant,
                const std::vector<float> & input, std::vector<float> & output) {
    ggml_context * ctx = ggml_init({1024 * 1024, nullptr, true});
    ggml_context * weight_ctx = ggml_init({1024 * 1024, nullptr, true});
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(cpu, 2);
    auto * w = ggml_new_tensor_2d(weight_ctx, GGML_TYPE_Q4_K, 256, 64);
    auto * x = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 256, 4);
    ggml_set_input(x);
    ggml_backend_buffer_t weights = ggml_backend_alloc_ctx_tensors(weight_ctx, use_htp ? htp : cpu);
    if (!weights) { ggml_backend_free(cpu); ggml_free(weight_ctx); ggml_free(ctx); return false; }
    ggml_backend_buffer_set_usage(weights, GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
    ggml_backend_tensor_set(w, quant.data(), 0, quant.size());
    auto * mat = ggml_mul_mat(ctx, w, x);
    // Flow estimator uses matrix projections, layer normalization and GELU.
    // SIN additionally exercises a CPU-only operation after those stages.
    auto * normalized = ggml_norm(ctx, mat, 1.0e-5f);
    auto * activated = ggml_gelu(ctx, normalized);
    auto * result = ggml_sin(ctx, activated);
    ggml_set_output(result);
    auto * graph = ggml_new_graph_custom(ctx, 128, false);
    ggml_build_forward_expand(graph, result);
    ggml_backend_t backends[] = {htp, cpu};
    ggml_backend_sched_t sched = use_htp
        ? ggml_backend_sched_new(backends, nullptr, 2, 512, false, true)
        : ggml_backend_sched_new(&cpu, nullptr, 1, 512, false, false);
    bool ok = sched != nullptr;
    bool supported = use_htp && ggml_backend_supports_op(htp, mat);
    if (ok && supported) ggml_backend_sched_set_tensor_backend(sched, mat, htp);
    if (use_htp) printf("Q4_K matmul supported before allocation: %d\n", supported);
    if (use_htp && !supported) ok = false;
    if (ok) ok = ggml_backend_sched_alloc_graph(sched, graph);
    if (ok) {
        ggml_backend_tensor_set(x, input.data(), 0, input.size() * sizeof(float));
        if (use_htp) {
            auto * bmat = ggml_backend_sched_get_tensor_backend(sched, mat);
            auto * bsin = ggml_backend_sched_get_tensor_backend(sched, result);
            printf("matmul=%s sin=%s\n", bmat ? ggml_backend_name(bmat) : "?",
                   bsin ? ggml_backend_name(bsin) : "?");
            ok = bmat == htp && bsin == cpu;
        }
        if (ok) ok = ggml_backend_sched_graph_compute(sched, graph) == GGML_STATUS_SUCCESS;
        if (ok) ggml_backend_tensor_get(result, output.data(), 0, output.size() * sizeof(float));
    }
    if (sched) ggml_backend_sched_free(sched);
    ggml_backend_buffer_free(weights);
    ggml_backend_free(cpu);
    ggml_free(weight_ctx);
    ggml_free(ctx);
    return ok;
}
int main() {
    ggml_backend_load_all();
    auto htp = ggml_backend_init_by_name("HTP0", nullptr);
    if (!htp) return 1;
    std::vector<float> weights(256 * 64), input(256 * 4), cpu(64 * 4), npu(cpu.size());
    for (size_t i=0; i<weights.size(); ++i) weights[i]=float(int(i%37)-18)*0.01f;
    for (size_t i=0; i<input.size(); ++i) input[i]=float(int(i%23)-11)*0.02f;
    std::vector<unsigned char> quant(ggml_row_size(GGML_TYPE_Q4_K, 256) * 64);
    size_t bytes = ggml_quantize_chunk(GGML_TYPE_Q4_K, weights.data(), quant.data(), 0, 64, 256, nullptr);
    bool ok = bytes == quant.size() && run(htp, false, quant, input, cpu)
              && run(htp, true, quant, input, npu);
    float error = 0;
    if (ok) for (size_t i=0; i<cpu.size(); ++i) {
        if (!std::isfinite(npu[i])) ok = false;
        error = std::max(error, std::fabs(cpu[i]-npu[i]));
    }
    printf("Flow-like Q4_K matmul + norm + GELU + CPU fallback max error %.8f: %s\n",
           error, ok && error < 0.01f ? "PASS" : "FAIL");
    ggml_backend_free(htp);
    return ok && error < 0.01f ? 0 : 2;
}
