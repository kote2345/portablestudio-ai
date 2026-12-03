#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>

// Private to each engine. A new zero-offset decode starts the next batch item.
class AudioPreview {
    std::mutex mutex;
    std::string prefix;
    int index = -1;
public:
    bool enabled() {
        std::lock_guard<std::mutex> guard(mutex);
        return !prefix.empty();
    }
    void set(const std::string & value) {
        std::lock_guard<std::mutex> guard(mutex);
        prefix = value; index = -1;
    }
    void write(const float * left, const float * right, int count, int offset, int total) {
        std::lock_guard<std::mutex> guard(mutex);
        if (prefix.empty()) return;
        if (offset == 0) ++index;
        if (index < 0) return;
        const std::string path = prefix + "." + std::to_string(index);
        FILE * f = fopen(path.c_str(), offset == 0 ? "wb" : "ab");
        if (!f) return;
        if (offset == 0) {
            const uint64_t frames = (uint64_t) total;
            fwrite(&frames, sizeof(frames), 1, f);
        }
        std::vector<int16_t> pcm((size_t) count * 2);
        for (int i = 0; i < count; ++i) {
            for (int c = 0; c < 2; ++c) {
                float v = (c ? right[i] : left[i]) * 0.5f;
                if (!std::isfinite(v)) v = 0;
                pcm[(size_t) i * 2 + c] =
                    (int16_t) (std::max(-1.0f, std::min(1.0f, v)) * 32767.0f);
            }
        }
        fwrite(pcm.data(), sizeof(int16_t), pcm.size(), f);
        fclose(f);
    }
};
