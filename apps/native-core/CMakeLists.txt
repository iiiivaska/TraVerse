# TraVerse Unified App Native Packaging Target (ADR-005 §3)
#
# Links Layer-0 C++20 OBJECT libraries (ride-recording-core, offline-routing-core,
# map-fog-engine/fog-prep) into ONE single dynamic library:
#   - iOS / macOS: libtraverse_native_core.dylib (packaged into TraVerseNativeCore.xcframework)
#   - Android / Linux: libtraverse_native_core.so (16 KB PT_LOAD aligned)
#
# This directory is app-level monorepo packaging only and is NEVER split-pushed as an SDK.

cmake_minimum_required(VERSION 3.22)

if(NOT TARGET traverse_ride_recording_obj OR NOT TARGET traverse_offline_routing_obj OR NOT TARGET traverse_fog_prep_obj)
    message(FATAL_ERROR "apps/native-core requires TRAVERSE_UNIFIED_BUILD=ON from root CMakeLists.txt")
endif()

find_package(Threads REQUIRED)

add_library(traverse_native_core SHARED
    fog_h3_adapter.cpp
    $<TARGET_OBJECTS:traverse_ride_recording_obj>
    $<TARGET_OBJECTS:traverse_offline_routing_obj>
    $<TARGET_OBJECTS:traverse_fog_prep_obj>
)

target_link_libraries(traverse_native_core PRIVATE Threads::Threads)
target_compile_features(traverse_native_core PRIVATE cxx_std_20)

target_include_directories(traverse_native_core
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/../../packages/platform-adapters/native/include"
        $<TARGET_PROPERTY:traverse_ride_recording_obj,INTERFACE_INCLUDE_DIRECTORIES>
        $<TARGET_PROPERTY:traverse_offline_routing_obj,INTERFACE_INCLUDE_DIRECTORIES>
        $<TARGET_PROPERTY:traverse_fog_prep_obj,INTERFACE_INCLUDE_DIRECTORIES>
)

set(TRAVERSE_LINKER_MAP_PATH "${CMAKE_CURRENT_BINARY_DIR}/libtraverse_native_core.map")

if(COMMAND traverse_apply_sanitizer_options)
    traverse_apply_sanitizer_options(traverse_native_core)
endif()

if(APPLE AND TRAVERSE_SANITIZER STREQUAL "OFF")
    set(APPLE_EXPORT_FILE "${CMAKE_CURRENT_SOURCE_DIR}/exports/apple_exports.txt")
    target_link_options(traverse_native_core PRIVATE
        "-Wl,-exported_symbols_list,${APPLE_EXPORT_FILE}"
        "-Wl,-dead_strip"
        "-Wl,-map,${TRAVERSE_LINKER_MAP_PATH}"
    )
    set_target_properties(traverse_native_core PROPERTIES
        LINK_DEPENDS "${APPLE_EXPORT_FILE}"
    )
elseif(UNIX AND NOT APPLE AND TRAVERSE_SANITIZER STREQUAL "OFF")
    set(ELF_VERSION_SCRIPT "${CMAKE_CURRENT_SOURCE_DIR}/exports/elf_exports.map")
    target_link_options(traverse_native_core PRIVATE
        "-Wl,--version-script=${ELF_VERSION_SCRIPT}"
        "-Wl,--gc-sections"
        "-Wl,-z,max-page-size=16384"
        "-Wl,-Map=${TRAVERSE_LINKER_MAP_PATH}"
    )
    set_target_properties(traverse_native_core PROPERTIES
        LINK_DEPENDS "${ELF_VERSION_SCRIPT}"
    )
    # Example for Track 2 third-party static archives (NEVER use --exclude-libs,ALL):
    # traverse_exclude_third_party_libs(traverse_native_core libvalhalla.a libzstd.a libh3.a libprotobuf-lite.a)
endif()

if(TRAVERSE_BUILD_TESTS)
    add_executable(traverse_native_core_smoke
        tests/unified_smoke_test.cpp
    )
    target_link_libraries(traverse_native_core_smoke PRIVATE traverse_native_core)
    target_compile_features(traverse_native_core_smoke PRIVATE cxx_std_20)
    if(COMMAND traverse_apply_sanitizer_options)
        traverse_apply_sanitizer_options(traverse_native_core_smoke)
    endif()
    add_test(NAME traverse_native_core_smoke COMMAND traverse_native_core_smoke)

    add_executable(traverse_native_core_h3
        "${CMAKE_CURRENT_SOURCE_DIR}/../../packages/ride-recording-core/tests/test_h3.cpp")
    target_link_libraries(traverse_native_core_h3 PRIVATE traverse_native_core)
    target_compile_features(traverse_native_core_h3 PRIVATE cxx_std_20)
    if(COMMAND traverse_apply_sanitizer_options)
        traverse_apply_sanitizer_options(traverse_native_core_h3)
    endif()
    add_test(NAME traverse_native_core_h3 COMMAND traverse_native_core_h3)

    add_executable(traverse_native_core_gate4
        tests/gate4_integration_test.cpp
    )
    target_link_libraries(traverse_native_core_gate4 PRIVATE traverse_native_core Threads::Threads)
    target_compile_features(traverse_native_core_gate4 PRIVATE cxx_std_20)
    if(COMMAND traverse_apply_sanitizer_options)
        traverse_apply_sanitizer_options(traverse_native_core_gate4)
    endif()
    add_test(
        NAME traverse_native_core_gate4
        COMMAND traverse_native_core_gate4
            "${CMAKE_SOURCE_DIR}/packages/ride-recording-core/fixtures/wal_v1_golden.bin"
            "${CMAKE_SOURCE_DIR}/packages/ride-recording-core/fixtures/hexset_v1_golden.bin"
    )

    add_executable(traverse_native_core_soak
        tests/soak_memory_test.cpp
    )
    target_link_libraries(traverse_native_core_soak PRIVATE traverse_native_core Threads::Threads)
    target_compile_features(traverse_native_core_soak PRIVATE cxx_std_20)
    if(COMMAND traverse_apply_sanitizer_options)
        traverse_apply_sanitizer_options(traverse_native_core_soak)
    endif()
    add_test(
        NAME traverse_native_core_soak
        COMMAND traverse_native_core_soak
            "${CMAKE_SOURCE_DIR}/packages/ride-recording-core/fixtures/synthetic_berlin_loop.gpx"
    )
endif()
