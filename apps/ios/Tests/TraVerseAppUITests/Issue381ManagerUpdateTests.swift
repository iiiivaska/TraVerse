import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class Issue381ManagerUpdateTests: XCTestCase {
    @MainActor
    func testStaleDownloadCannotReselectAnInstalledPack() async throws {
        let city = "ru-mow-moscow"
        let other = "ru-spe-saint-petersburg"
        let now: Int64 = 1_800_000_000_000
        let quota = IosKeychainQuotaStore(backing: InMemoryKeychainBackingStore(), clock: { now })
        try quota.switchHomeRegionPack(accessState: .free, newPackId: other)
        try quota.switchHomeRegionPack(accessState: .free, newPackId: city)
        let store = TraVerseUiStore(initialRoute: .mapHomeOffline, userDefaults: nil, quotaStore: quota)
        let home = try XCTUnwrap(quota.readQuotaState())
        XCTAssertEqual(home.homeRegionPackId, city)
        XCTAssertEqual(home.lastHomePackSwitchEpochMs, now)

        let a = try catalog("a.af0acd500c87", "1eee4e61faeb459e87113b0c4261d5eb1a87b830bfd58294c72af97e31cd389a", 4, 96727541)
        let b = try catalog("b.7f83b2e0d438", "5dd04e3731f1d97469f18a29d0bdb4d89c774a82c456d6e21dea0bff8496f8a1", 6, 96727547)
        let changedDigest = try catalog("b.7f83b2e0d438", a.packs[0].manifestSha256, 6, 96727547)
        var selections: [String] = []
        var downloads: [String] = []
        store.onActivateManagedRegionPack = { id in selections.append(id); return true }
        store.onDownloadManagedRegionPack = { id, _ in downloads.append(id); return false }
        func refresh(_ catalog: RegionPackCatalog, active: String) {
            store.configureRegionPackCatalog(entries: catalog.packs, installedPackIds: [city, other],
                                             activePackId: active, nowEpochMs: now)
        }

        refresh(a, active: city)
        let installed = try XCTUnwrap(store.regionPackManager.packs.first { $0.packId == city })
        XCTAssertTrue(installed.isActive && installed.isDownloaded && installed.isHomePack)
        await store.downloadManagedRegionPack(packId: city, nowEpochMs: now)
        XCTAssertEqual(selections, [], "A repeated download must not re-mount the active pack")

        await store.activateManagedRegionPack(packId: other)
        XCTAssertEqual(store.regionPackManager.activePackId, other)
        for entry in [b, changedDigest, a] {
            refresh(entry, active: other)
            let projected = try XCTUnwrap(store.regionPackManager.packs.first { $0.packId == city })
            XCTAssertTrue(projected.isDownloaded && !projected.isActive && projected.isHomePack)
            await store.downloadManagedRegionPack(packId: city, nowEpochMs: now)
            store.cancelManagedRegionPackDownload(packId: city)
            XCTAssertEqual(store.regionPackManager.activePackId, other)
            XCTAssertNil(store.regionPackManager.downloadingPackId)
            XCTAssertEqual(try quota.readQuotaState(), home)
        }
        XCTAssertEqual(selections, [other])
        XCTAssertTrue(downloads.isEmpty)
    }

    private func catalog(_ version: String, _ sha: String, _ count: Int, _ bytes: Int) throws -> RegionPackCatalog {
        let json = """
        {"schema_version":1,"generated_at":"2027-01-01T00:00:00Z","packs":[{
            "pack_id":"ru-mow-moscow","display_name":"Москва","epoch":"moscow-live-d09b07055c4c",
            "bbox":{"min_lat":55.57,"max_lat":55.92,"min_lon":37.32,"max_lon":37.88},
            "hex_count":\(count),"total_bytes":\(bytes),"manifest_sha256":"\(sha)",
            "manifest_path":"packs/ru-mow-moscow/2027-01-01.qa381.\(version)/manifest.json"
        }]}
        """
        return try RegionPackCatalog.decodeAndValidate(from: Data(json.utf8))
    }
}
