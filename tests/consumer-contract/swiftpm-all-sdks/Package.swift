// swift-tools-version: 5.9
import PackageDescription

// INVARIANT: Minimum platform iOS 16.4 matches TraVerseDesignSystem; macOS 13 matches all 4 SDKs.
let package = Package(
    name: "TraVersePublishedConsumerContract",
    platforms: [
        .iOS("16.4"),
        .macOS(.v13),
    ],
    products: [
        .library(
            name: "ConsumerContractHarness",
            targets: ["ConsumerContractHarness"]
        ),
    ],
    dependencies: [
        .package(url: "https://github.com/iiiivaska/traverse-design-system.git", exact: "0.2.0"),
        .package(url: "https://github.com/iiiivaska/traverse-ride-recording-core.git", exact: "0.2.0"),
        .package(url: "https://github.com/iiiivaska/traverse-offline-routing-core.git", exact: "0.2.0"),
        .package(url: "https://github.com/iiiivaska/traverse-map-fog-engine.git", exact: "0.2.0"),
    ],
    targets: [
        .target(
            name: "ConsumerContractHarness",
            dependencies: [
                .product(name: "TraVerseDesignSystem", package: "traverse-design-system"),
                .product(name: "RideRecordingCore", package: "traverse-ride-recording-core"),
                .product(name: "OfflineRoutingCore", package: "traverse-offline-routing-core"),
                .product(name: "MapFogEngine", package: "traverse-map-fog-engine"),
            ]
        ),
        .testTarget(
            name: "ConsumerContractTests",
            dependencies: [
                "ConsumerContractHarness",
                .product(name: "TraVerseDesignSystem", package: "traverse-design-system"),
                .product(name: "RideRecordingCore", package: "traverse-ride-recording-core"),
                .product(name: "OfflineRoutingCore", package: "traverse-offline-routing-core"),
                .product(name: "MapFogEngine", package: "traverse-map-fog-engine"),
            ]
        ),
    ]
)
