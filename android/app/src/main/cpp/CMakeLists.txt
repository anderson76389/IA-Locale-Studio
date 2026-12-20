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
# Allow the NDK to inline hot tensor operations across translation units.
# Keep the same portable CPU targets and floating-point semantics.
set(GGML_LTO ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
# The instrumentation APK needs debug symbols and run-as for the migration
# checks. Optimize the native math kernels in that build as well, without
# changing the minimum instruction set or enabling unsafe floating-point flags.
add_compile_options("$<$<CONFIG:Debug>:-O3>")
include(FetchContent)
FetchContent_Declare(llama_cpp URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/b6000.tar.gz)
FetchContent_MakeAvailable(llama_cpp)
add_library(ialocale SHARED local.cpp)
target_link_libraries(ialocale PRIVATE llama log)
