// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "TraVerseRideRecordingCore",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(
            name: "RideRecordingCore",
            targets: ["RideRecordingCore"]
        ),
    ],
    targets: [
        .target(
            name: "CRideRecordingCore",
            path: ".",
            exclude: [
                "ios",
                "android",
                "examples",
                "exports",
                "fixtures",
                ".github",
                "CMakeLists.txt",
                "settings.gradle.kts",
                "build.gradle.kts",
                "publish-manifest.json",
                "README.md",
                "API.md",
                "CHANGELOG.md",
                "LICENSE",
                "THIRD_PARTY_NOTICES.md",
            ],
            sources: ["src/rec_core.cpp"],
            publicHeadersPath: "include",
            cxxSettings: [
                .headerSearchPath("include"),
            ]
        ),
        .target(
            name: "RideRecordingCore",
            dependencies: ["CRideRecordingCore"],
            path: "ios/Sources/RideRecordingCore"
        ),
        .testTarget(
            name: "RideRecordingCoreTests",
            dependencies: ["RideRecordingCore"],
            path: "ios/Tests/RideRecordingCoreTests"
        ),
    ],
    cxxLanguageStandard: .cxx20
)
