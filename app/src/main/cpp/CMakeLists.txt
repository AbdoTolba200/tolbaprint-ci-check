# TolbaPrint on-device decision model runtime (libtolba_llm.so).
# Only configured when Gradle is invoked with -PenableLlm=true. See docs/AI_RUNTIME.md.
cmake_minimum_required(VERSION 3.22)
project(tolba_llm LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Pinned llama.cpp: tag b11454 == commit 4625240437c6821ee5c2da99e12d4817c6a8f07f
# (first line of K2 Horizon support used by Jais 3 is in this tag). Bump deliberately, re-run the
# benchmark and the eval set when you do. Override with -DTOLBA_LLAMA_SRC=/path for offline builds.
set(TOLBA_LLAMA_TAG "b11454")
set(TOLBA_LLAMA_COMMIT "4625240437c6821ee5c2da99e12d4817c6a8f07f")
set(TOLBA_LLAMA_SRC "" CACHE PATH "Local llama.cpp checkout (must be the pinned commit)")
option(TOLBA_BUILD_CLI "Build tolba_llm_cli benchmark executable (adb shell)" OFF)

if(DEFINED ANDROID_ABI AND NOT ANDROID_ABI STREQUAL "arm64-v8a")
    # The app only ships the model on arm64-v8a. Other ABIs (armeabi-v7a, x86_64 split APKs) get
    # no native LLM library; Kotlin reports ModelState.Failed(NATIVE_UNAVAILABLE) and rules-only runs.
    message(STATUS "tolba_llm: ABI ${ANDROID_ABI} skipped (arm64-v8a only)")
    return()
endif()

# 16 KB page size: NDK r28+ links 16 KB aligned by default; state it explicitly for every target.
set(ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES ON)
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")
set(CMAKE_EXE_LINKER_FLAGS "${CMAKE_EXE_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

# llama.cpp options: shared libs, runtime CPU variant dispatch, no tools, no network libs.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

if(TOLBA_LLAMA_SRC)
    set(LLAMA_DIR "${TOLBA_LLAMA_SRC}")
    add_subdirectory("${LLAMA_DIR}" llama_build)
else()
    include(FetchContent)
    FetchContent_Declare(llama_cpp
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG ${TOLBA_LLAMA_COMMIT}
        GIT_SHALLOW OFF)
    FetchContent_MakeAvailable(llama_cpp)
    set(LLAMA_DIR "${llama_cpp_SOURCE_DIR}")
endif()

add_library(tolba_llm SHARED tolba_llm_core.cpp tolba_llm_jni.cpp)
target_include_directories(tolba_llm PRIVATE "${LLAMA_DIR}/include" "${LLAMA_DIR}/ggml/include")
target_link_libraries(tolba_llm PRIVATE llama ggml log)
target_compile_options(tolba_llm PRIVATE -fvisibility=hidden -Wall -Wextra)

if(TOLBA_BUILD_CLI)
    add_executable(tolba_llm_cli tolba_llm_cli.cpp tolba_llm_core.cpp)
    target_include_directories(tolba_llm_cli PRIVATE "${LLAMA_DIR}/include" "${LLAMA_DIR}/ggml/include")
    target_link_libraries(tolba_llm_cli PRIVATE llama ggml)
endif()
