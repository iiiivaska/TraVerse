import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class Issue383ExplicitHomeTests: XCTestCase {
    @MainActor
    func testInstalledHomeIsExplicitAndRestoredBeforeCatalog() async throws {
        let city = "ru-mow-moscow"
        let region = "ru-mos-region"
        let now: Int64 = 1_800_000_000_000
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }

        func fixture(_ id: String, _ box: RegionPackCatalogBBox) throws -> RegionPackCatalogEntry {
            let dir = root.appendingPathComponent(id)
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try JSONEncoder().encode(["bbox": box]).write(to: dir.appendingPathComponent("manifest.json"))
            // Discovery markers only. No tile reader is attached.
            try Data([1]).write(to: dir.appendingPathComponent("basemap.pmtiles"))
            return RegionPackCatalogEntry(
                packId: id, displayName: id, bbox: box, totalBytes: 1, hexCount: 1,
                manifestPath: "packs/\(id)/v1/manifest.json",
                manifestSha256: String(repeating: "a", count: 64), epoch: "synthetic"
            )
        }

        let entries = try [
            fixture(city, .init(minLon: 37.32, minLat: 55.57, maxLon: 37.88, maxLat: 55.92)),
            fixture(region, .init(minLon: 36.25, minLat: 54.75, maxLon: 40.25, maxLat: 56.75)),
        ]
        let installed = Set(LiveMapLibreViewportProvider.installedPackDirectories(in: root).map(\.lastPathComponent))
        XCTAssertEqual(installed, [city, region])
        let storage = InMemoryKeychainBackingStore()
        let quota = IosKeychainQuotaStore(backing: storage, clock: { now })
        let map = LiveMapLibreViewportProvider(regionPacksRoot: root)
        @MainActor
        func makeStore(_ quota: IosKeychainQuotaStore, pro: Bool = false) -> TraVerseUiStore {
            TraVerseUiStore(initialRoute: .mapHomeOffline, isDevProUnlockActive: pro,
                            userDefaults: nil, quotaStore: quota, mapViewportProvider: map,
                            paywall: PaywallUiSnapshot(accessTier: .free))
        }

        let store = makeStore(quota)
        XCTAssertNil(try quota.readQuotaState())
        store.configureRegionPackCatalog(entries: entries, installedPackIds: installed, activePackId: nil, nowEpochMs: now)
        let before = try quota.recordQuestGenerationResult(isOnboardingFirstQuest: false, succeeded: true)
        XCTAssertEqual(before.homeRegionPackId, region)
        await store.activateManagedRegionPack(packId: city)
        XCTAssertEqual(store.regionPackManager.activePackId, city)
        XCTAssertEqual(try quota.readQuotaState(), before)
        map.requestFlyTo(coordinate: RedactedGeoPoint(latDeg: 56.1, lonDeg: 38.1), zoom: 12)
        XCTAssertEqual(map.flyToTarget?.zoom, 12)
        XCTAssertEqual(try quota.readQuotaState(), before)

        let readOnly = IosKeychainQuotaStore(backing: ReadOnlyBacking(storage: storage), clock: { now })
        let blocked = makeStore(readOnly)
        blocked.configureRegionPackCatalog(entries: entries, installedPackIds: installed, activePackId: city)
        blocked.setManagedHomeRegionPack(packId: region)
        XCTAssertNil(blocked.regionPackManager.errorMessage, "A repeat must not attempt a write")
        blocked.setManagedHomeRegionPack(packId: city)
        XCTAssertNotNil(blocked.regionPackManager.errorMessage)
        XCTAssertEqual(blocked.regionPackManager.homePackId, region)
        XCTAssertEqual(blocked.regionPackManager.packs.filter(\.isHomePack).map(\.packId), [region])
        XCTAssertEqual(try quota.readQuotaState(), before)

        await store.activateManagedRegionPack(packId: region)
        store.setManagedHomeRegionPack(packId: city)
        var expected = before
        expected.homeRegionPackId = city
        expected.lastHomePackSwitchEpochMs = now
        XCTAssertNil(store.regionPackManager.errorMessage)
        XCTAssertEqual(store.regionPackManager.activePackId, region)
        XCTAssertEqual(store.regionPackManager.packs.filter(\.isHomePack).map(\.packId), [city])
        XCTAssertEqual(try quota.readQuotaState(), expected)
        store.setManagedHomeRegionPack(packId: city)
        XCTAssertNil(store.regionPackManager.errorMessage)
        store.setManagedHomeRegionPack(packId: region)
        XCTAssertNotNil(store.regionPackManager.errorMessage)
        XCTAssertEqual(store.regionPackManager.homePackId, city)
        XCTAssertEqual(try quota.readQuotaState(), expected)

        map.requestFlyTo(coordinate: RedactedGeoPoint(latDeg: 56.2, lonDeg: 38.2), zoom: 11)
        XCTAssertEqual(map.flyToTarget?.zoom, 11)
        XCTAssertEqual(try quota.readQuotaState(), expected)
        let fresh = IosKeychainQuotaStore(backing: storage, clock: { now + 1 })
        let restored = makeStore(fresh, pro: true)
        XCTAssertEqual(restored.regionPackManager.homePackId, city)
        restored.configureRegionPackCatalog(entries: Array(entries.reversed()), installedPackIds: installed, activePackId: region)
        restored.setManagedHomeRegionPack(packId: city)
        XCTAssertNil(restored.regionPackManager.errorMessage)
        XCTAssertEqual(try fresh.readQuotaState(), expected)
        restored.setManagedHomeRegionPack(packId: "ru-spe-saint-petersburg")
        XCTAssertNotNil(restored.regionPackManager.errorMessage)
        XCTAssertEqual(try fresh.readQuotaState(), expected)
        try Data().write(to: root.appendingPathComponent(region).appendingPathComponent("basemap.pmtiles"))
        restored.setManagedHomeRegionPack(packId: region)
        XCTAssertNotNil(restored.regionPackManager.errorMessage)
        XCTAssertEqual(restored.regionPackManager.homePackId, city)
        XCTAssertEqual(try fresh.readQuotaState(), expected)

        let unreadable = InMemoryKeychainBackingStore()
        let service = IosKeychainQuotaStore.defaultService
        let account = IosKeychainQuotaStore.quotaAccount
        let invalid = Data([0xff])
        try unreadable.write(invalid, service: service, account: account)
        let damaged = IosKeychainQuotaStore(backing: unreadable, clock: { now })
        let unavailable = makeStore(damaged)
        unavailable.configureRegionPackCatalog(entries: entries, installedPackIds: [city], activePackId: city)
        unavailable.setManagedHomeRegionPack(packId: city)
        XCTAssertThrowsError(try damaged.readQuotaState())
        XCTAssertNotNil(unavailable.regionPackManager.errorMessage)
        XCTAssertNil(unavailable.regionPackManager.homePackId)
        XCTAssertEqual(unreadable.read(service: service, account: account), invalid)
    }

    private struct ReadOnlyBacking: KeychainBackingStore {
        let storage: InMemoryKeychainBackingStore

        func read(service: String, account: String) -> Data? {
            storage.read(service: service, account: account)
        }

        func write(_ data: Data, service: String, account: String) throws {
            throw CocoaError(.fileWriteNoPermission)
        }

        func delete(service: String, account: String) throws {
            XCTFail("Home selection must not delete quota data")
        }
    }
}
