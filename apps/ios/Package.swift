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
            name: "TraVerseAppUI",
            targets: ["TraVerseAppUI"]
        ),
    ],
    dependencies: [
        .package(path: "../../packages/design-system"),
    ],
    targets: [
        .target(
            name: "TraVerseAppCore",
            path: "Sources/TraVerseAppCore"
        ),
        .target(
            name: "TraVerseAppUI",
            dependencies: [
                "TraVerseAppCore",
                .product(name: "TraVerseDesignSystem", package: "design-system"),
            ],
            path: "Sources/TraVerseAppUI"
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
                .product(name: "TraVerseDesignSystem", package: "design-system"),
            ],
            path: "Tests/TraVerseAppUITests"
        ),
    ]
)
