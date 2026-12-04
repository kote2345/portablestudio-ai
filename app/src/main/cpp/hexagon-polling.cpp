// Per-engine host backend: reuse the upstream implementation and DSP ABI,
// but bound active completion polling to 30 ms before blocking.
// Each engine links its own private instance.
// Linking this translation unit directly keeps the original host entry point
// in the static archive out of these engines. DSP libraries remain unchanged.
#include <chrono>
#include <cstdlib>
#include <dspqueue.h>
#include <AEEStdErr.h>

static AEEResult bounded_dspqueue_read(
    dspqueue_t queue, uint32_t * flags,
    uint32_t max_buffers, uint32_t * num_buffers, dspqueue_buffer * buffers,
    uint32_t max_message_length, uint32_t * message_length, uint8_t * message,
    uint32_t timeout_us) {
    if (timeout_us == 0 || std::getenv("PORTABLESTUDIO_DISABLE_BOUNDED_POLLING")) {
        return dspqueue_read(queue, flags, max_buffers, num_buffers, buffers,
                             max_message_length, message_length, message, timeout_us);
    }
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(30);
    do {
        const auto result = dspqueue_read(queue, flags, max_buffers, num_buffers, buffers,
                                          max_message_length, message_length, message, 0);
        if (result != AEE_EEXPIRED && result != AEE_EWOULDBLOCK) return result;
    } while (std::chrono::steady_clock::now() < deadline);
    return dspqueue_read(queue, flags, max_buffers, num_buffers, buffers,
                         max_message_length, message_length, message, timeout_us);
}

#define dspqueue_read bounded_dspqueue_read
#include "ggml-hexagon.cpp"
#undef dspqueue_read
