cmake_minimum_required(VERSION 3.22)

project(TraVersePlatformAdaptersJni
    VERSION 0.1.0
    DESCRIPTION "Hardened C++20 JNI bridge for packages/platform-adapters (L2 -> L0)"
    LANGUAGES C CXX
)

option(TV_JNI_ENABLE_ASAN "Enable AddressSanitizer and UndefinedBehaviorSanitizer" ON)
option(TV_JNI_ENABLE_TSAN "Enable ThreadSanitizer (mutually exclusive with ASan)" OFF)
option(TV_JNI_BUILD_TESTS "Build C++20 JNI security and lifecycle test suite" ON)

if(TV_JNI_ENABLE_ASAN AND TV_JNI_ENABLE_TSAN)
    message(FATAL_ERROR "TV_JNI_ENABLE_ASAN and TV_JNI_ENABLE_TSAN cannot both be ON")
endif()

find_package(Threads REQUIRED)
set(TV_JNI_INCLUDE_DIR "" CACHE PATH "Optional directory containing jni.h when JDK is not installed")
if(TV_JNI_INCLUDE_DIR AND EXISTS "${TV_JNI_INCLUDE_DIR}/jni.h")
    set(TV_RESOLVED_JNI_INCLUDES "${TV_JNI_INCLUDE_DIR}")
else()
    find_package(JNI REQUIRED)
    set(TV_RESOLVED_JNI_INCLUDES ${JNI_INCLUDE_DIRS})
endif()

