# Headers and shader tools come from the host; the loader must come from the NDK.
if(NOT DEFINED TRANSLATOR_VULKAN_SDK)
    file(TO_CMAKE_PATH "$ENV{VULKAN_SDK}" TRANSLATOR_VULKAN_SDK)
endif()
if(NOT IS_DIRECTORY "${TRANSLATOR_VULKAN_SDK}")
    message(FATAL_ERROR "VULKAN_SDK must point to an installed Vulkan SDK. Set the environment variable or use -PenableVulkan=false for a CPU-only build.")
endif()
# Recompute from VULKAN_SDK; ignore stale search results from previous configurations.
unset(TRANSLATOR_VULKAN_INCLUDE_DIR)
unset(TRANSLATOR_VULKAN_INCLUDE_DIR CACHE)
find_path(TRANSLATOR_VULKAN_INCLUDE_DIR NAMES vulkan/vulkan.hpp
    PATHS "${TRANSLATOR_VULKAN_SDK}/include" "${TRANSLATOR_VULKAN_SDK}/Include"
    NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH NO_CACHE)
if(NOT EXISTS "${TRANSLATOR_VULKAN_INCLUDE_DIR}/vulkan/vulkan.h")
    message(FATAL_ERROR "VULKAN_SDK is missing Vulkan headers: ${TRANSLATOR_VULKAN_SDK}")
endif()
file(REAL_PATH "${TRANSLATOR_VULKAN_INCLUDE_DIR}" TRANSLATOR_VULKAN_INCLUDE_DIR)
set(Vulkan_INCLUDE_DIR "${TRANSLATOR_VULKAN_INCLUDE_DIR}" CACHE PATH "Vulkan SDK headers" FORCE)

unset(TRANSLATOR_GLSLC)
unset(TRANSLATOR_GLSLC CACHE)
find_program(TRANSLATOR_GLSLC NAMES glslc
    PATHS "${TRANSLATOR_VULKAN_SDK}/bin" "${TRANSLATOR_VULKAN_SDK}/Bin"
    NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH NO_CACHE)
if(NOT TRANSLATOR_GLSLC)
    message(FATAL_ERROR "VULKAN_SDK is missing the host glslc executable: ${TRANSLATOR_VULKAN_SDK}")
endif()
cmake_path(NORMAL_PATH TRANSLATOR_GLSLC)
if(CMAKE_HOST_WIN32 AND TRANSLATOR_GLSLC MATCHES "[ \t;]")
    message(FATAL_ERROR "The upstream Windows shader generator requires a glslc path without spaces or semicolons. Install the Vulkan SDK under C:/VulkanSDK/<version> and set VULKAN_SDK accordingly.")
endif()
execute_process(COMMAND "${TRANSLATOR_GLSLC}" --version
    RESULT_VARIABLE TRANSLATOR_GLSLC_RESULT OUTPUT_QUIET ERROR_VARIABLE TRANSLATOR_GLSLC_ERROR)
if(NOT TRANSLATOR_GLSLC_RESULT STREQUAL "0")
    message(FATAL_ERROR "Cannot run host glslc: ${TRANSLATOR_GLSLC}. ${TRANSLATOR_GLSLC_ERROR}")
endif()
set(Vulkan_GLSLC_EXECUTABLE "${TRANSLATOR_GLSLC}" CACHE FILEPATH "Vulkan SDK shader compiler" FORCE)

unset(TRANSLATOR_SPIRV_INCLUDE_DIR)
unset(TRANSLATOR_SPIRV_INCLUDE_DIR CACHE)
find_path(TRANSLATOR_SPIRV_INCLUDE_DIR NAMES spirv/unified1/spirv.hpp spirv-headers/spirv.hpp spirv.hpp
    PATHS "${TRANSLATOR_VULKAN_SDK}/include" "${TRANSLATOR_VULKAN_SDK}/Include"
    NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH NO_CACHE)
