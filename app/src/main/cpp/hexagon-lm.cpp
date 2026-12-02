#include <cstdio>
#include "ggml-backend.h"
#include "ggml-hexagon.h"

int ace_lm_main(int argc, char ** argv);
bool ace_android_cancel(void *) { return false; }

int main(int argc, char ** argv) {
    ggml_backend_reg_t reg = ggml_backend_hexagon_reg();
    if (!reg) { fprintf(stderr, "Hexagon registration failed\n"); return 1; }
    return ace_lm_main(argc, argv);
}
