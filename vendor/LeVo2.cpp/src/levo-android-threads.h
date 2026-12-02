#pragma once
#include "ggml-backend.h"
#include <cstdlib>

// Android host sets this only in the isolated LeVo process.
inline void levo_android_set_threads(ggml_backend_t backend) {
    const char * value = std::getenv("LEVO_ANDROID_CPU_THREADS");
    if (!backend || !value) return;
    char * end = nullptr;
    long count = std::strtol(value, &end, 10);
    if (*value == '\0' || *end != '\0' || count < 1 || count > 256) return;
    ggml_backend_dev_t device = ggml_backend_get_device(backend);
    if (!device || ggml_backend_dev_type(device) != GGML_BACKEND_DEVICE_TYPE_CPU) return;
    ggml_backend_reg_t registry = ggml_backend_dev_backend_reg(device);
    if (!registry) return;
    auto set_threads = reinterpret_cast<ggml_backend_set_n_threads_t>(
        ggml_backend_reg_get_proc_address(registry, "ggml_backend_set_n_threads"));
    if (set_threads) set_threads(backend, static_cast<int>(count));
}
