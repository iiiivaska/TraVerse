// swift-tools-version: 5.9
import PackageDescription

// INVARIANT: D-60 B (#29 Stage B) — strictly non-UI TraVerseAppCore (0 SwiftUI Views / 0 UI screens).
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
