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
    ],
    targets: [
        .target(
            name: "TraVerseAppCore",
            path: "Sources/TraVerseAppCore"
        ),
        .testTarget(
            name: "TraVerseAppCoreTests",
            dependencies: ["TraVerseAppCore"],
            path: "Tests/TraVerseAppCoreTests"
        ),
    ]
)
