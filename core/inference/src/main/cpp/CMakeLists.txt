cmake_minimum_required(VERSION 3.22.1)
project(localmind_llama CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp is expected at <repo>/libs/llama.cpp, fetched and pinned by
# scripts/fetch-llama-cpp.sh to v1.2.0
# (commit 7b923e60af99239b876f33c192b736623ab573cf).
if(NOT DEFINED LLAMA_CPP_DIR)
    get_filename_component(
        LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../libs/llama.cpp" ABSOLUTE)
endif()

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp not found at ${LLAMA_CPP_DIR}.\n"
        "Run scripts/fetch-llama-cpp.sh, then rebuild.")
endif()

# --- llama.cpp: we want the library, nothing else ---------------------------
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP          OFF CACHE BOOL "" FORCE)  # not available on Android
if(LM_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
endif()

add_subdirectory(${LLAMA_CPP_DIR} ${CMAKE_BINARY_DIR}/llama.cpp EXCLUDE_FROM_ALL)

# The API surface used here is pinned to one llama.cpp commit, so there is no
# configure-time probing. Upgrading the engine is a deliberate change: read
# include/llama.h, update llama_jni.cpp, run the JNI compatibility build.
add_library(localmind_llama SHARED
    llama_jni.cpp
    EngineHandle.cpp
    NativeMemory.cpp)

target_include_directories(localmind_llama PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include")

target_link_libraries(localmind_llama
    llama
    android
    log
    z)

target_compile_options(localmind_llama PRIVATE -O3 -fexceptions -frtti -Wall -Wextra)
