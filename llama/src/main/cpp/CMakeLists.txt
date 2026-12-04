cmake_minimum_required(VERSION 3.22.1)
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
project(offline_translator LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "Only arm64-v8a is supported, got: ${ANDROID_ABI}")
endif()
set(GGML_SYSTEM_ARCH ARM)

if(CMAKE_SYSTEM_NAME STREQUAL "Android" AND GGML_VULKAN)
    include(cmake/VulkanDependencies.cmake)
endif()

set(LLAMA_CPP_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp")
add_subdirectory("${LLAMA_CPP_ROOT}" llama.cpp)

add_library(offline-translator SHARED translator.cpp)
option(TRANSLATOR_VULKAN "Enable Vulkan GPU offload" OFF)
target_include_directories(offline-translator PRIVATE
    "${LLAMA_CPP_ROOT}/include"
    "${LLAMA_CPP_ROOT}/common"
    "${LLAMA_CPP_ROOT}/ggml/include")
target_link_libraries(offline-translator PRIVATE llama llama-common android log)

if(GGML_CPU_KLEIDIAI)
    target_compile_definitions(offline-translator PRIVATE GGML_SYSTEM_ARCH=ARM GGML_CPU_KLEIDIAI=1)
else()
    target_compile_definitions(offline-translator PRIVATE GGML_SYSTEM_ARCH=ARM GGML_CPU_KLEIDIAI=0)
endif()

if(TRANSLATOR_VULKAN)
    target_compile_definitions(offline-translator PRIVATE TRANSLATOR_VULKAN=1)
endif()
