cmake_minimum_required(VERSION 3.22)

project(TraVerseAndroidNativeCore
    VERSION 0.1.0
    DESCRIPTION "Unified Android NDK r28 libtraverse_native_core.so (L0 OBJECT libs + JNI bridge)"
    LANGUAGES C CXX
)

get_filename_component(TRAVERSE_REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
if(NOT EXISTS "${TRAVERSE_REPO_ROOT}/cmake/deps.lock.cmake")
    message(FATAL_ERROR "Failed to resolve TraVerse repo root from ${CMAKE_CURRENT_SOURCE_DIR}")
endif()

# INVARIANT: ADR-005 §3.1 — load canonical dependency lock and unified C++20 toolchain before L0 SDKs.
include("${TRAVERSE_REPO_ROOT}/cmake/deps.lock.cmake")
include("${TRAVERSE_REPO_ROOT}/cmake/traverse-unified-toolchain.cmake")

set(TRAVERSE_UNIFIED_BUILD ON CACHE BOOL "" FORCE)
option(TV_ROUTE_WITH_VALHALLA "Compile Android native core with static Valhalla 3.9.x SDK" ON)
set(TV_REC_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(TV_REC_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TV_ROUTE_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(TV_ROUTE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TV_FOG_BUILD_TESTS OFF CACHE BOOL "" FORCE)

if(TV_ROUTE_WITH_VALHALLA)
    if(NOT Valhalla_DIR OR NOT EXISTS "${Valhalla_DIR}/ValhallaConfig.cmake")
        message(FATAL_ERROR
            "TV_ROUTE_WITH_VALHALLA=ON requires Android Static Valhalla SDK (ValhallaConfig.cmake not found in '${Valhalla_DIR}'). "
            "Build it with ./scripts/build-android-valhalla-sdk.sh or set TRAVERSE_ANDROID_VALHALLA_SDK_DIR.")
    endif()
    find_package(Valhalla CONFIG REQUIRED)
endif()

find_package(Threads REQUIRED)
if(NOT ANDROID)
    find_package(JNI REQUIRED)
endif()

add_subdirectory("${TRAVERSE_REPO_ROOT}/packages/ride-recording-core" "${CMAKE_CURRENT_BINARY_DIR}/l0_rec")
add_subdirectory("${TRAVERSE_REPO_ROOT}/packages/offline-routing-core" "${CMAKE_CURRENT_BINARY_DIR}/l0_route")
add_subdirectory("${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep" "${CMAKE_CURRENT_BINARY_DIR}/l0_fog")

add_library(traverse_android_jni_obj OBJECT
    region_pack.cpp
    import_archive.cpp
    "${TRAVERSE_REPO_ROOT}/packages/platform-adapters/native/src/traverse_jni_bridge.cpp"
    "${TRAVERSE_REPO_ROOT}/packages/platform-adapters/native/src/flight_recorder.cpp"
    "${TRAVERSE_REPO_ROOT}/packages/platform-adapters/native/src/mmap_blackbox.cpp"
    "${TRAVERSE_REPO_ROOT}/packages/platform-adapters/native/src/observability_jni_bridge.cpp"
)

target_include_directories(traverse_android_jni_obj
    PRIVATE
        "${TRAVERSE_REPO_ROOT}/packages/platform-adapters/native/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
)
if(NOT ANDROID)
    target_include_directories(traverse_android_jni_obj PRIVATE ${JNI_INCLUDE_DIRS})
endif()
traverse_apply_unified_cpp_options(traverse_android_jni_obj)

# INVARIANT: Strip build host paths from __FILE__/BOOST_THROW_EXCEPTION strings across all unified Android OBJECT libs.
foreach(_tv_obj IN ITEMS
    traverse_ride_recording_obj
    traverse_offline_routing_obj
    traverse_fog_prep_obj
    traverse_android_jni_obj
)
    target_compile_options(${_tv_obj} PRIVATE
        "-ffile-prefix-map=${TRAVERSE_REPO_ROOT}=/traverse"
        "-ffile-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=/traverse-build"
    )
    if(TV_ROUTE_WITH_VALHALLA AND DEFINED VALHALLA_SDK_ROOT)
        target_compile_options(${_tv_obj} PRIVATE
            "-ffile-prefix-map=${VALHALLA_SDK_ROOT}=/valhalla-sdk"
        )
    endif()
endforeach()

add_library(traverse_native_core SHARED
    $<TARGET_OBJECTS:traverse_ride_recording_obj>
    $<TARGET_OBJECTS:traverse_offline_routing_obj>
    $<TARGET_OBJECTS:traverse_fog_prep_obj>
    $<TARGET_OBJECTS:traverse_android_jni_obj>
)

target_link_libraries(traverse_native_core PRIVATE Threads::Threads)
if(TV_ROUTE_WITH_VALHALLA)
    target_link_libraries(traverse_native_core PRIVATE Valhalla::valhalla)
    # INVARIANT: ADR-005 §3.1 — apply --exclude-libs strictly to third-party static archives, never internal OBJECT libs.
    traverse_exclude_third_party_libs(traverse_native_core
        libvalhalla.a
        libprotobuf-lite.a
        liblz4.a
        libc++_static.a
        libc++abi.a
    )
endif()

set(ELF_VERSION_SCRIPT "${TRAVERSE_REPO_ROOT}/apps/native-core/exports/elf_exports.map")
set(TRAVERSE_LINKER_MAP_PATH "${CMAKE_CURRENT_BINARY_DIR}/libtraverse_native_core.map")

# INVARIANT: 16 KB ELF PT_LOAD alignment + strict export allowlist + NDK r28 c++_static (ADR-005 §3.1, Gate 3).
target_link_options(traverse_native_core PRIVATE
    "-Wl,--version-script=${ELF_VERSION_SCRIPT}"
    "-Wl,--gc-sections"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-Map=${TRAVERSE_LINKER_MAP_PATH}"
)
set_target_properties(traverse_native_core PROPERTIES
    LINK_DEPENDS "${ELF_VERSION_SCRIPT}"
)
