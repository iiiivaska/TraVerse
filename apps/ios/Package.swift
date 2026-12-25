// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "TraVerseAppCore",
    platforms: [
        .iOS("16.4"),
        .macOS(.v13),
    ],
    products: [
        .library(
            name: "TraVerseAppCore",
            targets: ["TraVerseAppCore"]
        ),
        .library(
            name: "TraVerseLiveActivityContract",
            targets: ["TraVerseLiveActivityContract"]
        ),
        .library(
            name: "TraVerseAppUI",
            targets: ["TraVerseAppUI"]
        ),
    ],
    dependencies: [
        .package(path: "../../packages/design-system"),
        .package(path: "../../packages/map-fog-engine"),
        .package(url: "https://github.com/weichsel/ZIPFoundation.git", exact: "0.9.20"),
        .package(url: "https://github.com/RevenueCat/purchases-ios-spm.git", exact: "5.107.0"),
    ],
    targets: [
        .systemLibrary(name: "RecABI"),
        .target(
            name: "CH3Boundary",
            path: "Sources/CH3Boundary",
            publicHeadersPath: "include",
            cSettings: [
                .headerSearchPath("h3_inc"),
                .define("H3_PREFIX", to: "tv_ios_h3_"),
            ]
        ),
        .target(
            name: "TraVerseAppCore",
            dependencies: ["RecABI", "CH3Boundary"],
            path: "Sources/TraVerseAppCore"
        ),
        .target(
            name: "TraVerseLiveActivityContract",
            dependencies: [],
            path: "Sources/TraVerseLiveActivityContract"
        ),
        .target(
            name: "TraVerseAppUI",
            dependencies: [
                "TraVerseAppCore",
                "TraVerseLiveActivityContract",
                .product(name: "MapFogEngine", package: "map-fog-engine"),
                .product(name: "ZIPFoundation", package: "ZIPFoundation"),
                .product(name: "RevenueCat", package: "purchases-ios-spm"),
                .product(name: "TraVerseDesignSystem", package: "design-system"),
            ],
            path: "Sources/TraVerseAppUI",
            resources: [.copy("PrivacyInfo.xcprivacy")]
        ),
        .testTarget(
            name: "TraVerseAppCoreTests",
            dependencies: ["TraVerseAppCore"],
            path: "Tests/TraVerseAppCoreTests"
        ),
        .testTarget(
            name: "TraVerseAppUITests",
            dependencies: [
                "TraVerseAppUI",
                "TraVerseAppCore",
                "TraVerseLiveActivityContract",
                .product(name: "MapFogEngine", package: "map-fog-engine"),
                .product(name: "ZIPFoundation", package: "ZIPFoundation"),
                .product(name: "RevenueCat", package: "purchases-ios-spm"),
                .product(name: "TraVerseDesignSystem", package: "design-system"),
            ],
            path: "Tests/TraVerseAppUITests"
        ),
    ]
)
