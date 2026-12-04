// Standalone diagnostics, not packaged in the APK.
#include "engine/models/heartmula/generator.h"
#include "engine/models/heartmula/cached_attention.h"
#include "engine/framework/core/execution_context.h"
#include "engine/framework/core/backend_weight_store.h"
#include "engine/framework/modules/conv_modules.h"
#include "ggml-alloc.h"
#include "ggml-cpu.h"
#include <algorithm>
#include <cmath>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iterator>
#include <stdexcept>
#include <vector>

namespace {
struct LatentsReady {};
void check(bool condition, const char * message) {
    if (!condition) throw std::runtime_error(message);
}
void run_operations(const char * device) {
    auto backend = ggml_backend_init_by_name(device, nullptr);
    check(backend != nullptr, "Backend not available");
    auto ctx = ggml_init({16 * 1024 * 1024, nullptr, true});
    check(ctx != nullptr, "Graph context allocation failed");
    auto even = ggml_new_tensor_4d(ctx, GGML_TYPE_F32, 1, 16, 2, 2);
    auto odd = ggml_dup_tensor(ctx, even);
    auto cosine = ggml_dup_tensor(ctx, even);
    auto sine = ggml_dup_tensor(ctx, even);
    auto pairs = ggml_rope_interleaved_pairs(ctx, even, odd, cosine, sine);
    auto rounded = ggml_round_bf16(ctx, ggml_reshape_1d(ctx, pairs, ggml_nelements(pairs)));
    auto angles = ggml_new_tensor_1d(ctx, GGML_TYPE_F32, 257);
    auto cosines = ggml_cos(ctx, angles);
    auto integers = ggml_round(ctx, angles);
    auto mask = ggml_tri(ctx, ggml_fill(ctx,
        ggml_new_tensor_2d(ctx, GGML_TYPE_F32, 4, 4), -INFINITY), GGML_TRI_TYPE_UPPER);
    ggml_set_output(rounded);
    ggml_set_output(mask);
    ggml_set_output(cosines);
    ggml_set_output(integers);
    for (auto * input : {even, odd, cosine, sine, angles}) ggml_set_input(input);
    auto graph = ggml_new_graph(ctx);
    ggml_build_forward_expand(graph, rounded);
    ggml_build_forward_expand(graph, mask);
    ggml_build_forward_expand(graph, cosines);
    ggml_build_forward_expand(graph, integers);
    auto cpu = ggml_backend_cpu_init();
    ggml_backend_t backends[] = {backend, cpu};
    auto sched = ggml_backend_sched_new(backends, nullptr, 2, GGML_DEFAULT_GRAPH_SIZE, false, true);
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        auto * node = ggml_graph_node(graph, i);
        if (ggml_backend_supports_op(backend, node)) ggml_backend_sched_set_tensor_backend(sched, node, backend);
    }
    check(ggml_backend_sched_alloc_graph(sched, graph), "Graph allocation failed");
    std::vector<float> a(64), b(64), c(64), s(64);
    for (int i = 0; i < 64; ++i) {
        a[i] = (i - 31) * .03125f;
        b[i] = (i - 13) * .0625f;
        c[i] = std::cos(i * .1f);
        s[i] = std::sin(i * .1f);
    }
    ggml_backend_tensor_set(even, a.data(), 0, a.size() * sizeof(float));
    ggml_backend_tensor_set(odd, b.data(), 0, b.size() * sizeof(float));
    ggml_backend_tensor_set(cosine, c.data(), 0, c.size() * sizeof(float));
    ggml_backend_tensor_set(sine, s.data(), 0, s.size() * sizeof(float));
    std::vector<float> angle_values(257);
    for (int i = 0; i < 257; ++i) angle_values[i] = i - 128.f;
    angle_values[256] = 10000.f;
    for (int i = 0; i < 12; ++i) angle_values[i] = (i - 6) * .5f;
    ggml_backend_tensor_set(angles, angle_values.data(), 0, angle_values.size() * sizeof(float));
    std::vector<unsigned char> expected_bytes(a.size() * sizeof(float)), actual_bytes(expected_bytes.size());
    std::memcpy(expected_bytes.data(), a.data(), expected_bytes.size());
    std::memset(expected_bytes.data() + 3, 0x5a, 17);
    ggml_backend_tensor_memset(even, 0x5a, 3, 17);
    ggml_backend_tensor_get(even, actual_bytes.data(), 0, actual_bytes.size());
    check(expected_bytes == actual_bytes, "Partial tensor memset mismatch");
    ggml_backend_tensor_set(even, a.data(), 0, a.size() * sizeof(float));
    check(ggml_backend_sched_graph_compute(sched, graph) == GGML_STATUS_SUCCESS, "Graph execution failed");
    std::vector<float> output(128), mask_out(16);
    ggml_backend_tensor_get(rounded, output.data(), 0, output.size() * sizeof(float));
    ggml_backend_tensor_get(mask, mask_out.data(), 0, mask_out.size() * sizeof(float));
    std::vector<float> cos_out(257);
    ggml_backend_tensor_get(cosines, cos_out.data(), 0, cos_out.size() * sizeof(float));
    float cos_error = 0;
    for (size_t i = 0; i < cos_out.size(); ++i) {
        check(std::isfinite(cos_out[i]), "Nonfinite cosine result");
        cos_error = std::max(cos_error, std::abs(cos_out[i] - std::cos(angle_values[i])));
    }
    fprintf(stderr, "[HeartMuLa test] %s COS max_error=%g\n", device, cos_error);
    check(cos_error < 2e-6f, "Cosine mismatch");
    std::vector<float> integer_out(257);
    ggml_backend_tensor_get(integers, integer_out.data(), 0, integer_out.size() * sizeof(float));
    for (size_t i = 0; i < integer_out.size(); ++i)
        check(integer_out[i] == std::round(angle_values[i]), "Round mismatch");
    float max_error = 0;
    for (int i = 0; i < 64; ++i) {
        const float re = a[i] * c[i] - b[i] * s[i];
        const float im = b[i] * c[i] + a[i] * s[i];
        const float expected[] = {ggml_bf16_to_fp32(ggml_fp32_to_bf16(re)),
                                  ggml_bf16_to_fp32(ggml_fp32_to_bf16(im))};
        for (int lane = 0; lane < 2; ++lane) {
            check(std::isfinite(output[2 * i + lane]), "Nonfinite RoPE result");
            max_error = std::max(max_error, std::abs(output[2 * i + lane] - expected[lane]));
        }
    }
    check(max_error <= .016f, "RoPE/BF16 mismatch");
    for (int q = 0; q < 4; ++q)
        for (int k = 0; k < 4; ++k)
            check(k > q ? (std::isinf(mask_out[q * 4 + k]) && mask_out[q * 4 + k] < 0)
                        : mask_out[q * 4 + k] == 0, "Causal mask mismatch");
    fprintf(stderr, "[HeartMuLa test] %s RoPE/BF16/mask PASS max_error=%g\n", device, max_error);
    for (int i = 0; i < ggml_graph_n_nodes(graph); ++i) {
        auto node = ggml_graph_node(graph, i);
        if (node->op != GGML_OP_VIEW && node->op != GGML_OP_RESHAPE)
            fprintf(stderr, "[HeartMuLa test] %s -> %s\n", ggml_op_name(node->op),
                ggml_backend_name(ggml_backend_sched_get_tensor_backend(sched, node)));
    }
    ggml_backend_sched_free(sched);
    ggml_free(ctx);
    ggml_backend_free(cpu);
    ggml_backend_free(backend);
}
void run_attention(const char * device) {
    auto backend = ggml_backend_init_by_name(device, nullptr);
    check(backend != nullptr, "Attention backend unavailable");
    double worst_reference = 0, worst_grouped = 0, worst_ab = 0;
    int cases = 0, baseline_reference_failures = 0;
    for (int batch : {1, 2, 4}) for (int repeats : {1, 2, 3, 4})
    for (int capacity : {1, 7, 128, 2256}) {
        const int dim = capacity % 2 ? 64 : 128, kv_heads = 2;
        const int heads = batch * kv_heads * repeats;
        const int valid = capacity == 1 ? 1 : capacity - std::max(1, capacity / 4);
        auto ctx = ggml_init({8 * 1024 * 1024, nullptr, true});
        auto q = ggml_new_tensor_4d(ctx, GGML_TYPE_F32, dim, 1, heads, 1);
        // Same interleaved head/step storage as the model's KV cache.
        auto key = ggml_new_tensor_3d(ctx, GGML_TYPE_F32, dim, batch * kv_heads, capacity);
        auto value = ggml_dup_tensor(ctx, key);
        auto mask = ggml_new_tensor_4d(ctx, GGML_TYPE_F16, capacity, 1, 1, 1);
        for (auto * t : {q, key, value, mask}) ggml_set_input(t);
        auto k = ggml_permute(ctx, key, 0, 2, 1, 3);
        auto v = ggml_permute(ctx, value, 0, 2, 1, 3);
        auto grouped = engine::models::heartmula::detail::grouped_cached_attention(
            ctx, q, k, v, mask, repeats);
        auto repeat = [&](ggml_tensor * t) {
            auto flat = ggml_reshape_4d(ctx, ggml_cont(ctx, t),
                dim * capacity, 1, batch * kv_heads, 1);
            return ggml_reshape_4d(ctx, ggml_repeat(ctx, flat,
                ggml_new_tensor_4d(ctx, GGML_TYPE_F32,
                    dim * capacity, repeats, batch * kv_heads, 1)),
                dim, capacity, heads, 1);
        };
        auto scores = ggml_mul_mat(ctx, repeat(k), q);
        auto probabilities = ggml_soft_max_ext(ctx, scores, mask, 1.f / std::sqrt((float)dim), 0.f);
        auto baseline = ggml_mul_mat(ctx, ggml_cont(ctx, ggml_transpose(ctx, repeat(v))), probabilities);
        for (auto * t : {baseline, grouped}) ggml_set_output(t);
        auto graph = ggml_new_graph(ctx);
        ggml_build_forward_expand(graph, baseline);
        ggml_build_forward_expand(graph, grouped);
        auto alloc = ggml_gallocr_new(ggml_backend_get_default_buffer_type(backend));
        check(ggml_gallocr_alloc_graph(alloc, graph), "Attention allocation failed");
        std::vector<float> qv((size_t)(dim * heads)), kv((size_t)ggml_nelements(key)), vv(kv.size());
        std::vector<ggml_fp16_t> mv(capacity, ggml_fp32_to_fp16(-INFINITY));
        for (size_t i = 0; i < qv.size(); ++i) qv[i] = .7f * std::sin((i % 65521) * .113f);
        for (int t = 0; t < capacity; ++t) for (int h = 0; h < batch * kv_heads; ++h)
        for (int d = 0; d < dim; ++d) {
            const size_t i = ((size_t)t * batch * kv_heads + h) * dim + d;
            // Large finite masked tail catches wrong mask broadcasting.
            kv[i] = t < valid ? .5f * std::cos((i % 65521) * .071f) : 10.f;
            vv[i] = t < valid ? .5f * std::sin((i % 65521) * .037f) : -100.f;
        }
        for (int t = 0; t < valid; ++t) mv[t] = ggml_fp32_to_fp16(0.f);
        ggml_backend_tensor_set(q, qv.data(), 0, qv.size() * sizeof(float));
        ggml_backend_tensor_set(key, kv.data(), 0, kv.size() * sizeof(float));
        ggml_backend_tensor_set(value, vv.data(), 0, vv.size() * sizeof(float));
        ggml_backend_tensor_set(mask, mv.data(), 0, mv.size() * sizeof(ggml_fp16_t));
        check(engine::core::compute_backend_graph(backend, graph) == GGML_STATUS_SUCCESS, "Attention compute failed");
        std::vector<float> a(qv.size()), b(qv.size());
        ggml_backend_tensor_get(baseline, a.data(), 0, a.size() * sizeof(float));
        ggml_backend_tensor_get(grouped, b.data(), 0, b.size() * sizeof(float));
        double ref_error = 0, base_error = 0, grouped_error = 0, ab_error = 0;
        for (int h = 0; h < heads; ++h) {
            std::vector<double> p(valid);
            double maximum = -INFINITY, total = 0;
            for (int t = 0; t < valid; ++t) {
                double dot = 0;
                for (int d = 0; d < dim; ++d)
                    dot += (double)qv[h * dim + d] * kv[((size_t)t * batch * kv_heads + h / repeats) * dim + d];
                // Match the production scale rounded once to float.
                p[t] = dot * (1.f / std::sqrt((float)dim));
                maximum = std::max(maximum, p[t]);
            }
            for (double & probability : p) { probability = std::exp(probability - maximum); total += probability; }
            for (int d = 0; d < dim; ++d) {
                double reference = 0;
                for (int t = 0; t < valid; ++t)
                    reference += p[t] / total * vv[((size_t)t * batch * kv_heads + h / repeats) * dim + d];
                const size_t i = h * dim + d;
                check(std::isfinite(a[i]) && std::isfinite(b[i]), "Nonfinite attention output");
                ref_error = std::max(ref_error, std::max(std::abs(a[i] - reference), std::abs(b[i] - reference)));
                base_error = std::max(base_error, std::abs(a[i] - reference));
                grouped_error = std::max(grouped_error, std::abs(b[i] - reference));
                ab_error = std::max(ab_error, (double)std::abs(a[i] - b[i]));
            }
        }
        fprintf(stderr, "[HeartMuLa attention] batch=%d repeats=%d dim=%d capacity=%d valid=%d base_ref=%g grouped_ref=%g ab_max=%g\n",
            batch, repeats, dim, capacity, valid, base_error, grouped_error, ab_error);
        check(grouped_error < 2e-5, "Grouped attention reference mismatch");
        if (base_error >= 2e-5) ++baseline_reference_failures;
        if (engine::core::backend_type(backend) == engine::core::BackendType::Cpu)
            check(base_error < 2e-5, "CPU baseline attention reference mismatch");
        worst_reference = std::max(worst_reference, ref_error);
        worst_grouped = std::max(worst_grouped, grouped_error);
        worst_ab = std::max(worst_ab, ab_error);
        ++cases;
        ggml_gallocr_free(alloc);
        ggml_free(ctx);
    }
    fprintf(stderr, "[HeartMuLa attention] GROUPED PASS cases=%d grouped_ref_max=%g baseline_reference_failures=%d worst_reference_either=%g worst_ab=%g\n",
        cases, worst_grouped, baseline_reference_failures, worst_reference, worst_ab);
    ggml_backend_free(backend);
}
std::string text(const char * path) {
    std::ifstream stream(path);
    check(stream.good(), "Could not open text input");
    return {std::istreambuf_iterator<char>(stream), std::istreambuf_iterator<char>()};
}
std::vector<float> run_linear_reference(engine::codecs::HeartCodecRuntime & codec) {
    namespace core = engine::core;
    namespace modules = engine::modules;
    auto weight = codec.weights().flow.estimator.transformer_blocks.at(0).q_proj.weight;
    const int64_t K = weight.tensor->ne[0], N = weight.tensor->ne[1], M = 32;
    auto ctx = ggml_init({16 * 1024 * 1024, nullptr, true});
    core::ModuleBuildContext build{ctx, nullptr, codec.backend_type()};
    auto input = core::make_tensor(build, GGML_TYPE_F32, core::TensorShape::from_dims({M, K}));
    ggml_set_input(input.tensor);
    auto out = modules::LinearModule({K, N, false, GGML_PREC_F32}).build(build, input, {weight, std::nullopt});
    ggml_set_output(out.tensor);
    auto graph = ggml_new_graph(ctx);
    ggml_build_forward_expand(graph, out.tensor);
    auto alloc = ggml_gallocr_new(ggml_backend_get_default_buffer_type(codec.backend()));
    check(ggml_gallocr_alloc_graph(alloc, graph), "Linear allocation failed");
    std::vector<float> values((size_t)(M * K));
    for (size_t i = 0; i < values.size(); ++i) values[i] = std::sin((i % 65521) * .013f);
    ggml_backend_tensor_set(input.tensor, values.data(), 0, values.size() * sizeof(float));
    const size_t row_bytes = ggml_row_size(weight.tensor->type, K);
    std::vector<unsigned char> packed(row_bytes);
    std::vector<float> rows((size_t)(8 * K));
    const auto * traits = ggml_get_type_traits(weight.tensor->type);
    check(traits->to_float != nullptr, "Weight type has no reference dequantizer");
    for (int n = 0; n < 8; ++n) {
        const int64_t index = n * (N - 1) / 7;
        ggml_backend_tensor_get(weight.tensor, packed.data(), index * weight.tensor->nb[1], row_bytes);
        traits->to_float(packed.data(), rows.data() + n * K, K);
    }
    check(core::compute_backend_graph(codec.backend(), graph) == GGML_STATUS_SUCCESS, "Linear compute failed");
    std::vector<float> output((size_t)(M * N));
    ggml_backend_tensor_get(out.tensor, output.data(), 0, output.size() * sizeof(float));
    double error = 0, norm = 0, max_error = 0;
    for (int64_t m = 0; m < M; ++m) for (int n = 0; n < 8; ++n) {
        double reference = 0;
        for (int64_t k = 0; k < K; ++k) reference += (double)rows[n * K + k] * values[m * K + k];
        const double diff = output[m * N + n * (N - 1) / 7] - reference;
        error += diff * diff; norm += reference * reference;
        max_error = std::max(max_error, std::abs(diff));
    }
    fprintf(stderr, "[HeartMuLa test] Linear vs dequantized FP64 dot: relative_rms=%g max_error=%g\n",
        std::sqrt(error / norm), max_error);
    ggml_gallocr_free(alloc); ggml_free(ctx);
    return output;
}

