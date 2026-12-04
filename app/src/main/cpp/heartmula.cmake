# Kept out of the APK until the native port passes component tests.
set(HEARTMULA_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../../vendor/heartmula-audio")
set(HEARTMULA_SOURCE_NAMES
    framework/assets/resource_bundle.cpp
    framework/assets/tensor_source.cpp
    framework/assets/torch_bin.cpp
    framework/assets/weight_adapter.cpp
    framework/codecs/heartcodec_runtime.cpp
    framework/core/backend.cpp
    framework/core/execution_context.cpp
    framework/core/host_memory.cpp
    framework/core/load_progress.cpp
    framework/core/module.cpp
    framework/debug/trace.cpp
    framework/io/binary.cpp
    framework/io/filesystem.cpp
    framework/io/json.cpp
    framework/io/safetensors.cpp
    framework/io/yaml.cpp
    framework/model_spec/options.cpp
    framework/model_spec/package.cpp
    framework/model_spec/schema.cpp
    framework/modules/activation_modules.cpp
    framework/modules/conv_modules.cpp
    framework/modules/linear_module.cpp
    framework/modules/lookup_modules.cpp
    framework/modules/norm_modules.cpp
    framework/modules/optimizations/fast_kv_modules.cpp
    framework/modules/positional_modules.cpp
    framework/modules/primitive_modules.cpp
    framework/modules/structural_modules.cpp
    framework/runtime/kv_cache.cpp
    framework/runtime/task_vocabulary.cpp
    framework/sampling/torch_random.cpp
    framework/tokenizers/llama_bpe.cpp
    models/heartmula/assets.cpp
    models/heartmula/generator.cpp
    models/heartmula/mula.cpp
    models/heartmula/tokenizer_text.cpp)
set(HEARTMULA_SOURCES)
foreach(source IN LISTS HEARTMULA_SOURCE_NAMES)
    list(APPEND HEARTMULA_SOURCES "${HEARTMULA_ROOT}/src/${source}")
endforeach()
add_library(heartmula-core STATIC EXCLUDE_FROM_ALL ${HEARTMULA_SOURCES})
target_sources(heartmula-core PRIVATE
    "${HEARTMULA_ROOT}/external/llama_tokenizer/bpe-core.cpp"
    "${HEARTMULA_ROOT}/external/llama_tokenizer/unicode.cpp"
    "${HEARTMULA_ROOT}/external/llama_tokenizer/unicode-data.cpp")
add_library(heartmula-cjson STATIC EXCLUDE_FROM_ALL
    "${HEARTMULA_ROOT}/external/cJSON/cJSON.c")
target_include_directories(heartmula-cjson PUBLIC "${HEARTMULA_ROOT}/external/cJSON")
file(GLOB HEARTMULA_YAML_SOURCES "${HEARTMULA_ROOT}/external/libyaml/src/*.c")
add_library(heartmula-yaml STATIC EXCLUDE_FROM_ALL ${HEARTMULA_YAML_SOURCES})
target_include_directories(heartmula-yaml PUBLIC "${HEARTMULA_ROOT}/external/libyaml/include"
    PRIVATE "${HEARTMULA_ROOT}/external/libyaml/src")
target_compile_definitions(heartmula-yaml PRIVATE YAML_VERSION_MAJOR=0
    YAML_VERSION_MINOR=2 YAML_VERSION_PATCH=5 YAML_VERSION_STRING="0.2.5")
file(MAKE_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}/heartmula-generated")
file(READ "${HEARTMULA_ROOT}/model_specs/heartmula.json" HEARTMULA_MODEL_SPEC)
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/heartmula-generated/model_specs.inc"
    "{\"heartmula\", R\"HEARTMULA_SPEC(${HEARTMULA_MODEL_SPEC})HEARTMULA_SPEC\"},\n")
target_include_directories(heartmula-core PRIVATE
    "${HEARTMULA_ROOT}/include"
    "${HEARTMULA_ROOT}/external/llama_tokenizer"
    "${HEARTMULA_ROOT}/src/framework/tokenizers"
    "${CMAKE_CURRENT_BINARY_DIR}/heartmula-generated"
    "${UPSTREAM}/ggml/include")
target_compile_options(heartmula-core PRIVATE -fvisibility=hidden)
target_link_libraries(heartmula-core PRIVATE ggml log heartmula-cjson heartmula-yaml)
add_library(heartmulaengine SHARED heartmula-bridge.cpp)
target_include_directories(heartmulaengine PRIVATE "${HEARTMULA_ROOT}/include")
target_compile_options(heartmulaengine PRIVATE -fvisibility=hidden)
target_link_options(heartmulaengine PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
target_link_libraries(heartmulaengine PRIVATE heartmula-core yyjson ggml log)
add_executable(heartmula-native-test EXCLUDE_FROM_ALL heartmula-native-test.cpp)
target_include_directories(heartmula-native-test PRIVATE "${HEARTMULA_ROOT}/include")
target_link_libraries(heartmula-native-test PRIVATE heartmula-core ggml)
target_link_options(heartmula-native-test PRIVATE
    "-Wl,--why-extract=${CMAKE_CURRENT_BINARY_DIR}/heartmula-linked-sources.tsv")
