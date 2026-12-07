cmake_minimum_required(VERSION 3.22)

project(TraVersePlatformAdaptersJni
    VERSION 0.1.0
    DESCRIPTION "Hardened C++20 JNI bridge for packages/platform-adapters (L2 -> L0)"
    LANGUAGES C CXX
)

option(TV_JNI_ENABLE_ASAN "Enable AddressSanitizer and UndefinedBehaviorSanitizer" ON)
option(TV_JNI_BUILD_TESTS "Build C++20 JNI security and lifecycle test suite" ON)

find_package(Threads REQUIRED)
find_package(JNI REQUIRED)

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

add_library(traverse_jni_bridge_obj OBJECT
    src/traverse_jni_bridge.cpp
)

target_include_directories(traverse_jni_bridge_obj
    PUBLIC
        ${JNI_INCLUDE_DIRS}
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

if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
    target_compile_options(traverse_jni_bridge_obj PRIVATE
        -Wall
        -Wextra
        -Wpedantic
        -fexceptions
        -frtti
    )
    if(TV_JNI_ENABLE_ASAN)
        target_compile_options(traverse_jni_bridge_obj PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer)
        target_compile_options(traverse_ride_recording_obj PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer)
        target_compile_options(traverse_offline_routing_obj PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer)
        target_compile_options(traverse_fog_prep_obj PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer)
    endif()
endif()

add_library(traverse_platform_jni SHARED
    $<TARGET_OBJECTS:traverse_jni_bridge_obj>
    $<TARGET_OBJECTS:traverse_ride_recording_obj>
    $<TARGET_OBJECTS:traverse_offline_routing_obj>
    $<TARGET_OBJECTS:traverse_fog_prep_obj>
)

target_link_libraries(traverse_platform_jni PRIVATE Threads::Threads)

if(TV_JNI_ENABLE_ASAN AND CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
    target_link_options(traverse_platform_jni PRIVATE -fsanitize=address,undefined)
endif()

if(TV_JNI_BUILD_TESTS)
    enable_testing()
    add_executable(test_jni_bridge
        tests/test_jni_bridge.cpp
        $<TARGET_OBJECTS:traverse_jni_bridge_obj>
        $<TARGET_OBJECTS:traverse_ride_recording_obj>
        $<TARGET_OBJECTS:traverse_offline_routing_obj>
        $<TARGET_OBJECTS:traverse_fog_prep_obj>
    )
    target_include_directories(test_jni_bridge PRIVATE
        ${JNI_INCLUDE_DIRS}
        "${TRAVERSE_REPO_ROOT}/packages/ride-recording-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/offline-routing-core/include"
        "${TRAVERSE_REPO_ROOT}/packages/map-fog-engine/fog-prep/include"
    )
    target_compile_features(test_jni_bridge PRIVATE cxx_std_20)
    target_link_libraries(test_jni_bridge PRIVATE Threads::Threads)
    if(TV_JNI_ENABLE_ASAN AND CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(test_jni_bridge PRIVATE -Wall -Wextra -Wpedantic -fsanitize=address,undefined -fno-omit-frame-pointer)
        target_link_options(test_jni_bridge PRIVATE -fsanitize=address,undefined)
    endif()
    add_test(NAME test_jni_bridge COMMAND test_jni_bridge)
endif()