get_filename_component(TRAVERSE_REPO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../.." ABSOLUTE)

set(TRAVERSE_UNIFIED_BUILD ON CACHE BOOL "" FORCE)
set(TV_REC_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(TV_REC_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TV_ROUTE_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(TV_ROUTE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TV_FOG_BUILD_TESTS OFF CACHE BOOL "" FORCE)

add_subdirectory("${TRAVERSE_REPO_ROOT}/packages/ride-recording-core" "${CMAKE_CURRENT_BINARY_DIR}/l0_rec")
add_subdirectory("${TRAVERSE_REPO_ROOT}/packages/offline-routing-core" "${CMAKE_CURRENT_BINARY_DIR}/l0_route")
add_subdirectory("${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep" "${CMAKE_CURRENT_BINARY_DIR}/l0_fog")

add_library(traverse_flight_recorder_obj OBJECT
    src/flight_recorder.cpp
    src/mmap_blackbox.cpp
)

target_include_directories(traverse_flight_recorder_obj
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
)

target_compile_features(traverse_flight_recorder_obj PRIVATE cxx_std_20)
set_target_properties(traverse_flight_recorder_obj PROPERTIES
    CXX_STANDARD 20
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF
    POSITION_INDEPENDENT_CODE ON
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)

add_library(traverse_jni_bridge_obj OBJECT
    src/traverse_jni_bridge.cpp
    src/observability_jni_bridge.cpp
)

target_include_directories(traverse_jni_bridge_obj
    PUBLIC
        ${TV_RESOLVED_JNI_INCLUDES}
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
)

target_compile_features(traverse_jni_bridge_obj PRIVATE cxx_std_20)
set_target_properties(traverse_jni_bridge_obj PROPERTIES
    CXX_STANDARD 20
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF
    POSITION_INDEPENDENT_CODE ON
    CXX_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)

set(TV_JNI_SAN_FLAGS "")
if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
    target_compile_options(traverse_flight_recorder_obj PRIVATE
        -Wall
        -Wextra
        -Wpedantic
        -fexceptions
        -frtti
    )
    target_compile_options(traverse_jni_bridge_obj PRIVATE
        -Wall
        -Wextra
        -Wpedantic
        -fexceptions
        -frtti
    )
    if(TV_JNI_ENABLE_ASAN)
        set(TV_JNI_SAN_FLAGS -fsanitize=address,undefined -fno-omit-frame-pointer)
    elseif(TV_JNI_ENABLE_TSAN)
        set(TV_JNI_SAN_FLAGS -fsanitize=thread -fno-omit-frame-pointer)
    endif()
    if(TV_JNI_SAN_FLAGS)
        target_compile_options(traverse_flight_recorder_obj PRIVATE ${TV_JNI_SAN_FLAGS})
        target_compile_options(traverse_jni_bridge_obj PRIVATE ${TV_JNI_SAN_FLAGS})
        target_compile_options(traverse_ride_recording_obj PRIVATE ${TV_JNI_SAN_FLAGS})
        target_compile_options(traverse_offline_routing_obj PRIVATE ${TV_JNI_SAN_FLAGS})
        target_compile_options(traverse_fog_prep_obj PRIVATE ${TV_JNI_SAN_FLAGS})
    endif()
endif()

add_library(traverse_platform_jni SHARED
    $<TARGET_OBJECTS:traverse_flight_recorder_obj>
    $<TARGET_OBJECTS:traverse_jni_bridge_obj>
    $<TARGET_OBJECTS:traverse_ride_recording_obj>
    $<TARGET_OBJECTS:traverse_offline_routing_obj>
    $<TARGET_OBJECTS:traverse_fog_prep_obj>
)

target_link_libraries(traverse_platform_jni PRIVATE Threads::Threads)

if(TV_JNI_SAN_FLAGS AND CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
    target_link_options(traverse_platform_jni PRIVATE ${TV_JNI_SAN_FLAGS})
endif()

if(APPLE AND NOT TV_JNI_ENABLE_ASAN AND NOT TV_JNI_ENABLE_TSAN)
    set(JNI_APPLE_EXPORTS "${CMAKE_CURRENT_SOURCE_DIR}/exports/apple_exports.txt")
    target_link_options(traverse_platform_jni PRIVATE
        "-Wl,-exported_symbols_list,${JNI_APPLE_EXPORTS}"
        "-Wl,-dead_strip"
    )
    set_target_properties(traverse_platform_jni PROPERTIES
        LINK_DEPENDS "${JNI_APPLE_EXPORTS}"
    )
elseif(UNIX AND NOT APPLE AND NOT TV_JNI_ENABLE_ASAN AND NOT TV_JNI_ENABLE_TSAN)
    set(JNI_ELF_EXPORTS "${CMAKE_CURRENT_SOURCE_DIR}/exports/elf_exports.map")
    target_link_options(traverse_platform_jni PRIVATE
        "-Wl,--version-script=${JNI_ELF_EXPORTS}"
        "-Wl,--gc-sections"
        "-Wl,-z,max-page-size=16384"
    )
    set_target_properties(traverse_platform_jni PROPERTIES
        LINK_DEPENDS "${JNI_ELF_EXPORTS}"
    )
endif()

if(TV_JNI_BUILD_TESTS)
    enable_testing()
    add_executable(test_jni_bridge
        tests/test_jni_bridge.cpp
        $<TARGET_OBJECTS:traverse_flight_recorder_obj>
        $<TARGET_OBJECTS:traverse_jni_bridge_obj>
        $<TARGET_OBJECTS:traverse_ride_recording_obj>
        $<TARGET_OBJECTS:traverse_offline_routing_obj>
        $<TARGET_OBJECTS:traverse_fog_prep_obj>
    )
    target_include_directories(test_jni_bridge PRIVATE
        ${TV_RESOLVED_JNI_INCLUDES}
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
    )
    target_compile_features(test_jni_bridge PRIVATE cxx_std_20)
    target_link_libraries(test_jni_bridge PRIVATE Threads::Threads)
    if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(test_jni_bridge PRIVATE -Wall -Wextra -Wpedantic ${TV_JNI_SAN_FLAGS})
        if(TV_JNI_SAN_FLAGS)
            target_link_options(test_jni_bridge PRIVATE ${TV_JNI_SAN_FLAGS})
        endif()
    endif()
    add_test(NAME test_jni_bridge COMMAND test_jni_bridge)

    # Keep H3 fixtures on the integration side of the zero-H3 fog SDK boundary.
    add_executable(test_fog_ride tests/test_fog_ride.cpp
        $<TARGET_OBJECTS:traverse_ride_recording_obj>
        $<TARGET_OBJECTS:traverse_fog_prep_obj>)
    target_include_directories(test_fog_ride PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/vendor/h3/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include")
    target_compile_features(test_fog_ride PRIVATE cxx_std_20)
    target_link_libraries(test_fog_ride PRIVATE Threads::Threads)
    if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(test_fog_ride PRIVATE -Wall -Wextra -Wpedantic ${TV_JNI_SAN_FLAGS})
        target_link_options(test_fog_ride PRIVATE ${TV_JNI_SAN_FLAGS})
    endif()
    add_test(NAME test_fog_ride COMMAND test_fog_ride)

    add_executable(test_flight_recorder
        tests/test_flight_recorder.cpp
        $<TARGET_OBJECTS:traverse_flight_recorder_obj>
        $<TARGET_OBJECTS:traverse_jni_bridge_obj>
        $<TARGET_OBJECTS:traverse_ride_recording_obj>
        $<TARGET_OBJECTS:traverse_offline_routing_obj>
        $<TARGET_OBJECTS:traverse_fog_prep_obj>
    )
    target_include_directories(test_flight_recorder PRIVATE
        ${TV_RESOLVED_JNI_INCLUDES}
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
    )
    target_compile_features(test_flight_recorder PRIVATE cxx_std_20)
    target_link_libraries(test_flight_recorder PRIVATE Threads::Threads)
    if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(test_flight_recorder PRIVATE -Wall -Wextra -Wpedantic ${TV_JNI_SAN_FLAGS})
        if(TV_JNI_SAN_FLAGS)
            target_link_options(test_flight_recorder PRIVATE ${TV_JNI_SAN_FLAGS})
        endif()
    endif()
    add_test(NAME test_flight_recorder COMMAND test_flight_recorder)

    add_executable(test_mmap_blackbox
        tests/test_mmap_blackbox.cpp
        $<TARGET_OBJECTS:traverse_flight_recorder_obj>
        $<TARGET_OBJECTS:traverse_jni_bridge_obj>
        $<TARGET_OBJECTS:traverse_ride_recording_obj>
        $<TARGET_OBJECTS:traverse_offline_routing_obj>
        $<TARGET_OBJECTS:traverse_fog_prep_obj>
    )
    target_include_directories(test_mmap_blackbox PRIVATE
        ${TV_RESOLVED_JNI_INCLUDES}
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
    )
    target_compile_features(test_mmap_blackbox PRIVATE cxx_std_20)
    target_link_libraries(test_mmap_blackbox PRIVATE Threads::Threads)
    if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(test_mmap_blackbox PRIVATE -Wall -Wextra -Wpedantic ${TV_JNI_SAN_FLAGS})
        if(TV_JNI_SAN_FLAGS)
            target_link_options(test_mmap_blackbox PRIVATE ${TV_JNI_SAN_FLAGS})
        endif()
    endif()
    add_test(NAME test_mmap_blackbox COMMAND test_mmap_blackbox)
endif()