if(NOT TRANSLATOR_SPIRV_INCLUDE_DIR)
    message(FATAL_ERROR "VULKAN_SDK is missing SPIRV-Headers: ${TRANSLATOR_VULKAN_SDK}")
endif()
file(REAL_PATH "${TRANSLATOR_SPIRV_INCLUDE_DIR}" TRANSLATOR_SPIRV_INCLUDE_DIR)
set(GGML_VULKAN_SPIRV_INCLUDE_DIR "${TRANSLATOR_SPIRV_INCLUDE_DIR}")
# Some SDKs ship SPIR-V headers without a CMake package.
set(SPIRV-Headers_DIR "${CMAKE_CURRENT_LIST_DIR}/spirv-headers" CACHE PATH "SPIRV-Headers package" FORCE)

# The android-26 stub lacks Vulkan 1.1 symbols. Use android-28 even on desktop hosts.
string(REPLACE "-clang" "" TRANSLATOR_SYSROOT_ARCH "${ANDROID_TOOLCHAIN_NAME}")
set(TRANSLATOR_VULKAN_STUB "${CMAKE_SYSROOT}/usr/lib/${TRANSLATOR_SYSROOT_ARCH}/28/libvulkan.so")
if(NOT EXISTS "${TRANSLATOR_VULKAN_STUB}")
    message(FATAL_ERROR "Android Vulkan loader stub not found: ${TRANSLATOR_VULKAN_STUB}. Install NDK 27.0.12077973.")
endif()
set(Vulkan_LIBRARY "${TRANSLATOR_VULKAN_STUB}" CACHE FILEPATH "Android Vulkan loader stub" FORCE)

if(NOT GGML_VULKAN_SHADERS_GEN_TOOLCHAIN)
    if(CMAKE_HOST_WIN32)
        find_program(TRANSLATOR_HOST_C_COMPILER NAMES cl NO_CMAKE_FIND_ROOT_PATH)
        set(TRANSLATOR_HOST_CXX_COMPILER "${TRANSLATOR_HOST_C_COMPILER}")
        find_program(TRANSLATOR_HOST_RC_COMPILER NAMES rc NO_CMAKE_FIND_ROOT_PATH)
        find_program(TRANSLATOR_HOST_MT NAMES mt NO_CMAKE_FIND_ROOT_PATH)
        if(NOT TRANSLATOR_HOST_C_COMPILER OR NOT TRANSLATOR_HOST_RC_COMPILER OR NOT TRANSLATOR_HOST_MT)
            message(FATAL_ERROR "Vulkan needs host MSVC and Windows SDK tools (cl, rc, mt). Install the Visual Studio C++ Build Tools and start Gradle from an x64 Native Tools Command Prompt.")
        endif()
    else()
        find_program(TRANSLATOR_HOST_C_COMPILER NAMES cc clang gcc NO_CMAKE_FIND_ROOT_PATH)
        find_program(TRANSLATOR_HOST_CXX_COMPILER NAMES c++ clang++ g++ NO_CMAKE_FIND_ROOT_PATH)
        if(NOT TRANSLATOR_HOST_C_COMPILER OR NOT TRANSLATOR_HOST_CXX_COMPILER)
            message(FATAL_ERROR "Vulkan needs a host C/C++ compiler. Install build-essential on Linux or Xcode Command Line Tools on macOS.")
        endif()
    endif()
    configure_file("${CMAKE_CURRENT_LIST_DIR}/host-toolchain.cmake.in"
        "${CMAKE_BINARY_DIR}/translator-host-toolchain.cmake" @ONLY)
    set(GGML_VULKAN_SHADERS_GEN_TOOLCHAIN "${CMAKE_BINARY_DIR}/translator-host-toolchain.cmake")
endif()

message(STATUS "Android Vulkan headers: ${Vulkan_INCLUDE_DIR}")
message(STATUS "Host Vulkan shader compiler: ${Vulkan_GLSLC_EXECUTABLE}")
