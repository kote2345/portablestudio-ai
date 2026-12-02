#include "../vendor/LeVo2.cpp/src/levo-causal-mask.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml-alloc.h"
#include <cmath>
#include <cstdio>
#include <vector>

static bool test(int keys, int queries, int past, bool reuse = false) {
    ggml_init_params p{1024 * 1024, nullptr, true};
    ggml_context * ctx = ggml_init(p);
    ggml_backend_t cpu = ggml_backend_cpu_init();
    ggml_backend_cpu_set_n_threads(cpu, 2);
    auto * in = ggml_new_tensor_3d(ctx, GGML_TYPE_F32, keys, queries, 2);
    ggml_set_input(in);
    ggml_tensor * shared = nullptr;
    auto * out = levo_causal_mask(ctx, in, past, &shared);
    bool shared_ok = true;
    if (reuse) {
        auto * original = shared;
        auto * second = levo_causal_mask(ctx, in, past, &shared);
        shared_ok = shared == original && (original == nullptr || out->src[1] == second->src[1]);
        out = ggml_add(ctx, out, second);
    }
    ggml_set_output(out);
    auto * graph = ggml_new_graph_custom(ctx, 128, false);
    ggml_build_forward_expand(graph, out);
    auto allocator = ggml_gallocr_new(ggml_backend_get_default_buffer_type(cpu));
    bool ok = shared_ok && ggml_gallocr_alloc_graph(allocator, graph);
    std::vector<float> input(keys * queries * 2), result(input.size());
    for (size_t i = 0; i < input.size(); ++i) input[i] = float(i) / 10;
    if (ok) {
        ggml_backend_tensor_set(in, input.data(), 0, input.size() * sizeof(float));
        ok = ggml_backend_graph_compute(cpu, graph) == GGML_STATUS_SUCCESS;
    }
    if (ok) {
        ggml_backend_tensor_get(out, result.data(), 0, result.size() * sizeof(float));
        for (int h = 0; h < 2; ++h)
            for (int q = 0; q < queries; ++q)
                for (int k = 0; k < keys; ++k) {
                    size_t i = (h * queries + q) * keys + k;
                    bool blocked = k > past + q;
                    if (blocked ? !(std::isinf(result[i]) && result[i] < 0)
                                : result[i] != input[i] * (reuse ? 2.0f : 1.0f)) ok = false;
                }
    }
    printf("mask keys=%d queries=%d past=%d reuse=%d: %s\n", keys, queries, past, reuse, ok ? "PASS" : "FAIL");
    ggml_gallocr_free(allocator);
    ggml_backend_free(cpu);
    ggml_free(ctx);
    return ok;
}
int main() {
    bool ok = test(4, 4, 0);
    ok = test(7, 4, 3) && ok;
    ok = test(4, 1, 3) && ok;
    ok = test(4, 4, 0, true) && ok;
    ok = test(7, 4, 3, true) && ok;
    return ok ? 0 : 1;
}
