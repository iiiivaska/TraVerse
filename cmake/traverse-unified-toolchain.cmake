# TraVerse Unified C++20 Toolchain & Visibility Invariants (ADR-005 §3.1)
#
# Enforces identical C++20 standard, visibility, RTTI/exceptions (matching Valhalla),
# and hardening flags across all OBJECT libraries linked into TraVerseNativeCore.

include_guard(GLOBAL)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(TRAVERSE_SANITIZER "OFF" CACHE STRING "Optional sanitizer mode for unified C++ builds: OFF, ASAN, TSAN")
set_property(CACHE TRAVERSE_SANITIZER PROPERTY STRINGS OFF ASAN TSAN)

if(NOT TRAVERSE_SANITIZER MATCHES "^(OFF|ASAN|TSAN)$")
    message(FATAL_ERROR "Invalid TRAVERSE_SANITIZER='${TRAVERSE_SANITIZER}' (expected OFF, ASAN, or TSAN)")
endif()

function(traverse_apply_sanitizer_options target_name)
    if(TRAVERSE_SANITIZER STREQUAL "OFF")
        return()
    endif()
    if(NOT CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        return()
    endif()
    if(TRAVERSE_SANITIZER STREQUAL "ASAN")
        set(_san_compile -fsanitize=address,undefined -fno-omit-frame-pointer)
        set(_san_link -fsanitize=address,undefined)
    elseif(TRAVERSE_SANITIZER STREQUAL "TSAN")
        set(_san_compile -fsanitize=thread -fno-omit-frame-pointer)
        set(_san_link -fsanitize=thread)
    endif()
    target_compile_options(${target_name} PRIVATE ${_san_compile})
    get_target_property(_target_type ${target_name} TYPE)
    if(NOT _target_type STREQUAL "OBJECT_LIBRARY")
        target_link_options(${target_name} PRIVATE ${_san_link})
    endif()
endfunction()

function(traverse_apply_unified_cpp_options target_name)
    target_compile_features(${target_name} PRIVATE cxx_std_20)
    set_target_properties(${target_name} PROPERTIES
        CXX_STANDARD 20
        CXX_STANDARD_REQUIRED ON
        CXX_EXTENSIONS OFF
        POSITION_INDEPENDENT_CODE ON
        CXX_VISIBILITY_PRESET hidden
        C_VISIBILITY_PRESET hidden
        VISIBILITY_INLINES_HIDDEN ON
    )

    if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(${target_name} PRIVATE
            -fvisibility=hidden
            -fvisibility-inlines-hidden
            -fexceptions
            -frtti
            -Wall
            -Wextra
            -Wpedantic
        )
        if(NOT APPLE)
            target_compile_options(${target_name} PRIVATE
                -ffunction-sections
                -fdata-sections
            )
        endif()
    endif()

    # Enable libc++ hardening on AppleClang / Clang+libc++ targets
    if(CMAKE_CXX_COMPILER_ID MATCHES "AppleClang")
        target_compile_definitions(${target_name} PRIVATE
            _LIBCPP_HARDENING_MODE=_LIBCPP_HARDENING_MODE_FAST
        )
    endif()

    traverse_apply_sanitizer_options(${target_name})
endfunction()

# ADR-005 §3.1: Apply --exclude-libs ONLY to named third-party static libraries
# on ELF linkers; NEVER pass --exclude-libs,ALL across internal archives.
function(traverse_exclude_third_party_libs target_name)
    if(NOT APPLE AND NOT WIN32)
        foreach(lib_archive IN LISTS ARGN)
            target_link_options(${target_name} PRIVATE
                "LINKER:--exclude-libs,${lib_archive}"
            )
        endforeach()
    endif()
endfunction()
