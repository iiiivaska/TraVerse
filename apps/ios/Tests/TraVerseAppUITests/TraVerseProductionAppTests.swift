import Foundation
import MapFogEngine
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class TraVerseProductionAppTests: XCTestCase {
    func testRuntimeConfigurationResolvesValidProductionValuesAndRedactsSecrets() {
        let validSentry = "https://0123456789abcdef@o12345.ingest.de.sentry.io/987654"
        let validRc = "appl_LiveTestKey1234567890"
        let info: [String: Any] = [
            TraVerseRuntimeConfiguration.regionPackCdnUrlInfoKey: "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev",
            TraVerseRuntimeConfiguration.sentryEuDsnInfoKey: validSentry,
            TraVerseRuntimeConfiguration.revenueCatApiKeyInfoKey: validRc,
            TraVerseLegalLinks.privacyPolicyInfoKey: "https://traverse-bike.pages.dev/privacy",
            TraVerseLegalLinks.termsOfUseInfoKey: "https://traverse-bike.pages.dev/terms",
        ]

        let config = TraVerseRuntimeConfiguration.resolve(infoDictionary: info, environment: [:])

        XCTAssertEqual(config.regionPackCatalogBaseURL?.absoluteString, "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev")
        XCTAssertEqual(config.sentryEuDsn, validSentry)
        XCTAssertEqual(config.revenueCatApiKey, validRc)
        XCTAssertEqual(config.privacyPolicyURL.absoluteString, "https://traverse-bike.pages.dev/privacy")
        XCTAssertEqual(config.termsOfUseURL.absoluteString, "https://traverse-bike.pages.dev/terms")
        XCTAssertFalse(config.description.contains(validSentry))
        XCTAssertFalse(config.description.contains(validRc))
        XCTAssertTrue(config.description.contains("[REDACTED_SECRET]"))
    }

    func testRuntimeConfigurationRejectsInsecureAndPlaceholderValues() {
        let info: [String: Any] = [
            TraVerseRuntimeConfiguration.regionPackCdnUrlInfoKey: "http://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev",
            TraVerseRuntimeConfiguration.sentryEuDsnInfoKey: "https://0123456789abcdef@o12345.ingest.us.sentry.io/987654",
            TraVerseRuntimeConfiguration.revenueCatApiKeyInfoKey: "YOUR_REVENUECAT_KEY",
            TraVerseLegalLinks.privacyPolicyInfoKey: "http://traverse-bike.pages.dev/privacy",
            TraVerseLegalLinks.termsOfUseInfoKey: "javascript:alert(1)",
        ]

        let config = TraVerseRuntimeConfiguration.resolve(infoDictionary: info, environment: [:])

        XCTAssertNil(config.regionPackCatalogBaseURL)
        XCTAssertNil(config.sentryEuDsn)
        XCTAssertNil(config.revenueCatApiKey)
        XCTAssertEqual(config.privacyPolicyURL.absoluteString, TraVerseLegalLinks.defaultPrivacyPolicyURLString)
        XCTAssertEqual(config.termsOfUseURL.absoluteString, TraVerseLegalLinks.defaultTermsOfUseURLString)
    }

    func testRuntimeConfigurationDefaultsSafelyWhenEmpty() {
        let config = TraVerseRuntimeConfiguration.resolve(infoDictionary: [:], environment: [:])

        XCTAssertNil(config.regionPackCatalogBaseURL)
        XCTAssertNil(config.sentryEuDsn)
        XCTAssertNil(config.revenueCatApiKey)
        XCTAssertEqual(config.privacyPolicyURL.absoluteString, TraVerseLegalLinks.defaultPrivacyPolicyURLString)
        XCTAssertEqual(config.termsOfUseURL.absoluteString, TraVerseLegalLinks.defaultTermsOfUseURLString)
    }

    func testProductionRedactorScrubsGeoPathsHealthKitAndSecrets() {
        let secret = "appl_SecretToken987654"
        let redactor = TraVerseProductionRedactor(secretLiterals: [secret])
        let raw = "Error at 55.75124, 37.61842 reading /var/mobile/Containers/Data/Application/ABC/TraVerseHealthKit/hk.sqlite with \(secret)"

        let scrubbed = redactor.redactMessage(raw)

        XCTAssertFalse(scrubbed.contains("55.75124"))
        XCTAssertFalse(scrubbed.contains("37.61842"))
        XCTAssertFalse(scrubbed.contains("/var/mobile/"))
        XCTAssertFalse(scrubbed.contains("hk.sqlite"))
        XCTAssertFalse(scrubbed.contains("TraVerseHealthKit"))
        XCTAssertFalse(scrubbed.contains(secret))
        XCTAssertTrue(scrubbed.contains("[REDACTED_GEO]"))
        XCTAssertTrue(scrubbed.contains("[REDACTED_PATH]"))
        XCTAssertTrue(scrubbed.contains("[REDACTED_SECRET]"))
    }

    @MainActor
    func testColdStartWithEmptyRegionPacksDirectoryMountsAfterDownload() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-cold-start-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        XCTAssertNil(LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: root))

        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        XCTAssertFalse(provider.hasInstalledPack)
        XCTAssertNil(provider.basemap)

        let overviewStyle = try OfflineAtlasStyle.json(basemap: provider.basemap, theme: TvTheme.resolve(.atlasDark), relief: false)
        XCTAssertTrue(overviewStyle.contains("\"version\":8"))
        XCTAssertFalse(overviewStyle.contains("pmtiles://"))

        var installedCallbackPack: String?
        struct StubDownloadPort: TraVerseRegionPackDownloadPort {
            let root: URL
            func resumeDownload(packName: String) async throws -> RegionPackDownloadResult {
                let packDir = root.appendingPathComponent("ru-mow-moscow-center", isDirectory: true)
                try FileManager.default.createDirectory(at: packDir, withIntermediateDirectories: true)
                try Data("pmtiles".utf8).write(to: packDir.appendingPathComponent("basemap.pmtiles"))
                try Data("{}".utf8).write(to: packDir.appendingPathComponent("manifest.json"))
                return RegionPackDownloadResult(progressFraction: 1.0, isComplete: true)
            }
        }

        let store = TraVerseUiStore(
            initialRoute: .onboardingRegionPack,
            mapViewportProvider: provider,
            regionPackDownloadPort: StubDownloadPort(root: root),
            onRegionPackInstalled: { packKey in
                installedCallbackPack = packKey
                if let installed = LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: root) {
                    try? provider.mountInstalledPack(
                        installed,
                        center: RedactedGeoPoint(latDeg: 55.745, lonDeg: 37.600)
                    )
                }
            }
        )
        store.atlasMap.activePackName = "Moscow Center"

        await store.retryRegionPackDownload()

        XCTAssertEqual(installedCallbackPack, "Moscow Center")
        XCTAssertTrue(provider.hasInstalledPack)
        XCTAssertEqual(provider.basemap?.lastPathComponent, "basemap.pmtiles")
        XCTAssertEqual(provider.center, RedactedGeoPoint(latDeg: 55.745, lonDeg: 37.600))
        XCTAssertGreaterThan(provider.revision, 0)

        let mountedStyle = try OfflineAtlasStyle.json(basemap: provider.basemap, theme: TvTheme.resolve(.atlasDark), relief: false)
        XCTAssertTrue(mountedStyle.contains("pmtiles://"))

        let externalDir = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-outside-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: externalDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: externalDir) }
        try Data("pmtiles".utf8).write(to: externalDir.appendingPathComponent("basemap.pmtiles"))
        XCTAssertThrowsError(try provider.mountInstalledPack(externalDir))
    }

    func testTzDataExtractorUnpacksIdempotentlyAndRejectsTraversal() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-tz-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let tarURL = tmp.appendingPathComponent("tzdata.tar")
        let archiveData = makeSyntheticTar(entries: [
            ("./zone1970.tab", Data("RU\t+554521+0373704\tEurope/Moscow\n".utf8)),
            ("./version", Data("2025b\n".utf8)),
        ])
        try archiveData.write(to: tarURL)

        let dest = tmp.appendingPathComponent("tzdata", isDirectory: true)
        let first = try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: tarURL, destinationDirectoryURL: dest)
        XCTAssertTrue(first)
        XCTAssertEqual(try String(contentsOf: dest.appendingPathComponent("version"), encoding: .utf8), "2025b\n")

        let second = try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: tarURL, destinationDirectoryURL: dest)
        XCTAssertFalse(second)

        let maliciousTar = tmp.appendingPathComponent("malicious.tar")
        try makeSyntheticTar(entries: [("../escape.txt", Data("bad".utf8))]).write(to: maliciousTar)
        let dest2 = tmp.appendingPathComponent("tzdata-2", isDirectory: true)
        XCTAssertThrowsError(try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: maliciousTar, destinationDirectoryURL: dest2))
    }

    func testProductionAppIconIs1024x1024RgbWithoutAlphaAndInfoPlistContractHolds() throws {
        let iosRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let appDir = iosRoot.appendingPathComponent("TraVerseApp", isDirectory: true)

        let iconURL = appDir.appendingPathComponent("Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png")
        let iconData = try Data(contentsOf: iconURL)
        XCTAssertGreaterThanOrEqual(iconData.count, 33)
        let pngSignature: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        XCTAssertEqual(Array(iconData.prefix(8)), pngSignature)
        let width = iconData[16..<20].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
        let height = iconData[20..<24].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
        let colorType = iconData[25]
        XCTAssertEqual(width, 1024)
        XCTAssertEqual(height, 1024)
        // INVARIANT: Apple App Store Connect rejects AppIcon PNGs containing an alpha channel (colorType 2 = RGB, no alpha).
        XCTAssertEqual(colorType, 2, "AppIcon-1024.png must be RGB without alpha (PNG color type 2)")

        let infoData = try Data(contentsOf: appDir.appendingPathComponent("Info.plist"))
        let info = try XCTUnwrap(PropertyListSerialization.propertyList(from: infoData, format: nil) as? [String: Any])
        XCTAssertEqual(info["UIBackgroundModes"] as? [String], ["location"])
        XCTAssertEqual(info["ITSAppUsesNonExemptEncryption"] as? Bool, false)
        XCTAssertFalse((info["NSLocationWhenInUseUsageDescription"] as? String ?? "").isEmpty)
        XCTAssertFalse((info["NSLocationAlwaysAndWhenInUseUsageDescription"] as? String ?? "").isEmpty)
        XCTAssertFalse((info["NSHealthShareUsageDescription"] as? String ?? "").isEmpty)

        let entData = try Data(contentsOf: appDir.appendingPathComponent("TraVerseApp.entitlements"))
        let entitlements = try XCTUnwrap(PropertyListSerialization.propertyList(from: entData, format: nil) as? [String: Any])
        XCTAssertEqual(entitlements["com.apple.developer.healthkit"] as? Bool, true)
    }

    func testNativeCoreBundleLocatorTargetsDynamicFrameworkNotLooseDylib() {
        let frameworksURL = URL(fileURLWithPath: "/private/var/containers/Bundle/Application/TEST/TraVerseApp.app/Frameworks", isDirectory: true)
        let resolved = TraVerseNativeCoreBundleLocator.frameworkBinaryURL(in: frameworksURL)

        XCTAssertEqual(resolved.lastPathComponent, "TraVerseNativeCore")
        XCTAssertEqual(resolved.deletingLastPathComponent().lastPathComponent, "TraVerseNativeCore.framework")
        XCTAssertFalse(resolved.path.hasSuffix(".dylib"))
        XCTAssertEqual(TraVerseNativeCoreBundleLocator.installName, "@rpath/TraVerseNativeCore.framework/TraVerseNativeCore")
    }

    private func makeSyntheticTar(entries: [(String, Data)]) -> Data {
        var out = Data()
        for (name, payload) in entries {
            var header = [UInt8](repeating: 0, count: 512)
            let nameBytes = Array(name.utf8)
            for (i, b) in nameBytes.prefix(100).enumerated() { header[i] = b }
            for (i, b) in Array("0000644\0".utf8).enumerated() { header[100 + i] = b }
            let sizeOctal = String(format: "%011o", payload.count)
            for (i, b) in Array(sizeOctal.utf8).enumerated() { header[124 + i] = b }
            header[156] = UInt8(ascii: "0")
            for i in 148..<156 { header[i] = UInt8(ascii: " ") }
            let checksum = header.reduce(0) { $0 + Int($1) }
            let checksumStr = String(format: "%06o\0 ", checksum)
            for (i, b) in Array(checksumStr.utf8).prefix(8).enumerated() { header[148 + i] = b }
            out.append(contentsOf: header)
            out.append(payload)
            let remainder = payload.count % 512
            if remainder != 0 {
                out.append(contentsOf: [UInt8](repeating: 0, count: 512 - remainder))
            }
        }
        out.append(contentsOf: [UInt8](repeating: 0, count: 1024))
        return out
    }
}
