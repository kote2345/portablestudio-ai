#!/system/bin/sh
# Run from a device diagnostic directory containing the binary, GGUF and DSP.
# No codec or long generation. Keep artifacts for numerical comparison.
set -eu
export LD_LIBRARY_PATH=.
export ADSP_LIBRARY_PATH=.
test_binary=./heartmula-grouped-verify
model=heartmula-q8_0.gguf

for batch in 1 2; do
    for context in 1 128 2251; do
        name=grouped-backbone-b${batch}-c${context}
        for suffix in 0 1 repeat; do
            mode=0
            if [ "$suffix" = 1 ]; then mode=1; fi
            HEARTMULA_HEXAGON_GROUPED_ATTN=$mode HEARTMULA_BENCH_BATCH=$batch \
              HEARTMULA_BENCH_CONTEXT=$context HEARTMULA_BENCH_CONTEXT_OUTPUT=$name-$suffix.bin \
              "$test_binary" hexagon "$model" /dev/null /dev/null 1 unused > "$name-$suffix.log" 2>&1
        done
    done
    name=grouped-decoder-b${batch}
    for suffix in 0 1 repeat; do
        mode=0
        if [ "$suffix" = 1 ]; then mode=1; fi
        HEARTMULA_HEXAGON_GROUPED_ATTN=$mode HEARTMULA_BENCH_BATCH=$batch \
          HEARTMULA_BENCH_DECODER=1 HEARTMULA_BENCH_CONTEXT=2 \
          HEARTMULA_BENCH_CONTEXT_OUTPUT=$name-$suffix.bin \
          "$test_binary" hexagon "$model" /dev/null /dev/null 1 unused > "$name-$suffix.log" 2>&1
    done
done
