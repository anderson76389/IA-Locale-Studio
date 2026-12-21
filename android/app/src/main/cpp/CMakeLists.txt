cmake_minimum_required(VERSION 3.22)
project(ialocale LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
# CMake 3.22's generic IPO probe picks the host gold linker. Use the
# Android NDK Clang/LLD pair explicitly for the static engine instead.
set(GGML_LTO OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
endif()
# The instrumentation APK needs debug symbols and run-as for the migration
# checks. Optimize the native math kernels in that build as well, without
# changing the minimum instruction set or enabling unsafe floating-point flags.
add_compile_options("$<$<CONFIG:Debug>:-O3>")
include(FetchContent)
FetchContent_Declare(llama_cpp URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/b6000.tar.gz)
FetchContent_MakeAvailable(llama_cpp)
add_library(ialocale SHARED local.cpp)
target_link_libraries(ialocale PRIVATE llama log)

# Only the CPU type table references our dispatcher. Keep upstream's
# original symbol intact for the startup parity check and fallback.
target_sources(ggml-cpu PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/small_dot.c" "${CMAKE_CURRENT_SOURCE_DIR}/q4_dot.c" "${CMAKE_CURRENT_SOURCE_DIR}/q6_dot.c")
set_property(SOURCE "${llama_cpp_SOURCE_DIR}/ggml/src/ggml-cpu/ggml-cpu.c"
    TARGET_DIRECTORY ggml-cpu APPEND PROPERTY COMPILE_DEFINITIONS
    ggml_vec_dot_q4_K_q8_K=studio_dot_q4
    ggml_vec_dot_q6_K_q8_K=studio_dot_q6
    ggml_vec_dot_q5_0_q8_0=studio_dot_q5
    ggml_vec_dot_q8_0_q8_0=studio_dot_q8)

if(ANDROID AND CMAKE_CXX_COMPILER_ID STREQUAL "Clang")
    foreach(engine IN ITEMS ggml-base ggml-cpu ggml llama ialocale)
        target_compile_options(${engine} PRIVATE -flto=thin)
    endforeach()
    target_link_options(ialocale PRIVATE -fuse-ld=lld -flto=thin
        -Wl,--lto-O3 -Wl,--thinlto-jobs=2)
endif()
