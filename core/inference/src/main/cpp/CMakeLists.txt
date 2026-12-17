cmake_minimum_required(VERSION 3.22.1)
project(localmind_llama CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# llama.cpp is expected at <repo>/libs/llama.cpp. Gradle passes the absolute
# path in; the fallback keeps plain `cmake .` working from this directory.
if(NOT DEFINED LLAMA_CPP_DIR)
    get_filename_component(
        LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../libs/llama.cpp" ABSOLUTE)
endif()

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp not found at ${LLAMA_CPP_DIR}.\n"
        "Run scripts/fetch-llama-cpp.sh, then rebuild.")
endif()

# --- llama.cpp build options: we want the library, nothing else -------------
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL            OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)  # not available on Android
set(GGML_LLAMAFILE        OFF CACHE BOOL "" FORCE)
if(LM_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
endif()

add_subdirectory(${LLAMA_CPP_DIR} ${CMAKE_BINARY_DIR}/llama.cpp EXCLUDE_FROM_ALL)

# --- API drift detection ----------------------------------------------------
# llama.cpp renames its C entry points every few months. Rather than pin one
# tag and break on the next, we probe for each name at configure time and let
# the preprocessor pick the right call.
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
include(CheckCXXSourceCompiles)
set(CMAKE_REQUIRED_INCLUDES "${LLAMA_CPP_DIR}/include" "${LLAMA_CPP_DIR}/ggml/include")

check_cxx_source_compiles("
#include <llama.h>
int main() {
    llama_model_params p = llama_model_default_params();
    llama_model * m = llama_model_load_from_file(\"x\", p);
    (void) m;
    return 0;
}" LM_HAVE_MODEL_LOAD_FROM_FILE)

check_cxx_source_compiles("
#include <llama.h>
int main() {
    llama_model_params p = llama_model_default_params();
    llama_context_params c = llama_context_default_params();
    llama_context * ctx = llama_init_from_model(nullptr, c);
    (void) ctx;
    return 0;
}" LM_HAVE_INIT_FROM_MODEL)

check_cxx_source_compiles("
#include <llama.h>
int main() {
    llama_memory_clear(llama_get_memory(nullptr), true);
    return 0;
}" LM_HAVE_MEMORY_CLEAR)

check_cxx_source_compiles("
#include <llama.h>
int main() {
    llama_kv_self_clear(nullptr);
    return 0;
}" LM_HAVE_KV_SELF_CLEAR)

add_library(localmind_llama SHARED llama_jni.cpp)

target_include_directories(localmind_llama PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include")

target_link_libraries(localmind_llama
    llama
    android
    log
    z)

target_compile_options(localmind_llama PRIVATE -O3 -fexceptions -frtti -Wall -Wextra)

if(LM_HAVE_MODEL_LOAD_FROM_FILE)
    target_compile_definitions(localmind_llama PRIVATE LM_HAVE_MODEL_LOAD_FROM_FILE)
endif()
if(LM_HAVE_INIT_FROM_MODEL)
    target_compile_definitions(localmind_llama PRIVATE LM_HAVE_INIT_FROM_MODEL)
endif()
if(LM_HAVE_MEMORY_CLEAR)
    target_compile_definitions(localmind_llama PRIVATE LM_HAVE_MEMORY_CLEAR)
endif()
if(LM_HAVE_KV_SELF_CLEAR)
    target_compile_definitions(localmind_llama PRIVATE LM_HAVE_KV_SELF_CLEAR)
endif()
