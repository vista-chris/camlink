cmake_minimum_required(VERSION 3.22.1)
project(camlink_ndi LANGUAGES CXX)

# -----------------------------------------------------------------------------
# CamLink NDI JNI sender
#
# Built only when the Gradle build is invoked with
#   -Pcamlink.ndi.enabled=true
# and NDI_SDK_DIR points at an official NDI SDK installation.
#
# Expected SDK layout (adjust if your licensed package differs):
#   NDI_SDK_DIR/include/Processing.NDI.Lib.h
#   NDI_SDK_DIR/lib/${ANDROID_ABI}/libndi.so
#
# The NDI SDK is proprietary. It is NOT redistributed with CamLink.
# -----------------------------------------------------------------------------

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED NDI_SDK_DIR AND DEFINED ENV{NDI_SDK_DIR})
    set(NDI_SDK_DIR "$ENV{NDI_SDK_DIR}")
endif()

if(NOT NDI_SDK_DIR)
    message(FATAL_ERROR
        "NDI_SDK_DIR is not set. Point it at an official NDI SDK installation, or "
        "disable NDI with -Pcamlink.ndi.enabled=false.")
endif()

set(NDI_INCLUDE_DIR "${NDI_SDK_DIR}/include")
if(NOT EXISTS "${NDI_INCLUDE_DIR}/Processing.NDI.Lib.h")
    message(FATAL_ERROR
        "Processing.NDI.Lib.h was not found under ${NDI_INCLUDE_DIR}. "
        "Verify NDI_SDK_DIR points at the SDK root.")
endif()

find_library(NDI_LIBRARY
    NAMES ndi NDI ndi_advanced
    PATHS "${NDI_SDK_DIR}/lib/${ANDROID_ABI}"
          "${NDI_SDK_DIR}/lib"
    NO_DEFAULT_PATH)

if(NOT NDI_LIBRARY)
    message(FATAL_ERROR
        "libndi.so was not found for ABI ${ANDROID_ABI} under ${NDI_SDK_DIR}/lib. "
        "Only ABIs shipped with your NDI SDK can be built; adjust abiFilters in "
        "android/app/build.gradle.kts if necessary.")
endif()

find_library(LOG_LIBRARY log)

add_library(camlink_ndi SHARED camlink_ndi.cpp)

target_include_directories(camlink_ndi PRIVATE "${NDI_INCLUDE_DIR}")
target_link_libraries(camlink_ndi PRIVATE "${NDI_LIBRARY}" ${LOG_LIBRARY})

target_compile_options(camlink_ndi PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
    -fvisibility=hidden)

# NDI runtime libraries must be discoverable next to libcamlink_ndi.so at
# runtime. Gradle packages NDI_SDK_DIR/lib/<abi>/libndi.so into the APK.
