#include "levo.h"
#include "../vendor/LeVo2.cpp/src/levo-conditioner.h"
#include "../vendor/LeVo2.cpp/src/levo-kv.h"
#include <algorithm>
#include <cmath>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <thread>
#include <unistd.h>

struct finished {};
static bool parity(const char * path, const std::string & mode) {
    ggml_backend_load_all();
    auto backend = ggml_backend_init_by_name("HTP0", nullptr);
    if (!backend) return false;
    bool ok = true;
    {
        levo::detail::model_load_options options;
        options.backend = backend;
        auto model = levo::detail::model::load_gguf(path, options);
        const auto & tk = model->tokenizer();
        auto tokenizer = levo::ByteLevelBPETokenizer::load_embedded(
            tk.tokens, tk.merges, tk.added_tokens_json, tk.config_json);
        const auto conditions = levo::detail::prepare_conditioning(
            *model, tokenizer, "[verse] Hello world.", "pop");
        if (mode.rfind("decode-", 0) == 0) {
            setenv("LEVO_ANDROID_PREFILL_BLOCK", "16", 1);
            auto session = levo::detail::kv_session::create(model, true, conditions.conditional.main.prefix + 64);
            session->prefill_conditioned_prefix(conditions.conditional);
            std::unique_ptr<levo::detail::kv_session> null_session;
            if (mode.rfind("decode-cfg-", 0) == 0) {
                null_session = levo::detail::kv_session::create(model, true, conditions.null_condition.main.prefix + 64);
                null_session->prefill_conditioned_prefix(conditions.null_condition);
            }
            const std::string output = "/data/local/tmp/portablestudio-levo-q4-probe/" + mode + ".bin";
            FILE * f = fopen(output.c_str(), "wb");
            if (!f) throw std::runtime_error("cannot create decode comparison file");
            const int special = model->hparams().special_token_id;
            auto warmup = session->decode(special, special, special);
            if (null_session) null_session->decode(special, special, special);
            const auto started = std::chrono::steady_clock::now();
            for (int step = 0; step < 16; ++step) {
                // Identical fixed inputs isolate execution cost and numerical
                // differences from sampling or early EOS.
                auto logits = session->decode(step, step + 1, step + 2);
                for (const auto * stream : {&logits.mixed_logits, &logits.vocal_logits, &logits.bgm_logits})
                    if (fwrite(stream->data(), sizeof(float), stream->size(), f) != stream->size())
                        throw std::runtime_error("cannot write decode comparison");
                if (null_session) {
                    auto null_logits = null_session->decode(step, step + 1, step + 2);
                    for (const auto * stream : {&null_logits.mixed_logits, &null_logits.vocal_logits, &null_logits.bgm_logits})
                        if (fwrite(stream->data(), sizeof(float), stream->size(), f) != stream->size())
                            throw std::runtime_error("cannot write null decode comparison");
                }
            }
            fclose(f);
            double seconds = std::chrono::duration<double>(std::chrono::steady_clock::now() - started).count();
            printf("DECODE %s steps=16 seconds=%.6f steps_per_second=%.3f\n",
                   mode.c_str(), seconds, 16.0 / seconds);
        } else {
        for (const auto * condition : {&conditions.conditional, &conditions.null_condition}) {
            std::vector<float> reference;
            for (const char * block : {"16", mode == "repeat" ? "16" : "32"}) {
                setenv("LEVO_ANDROID_PREFILL_BLOCK", block, 1);
                auto session = levo::detail::kv_session::create(model, true, condition->main.prefix + 276);
                session->prefill_conditioned_prefix(*condition);
                const int special = model->hparams().special_token_id;
                auto logits = session->decode(special, special, special);
                std::vector<float> values;
                for (const auto * stream : {&logits.mixed_logits, &logits.vocal_logits, &logits.bgm_logits})
                    values.insert(values.end(), stream->begin(), stream->end());
                if (reference.empty()) { reference = std::move(values); continue; }
                double squared = 0, base = 0;
                float maximum = 0;
                for (size_t i=0; i<values.size(); ++i) {
                    if (!std::isfinite(values[i]) || !std::isfinite(reference[i])) ok = false;
                    double delta = double(values[i]) - reference[i];
                    squared += delta * delta;
                    base += double(reference[i]) * reference[i];
                    maximum = std::max(maximum, float(std::fabs(delta)));
                }
                double relative = std::sqrt(squared / std::max(base, 1.0e-30));
                printf("PARITY 16 vs %s branch=%s max_error=%.8f relative_rms=%.8f\n",
                    block, condition == &conditions.conditional ? "conditional" : "null", maximum, relative);
                ok = ok && maximum < 0.05f && relative < 0.005;
            }
        }
        }
    }
    ggml_backend_free(backend);
    return ok;
}
static long available_kb() {
    FILE * f = fopen("/proc/meminfo", "r");
    if (!f) return -1;
    char line[256];
    long value = -1;
    while (fgets(line, sizeof(line), f))
        if (sscanf(line, "MemAvailable: %ld kB", &value) == 1) break;
    fclose(f);
    return value;
}
int main(int argc, char ** argv) {
    if (argc != 2 && argc != 3) return 2;
    setvbuf(stdout, nullptr, _IONBF, 0);
    std::atomic<bool> done{false};
    std::atomic<long> minimum{available_kb()};
    std::thread guard([&] {
        const auto start = std::chrono::steady_clock::now();
        while (!done) {
            long memory = available_kb();
            if (memory >= 0 && memory < minimum) minimum = memory;
            if (memory < 0 || memory < 3L * 1024 * 1024 ||
                std::chrono::steady_clock::now() - start > std::chrono::seconds(85)) {
                fprintf(stderr, "BENCH STOP: memory_kb=%ld or time limit\n", memory);
                _exit(78);
            }
            usleep(250000);
        }
    });
    int result = 1;
    double prefill_start = -1;
    try {
        if (argc == 3) {
            result = parity(argv[1], argv[2]) ? 0 : 3;
            printf("PARITY RESULT %s\n", result == 0 ? "PASS" : "FAIL");
            throw finished{};
        }
        levo::generation_config cfg;
        cfg.model_path = argv[1];
        cfg.backend = levo::backend_kind::cpu; // LEVO_ANDROID_DEVICE selects HTP.
        cfg.duration_seconds = 1;
        cfg.description = "pop";
        cfg.lyrics = "[verse] Hello world.";
        cfg.seed = 42;
        levo::generate_tokens(cfg, [&](const levo::generation_progress & p) {
            if (p.stage == levo::generation_stage::prefilling && prefill_start < 0) {
                prefill_start = p.elapsed_seconds;
                printf("BENCH PREFILL START %.3f\n", prefill_start);
            }
            if (p.stage == levo::generation_stage::generating) {
                printf("BENCH PASS block=%s prefill_seconds=%.3f min_available_mb=%.1f\n",
                       getenv("LEVO_ANDROID_PREFILL_BLOCK"), p.elapsed_seconds - prefill_start,
                       minimum.load() / 1024.0);
                throw finished{};
            }
        });
    } catch (const finished &) {
        if (argc == 2) result = 0;
    } catch (const std::exception & e) {
        fprintf(stderr, "BENCH FAIL: %s\n", e.what());
    }
    done = true;
    guard.join();
    return result;
}
