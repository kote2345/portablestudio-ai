#include "../vendor/LeVo2.cpp/src/levo-flow-conditioning.h"
#include "../vendor/LeVo2.cpp/src/levo-flow-estimator.h"
#include "ggml-backend.h"
#include <cstdio>
#include <exception>
#include <cstdlib>
int main(int argc, char ** argv) {
    if (argc != 2) return 2;
    ggml_backend_load_all();
    auto backend = ggml_backend_init_by_name("HTP0", nullptr);
    if (!backend) return 3;
    int result = 0;
    try {
        levo::flow::load_options options;
        options.backend = backend;
        auto model = levo::flow::model::load_gguf(argv[1], options);
        levo::flow::conditioning conditioner(model);
        levo::flow::conditioning_input input;
        const int frames = std::getenv("LEVO_FLOW_PROBE_FRAMES") ? 1000 : 4;
        input.vocal_codes.assign(frames, 0);
        input.bgm_codes.assign(frames, 0);
        fprintf(stderr, "PROBE: Flow conditioning start\n");
        auto output = conditioner.prepare(input);
        fprintf(stderr, "PROBE: Flow conditioning OK frames=%d\n", output.frames);
        if (std::getenv("LEVO_FLOW_PROBE_ESTIMATOR")) {
            auto estimator = levo::flow::estimator::create(model);
            levo::flow::estimator_input e;
            e.frames = 4;
            e.batch = 1;
            e.timesteps = {0.5f};
            e.model_input.assign(e.frames * model->hparams().hidden_size, 0.01f);
            fprintf(stderr, "PROBE: Flow estimator start\n");
            auto velocity = estimator->velocity(e);
            fprintf(stderr, "PROBE: Flow estimator OK values=%zu\n", velocity.size());
        }
    } catch (const std::exception & e) {
        fprintf(stderr, "PROBE: %s\n", e.what());
        result = 1;
    }
    ggml_backend_free(backend);
    return result;
}
