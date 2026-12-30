// swift-tools-version: 5.9
import PackageDescription

// INVARIANT (ADR-005): Enforce -Wframe-larger-than=32768 locally while omitting .unsafeFlags inside remote .build/checkouts/.
let isRemoteVersionedCheckout = #filePath.contains("/.build/checkouts/")
let fogPrepCxxSettings: [CXXSetting] = [
    .headerSearchPath("include"),
    .headerSearchPath("src"),
] + (isRemoteVersionedCheckout ? [] : [.unsafeFlags(["-Wframe-larger-than=32768"])])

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
                "src/fog_volumetric_sdf.cpp",
                "src/mvt_tile_merger.cpp",
                "src/world_tile_router.cpp",
            ],
            publicHeadersPath: "include",
            cxxSettings: fogPrepCxxSettings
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
