#define DR_FLAC_IMPLEMENTATION
#define DR_FLAC_NO_STDIO
#include "dr_flac.h"
#include <climits>
#include <cstdlib>

float * yue_android_read_flac(const unsigned char * data, size_t size, int * frames, int * rate) {
    drflac * decoder = drflac_open_memory(data, size, nullptr);
    if (!decoder) return nullptr;
    if ((decoder->channels != 1 && decoder->channels != 2) ||
        decoder->totalPCMFrameCount == 0 || decoder->totalPCMFrameCount > INT_MAX ||
        decoder->totalPCMFrameCount > SIZE_MAX / (2 * sizeof(float))) {
        drflac_close(decoder);
        return nullptr;
    }
    size_t count = static_cast<size_t>(decoder->totalPCMFrameCount);
    float * output = static_cast<float *>(malloc(count * 2 * sizeof(float)));
    if (!output) { drflac_close(decoder); return nullptr; }
    float chunk[8192];
    size_t at = 0;
    while (at < count) {
        size_t requested = count - at;
        if (requested > 4096) requested = 4096;
        size_t n = static_cast<size_t>(drflac_read_pcm_frames_f32(decoder, requested, chunk));
        if (!n) break;
        for (size_t i = 0; i < n; ++i) {
            output[at + i] = chunk[i * decoder->channels];
            output[count + at + i] = chunk[i * decoder->channels + decoder->channels - 1];
        }
        at += n;
    }
    *rate = static_cast<int>(decoder->sampleRate);
    drflac_close(decoder);
    if (at != count) { free(output); return nullptr; }
    *frames = static_cast<int>(count);
    return output;
}
