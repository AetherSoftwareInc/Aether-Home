# ════════════════════════════════════════════════════════════════════════════════════════
# LOKALE KI: llama.cpp (MIT, https://github.com/ggml-org/llama.cpp) für GGUF-Modelle.
# Die Quellen der festen Version werden beim Build geladen und statisch in
# libaether_llama.so gelinkt (nur arm64-v8a).
#
# CPU-Ziel: ARMv8.2 mit dotprod + fp16 (alle Kerne ab Cortex-A55/A75, z. B. Galaxy A13 4G/5G).
# Vor dem Laden prüft die App per HWCAP, ob die CPU das kann – ältere Geräte bekommen
# eine Meldung statt eines Absturzes.
# ════════════════════════════════════════════════════════════════════════════════════════
cmake_minimum_required(VERSION 3.22.1)
project(aether_llama C CXX)

set(AETHER_LLAMA_TAG "b6500" CACHE STRING "llama.cpp-Version")

include(FetchContent)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

FetchContent_Declare(
    llama
    URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/${AETHER_LLAMA_TAG}.tar.gz
)
FetchContent_MakeAvailable(llama)

add_library(aether_llama SHARED aether_llama.cpp)
target_compile_features(aether_llama PRIVATE cxx_std_17)
target_compile_options(aether_llama PRIVATE -O3)
target_link_libraries(aether_llama PRIVATE llama ggml android log)
# Unbenutzte Symbole entfernen: kleinere APK
target_link_options(aether_llama PRIVATE
    -Wl,--gc-sections -Wl,--exclude-libs,ALL
    -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
)
