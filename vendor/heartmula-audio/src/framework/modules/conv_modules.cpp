#include "engine/framework/modules/conv_modules.h"
#include "engine/framework/modules/structural_modules.h"
#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <stdexcept>
#include <vector>

// The codec requires ordinary 1D convolution and transposed 1D convolution.
// No CUDA/Metal-specific dispatch or unrelated 2D/3D model layers are needed.
namespace engine::modules {
namespace {
const core::ModulePortSpec inputs[] = {{"input", core::PortKind::Activation, false}};
const core::ModulePortSpec outputs[] = {{"output", core::PortKind::Activation, false}};
const core::ModuleSchema conv = {"Conv1d", "nn.conv", inputs, 1, outputs, 1, "1D convolution."};
const core::ModuleSchema transpose = {"ConvTranspose1d", "nn.conv", inputs, 1, outputs, 1, "Transposed 1D convolution."};

ggml_tensor * concat_time_balanced(core::ModuleBuildContext & ctx, std::vector<ggml_tensor *> chunks) {
    while (chunks.size() > 1) {
        std::vector<ggml_tensor *> next;
        for (size_t i = 0; i < chunks.size(); i += 2)
            next.push_back(i + 1 == chunks.size() ? chunks[i] : ggml_concat(ctx.ggml, chunks[i], chunks[i + 1], 0));
        chunks = std::move(next);
    }
    return chunks.front();
}

core::TensorValue contiguous_f32(core::ModuleBuildContext & ctx, const core::TensorValue & value) {
    auto result = core::ensure_backend_addressable_layout(ctx, value);
    if (result.type != GGML_TYPE_F32)
        result = core::wrap_tensor(ggml_cast(ctx.ggml, result.tensor, GGML_TYPE_F32), value.shape, GGML_TYPE_F32);
    return result;
}

core::TensorValue bias(core::ModuleBuildContext & ctx, const core::TensorValue & output,
    int64_t channels, const std::optional<core::TensorValue> & value) {
    if (!value) throw std::runtime_error("Convolution bias is required");
    core::validate_shape(*value, core::TensorShape::from_dims({channels}), "bias");
    auto * reshaped = ggml_reshape_3d(ctx.ggml, value->tensor, 1, channels, 1);
    const char * direct = std::getenv("HEARTMULA_HEXAGON_CONV_BIAS_BROADCAST");
    if (ctx.backend_type == core::BackendType::Hexagon && (!direct || std::strcmp(direct, "0") != 0)) {
        // Limit row width for HTP's scalar-per-channel broadcast. Concatenate
        // a balanced tree rather than repeatedly copying an ever-growing prefix.
        std::vector<ggml_tensor *> chunks;
        for (int64_t start = 0; start < output.tensor->ne[0]; start += 16384) {
            const int64_t count = std::min<int64_t>(16384, output.tensor->ne[0] - start);
            auto * slice = ggml_view_3d(ctx.ggml, output.tensor, count, output.tensor->ne[1],
                output.tensor->ne[2], output.tensor->nb[1], output.tensor->nb[2],
                static_cast<size_t>(start) * sizeof(float));
            chunks.push_back(ggml_add(ctx.ggml, ggml_cont(ctx.ggml, slice), reshaped));
        }
        return core::wrap_tensor(concat_time_balanced(ctx, std::move(chunks)), output.shape, GGML_TYPE_F32);
    }
    auto * expanded = ggml_repeat(ctx.ggml, reshaped, output.tensor);
    return core::wrap_tensor(ggml_add(ctx.ggml, output.tensor, expanded), output.shape, GGML_TYPE_F32);
}

ggml_tensor * batch_view(core::ModuleBuildContext & ctx, const core::TensorValue & input, int64_t batch) {
    auto * view = ggml_view_2d(ctx.ggml, input.tensor, input.tensor->ne[0], input.tensor->ne[1],
        input.tensor->nb[1], (size_t)batch * input.tensor->nb[2]);
    const char * direct = std::getenv("HEARTMULA_HEXAGON_BATCH_VIEW");
    if (ctx.backend_type == core::BackendType::Hexagon &&
        (!direct || std::strcmp(direct, "0") != 0) && ggml_is_contiguous(view)) return view;
    return ggml_cont(ctx.ggml, view);
}
}
Conv1dModule::Conv1dModule(Conv1dConfig config) : config_(config) {
    if (config.in_channels <= 0 || config.out_channels <= 0 || config.kernel_size <= 0 ||
        config.stride <= 0 || config.dilation <= 0 || config.padding < 0)
        throw std::runtime_error("Invalid Conv1d dimensions");
    if (config.bf16_compute || config.per_tap)
        throw std::runtime_error("HeartCodec requires standard F32 convolution");
}
const Conv1dConfig & Conv1dModule::config() const noexcept { return config_; }
const core::ModuleSchema & Conv1dModule::schema() const noexcept { return static_schema(); }
const core::ModuleSchema & Conv1dModule::static_schema() noexcept { return conv; }
core::TensorValue Conv1dModule::build(core::ModuleBuildContext & ctx,
    const core::TensorValue & input, const Conv1dWeights & weights) const {
    if (!ctx.ggml) throw std::runtime_error("ModuleBuildContext.ggml is null");
    core::validate_rank_between(input, 3, 3, "input");
    core::validate_shape(input, core::TensorShape::from_dims(
        {input.shape.dims[0], config_.in_channels, input.shape.dims[2]}), "input");
    core::validate_shape(weights.weight, core::TensorShape::from_dims(
        {config_.out_channels, config_.in_channels, config_.kernel_size}), "weight");
    const int64_t frames = (input.shape.dims[2] + 2 * config_.padding -
        config_.dilation * (config_.kernel_size - 1) - 1) / config_.stride + 1;
    if (frames <= 0) throw std::runtime_error("Conv1d has no output frames");
    const auto x = contiguous_f32(ctx, input);
    const auto w = contiguous_f32(ctx, weights.weight);
    const char * chunk_bias = std::getenv("HEARTMULA_HEXAGON_CHUNK_BIAS");
    const bool use_chunk_bias = ctx.backend_type == core::BackendType::Hexagon &&
        config_.use_bias && (!chunk_bias || std::strcmp(chunk_bias, "0") != 0);
    auto add_chunk_bias = [&](ggml_tensor * tensor) {
        if (!use_chunk_bias) return tensor;
        if (!weights.bias) throw std::runtime_error("Convolution bias is required");
        core::validate_shape(*weights.bias, core::TensorShape::from_dims({config_.out_channels}), "bias");
        return ggml_add(ctx.ggml, tensor,
            ggml_reshape_2d(ctx.ggml, weights.bias->tensor, 1, config_.out_channels));
    };
    auto bias_chunks = [&](ggml_tensor * tensor, int64_t length) {
        std::vector<ggml_tensor *> biased;
        for (int64_t offset = 0; offset < length; offset += 16384) {
            const int64_t count = std::min<int64_t>(16384, length - offset);
            biased.push_back(add_chunk_bias(ggml_cont(ctx.ggml, ggml_view_2d(ctx.ggml,
                tensor, count, config_.out_channels, tensor->nb[1],
                static_cast<size_t>(offset) * sizeof(float)))));
        }
        return concat_time_balanced(ctx, std::move(biased));
    };
    core::TensorValue result;
    for (int64_t b = 0; b < input.shape.dims[0]; ++b) {
        auto * source = batch_view(ctx, x, b);
        ggml_tensor * raw = nullptr;
        if (ctx.backend_type == core::BackendType::Hexagon && frames > 32768) {
            // Bound HMX matrix dimensions and im2col workspace. Overlapping
            // input windows produce disjoint output ranges, with unchanged
            // padding, dilation and convolution weights.
            source = ggml_pad_ext(ctx.ggml, source, config_.padding, config_.padding, 0, 0, 0, 0, 0, 0);
            std::vector<ggml_tensor *> chunks;
            const char * balanced = std::getenv("HEARTMULA_HEXAGON_BALANCED_CONV");
            const bool use_balanced = !balanced || std::strcmp(balanced, "0") != 0;
            for (int64_t start = 0; start < frames; start += 32768) {
                const int64_t count = std::min<int64_t>(32768, frames - start);
                const int64_t width = (count - 1) * config_.stride + config_.dilation * (config_.kernel_size - 1) + 1;
                auto * window = ggml_cont(ctx.ggml, ggml_view_2d(ctx.ggml, source,
                    width, config_.in_channels, source->nb[1], (size_t)(start * config_.stride) * sizeof(float)));
                auto * chunk = ggml_conv_1d(ctx.ggml, w.tensor, window, config_.stride, 0, config_.dilation);
                // Bound HTP scalar-broadcast rows without rebuilding the full
                // convolution result merely to apply its channel bias.
                if (use_chunk_bias) {
                    chunk = bias_chunks(chunk, count);
                }
                if (use_balanced) chunks.push_back(chunk);
                else raw = raw ? ggml_concat(ctx.ggml, raw, chunk, 0) : chunk;
            }
            if (use_balanced) raw = concat_time_balanced(ctx, std::move(chunks));
        } else {
            raw = ggml_conv_1d(ctx.ggml, w.tensor, source, config_.stride, config_.padding, config_.dilation);
            if (use_chunk_bias) {
                raw = bias_chunks(raw, frames);
            }
        }
        auto part = core::wrap_tensor(ggml_reshape_3d(ctx.ggml, raw, frames, config_.out_channels, 1),
            core::TensorShape::from_dims({1, config_.out_channels, frames}), GGML_TYPE_F32);
        result = result.valid() ? ConcatModule({0}).build(ctx, result, part) : part;
    }
    return config_.use_bias && !use_chunk_bias ? bias(ctx, result, config_.out_channels, weights.bias) : result;
}

ConvTranspose1dModule::ConvTranspose1dModule(ConvTranspose1dConfig config) : config_(config) {
    if (config.in_channels <= 0 || config.out_channels <= 0 || config.kernel_size <= 0 ||
        config.stride <= 0 || config.dilation != 1 || config.padding < 0)
        throw std::runtime_error("Invalid HeartCodec transposed convolution");
}
const ConvTranspose1dConfig & ConvTranspose1dModule::config() const noexcept { return config_; }
const core::ModuleSchema & ConvTranspose1dModule::schema() const noexcept { return static_schema(); }
const core::ModuleSchema & ConvTranspose1dModule::static_schema() noexcept { return transpose; }
core::TensorValue ConvTranspose1dModule::build(core::ModuleBuildContext & ctx,
    const core::TensorValue & input, const ConvTranspose1dWeights & weights) const {
    if (!ctx.ggml) throw std::runtime_error("ModuleBuildContext.ggml is null");
    core::validate_rank_between(input, 3, 3, "input");
    core::validate_shape(input, core::TensorShape::from_dims(
        {input.shape.dims[0], config_.in_channels, input.shape.dims[2]}), "input");
    core::validate_shape(weights.weight, core::TensorShape::from_dims(
        {config_.in_channels, config_.out_channels, config_.kernel_size}), "weight");
    const auto x = contiguous_f32(ctx, input);
    const auto w = contiguous_f32(ctx, weights.weight);
    const int64_t frames = (input.shape.dims[2] - 1) * config_.stride -
        2 * config_.padding + config_.kernel_size;
    if (frames <= 0) throw std::runtime_error("Transposed convolution has no output frames");
    // Same F32 GEMM + overlap-add lowering as the upstream codec's GPU path.
    auto * matrix = ggml_reshape_2d(ctx.ggml,
        ggml_cont(ctx.ggml, ggml_permute(ctx.ggml, w.tensor, 1, 2, 0, 3)),
        config_.in_channels, config_.kernel_size * config_.out_channels);
    core::TensorValue result;
    for (int64_t b = 0; b < input.shape.dims[0]; ++b) {
        auto * columns = ggml_mul_mat(ctx.ggml, matrix,
            ggml_cont(ctx.ggml, ggml_transpose(ctx.ggml, batch_view(ctx, x, b))));
        ggml_tensor * raw;
        if (ctx.backend_type == core::BackendType::Hexagon && config_.kernel_size == 2 * config_.stride) {
            // HeartCodec's K=2*S transposed convolutions: interleave each half
            // of the kernel, shift the second half by S, then overlap-add.
            // Transpose the full columns matrix first: the backend handles
            // this layout more efficiently than gathering tiny stride-wide
            // fragments from every input frame. Arithmetic stays unchanged.
            ggml_tensor * phases[2];
            const char * transpose_first = std::getenv("HEARTMULA_HEXAGON_PHASE_TRANSPOSE");
            ggml_tensor * transposed = !transpose_first || std::strcmp(transpose_first, "0") != 0
                ? ggml_cont(ctx.ggml, ggml_transpose(ctx.ggml, columns)) : nullptr;
            for (int phase = 0; phase < 2; ++phase) {
                if (transposed) {
                    auto * view = ggml_view_3d(ctx.ggml, transposed, input.shape.dims[2],
                        config_.stride, config_.out_channels, transposed->nb[1],
                        config_.kernel_size * transposed->nb[1],
                        phase * config_.stride * transposed->nb[1]);
                    phases[phase] = ggml_reshape_2d(ctx.ggml,
                        ggml_cont(ctx.ggml, ggml_permute(ctx.ggml, view, 1, 0, 2, 3)),
                        config_.stride * input.shape.dims[2], config_.out_channels);
                    continue;
                }
                auto * view = ggml_view_3d(ctx.ggml, columns, config_.stride,
                    config_.out_channels, input.shape.dims[2],
                    config_.kernel_size * sizeof(float), columns->nb[1],
                    phase * config_.stride * sizeof(float));
                phases[phase] = ggml_reshape_2d(ctx.ggml,
                    ggml_cont(ctx.ggml, ggml_permute(ctx.ggml, view, 0, 2, 1, 3)),
                    config_.stride * input.shape.dims[2], config_.out_channels);
            }
            auto * left = ggml_pad_ext(ctx.ggml, phases[0], 0, config_.stride, 0, 0, 0, 0, 0, 0);
            auto * right = ggml_pad_ext(ctx.ggml, phases[1], config_.stride, 0, 0, 0, 0, 0, 0, 0);
            auto * sum = ggml_add(ctx.ggml, left, right);
            raw = ggml_cont(ctx.ggml, ggml_view_2d(ctx.ggml, sum, frames,
                config_.out_channels, sum->nb[1], config_.padding * sizeof(float)));
        } else {
            raw = ggml_col2im_1d(ctx.ggml, columns, config_.stride,
                (int)config_.out_channels, config_.padding);
        }
        auto part = core::wrap_tensor(ggml_reshape_3d(ctx.ggml, raw, frames, config_.out_channels, 1),
            core::TensorShape::from_dims({1, config_.out_channels, frames}), GGML_TYPE_F32);
        result = result.valid() ? ConcatModule({0}).build(ctx, result, part) : part;
    }
    return config_.use_bias ? bias(ctx, result, config_.out_channels, weights.bias) : result;
}
}
