#pragma once

#include "ggml.h"

#include <cmath>

namespace engine::models::heartmula::detail {

// Single-token GQA, physical layouts:
// Q [dim, 1, batch*heads, 1], K/V [dim, capacity, batch*kv_heads, 1].
// Head order is batch, kv_head, repeat (repeat varies fastest).
// Folding adjacent query heads into ne[1] avoids copying K/V per query head.
// The cache remains F32 and the same mask is applied to every query head.
inline ggml_tensor * grouped_cached_attention(
    ggml_context * ctx, ggml_tensor * q, ggml_tensor * k, ggml_tensor * v,
    ggml_tensor * mask, int64_t repeats) {
    GGML_ASSERT(repeats > 0 && q->ne[1] == 1 && q->ne[3] == 1);
    // Larger groups can cross the backend's HMX threshold (F16 staging).
    // The caller must retain the original path for those configurations.
    GGML_ASSERT(repeats <= 4);
    GGML_ASSERT(q->ne[2] == k->ne[2] * repeats && k->ne[3] == 1);
    GGML_ASSERT(k->ne[0] == q->ne[0] && ggml_are_same_shape(k, v));
    GGML_ASSERT(q->type == GGML_TYPE_F32 && k->type == GGML_TYPE_F32 && v->type == GGML_TYPE_F32);
    GGML_ASSERT(mask->ne[0] == k->ne[1] && mask->ne[1] == 1 &&
                mask->ne[2] == 1 && mask->ne[3] == 1);
    GGML_ASSERT(ggml_is_contiguous(q));
    auto * grouped_q = ggml_reshape_4d(ctx, q, q->ne[0], repeats, k->ne[2], 1);
    auto * scores = ggml_mul_mat(ctx, ggml_cont(ctx, k), grouped_q);
    auto * grouped_mask = ggml_repeat(ctx, mask,
        ggml_new_tensor_4d(ctx, mask->type, mask->ne[0], repeats, 1, 1));
    auto * probabilities = ggml_soft_max_ext(ctx, scores, grouped_mask,
        1.0F / std::sqrt(static_cast<float>(q->ne[0])), 0.0F);
    auto * grouped_v = ggml_cont(ctx, ggml_transpose(ctx, v));
    auto * attended = ggml_mul_mat(ctx, grouped_v, probabilities);
    return ggml_reshape_4d(ctx, attended, q->ne[0], 1, q->ne[2], 1);
}

}  // namespace engine::models::heartmula::detail
