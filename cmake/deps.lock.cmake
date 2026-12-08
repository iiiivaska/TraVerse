# TraVerse Canonical Native Dependency Lock (ADR-005 §2.2 & §3.1)
#
# In unified builds (TRAVERSE_UNIFIED_BUILD=ON), this file executes BEFORE any
# Layer-0 SDK CMakeLists.txt so there is exactly one canonical copy of H3 v4,
# zstd, and Valhalla configuration across the unified binary.

include_guard(GLOBAL)

# Prevent FetchContent first-declaration shadowing across SDK subprojects.
set(FETCHCONTENT_TRY_FIND_PACKAGE_MODE ALWAYS CACHE STRING
    "Force FetchContent to prefer canonical pre-declared dependencies" FORCE)

# Canonical Track 2 pinned versions (verified against ADR-001..ADR-005)
set(TRAVERSE_DEP_H3_VERSION "4.2.1" CACHE STRING "Pinned Uber H3 v4 version" FORCE)
set(TRAVERSE_DEP_H3_MAJOR 4 CACHE STRING "Pinned Uber H3 major version" FORCE)
set(TRAVERSE_DEP_ZSTD_VERSION "1.5.7" CACHE STRING "Pinned Zstandard version" FORCE)
set(TRAVERSE_DEP_VALHALLA_VERSION "3.9.0" CACHE STRING "Pinned Valhalla minimum version" FORCE)
set(TRAVERSE_DEP_VALHALLA_ANDROID_SDK_VERSION "3.9.3" CACHE STRING "Pinned Android static Valhalla SDK version (#125)" FORCE)
set(TRAVERSE_DEP_PROTOBUF_VERSION "3.21.12" CACHE STRING "Pinned Android static Protobuf-lite version (#125)" FORCE)
set(TRAVERSE_DEP_LZ4_VERSION "1.10.0" CACHE STRING "Pinned Android static LZ4 version (#125)" FORCE)
set(TRAVERSE_DEP_BOOST_VERSION "1.87.0" CACHE STRING "Pinned Android static header-only Boost version (#125)" FORCE)
set(TRAVERSE_DEP_ANDROID_NDK_VERSION "28.0.13004108" CACHE STRING "Pinned Android NDK r28 version (#34)" FORCE)

# Marker flag indicating the root dependency lock has already run.
set(TRAVERSE_DEPS_LOCK_LOADED TRUE)

function(traverse_verify_h3_pin sdk_name expected_major)
    if(NOT "${expected_major}" STREQUAL "${TRAVERSE_DEP_H3_MAJOR}")
        message(FATAL_ERROR
            "H3 major version mismatch in ${sdk_name}: expected ${expected_major}, "
            "root cmake/deps.lock.cmake pins ${TRAVERSE_DEP_H3_MAJOR} (${TRAVERSE_DEP_H3_VERSION})")
    endif()
endfunction()