void run_audio_heads(engine::models::heartmula::HeartMuLaWeightsRuntime & model) {
    namespace core = engine::core;
    const auto & config = model.assets().mula_config;
    check(model.weights().audio_head_transposed, "Enable HEARTMULA_HEXAGON_CACHED_HEAD=1 for the head test");
    const int64_t D = config.decoder.embed_dim, V = config.audio_vocab_size;
    const int64_t heads = config.audio_num_codebooks - 1;
    constexpr int samples = 8;
    std::vector<float> reference_rows(static_cast<size_t>(heads * samples * D));
    {
        const auto data = model.assets().mula_weights->require_f32("audio_head", {heads, D, V});
        for (int64_t h = 0; h < heads; ++h) for (int s = 0; s < samples; ++s)
        for (int64_t d = 0; d < D; ++d) {
            const int64_t row = s * (V - 1) / (samples - 1);
            reference_rows[static_cast<size_t>((h * samples + s) * D + d)] =
                data[static_cast<size_t>((h * D + d) * V + row)];
        }
    }
    core::BackendWeightStore original(model.backend(), model.backend_type(), "head-test-original", 1ull << 20);
    auto weight = original.load_tensor(*model.assets().mula_weights, "audio_head",
        engine::assets::TensorStorageType::Native, {heads, D, V});
    original.upload();
    double worst = 0;
    for (int64_t batch : {1, 2, 4}) {
        model.clear_graph_cache();
        auto ctx = ggml_init({4ull << 20, nullptr, true});
        auto input = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, D, batch);
        auto index = ggml_new_tensor_1d(ctx, GGML_TYPE_I32, 1);
        auto selected = ggml_get_rows(ctx, ggml_reshape_2d(ctx, weight.tensor, D * V, heads), index);
        auto matrix = ggml_cont(ctx, ggml_transpose(ctx, ggml_reshape_2d(ctx, selected, V, D)));
        auto output = ggml_mul_mat(ctx, matrix, input);
        ggml_set_input(input);
        ggml_set_input(index);
        ggml_set_output(output);
        auto graph = ggml_new_graph(ctx);
        ggml_build_forward_expand(graph, output);
        auto alloc = ggml_gallocr_new(ggml_backend_get_default_buffer_type(model.backend()));
        check(ggml_gallocr_alloc_graph(alloc, graph), "Head test allocation failed");
        std::vector<float> hidden(static_cast<size_t>(batch * D)), baseline(static_cast<size_t>(batch * V));
        for (size_t i = 0; i < hidden.size(); ++i) hidden[i] = std::sin((i % 65521) * .019f);
        ggml_backend_tensor_set(input, hidden.data(), 0, hidden.size() * sizeof(float));
        for (int32_t head = 0; head < heads; ++head) {
            ggml_backend_tensor_set(index, &head, 0, sizeof(head));
            const auto start = std::chrono::steady_clock::now();
            check(core::compute_backend_graph(model.backend(), graph) == GGML_STATUS_SUCCESS, "Original head compute failed");
            ggml_backend_tensor_get(output, baseline.data(), 0, baseline.size() * sizeof(float));
            const double old_ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
            auto cold_cached = model.project_cached_audio_head(hidden, batch, head); // allocation excluded below
            const auto cached_start = std::chrono::steady_clock::now();
            auto cached = model.project_cached_audio_head(hidden, batch, head);
            const double new_ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - cached_start).count();
            check(cached.values.size() == baseline.size(), "Head output size mismatch");
            for (float value : cached.values) check(std::isfinite(value), "Nonfinite cached head");
            check(std::memcmp(cached.values.data(), baseline.data(), baseline.size() * sizeof(float)) == 0,
                "Cached head differs from original for the same hidden input");
            check(cold_cached.values == cached.values, "Cold/warm cached head mismatch");
            if (head == 0) {
                model.release_graph_workspaces();
                const auto rebuilt = model.project_cached_audio_head(hidden, batch, head);
                check(rebuilt.values == cached.values, "Cached head workspace rebuild mismatch");
            }
            double error = 0, norm = 0, max_error = 0;
            for (int64_t b = 0; b < batch; ++b) for (int s = 0; s < samples; ++s) {
                double reference = 0;
                for (int64_t d = 0; d < D; ++d)
                    reference += (double)hidden[static_cast<size_t>(b * D + d)] *
                        reference_rows[static_cast<size_t>((head * samples + s) * D + d)];
                const double diff = cached.values[static_cast<size_t>(b * V + s * (V - 1) / (samples - 1))] - reference;
                error += diff * diff;
                norm += reference * reference;
                max_error = std::max(max_error, std::abs(diff));
            }
            const double relative_rms = std::sqrt(error / std::max(norm, 1e-30));
            worst = std::max(worst, relative_rms);
            fprintf(stderr, "[HeartMuLa head test] batch=%lld head=%d exact=1 reference_rrms=%g max_error=%g old_ms=%.3f cached_ms=%.3f\n",
                (long long)batch, head, relative_rms, max_error, old_ms, new_ms);
            check(relative_rms < 2e-6, "Cached head FP64 reference mismatch");
        }
        ggml_gallocr_free(alloc);
        ggml_free(ctx);
    }
    fprintf(stderr, "[HeartMuLa head test] PASS all heads/batches exact; worst_reference_rrms=%g\n", worst);
}
void run_convolutions(const char * device) {
    namespace core = engine::core;
    namespace modules = engine::modules;
    auto backend = ggml_backend_init_by_name(device, nullptr);
    check(backend != nullptr, "Backend not available");
    auto cpu = ggml_backend_cpu_init();
    for (int T : {9, 65541}) for (bool transposed : {false, true}) {
        constexpr int B = 2, IC = 3, OC = 2, stride = 2, padding = 1;
        const int K = transposed ? 4 : 3, dilation = transposed ? 1 : 2;
        const int frames = transposed ? (T - 1) * stride - 2 * padding + K
            : (T + 2 * padding - dilation * (K - 1) - 1) / stride + 1;
        auto ctx = ggml_init({16 * 1024 * 1024, nullptr, true});
        core::ModuleBuildContext build{ctx, nullptr, core::backend_type(backend)};
        auto x = core::make_tensor(build, GGML_TYPE_F32, core::TensorShape::from_dims({B, IC, T}));
        auto w = core::make_tensor(build, GGML_TYPE_F32, transposed
            ? core::TensorShape::from_dims({IC, OC, K}) : core::TensorShape::from_dims({OC, IC, K}));
        auto bias = core::make_tensor(build, GGML_TYPE_F32, core::TensorShape::from_dims({OC}));
        auto input_buffer = ggml_backend_alloc_ctx_tensors(ctx, backend);
        check(input_buffer != nullptr, "Convolution input allocation failed");
        auto output = transposed
            ? modules::ConvTranspose1dModule({IC, OC, K, stride, padding, 1, true}).build(build, x, {w, bias})
            : modules::Conv1dModule({IC, OC, K, stride, padding, dilation, true}).build(build, x, {w, bias});
        ggml_set_output(output.tensor);
        auto graph = ggml_new_graph(ctx);
        ggml_build_forward_expand(graph, output.tensor);
        ggml_backend_t backends[] = {backend, cpu};
        auto sched = ggml_backend_sched_new(backends, nullptr, 2, GGML_DEFAULT_GRAPH_SIZE, false, true);
        check(ggml_backend_sched_alloc_graph(sched, graph), "Convolution allocation failed");
        std::vector<float> xv(B * IC * T), wv(IC * OC * K), bv{.25f, -.5f};
        for (size_t i = 0; i < xv.size(); ++i) xv[i] = ((int)i % 13 - 6) * .0625f;
        for (size_t i = 0; i < wv.size(); ++i) wv[i] = ((int)i % 7 - 3) * .125f;
        ggml_backend_tensor_set(x.tensor, xv.data(), 0, xv.size() * sizeof(float));
        ggml_backend_tensor_set(w.tensor, wv.data(), 0, wv.size() * sizeof(float));
        ggml_backend_tensor_set(bias.tensor, bv.data(), 0, bv.size() * sizeof(float));
        check(ggml_backend_sched_graph_compute(sched, graph) == GGML_STATUS_SUCCESS, "Convolution execution failed");
        std::vector<float> expected(B * OC * frames), actual(expected.size());
        for (int b = 0; b < B; ++b)
            for (int o = 0; o < OC; ++o)
                for (int t = 0; t < frames; ++t) {
                    float sum = bv[o];
                    for (int i = 0; i < IC; ++i)
                        for (int k = 0; k < K; ++k) {
                            int input_t;
                            if (transposed) {
                                const int numerator = t + padding - k;
                                if (numerator % stride != 0) continue;
                                input_t = numerator / stride;
                            } else input_t = t * stride - padding + k * dilation;
                            if (input_t < 0 || input_t >= T) continue;
                            const int wi = transposed ? (i * OC + o) * K + k : (o * IC + i) * K + k;
                            sum += xv[(b * IC + i) * T + input_t] * wv[wi];
                        }
                    expected[(b * OC + o) * frames + t] = sum;
                }
        ggml_backend_tensor_get(output.tensor, actual.data(), 0, actual.size() * sizeof(float));
        float error = 0;
        for (size_t i = 0; i < actual.size(); ++i) {
            check(std::isfinite(actual[i]), "Nonfinite convolution output");
            error = std::max(error, std::abs(actual[i] - expected[i]));
        }
        fprintf(stderr, "[HeartMuLa test] %s %s T=%d max_error=%g\n",
            device, transposed ? "ConvTranspose1d" : "Conv1d", T, error);
        check(error <= 1e-5f, "Convolution mismatch");
        ggml_backend_sched_free(sched);
        ggml_backend_buffer_free(input_buffer);
        ggml_free(ctx);
    }
    ggml_backend_free(cpu);
    ggml_backend_free(backend);
}
void generate(int argc, char ** argv) {
    check(argc == 7, "Usage: test cpu|vulkan|hexagon model_dir tags.txt lyrics.txt seconds output.f32");
    namespace hm = engine::models::heartmula;
    fprintf(stderr, "[HeartMuLa test] Loading assets\n");
    auto assets = hm::load_heartmula_assets(argv[2]);
    const std::string selected = argv[1];
    check(selected == "cpu" || selected == "vulkan" || selected == "hexagon", "Unknown backend");
    auto type = selected == "vulkan" ? engine::core::BackendType::Vulkan :
        selected == "hexagon" ? engine::core::BackendType::Hexagon : engine::core::BackendType::Cpu;
    hm::HeartMuLaTextTokenizer tokenizer(assets);
    hm::HeartMuLaPromptRequest request;
    request.tags = text(argv[3]);
    request.lyrics = text(argv[4]);
    request.options.duration_seconds = std::stof(argv[5]);
    check(std::isfinite(request.options.duration_seconds) && request.options.duration_seconds > 0,
        "Duration must be positive and finite");
    hm::HeartMuLaGeneratedFrames frames;
    const char * cached = std::getenv("HEARTMULA_BENCH_CODES_INPUT");
    if (cached) {
        std::ifstream in(cached);
        in >> frames.codebooks >> frames.frames >> frames.codec_randn_philox_offset
           >> frames.codec_randn_call_offset_blocks;
        check(in.good() && frames.codebooks == assets->codec_config.num_quantizers &&
            frames.frames > 0 && frames.frames <= 10000, "Invalid cached codes header");
        frames.codes.resize((size_t)(frames.codebooks * frames.frames));
        for (auto & code : frames.codes) {
            in >> code;
            check(!in.fail() && code >= 0 && code < assets->mula_config.audio_vocab_size, "Invalid cached code");
        }
    } else {
        fprintf(stderr, "[HeartMuLa test] Loading generator\n");
        hm::HeartMuLaWeightsRuntime model(assets, type, 0, 8,
            32ull << 20, 64ull << 20, 64ull << 20, 64ull << 20,
            32ull << 20, 32ull << 20, 32ull << 20);
        if (std::getenv("HEARTMULA_BENCH_HEAD_ONLY")) {
            run_audio_heads(model);
            return;
        }
        // Component probe: preseed KV rather than generating a long track.
        // Synthetic states are for latency only, never a quality oracle.
        if (const char * probe = std::getenv("HEARTMULA_BENCH_CONTEXT")) {
            const int64_t context = std::stoll(probe);
            const bool decoder = std::getenv("HEARTMULA_BENCH_DECODER") != nullptr;
            const auto & config = decoder ? assets->mula_config.decoder : assets->mula_config.backbone;
            const int64_t batch = std::getenv("HEARTMULA_BENCH_BATCH")
                ? std::stoll(std::getenv("HEARTMULA_BENCH_BATCH")) : 2;
            const int64_t repeats = decoder ? assets->mula_config.audio_num_codebooks - 2 : 4;
            check(batch > 0 && batch <= 4, "Probe batch must be 1..4");
            check(context > 0 && context + repeats + 1 <= config.max_seq_len,
                "Probe context outside model limits");
            const int64_t capacity = std::getenv("HEARTMULA_BENCH_CAPACITY")
                ? std::stoll(std::getenv("HEARTMULA_BENCH_CAPACITY")) : context + repeats + 1;
            check(capacity >= context + repeats + 1 && capacity <= config.max_seq_len,
                "Invalid probe capacity");
            engine::runtime::TransformerKVState kv;
            kv.current_end = context;
            kv.layers.resize(config.num_layers);
            const int64_t row = batch * config.num_kv_heads * (config.embed_dim / config.num_heads);
            for (auto & layer : kv.layers) {
                layer.valid_steps = context;
                layer.key.resize((size_t)(context * row));
                layer.value.resize(layer.key.size());
                for (size_t i = 0; i < layer.key.size(); ++i) {
                    layer.key[i] = .1f * std::sin((i % 65521) * .013f);
                    layer.value[i] = .1f * std::cos((i % 65521) * .017f);
                }
            }
            hm::HeartMuLaBackboneCachedState state;
            hm::HeartMuLaDecoderCachedState decoder_state;
            if (decoder) model.reset_decoder_cached_state(decoder_state, std::move(kv));
            else model.reset_backbone_cached_state(state, std::move(kv));
            std::vector<float> embedding((size_t)(batch * assets->mula_config.backbone.embed_dim));
            for (size_t i = 0; i < embedding.size(); ++i)
                embedding[i] = std::sin((i % 65521) * .019f);
            std::ofstream dump;
            if (const char * path = std::getenv("HEARTMULA_BENCH_CONTEXT_OUTPUT")) {
                dump.open(path, std::ios::binary);
                check(dump.good(), "Could not open context probe output");
            }
            for (int i = 0; i <= repeats; ++i) {
                const auto start = std::chrono::steady_clock::now();
                hm::HeartMuLaBackboneResult result;
                if (decoder) {
                    auto decoded = model.decoder_cached_step(
                        embedding, batch, i, decoder_state, capacity);
                    result.logits.values = std::move(decoded.logits.values);
                    result.last_hidden.values = std::move(decoded.last_hidden.values);
                } else {
                    result = model.backbone_cached_step(
                        embedding, batch, state, capacity);
                }
                const double ms = std::chrono::duration<double, std::milli>(
                    std::chrono::steady_clock::now() - start).count();
                double norm = 0;
                for (float value : result.logits.values) {
                    check(std::isfinite(value), "Nonfinite probe logits");
                    norm += (double)value * value;
                }
                if (dump.is_open()) {
                    for (const auto * values : {&result.logits.values, &result.last_hidden.values})
                        dump.write(reinterpret_cast<const char *>(values->data()), values->size() * sizeof(float));
                    check(dump.good(), "Could not write context probe output");
                }
                fprintf(stderr, "[HeartMuLa context probe] component=%s context=%lld batch=%lld iteration=%d %s ms=%.3f logits_l2=%.9g\n",
                    decoder ? "decoder" : "backbone", (long long)context, (long long)batch, i, i == 0 ? "cold" : "warm",
                    ms, std::sqrt(norm));
            }
            return;
        }
        auto started = std::chrono::steady_clock::now();
        frames = hm::generate_heartmula_frames(request, tokenizer, model, 42,
            [&](int64_t frame, int64_t total) {
                fprintf(stderr, "[HeartMuLa AR] %lld/%lld elapsed=%.3fs\n",
                    (long long)frame, (long long)total,
                    std::chrono::duration<double>(std::chrono::steady_clock::now() - started).count());
                return true;
            });
    }
    {
        std::ofstream codes(std::string(argv[6]) + ".codes");
        codes << frames.codebooks << ' ' << frames.frames << ' ' << frames.codec_randn_philox_offset
              << ' ' << frames.codec_randn_call_offset_blocks << '\n';
        for (int32_t code : frames.codes) codes << code << ' ';
        check(codes.good(), "Could not save diagnostic codes");
    }
    if (std::getenv("HEARTMULA_BENCH_AR_ONLY")) return;
    fprintf(stderr, "[HeartMuLa test] Loading codec\n");
    engine::core::ExecutionContext execution({type, 0, 8});
    engine::codecs::HeartCodecRuntimeOptions codec_options;
    auto codec_started = std::chrono::steady_clock::now();
    codec_options.scalar_input_observer = [&](const std::vector<float> & values, int64_t batch, int64_t count) {
        fprintf(stderr, "[HeartMuLa test] Scalar input B=%lld T=%lld elapsed=%.3fs\n",
            (long long)batch, (long long)count,
            std::chrono::duration<double>(std::chrono::steady_clock::now() - codec_started).count());
        if (const char * path = std::getenv("HEARTMULA_BENCH_LATENTS_OUTPUT")) {
            std::ofstream file(path, std::ios::binary);
            file.write(reinterpret_cast<const char *>(values.data()), values.size() * sizeof(float));
            check(file.good(), "Could not save diagnostic latents");
            if (std::getenv("HEARTMULA_BENCH_LATENTS_ONLY")) throw LatentsReady{};
        }
    };
    engine::codecs::HeartCodecRuntime codec(assets->codec_weights, execution, assets->codec_config, codec_options);
    engine::codecs::HeartCodecDecodedAudio audio;
    if (std::getenv("HEARTMULA_BENCH_LINEAR_FORWARD")) {
        audio.values = run_linear_reference(codec);
    } else if (std::getenv("HEARTMULA_BENCH_FLOW_FORWARD")) {
        constexpr int64_t count = 744;
        std::vector<float> input((size_t)(2 * count * assets->codec_config.in_channels));
        for (size_t i = 0; i < input.size(); ++i) input[i] = std::sin((i % 65521) * .013f);
        auto estimate = codec.estimate_flow(input, 2, count, {.5f, .5f});
        audio.values = std::move(estimate.values);
    } else if (const char * path = std::getenv("HEARTMULA_BENCH_LATENTS_INPUT")) {
        std::ifstream file(path, std::ios::binary | std::ios::ate);
        const auto size = file.tellg();
        const size_t row_bytes = 2 * assets->codec_config.latent_hidden_dim * sizeof(float);
        check(size > 0 && (size_t)size % row_bytes == 0, "Invalid scalar input size");
        std::vector<float> values((size_t)size / sizeof(float));
        file.seekg(0);
        file.read(reinterpret_cast<char *>(values.data()), size);
        check(file.good(), "Could not read scalar input");
        audio = codec.decode_scalar_latents(values, 2, (size_t)size / row_bytes);
    } else {
        engine::codecs::HeartCodecDecodeOptions options;
        if (const char * steps = std::getenv("HEARTMULA_BENCH_CODEC_STEPS"))
            options.num_inference_steps = std::stoll(steps);
        check(options.num_inference_steps > 0, "Codec steps must be positive");
        options.progress = [&](int64_t step, int64_t total) {
            fprintf(stderr, "[HeartMuLa codec probe] flow=%lld/%lld elapsed=%.3fs\n",
                (long long)step, (long long)total,
                std::chrono::duration<double>(std::chrono::steady_clock::now() - codec_started).count());
            return true;
        };
        audio = codec.detokenize_codes(frames.codes, frames.frames, frames.codebooks, options, 42,
            frames.codec_randn_philox_offset, frames.codec_randn_call_offset_blocks);
    }
    fprintf(stderr, "[HeartMuLa test] Codec total=%.3fs\n",
        std::chrono::duration<double>(std::chrono::steady_clock::now() - codec_started).count());
    std::ofstream out(argv[6], std::ios::binary);
    out.write(reinterpret_cast<const char *>(audio.values.data()), audio.values.size() * sizeof(float));
    check(out.good(), "Could not save PCM");
    fprintf(stderr, "[HeartMuLa test] frames=%lld samples=%zu rate=%d\n",
        (long long)frames.frames, audio.values.size(), assets->codec_config.sample_rate);
}
}
int main(int argc, char ** argv) {
    try {
        if (argc == 3 && std::strcmp(argv[1], "--attention") == 0) {
            run_attention(argv[2]);
        } else if (argc <= 2) {
            const char * device = argc == 2 ? argv[1] : "CPU";
            run_operations(device);
            run_convolutions(device);
        }
        else generate(argc, argv);
        return 0;
    } catch (const LatentsReady &) {
        fprintf(stderr, "[HeartMuLa test] Latent capture complete\n");
        return 0;
    } catch (const std::exception & e) {
        fprintf(stderr, "[HeartMuLa test] FAIL: %s\n", e.what());
        return 1;
    }
}
