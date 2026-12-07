cmake_minimum_required(VERSION 3.22)

project(TraVerseDualSdkConsumerContract LANGUAGES C CXX)

include(FetchContent)

set(TRAVERSE_SDK_TAG "v0.1.0" CACHE STRING "Published SemVer tag for FetchContent fallback")
set(TRAVERSE_REC_SDK_DIR "" CACHE PATH "External checkout path for traverse-ride-recording-core")
set(TRAVERSE_ROUTE_SDK_DIR "" CACHE PATH "External checkout path for traverse-offline-routing-core")

# INVARIANT: ADR-005 Gate 8 links both SDKs in standalone mode outside TRAVERSE_UNIFIED_BUILD.
set(TRAVERSE_UNIFIED_BUILD OFF CACHE BOOL "" FORCE)
set(TV_REC_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(TV_REC_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(TV_ROUTE_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(TV_ROUTE_BUILD_TESTS OFF CACHE BOOL "" FORCE)

if(TRAVERSE_REC_SDK_DIR)
    add_subdirectory("${TRAVERSE_REC_SDK_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/_deps/ride-recording-core")
else()
    FetchContent_Declare(
        traverse_ride_recording_core
        GIT_REPOSITORY https://github.com/iiiivaska/traverse-ride-recording-core.git
        GIT_TAG "${TRAVERSE_SDK_TAG}"
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(traverse_ride_recording_core)
endif()

if(TRAVERSE_ROUTE_SDK_DIR)
    add_subdirectory("${TRAVERSE_ROUTE_SDK_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/_deps/offline-routing-core")
else()
    FetchContent_Declare(
        traverse_offline_routing_core
        GIT_REPOSITORY https://github.com/iiiivaska/traverse-offline-routing-core.git
        GIT_TAG "${TRAVERSE_SDK_TAG}"
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(traverse_offline_routing_core)
endif()

add_executable(dual_sdk_consumer main.cpp)
target_compile_features(dual_sdk_consumer PRIVATE cxx_std_20)
target_link_libraries(dual_sdk_consumer PRIVATE
    traverse_ride_recording_core
    traverse_offline_routing_core
)

enable_testing()
add_test(NAME dual_sdk_consumer_contract COMMAND dual_sdk_consumer)
