cmake_minimum_required(VERSION 3.22)

project(TraVerseRideRecordingCore
    VERSION 0.1.0
    DESCRIPTION "Autonomous C++20/C11 GPS WAL recording, clean-room import parsers, H3 v4 codec, and circle clip SDK"
    LANGUAGES C CXX
)

option(TRAVERSE_UNIFIED_BUILD "Build as OBJECT library for unified TraVerseNativeCore linking" OFF)
option(TV_REC_BUILD_DEMO "Build standalone demo smoke application" ON)

if(COMMAND traverse_verify_h3_pin)
    traverse_verify_h3_pin("ride-recording-core" 4)
endif()

add_library(traverse_ride_recording_obj OBJECT
    src/rec_core.cpp
)

target_include_directories(traverse_ride_recording_obj
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

if(COMMAND traverse_apply_unified_cpp_options)
    traverse_apply_unified_cpp_options(traverse_ride_recording_obj)
else()
    target_compile_features(traverse_ride_recording_obj PRIVATE cxx_std_20)
    set_target_properties(traverse_ride_recording_obj PROPERTIES
        CXX_STANDARD 20
        CXX_STANDARD_REQUIRED ON
        CXX_EXTENSIONS OFF
        POSITION_INDEPENDENT_CODE ON
        CXX_VISIBILITY_PRESET hidden
        C_VISIBILITY_PRESET hidden
        VISIBILITY_INLINES_HIDDEN ON
    )
    if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|AppleClang|GNU")
        target_compile_options(traverse_ride_recording_obj PRIVATE
            -fvisibility=hidden
            -fvisibility-inlines-hidden
            -fexceptions
            -frtti
            -Wall
            -Wextra
            -Wpedantic
        )
        if(NOT APPLE)
            target_compile_options(traverse_ride_recording_obj PRIVATE
                -ffunction-sections
                -fdata-sections
            )
        endif()
    endif()
endif()

if(NOT TRAVERSE_UNIFIED_BUILD)
    add_library(traverse_ride_recording_core SHARED
        $<TARGET_OBJECTS:traverse_ride_recording_obj>
    )
    target_include_directories(traverse_ride_recording_core
        PUBLIC
            "${CMAKE_CURRENT_SOURCE_DIR}/include"
    )

    if(APPLE)
        set(APPLE_EXPORTS "${CMAKE_CURRENT_SOURCE_DIR}/exports/apple_exports.txt")
        target_link_options(traverse_ride_recording_core PRIVATE
            "-Wl,-exported_symbols_list,${APPLE_EXPORTS}"
            "-Wl,-dead_strip"
        )
        set_target_properties(traverse_ride_recording_core PROPERTIES
            LINK_DEPENDS "${APPLE_EXPORTS}"
        )
    elseif(UNIX)
        set(ELF_EXPORTS "${CMAKE_CURRENT_SOURCE_DIR}/exports/elf_exports.map")
        target_link_options(traverse_ride_recording_core PRIVATE
            "-Wl,--version-script=${ELF_EXPORTS}"
            "-Wl,--gc-sections"
            "-Wl,-z,max-page-size=16384"
        )
        set_target_properties(traverse_ride_recording_core PROPERTIES
            LINK_DEPENDS "${ELF_EXPORTS}"
        )
    endif()

    if(TV_REC_BUILD_DEMO)
        enable_testing()
        add_subdirectory(examples/demo-app)
    endif()
endif()
