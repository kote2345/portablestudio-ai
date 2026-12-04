#include "engine/framework/modules/activation_modules.h"
#include <stdexcept>

// HeartMuLa and HeartCodec use only SiLU and LeakyReLU.
namespace engine::modules {
namespace {
const core::ModulePortSpec inputs[] = {{"input", core::PortKind::Activation, false}};
const core::ModulePortSpec outputs[] = {{"output", core::PortKind::Activation, false}};
const core::ModuleSchema silu = {"SiLU", "nn.activation", inputs, 1, outputs, 1, "SiLU activation."};
const core::ModuleSchema leaky = {"LeakyReLU", "nn.activation", inputs, 1, outputs, 1, "Leaky ReLU activation."};
}
const core::ModuleSchema & SiluModule::schema() const noexcept { return static_schema(); }
const core::ModuleSchema & SiluModule::static_schema() noexcept { return silu; }
core::TensorValue SiluModule::build(core::ModuleBuildContext & ctx, const core::TensorValue & input) const {
    if (!ctx.ggml) throw std::runtime_error("ModuleBuildContext.ggml is null");
    core::validate_rank_between(input, 1, core::kMaxTensorRank, "input");
    const auto contiguous = core::ensure_backend_addressable_layout(ctx, input);
    return core::wrap_tensor(ggml_silu(ctx.ggml, contiguous.tensor), input.shape,
        preserve_input_type_ ? input.type : GGML_TYPE_F32);
}
LeakyReluModule::LeakyReluModule(LeakyReluConfig config) : config_(config) {}
const LeakyReluConfig & LeakyReluModule::config() const noexcept { return config_; }
const core::ModuleSchema & LeakyReluModule::schema() const noexcept { return static_schema(); }
const core::ModuleSchema & LeakyReluModule::static_schema() noexcept { return leaky; }
core::TensorValue LeakyReluModule::build(core::ModuleBuildContext & ctx, const core::TensorValue & input) const {
    if (!ctx.ggml) throw std::runtime_error("ModuleBuildContext.ggml is null");
    core::validate_rank_between(input, 1, core::kMaxTensorRank, "input");
    const auto contiguous = core::ensure_backend_addressable_layout(ctx, input);
    return core::wrap_tensor(ggml_leaky_relu(ctx.ggml, contiguous.tensor, config_.negative_slope, false),
        input.shape, GGML_TYPE_F32);
}
}
