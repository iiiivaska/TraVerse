// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "TraVerseDesignSystem",
    platforms: [
        .iOS("16.4"),
        .macOS(.v13)
    ],
    products: [
        .library(
            name: "TraVerseDesignSystem",
            targets: ["TraVerseDesignSystem"]
        ),
        .library(
            name: "TraVerseDesignSystemCatalog",
            targets: ["TraVerseDesignSystemCatalog"]
        )
    ],
    targets: [
        .target(
            name: "TraVerseDesignSystem",
            path: "ios/Sources/TraVerseDesignSystem"
        ),
        .target(
            name: "TraVerseDesignSystemCatalog",
            dependencies: ["TraVerseDesignSystem"],
            path: "examples/catalog-app/ios"
        ),
        .testTarget(
            name: "TraVerseDesignSystemTests",
            dependencies: [
                "TraVerseDesignSystem",
                "TraVerseDesignSystemCatalog"
            ],
            path: "ios/Tests/TraVerseDesignSystemTests"
        )
    ]
)
