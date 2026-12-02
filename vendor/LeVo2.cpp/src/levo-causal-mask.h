#pragma once

#include "ggml.h"

// Newer GGML removed diag_mask_inf. Construct the same causal mask from
// ordinary graph operations without modifying the shared GGML source.
// shared_mask may be reused only inside one graph with identical key/query
// counts and past offset (for example, all layers of one Llama tower).
static inline ggml_tensor * levo_causal_mask(ggml_context * ctx, ggml_tensor * scores, int past,
                                            ggml_tensor ** shared_mask = nullptr) {
    // Cached single-token decode has no future keys: all positions already
    // present in the cache are visible. Avoid constructing ARANGE/STEP/LOG
    // mask subgraphs for every layer and every token (CPU/HTP round trips).
    if (scores->ne[0] <= static_cast<int64_t>(past) + 1) return scores;
    if (shared_mask && *shared_mask) return ggml_add(ctx, scores, *shared_mask);
    ggml_tensor * keys = ggml_arange(ctx, 0.0f, static_cast<float>(scores->ne[0]), 1.0f);
    ggml_tensor * queries = ggml_arange(ctx, static_cast<float>(past + 1),
                                        static_cast<float>(past + 1 + scores->ne[1]), 1.0f);
    queries = ggml_reshape_2d(ctx, queries, 1, scores->ne[1]);
    ggml_tensor * shape = ggml_new_tensor_2d(ctx, GGML_TYPE_F32, scores->ne[0], scores->ne[1]);
    keys = ggml_repeat(ctx, keys, shape);
    queries = ggml_repeat(ctx, queries, shape);
    ggml_tensor * mask = ggml_log(ctx, ggml_step(ctx, ggml_sub(ctx, queries, keys)));
    if (shared_mask) *shared_mask = mask;
    return ggml_add(ctx, scores, mask);
}
