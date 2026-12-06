cmake_minimum_required(VERSION 3.22)

project(TraVerseNativeWorkspace
    VERSION 0.1.0
    DESCRIPTION "TraVerse unified C++20 native workspace (ADR-001 / ADR-005)"
    LANGUAGES C CXX
)

option(TRAVERSE_UNIFIED_BUILD "Link Layer-0 C++20 SDK OBJECT libraries into unified libtraverse_native_core" ON)
option(TRAVERSE_BUILD_TESTS "Build native smoke tests" ON)

# ADR-005 §3.1: Execute root dependency lock FIRST so FetchContent / find_package
# declarations are canonical across all unified OBJECT targets (zero shadowing).
include("${CMAKE_CURRENT_SOURCE_DIR}/cmake/deps.lock.cmake")
include("${CMAKE_CURRENT_SOURCE_DIR}/cmake/traverse-unified-toolchain.cmake")

if(TRAVERSE_BUILD_TESTS)
    enable_testing()
endif()

if(TRAVERSE_UNIFIED_BUILD)
    add_subdirectory(packages/ride-recording-core)
    add_subdirectory(packages/offline-routing-core)
    add_subdirectory(packages/map-fog-engine/fog-prep)
    add_subdirectory(apps/native-core)
else()
    message(STATUS "TRAVERSE_UNIFIED_BUILD=OFF: build each Layer-0 SDK from its own root directory.")
endif()
