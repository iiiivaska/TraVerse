add_library(Valhalla::valhalla STATIC IMPORTED GLOBAL)
set_target_properties(Valhalla::valhalla PROPERTIES
    IMPORTED_LOCATION "${VALHALLA_SLICE}/libvalhalla_all.a"
    INTERFACE_INCLUDE_DIRECTORIES "${BOOST_HEADERS};${VALHALLA_SLICE}/Headers;${VALHALLA_SLICE}/Headers/valhalla")
