cmake_minimum_required(VERSION 3.22)
project(acestep_android LANGUAGES C CXX)
include(ExternalProject)
set(LEVO_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../../vendor/LeVo2.cpp")
set(LEVO_BUILD "${CMAKE_CURRENT_BINARY_DIR}/levo-isolated")
set(LEVO_HEX_OPTIONS -DGGML_HEXAGON=OFF)
set(LEVO_HEX_ARCHIVE)
set(UPSTREAM "${CMAKE_CURRENT_LIST_DIR}/../../../../vendor/acestep.cpp")
set(MINIMAX "${CMAKE_CURRENT_LIST_DIR}/../../../../vendor/minimaxmusic.cpp")
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/minimax-version/version.h" "#define MM3_VERSION \"android-9c7c3b9\"\n")
add_library(minimaxengine SHARED minimax-bridge.cpp "${MINIMAX}/tools/mm-synth.cpp"
    "${MINIMAX}/src/pipeline.cpp" "${MINIMAX}/src/model-store.cpp" "${MINIMAX}/src/request.cpp")
set_source_files_properties("${MINIMAX}/tools/mm-synth.cpp" PROPERTIES COMPILE_DEFINITIONS "main=mm_synth_main")
target_compile_definitions(minimaxengine PRIVATE MM3_ANDROID)
target_include_directories(minimaxengine PRIVATE "${MINIMAX}/src" "${MINIMAX}"
    "${MINIMAX}/vendor/yyjson" "${CMAKE_CURRENT_BINARY_DIR}/minimax-version" "${UPSTREAM}/ggml/include")
target_compile_options(minimaxengine PRIVATE -fvisibility=hidden)
target_link_options(minimaxengine PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
target_link_libraries(minimaxengine PRIVATE yyjson ggml log)
add_executable(minimax-component-bench EXCLUDE_FROM_ALL minimax-component-bench.cpp)
target_include_directories(minimax-component-bench PRIVATE "${MINIMAX}/src" "${MINIMAX}"
    "${UPSTREAM}/ggml/include")
target_link_libraries(minimax-component-bench PRIVATE yyjson ggml log)

if(ACESTEP_HEXAGON)
    set(LEVO_HEX_OPTIONS -DGGML_HEXAGON=ON "-DHEXAGON_SDK_ROOT=${HEXAGON_SDK_ROOT}" -DPREBUILT_LIB_DIR=android
        -DGGML_HEXAGON_HTP_ARCHS=v81)
    set(LEVO_HEX_ARCHIVE "${LEVO_BUILD}/ggml/src/ggml-hexagon/libggml-hexagon.a")
endif()
ExternalProject_Add(levo-isolated
    SOURCE_DIR "${LEVO_ROOT}" BINARY_DIR "${LEVO_BUILD}"
    BUILD_ALWAYS ON
    CMAKE_ARGS "-DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}"
        "-DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}"
        -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28
        -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release
        -DBUILD_SHARED_LIBS=OFF -DLEVO_BUILD_TESTS=OFF -DGGML_NATIVE=OFF
        -DGGML_OPENMP=OFF -DGGML_BACKEND_DL=OFF
        ${LEVO_HEX_OPTIONS}
    BUILD_COMMAND "${CMAKE_COMMAND}" --build <BINARY_DIR> --target levo-core --parallel 8
    INSTALL_COMMAND ""
    BUILD_BYPRODUCTS "${LEVO_BUILD}/lib/liblevo-core.a"
        "${LEVO_BUILD}/ggml/src/libggml-levo2.a" "${LEVO_BUILD}/ggml/src/libggml-base-levo2.a"
        "${LEVO_BUILD}/ggml/src/libggml-cpu.a" ${LEVO_HEX_ARCHIVE})
add_library(levoengine SHARED levo-bridge.cpp)
add_dependencies(levoengine levo-isolated)
target_include_directories(levoengine PRIVATE "${LEVO_ROOT}/include")
target_link_libraries(levoengine PRIVATE
    "${LEVO_BUILD}/lib/liblevo-core.a" "${LEVO_BUILD}/ggml/src/libggml-levo2.a"
    ${LEVO_HEX_ARCHIVE}
    "${LEVO_BUILD}/ggml/src/libggml-cpu.a" "${LEVO_BUILD}/ggml/src/libggml-base-levo2.a"
    log dl)
target_link_options(levoengine PRIVATE -Wl,--exclude-libs,ALL -Wl,-Bsymbolic)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(WIN32 OR CMAKE_HOST_WIN32)
    file(TO_CMAKE_PATH "${CMAKE_RUNTIME_OUTPUT_DIRECTORY}" CMAKE_RUNTIME_OUTPUT_DIRECTORY)
    find_program(HOST_MT mt.exe NO_CMAKE_FIND_ROOT_PATH)
    if(NOT HOST_MT)
        file(GLOB HOST_MT_CANDIDATES "C:/Program Files (x86)/Windows Kits/10/bin/*/x64/mt.exe")
        list(SORT HOST_MT_CANDIDATES)
        if(HOST_MT_CANDIDATES)
            list(GET HOST_MT_CANDIDATES -1 HOST_MT)
        endif()
    endif()
    if(HOST_MT)
        file(TO_CMAKE_PATH "${HOST_MT}" HOST_MT)
        file(WRITE "${CMAKE_BINARY_DIR}/android-host-toolchain.cmake"
            "set(CMAKE_SYSTEM_NAME Windows)\nset(CMAKE_C_COMPILER cl)\nset(CMAKE_CXX_COMPILER cl)\nset(CMAKE_MT \"${HOST_MT}\" CACHE FILEPATH \"\" FORCE)\nset(CMAKE_TRY_COMPILE_PLATFORM_VARIABLES CMAKE_MT)\n")
        set(GGML_VULKAN_SHADERS_GEN_TOOLCHAIN "${CMAKE_BINARY_DIR}/android-host-toolchain.cmake" CACHE FILEPATH "" FORCE)
    endif()
endif()
if(ANDROID AND CMAKE_BUILD_TYPE STREQUAL "Debug")
    # Inference compiled at -O0 can be prohibitively slow on a phone.
    add_compile_options(-O2)
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
# GGML's runtime CPU weight repacking uses optimized kernels where supported.
set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)
set(GGML_VULKAN ON CACHE BOOL "" FORCE)
if(DEFINED ENV{VULKAN_SDK} AND EXISTS "$ENV{VULKAN_SDK}/Lib/cmake/SPIRV-Headers/SPIRV-HeadersConfig.cmake")
    set(SPIRV-Headers_DIR "$ENV{VULKAN_SDK}/Lib/cmake/SPIRV-Headers" CACHE PATH "" FORCE)
endif()
set(GGML_OPENMP ON CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
option(ACESTEP_HEXAGON "Build experimental Hexagon NPU backend (requires SDK)" OFF)
if(ACESTEP_HEXAGON)
    # SDK 6.7's hexagon_fun.cmake expects this even for the Android host stub.
    set(PREBUILT_LIB_DIR "android")
    if(NOT HEXAGON_SDK_ROOT AND DEFINED ENV{HEXAGON_SDK_ROOT})
        set(HEXAGON_SDK_ROOT "$ENV{HEXAGON_SDK_ROOT}" CACHE PATH "Hexagon SDK")
    endif()
    set(GGML_HEXAGON ON CACHE BOOL "" FORCE)
endif()
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(UPSTREAM "${CMAKE_CURRENT_LIST_DIR}/../../../../vendor/acestep.cpp")
if(NOT EXISTS "${UPSTREAM}/ggml/CMakeLists.txt")
    message(FATAL_ERROR "Missing acestep.cpp sources and ggml submodule; see README.md")
endif()
add_compile_definitions(GGML_MAX_NAME=128)
add_compile_definitions(ACE_ANDROID)
add_subdirectory("${UPSTREAM}/ggml" ggml)
include("${CMAKE_CURRENT_LIST_DIR}/heartmula.cmake")
if(TARGET ggml-vulkan AND DEFINED ENV{VULKAN_SDK})
    target_include_directories(ggml-vulkan SYSTEM PRIVATE "$ENV{VULKAN_SDK}/Include")
endif()
add_library(yyjson STATIC "${UPSTREAM}/vendor/yyjson/yyjson.c")
target_include_directories(yyjson PUBLIC "${UPSTREAM}/vendor/yyjson")
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/version.h" "#define ACE_VERSION \"android-973517b\"\n")
set(INCLUDES "${UPSTREAM}/src" "${UPSTREAM}" "${UPSTREAM}/ggml/include" "${UPSTREAM}/vendor/yyjson" "${CMAKE_CURRENT_BINARY_DIR}")
add_library(acestep-core STATIC
    "${UPSTREAM}/src/request.cpp"
    "${UPSTREAM}/src/model-store.cpp"
    "${UPSTREAM}/src/pipeline-lm.cpp"
    "${UPSTREAM}/src/pipeline-synth.cpp"
    "${UPSTREAM}/src/pipeline-synth-ops.cpp"
    "${UPSTREAM}/src/pipeline-understand.cpp")
target_include_directories(acestep-core PRIVATE ${INCLUDES})
target_link_libraries(acestep-core PUBLIC yyjson ggml)
add_library(ace_lm_cli OBJECT "${UPSTREAM}/tools/ace-lm.cpp")
target_compile_definitions(ace_lm_cli PRIVATE main=ace_lm_main)
target_include_directories(ace_lm_cli PRIVATE ${INCLUDES})
add_library(ace_synth_cli OBJECT "${UPSTREAM}/tools/ace-synth.cpp")
target_compile_definitions(ace_synth_cli PRIVATE main=ace_synth_main)
target_include_directories(ace_synth_cli PRIVATE ${INCLUDES})
add_library(acestep SHARED bridge.cpp $<TARGET_OBJECTS:ace_lm_cli> $<TARGET_OBJECTS:ace_synth_cli>)
target_link_libraries(acestep PRIVATE acestep-core ggml log)
# YuE2 runs in a separate shared object: upstream request/model-store names
# overlap with ACE-Step and must not be interposed across the two engines.
set(YUE "${CMAKE_CURRENT_LIST_DIR}/../../../../vendor/yue2.cpp")
if(EXISTS "${YUE}/tools/yue-synth.cpp")
    file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/yue-version/version.h" "#define YUE2_VERSION \"android-e646d52\"\n")
    foreach(tool yue-tokenize yue-transcribe neural-codec yue-plan)
        string(REPLACE "-" "_" tool_symbol "${tool}")
        add_library(${tool}-cli OBJECT "${YUE}/tools/${tool}.cpp")
        target_compile_definitions(${tool}-cli PRIVATE "main=${tool_symbol}_main" YUE_ANDROID
            "mp3dec_init=${tool_symbol}_mp3dec_init"
            "mp3dec_decode_frame=${tool_symbol}_mp3dec_decode_frame")
        target_include_directories(${tool}-cli PRIVATE "${YUE}/src" "${YUE}"
            "${YUE}/vendor/yyjson" "${CMAKE_CURRENT_BINARY_DIR}/yue-version" "${UPSTREAM}/ggml/include")
    endforeach()
    add_library(yueengine SHARED yue-bridge.cpp flac-input.cpp
        "${YUE}/tools/yue-synth.cpp" "${YUE}/src/request.cpp" "${YUE}/src/model-store.cpp"
        $<TARGET_OBJECTS:yue-tokenize-cli> $<TARGET_OBJECTS:yue-transcribe-cli> $<TARGET_OBJECTS:neural-codec-cli>
        $<TARGET_OBJECTS:yue-plan-cli>)
    set_source_files_properties("${YUE}/tools/yue-synth.cpp" PROPERTIES COMPILE_DEFINITIONS "main=yue_synth_main;YUE_ANDROID")
    target_include_directories(yueengine PRIVATE "${YUE}/src" "${YUE}" "${YUE}/vendor/yyjson"
        "${CMAKE_CURRENT_BINARY_DIR}/yue-version" "${UPSTREAM}/ggml/include")
    target_compile_options(yueengine PRIVATE -fvisibility=hidden)
    target_link_options(yueengine PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
    target_link_libraries(yueengine PRIVATE yyjson ggml log)
endif()
if(ACESTEP_HEXAGON)
    target_compile_definitions(acestep PRIVATE ACESTEP_HEXAGON)
    target_link_libraries(acestep PRIVATE ggml-hexagon)
    target_link_options(acestep PRIVATE -Wl,-Bsymbolic -Wl,--exclude-libs,ALL)
    set_source_files_properties(hexagon-polling.cpp PROPERTIES COMPILE_OPTIONS "-fvisibility=hidden")
    set_source_files_properties(levo-hexagon-polling.cpp PROPERTIES COMPILE_OPTIONS "-fvisibility=hidden")
    foreach(engine acestep yueengine levoengine minimaxengine heartmulaengine heartmula-native-test)
        if(TARGET ${engine})
            # Each engine gets its own bounded-polling host backend. Neither
            # the upstream backend sources nor the DSP libraries are modified.
            if(engine STREQUAL "levoengine")
                target_sources(${engine} PRIVATE levo-hexagon-polling.cpp)
            else()
                target_sources(${engine} PRIVATE hexagon-polling.cpp)
            endif()
            target_include_directories(${engine} PRIVATE
                "${UPSTREAM}/ggml/src/ggml-hexagon"
                "$<TARGET_PROPERTY:ggml-hexagon,INCLUDE_DIRECTORIES>")
            target_link_libraries(${engine} PRIVATE htp_iface)
        endif()
    endforeach()
    target_sources(minimax-component-bench PRIVATE hexagon-polling.cpp)
    target_include_directories(minimax-component-bench PRIVATE "${UPSTREAM}/ggml/src/ggml-hexagon"
        "$<TARGET_PROPERTY:ggml-hexagon,INCLUDE_DIRECTORIES>")
    target_link_libraries(minimax-component-bench PRIVATE htp_iface)
endif()

if(ACESTEP_HEXAGON)
    add_executable(hexagon-probe hexagon-probe.cpp)
    target_include_directories(hexagon-probe PRIVATE "${UPSTREAM}/ggml/include")
    target_link_libraries(hexagon-probe PRIVATE ggml-hexagon ggml-base log)
    add_executable(hexagon-lm hexagon-lm.cpp $<TARGET_OBJECTS:ace_lm_cli>)
    target_include_directories(hexagon-lm PRIVATE "${UPSTREAM}/ggml/include")
    target_link_libraries(hexagon-lm PRIVATE acestep-core ggml ggml-hexagon log)
    add_executable(hexagon-synth hexagon-synth.cpp $<TARGET_OBJECTS:ace_synth_cli>)
    target_include_directories(hexagon-synth PRIVATE "${UPSTREAM}/ggml/include")
    target_link_libraries(hexagon-synth PRIVATE acestep-core ggml ggml-hexagon log)
endif()
