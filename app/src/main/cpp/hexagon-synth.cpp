#include <cstdio>
#include "ggml-backend.h"
#include "ggml-hexagon.h"

int ace_synth_main(int argc, char ** argv);
bool ace_android_cancel(void *) { return false; }

int main(int argc, char ** argv) {
    if (!ggml_backend_hexagon_reg()) {
        fprintf(stderr, "Hexagon registration failed\n");
        return 1;
    }
    return ace_synth_main(argc, argv);
}
