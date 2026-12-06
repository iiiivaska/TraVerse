add_executable(ride_recording_demo
    main.cpp
)

target_link_libraries(ride_recording_demo PRIVATE traverse_ride_recording_core)
target_compile_features(ride_recording_demo PRIVATE cxx_std_20)

add_test(
    NAME ride_recording_demo_smoke
    COMMAND ride_recording_demo "${CMAKE_SOURCE_DIR}/fixtures/synthetic_berlin_loop.gpx"
)
