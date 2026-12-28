// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "TraVerseMapFogEngine",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(
            name: "MapFogEngine",
            targets: ["MapFogEngine"]
        ),
    ],
    targets: [
        .target(
            name: "CFogPrep",
            path: "fog-prep",
            exclude: [
                "CMakeLists.txt",
                "exports",
                "tests",
            ],
            sources: [
                "src/fog_cloud_pattern.cpp",
                "src/fog_core.cpp",
                "src/fog_dem.cpp",
                "src/fog_log.cpp",
                "src/fog_union.cpp",
                "src/mvt_tile_merger.cpp",
                "src/world_tile_router.cpp",
            ],
            publicHeadersPath: "include",
            cxxSettings: [
                .headerSearchPath("include"),
                .headerSearchPath("src"),
            ]
        ),
        .target(
            name: "MapFogEngine",
            dependencies: ["CFogPrep"],
            path: "ios/Sources/MapFogEngine",
            resources: [
                .copy("Shaders/FogOfWar.metal"),
            ]
        ),
        .testTarget(
            name: "MapFogEngineTests",
            dependencies: ["MapFogEngine"],
            path: "ios/Tests/MapFogEngineTests"
        ),
    ],
    cxxLanguageStandard: .cxx20
)
