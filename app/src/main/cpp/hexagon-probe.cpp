#include "ggml-backend.h"
#include "ggml-hexagon.h"
#include <cstdio>
#include <vector>
#include <cmath>
#include <algorithm>

static bool test_matmul(ggml_backend_t backend, bool q8) {
    constexpr int K = 1024, M = 65559, N = 7;
    ggml_init_params params = {2 * 1024 * 1024, nullptr, true};
    ggml_context * ctx = ggml_init(params);
    if (!ctx) return false;
    ggml_context * weights = ggml_init(params);
    if (!weights) { ggml_free(ctx); return false; }
    ggml_tensor * a = ggml_new_tensor_2d(weights, q8 ? GGML_TYPE_Q8_0 : GGML_TYPE_F16, K, M);
    ggml_tensor * b = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, K, N);
    ggml_tensor * result = ggml_mul_mat(ctx, a, b);
    if (!ggml_backend_dev_supports_op(ggml_backend_get_device(backend), result)) {
        fprintf(stderr, "FAIL: HTP does not support test MUL_MAT\n");
        ggml_free(weights); ggml_free(ctx); return false;
    }
    ggml_backend_buffer_t buffer = ggml_backend_alloc_ctx_tensors(ctx, backend);
    ggml_backend_buffer_t weight_buffer = ggml_backend_alloc_ctx_tensors(weights, backend);
    if (!buffer || !weight_buffer) {
        if (buffer) ggml_backend_buffer_free(buffer);
        if (weight_buffer) ggml_backend_buffer_free(weight_buffer);
        ggml_free(weights); ggml_free(ctx); return false;
    }
    ggml_backend_buffer_set_usage(weight_buffer, GGML_BACKEND_BUFFER_USAGE_WEIGHTS);
    std::vector<ggml_fp16_t> av(K * M);
    std::vector<float> bv(K * N), output(M * N);
    for (int i = 0; i < K * M; ++i) av[i] = ggml_fp32_to_fp16(std::sin(i * 0.17f) * .2f);
    for (int i = 0; i < K * N; ++i) bv[i] = std::cos(i * .13f) * .2f;
    if (q8) {
        std::vector<float> source(av.size());
        for (size_t i = 0; i < av.size(); ++i) source[i] = ggml_fp16_to_fp32(av[i]);
        std::vector<unsigned char> packed(ggml_nbytes(a));
        ggml_quantize_chunk(GGML_TYPE_Q8_0, source.data(), packed.data(), 0, M, K, nullptr);
        ggml_backend_tensor_set(a, packed.data(), 0, packed.size());
    } else ggml_backend_tensor_set(a, av.data(), 0, av.size() * sizeof(av[0]));
    ggml_backend_tensor_set(b, bv.data(), 0, bv.size() * sizeof(bv[0]));
    ggml_cgraph * graph = ggml_new_graph(ctx);
    ggml_build_forward_expand(graph, result);
    bool ok = ggml_backend_graph_compute(backend, graph) == GGML_STATUS_SUCCESS;
    if (ok) {
        ggml_backend_tensor_get(result, output.data(), 0, output.size() * sizeof(float));
        float worst = 0;
        for (int n = 0; n < N; ++n) for (int sample = 0; sample < 128; ++sample) {
            int m = sample < 64 ? sample : M - 128 + sample;
            float ref = 0;
            for (int k = 0; k < K; ++k) ref += ggml_fp16_to_fp32(av[m*K+k]) * bv[n*K+k];
            float actual = output[n*M+m];
            if (!std::isfinite(actual) || std::fabs(actual - ref) > .01f + .02f * std::fabs(ref)) ok = false;
            worst = std::max(worst, std::fabs(actual-ref));
        }
        fprintf(stderr, "HTP-only MUL_MAT %sxF32: %s; max absolute error=%g (F16 reference)\n", q8 ? "Q8_0" : "F16", ok ? "PASS" : "FAIL", worst);
    }
    ggml_backend_buffer_free(buffer);
    ggml_backend_buffer_free(weight_buffer);
    ggml_free(weights);
    ggml_free(ctx);
    return ok;
}

int main() {
    ggml_backend_reg_t reg = ggml_backend_hexagon_reg();
    if (!reg) { fprintf(stderr, "Hexagon registry unavailable\n"); return 1; }
    size_t count = ggml_backend_reg_dev_count(reg);
    fprintf(stderr, "Hexagon devices: %zu\n", count);
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t device = ggml_backend_reg_dev_get(reg, i);
        fprintf(stderr, "Opening %s (%s)\n", ggml_backend_dev_name(device), ggml_backend_dev_description(device));
        ggml_backend_t backend = ggml_backend_dev_init(device, nullptr);
        if (!backend) { fprintf(stderr, "Session open failed\n"); return 2; }
        fprintf(stderr, "Session opened: %s\n", ggml_backend_name(backend));
        bool passed = test_matmul(backend, false);
        passed = test_matmul(backend, true) && passed;
        ggml_backend_free(backend);
        if (!passed) return 4;
    }
    return count ? 0 : 3;
}
