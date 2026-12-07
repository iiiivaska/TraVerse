add_executable(offline_routing_core_tests
    offline_routing_core_tests.cpp
)

target_link_libraries(offline_routing_core_tests
    PRIVATE
        traverse_offline_routing_core
        Threads::Threads
)
target_compile_features(offline_routing_core_tests PRIVATE cxx_std_20)

add_test(
    NAME offline_routing_core_unit_tests
    COMMAND offline_routing_core_tests
)
